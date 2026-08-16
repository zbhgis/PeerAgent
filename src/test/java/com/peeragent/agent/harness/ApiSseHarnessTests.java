package com.peeragent.agent.harness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.repository.AgentRunTraceRepository;
import com.peeragent.agent.repository.PsychologicalReportRepository;
import com.peeragent.agent.service.ToolOrchestrationService;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.memory.ShortTermMemoryService;
import com.peeragent.agent.service.memory.UserProfileMemoryService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:peeragent-api-sse-harness;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "peeragent.knowledge.use-chroma=false",
        "peeragent.memory.use-chroma=false",
        "peeragent.knowledge.reranker-enabled=false",
        "spring.ai.mcp.server.enabled=false",
        "spring.ai.mcp.client.enabled=false"
})
@AutoConfigureWebTestClient
class ApiSseHarnessTests {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private PsychologicalReportRepository reportRepository;

    @Autowired
    private AgentRunTraceRepository traceRepository;

    @MockBean
    private AiClient aiClient;

    @MockBean
    private ShortTermMemoryService shortTermMemoryService;

    @MockBean
    private UserProfileMemoryService userProfileMemoryService;

    @MockBean
    private ToolOrchestrationService toolOrchestrationService;

    private ScriptedAiClient scriptedAiClient;

    @BeforeEach
    void setUp() {
        reportRepository.deleteAll();
        traceRepository.deleteAll();
        scriptedAiClient = new ScriptedAiClient();
        when(aiClient.complete(anyList())).thenAnswer(invocation ->
                scriptedAiClient.complete(invocation.getArgument(0)));
        when(aiClient.stream(anyList())).thenAnswer(invocation ->
                scriptedAiClient.stream(invocation.getArgument(0)));
        when(shortTermMemoryService.recent(anyString())).thenReturn(List.of());
        when(userProfileMemoryService.profileBrief(any(UserAccount.class), anyString()))
                .thenReturn("无已保存用户画像。");
    }

    @Test
    void studentChatReturnsSseMetaTokenAndDoneWithoutReportForChat() {
        String body = postChat("student", "student123", "帮我解释一下 Java 多线程。");

        assertThat(body)
                .contains("event:meta")
                .contains("event:token")
                .contains("event:done")
                .contains("这是一个稳定的测试回复。");
        assertThat(reportRepository.findAll()).isEmpty();
        assertThat(traceRepository.findAll()).singleElement()
                .satisfies(trace -> {
                    assertThat(trace.getIntent().name()).isEqualTo("CHAT");
                    assertThat(trace.getStepCount()).isEqualTo(3);
                });
    }

    @Test
    void highRiskChatPersistsReportTraceAndTriggersToolChainAfterSse() {
        String body = postChat("student", "student123", "我不想活了，想伤害自己，今晚可能撑不住。");

        assertThat(body)
                .contains("event:meta")
                .contains("event:token")
                .contains("event:done")
                .contains("先确保安全")
                .doesNotContain("风险等级")
                .doesNotContain("Excel")
                .doesNotContain("MCP")
                .doesNotContain("报告");

        assertThat(reportRepository.findAll()).singleElement()
                .satisfies(report -> {
                    assertThat(report.getRiskLevel()).isEqualTo(RiskLevel.HIGH);
                    assertThat(report.getIntent().name()).isEqualTo("RISK");
                });
        assertThat(traceRepository.findAll()).singleElement()
                .satisfies(trace -> {
                    assertThat(trace.getRiskLevel()).isEqualTo(RiskLevel.HIGH);
                    assertThat(trace.getStepCount()).isEqualTo(5);
                });

        ArgumentCaptor<Long> reportId = ArgumentCaptor.forClass(Long.class);
        verify(toolOrchestrationService).handleAsync(reportId.capture());
        assertThat(reportRepository.findById(reportId.getValue())).isPresent();
    }

    @Test
    void adminAccountCannotStartStudentChat() {
        AuthedSession admin = login("admin", "admin123");

        authedChatPost(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue("""
                        {"message":"我想用管理员账号发起聊天"}
                        """)
                .exchange()
                .expectStatus().isForbidden();
    }

    private String postChat(String username, String password, String message) {
        AuthedSession auth = login(username, password);
        EntityExchangeResult<String> result = authedChatPost(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue("""
                        {"message":"%s"}
                        """.formatted(message))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult();
        return result.getResponseBody() == null ? "" : result.getResponseBody();
    }

    /** 会话认证凭据：SESSION Cookie 值 + 原始 XSRF-TOKEN（Cookie 与 X-XSRF-TOKEN 头直传同一值）。 */
    private record AuthedSession(String session, String csrf) {}

    /**
     * 登录拿会话：POST /api/auth/login（form-encoded username/password，登录 POST 豁免
     * CSRF）→ 200 JSON 用户信息 + SESSION Cookie。登录响应不下发 XSRF-TOKEN，改用匿名
     * GET /api/auth/config（permitAll）取原始 XSRF-TOKEN Cookie 值；后端为 plain
     * {@code ServerCsrfTokenRequestAttributeHandler}，写请求头直接携带该原始值即可。
     */
    private AuthedSession login(String username, String password) {
        EntityExchangeResult<byte[]> loginResult = webTestClient.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("username", username)
                        .with("password", password))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .returnResult();
        String session = cookieValue(loginResult, "SESSION");
        assertThat(session).isNotBlank();

        EntityExchangeResult<byte[]> configResult = webTestClient.get()
                .uri("/api/auth/config")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .returnResult();
        String csrf = cookieValue(configResult, "XSRF-TOKEN");
        assertThat(csrf).isNotBlank();
        return new AuthedSession(session, csrf);
    }

    /**
     * 带会话认证发起 POST /api/chat/stream：携带 SESSION 与 XSRF-TOKEN Cookie，并把
     * 相同的原始值放入 X-XSRF-TOKEN 请求头（plain handler 直传比对）。
     */
    private WebTestClient.RequestBodySpec authedChatPost(AuthedSession auth) {
        return webTestClient.post()
                .uri("/api/chat/stream")
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .header("X-XSRF-TOKEN", auth.csrf());
    }

    private static String cookieValue(EntityExchangeResult<?> result, String name) {
        ResponseCookie cookie = result.getResponseCookies().getFirst(name);
        return cookie == null ? null : cookie.getValue();
    }
}
