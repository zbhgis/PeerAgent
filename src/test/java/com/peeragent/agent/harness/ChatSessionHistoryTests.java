package com.peeragent.agent.harness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.repository.AgentRunTraceRepository;
import com.peeragent.agent.repository.ChatMessageRepository;
import com.peeragent.agent.repository.ChatSessionRepository;
import com.peeragent.agent.repository.PsychologicalReportRepository;
import com.peeragent.agent.repository.UserAccountRepository;
import com.peeragent.agent.service.ToolOrchestrationService;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.memory.ShortTermMemoryService;
import com.peeragent.agent.service.memory.UserProfileMemoryService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;

/**
 * Task A 会话历史 + 标题自动生成能力的测试（Task C）：列表归属隔离、标题生成
 * （前 20 字 / 不覆盖）、无 sessionId 自动新建、跨用户越权保护。H2 独立 mem 库，
 * AiClient 用 ScriptedAiClient，其余外部依赖 mock（参考 ApiSseHarnessTests）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:peeragent-session-history-tests;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "peeragent.knowledge.use-chroma=false",
        "peeragent.memory.use-chroma=false",
        "peeragent.knowledge.reranker-enabled=false",
        "spring.ai.mcp.server.enabled=false",
        "spring.ai.mcp.client.enabled=false"
})
@AutoConfigureWebTestClient
class ChatSessionHistoryTests {

    /** 首条消息（15 字，不足 20 字）：标题应为整条消息。 */
    private static final String SHORT_FIRST_MESSAGE = "我最近学习压力很大，想找人聊聊";

    /** 首条消息（25 字，超过 20 字）：标题应为前 20 字。 */
    private static final String LONG_FIRST_MESSAGE = "我最近学习压力很大，想找人聊聊今天上课发生的那些事";

    /** 第二条消息（标题应保持不变，不再被覆盖）。 */
    private static final String SECOND_MESSAGE = "其实我最近上课总是走神，白天也觉得没什么精神";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ChatSessionRepository chatSessionRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private PsychologicalReportRepository reportRepository;

    @Autowired
    private AgentRunTraceRepository traceRepository;

    @Autowired
    private UserAccountRepository userAccountRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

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
        // trace/report/message/session 互相外键引用，按子表到父表顺序清理。
        traceRepository.deleteAll();
        reportRepository.deleteAll();
        chatMessageRepository.deleteAll();
        chatSessionRepository.deleteAll();
        scriptedAiClient = new ScriptedAiClient();
        when(aiClient.complete(anyList())).thenAnswer(invocation ->
                scriptedAiClient.complete(invocation.getArgument(0)));
        when(aiClient.stream(anyList())).thenAnswer(invocation ->
                scriptedAiClient.stream(invocation.getArgument(0)));
        when(shortTermMemoryService.recent(anyString())).thenReturn(List.of());
        when(userProfileMemoryService.profileBrief(any(UserAccount.class), anyString()))
                .thenReturn("无已保存用户画像。");
    }

    // ---- 用例 1：会话列表归属隔离 ----

    @Test
    void sessionListIsIsolatedPerUserAndAdminSeesNoStudentSessions() {
        AuthedSession student = login("student", "student123");
        String sessionId = metaSessionId(postChat(student, SHORT_FIRST_MESSAGE, null));

        List<JsonNode> studentSessions = sessions(student);
        JsonNode created = findSession(studentSessions, sessionId);
        assertThat(created).isNotNull();
        assertThat(created.path("publicId").asText()).isNotBlank();
        assertThat(created.path("title").asText()).isEqualTo(SHORT_FIRST_MESSAGE);

        AuthedSession admin = login("admin", "admin123");
        assertThat(sessions(admin)).isEmpty();
    }

    // ---- 用例 2：标题自动生成 ----

    @Test
    void sessionTitleIsFirstTwentyCharsOfFirstUserMessage() {
        AuthedSession student = login("student", "student123");
        String sessionId = metaSessionId(postChat(student, LONG_FIRST_MESSAGE, null));

        JsonNode session = findSession(sessions(student), sessionId);
        assertThat(session).isNotNull();
        assertThat(session.path("title").asText()).isEqualTo(LONG_FIRST_MESSAGE.substring(0, 20));
    }

    @Test
    void sessionTitleIsNotOverwrittenByLaterMessages() {
        AuthedSession student = login("student", "student123");
        String sessionId = metaSessionId(postChat(student, SHORT_FIRST_MESSAGE, null));

        assertThat(titleOf(student, sessionId)).isEqualTo(SHORT_FIRST_MESSAGE);

        postChat(student, SECOND_MESSAGE, sessionId);

        assertThat(titleOf(student, sessionId)).isEqualTo(SHORT_FIRST_MESSAGE);
    }

    // ---- 用例 3：新对话创建（无 sessionId） ----

    @Test
    void chatWithoutSessionIdCreatesNewSessionAndAppearsInList() {
        AuthedSession student = login("student", "student123");
        assertThat(sessions(student)).isEmpty();

        String body = postChat(student, SHORT_FIRST_MESSAGE, null);
        assertThat(body).contains("event:meta");
        String sessionId = metaSessionId(body);
        assertThat(sessionId).isNotBlank();

        assertThat(sessions(student)).singleElement()
                .satisfies(node -> assertThat(node.path("publicId").asText()).isEqualTo(sessionId));
    }

    // ---- 用例 4：越权保护（他人 sessionId） ----

    /**
     * 越权保护：student B 携带 student A 的会话 publicId 发消息，必须被拒绝。
     * 注意：streamChat 的 onErrorResume 会把 IllegalArgumentException 转成 SSE error
     * 事件（HTTP 200）而非全局 4xx——故断言 error + "Session not found" + 零泄漏，
     * 而非语义不成立的"非 200"（详见 report §与 brief 的偏差）。
     */
    @Test
    void otherStudentCannotAccessSessionOwnedByAnotherStudent() {
        AuthedSession studentA = login("student", "student123");
        String sessionA = metaSessionId(postChat(studentA, SHORT_FIRST_MESSAGE, null));

        ensureStudentB();
        AuthedSession studentB = login("student-b", "student-b123");

        EntityExchangeResult<String> result = authedChatPost(studentB)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue("{\"sessionId\":\"%s\",\"message\":\"我想接着看你的会话\"}".formatted(sessionA))
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult();
        String body = result.getResponseBody() == null ? "" : result.getResponseBody();

        assertThat(body)
                .contains("event:error")
                .contains("Session not found")
                .doesNotContain("event:meta")
                .doesNotContain("event:token");

        // B 的会话列表不受影响（不含 A 的会话）；A 的会话保持原样。
        assertThat(sessions(studentB)).isEmpty();
        assertThat(sessions(studentA)).singleElement()
                .satisfies(node -> assertThat(node.path("publicId").asText()).isEqualTo(sessionA));
    }

    // ---- helpers ----

    /** 会话认证凭据：SESSION Cookie 值 + 原始 XSRF-TOKEN（Cookie 与 X-XSRF-TOKEN 头直传同一值）。 */
    private record AuthedSession(String session, String csrf) {}

    /** 登录拿会话 + CSRF：POST /api/auth/login（登录 POST 豁免 CSRF）→ SESSION；GET /api/auth/config → XSRF-TOKEN。 */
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

    /** 带会话认证发起 POST /api/chat/stream：SESSION + XSRF-TOKEN Cookie，X-XSRF-TOKEN 头直传原始值。 */
    private WebTestClient.RequestBodySpec authedChatPost(AuthedSession auth) {
        return webTestClient.post()
                .uri("/api/chat/stream")
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .header("X-XSRF-TOKEN", auth.csrf());
    }

    /** 发起聊天（可选携带 sessionId 继续已有会话），返回完整 SSE 响应体（断言 200）。 */
    private String postChat(AuthedSession auth, String message, String sessionId) {
        String payload = sessionId == null
                ? "{\"message\":\"%s\"}".formatted(message)
                : "{\"sessionId\":\"%s\",\"message\":\"%s\"}".formatted(sessionId, message);
        EntityExchangeResult<String> result = authedChatPost(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .bodyValue(payload)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult();
        return result.getResponseBody() == null ? "" : result.getResponseBody();
    }

    /** 从 SSE 响应体的第一个 meta 事件 data 行解析 sessionId（meta 事件最先发出）。 */
    private static String metaSessionId(String body) {
        int dataStart = body.indexOf("data:");
        assertThat(dataStart).isGreaterThanOrEqualTo(0);
        int lineEnd = body.indexOf('\n', dataStart);
        String data = lineEnd < 0
                ? body.substring(dataStart + "data:".length())
                : body.substring(dataStart + "data:".length(), lineEnd);
        try {
            return JSON.readTree(data).path("sessionId").asText();
        } catch (JsonProcessingException e) {
            throw new AssertionError("Cannot parse meta event data: " + data, e);
        }
    }

    /** 拉取当前登录用户的会话历史列表（GET /api/chat/sessions，无需 CSRF）。 */
    private List<JsonNode> sessions(AuthedSession auth) {
        EntityExchangeResult<String> result = webTestClient.get()
                .uri("/api/chat/sessions")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .returnResult();
        String body = result.getResponseBody() == null ? "[]" : result.getResponseBody();
        try {
            List<JsonNode> nodes = new ArrayList<>();
            JSON.readTree(body).forEach(nodes::add);
            return nodes;
        } catch (JsonProcessingException e) {
            throw new AssertionError("Cannot parse sessions body: " + body, e);
        }
    }

    private static JsonNode findSession(List<JsonNode> sessions, String publicId) {
        return sessions.stream()
                .filter(node -> node.path("publicId").asText().equals(publicId))
                .findFirst()
                .orElse(null);
    }

    /** 会话标题；会话不存在时返回 null，调用方断言即可触发失败。 */
    private String titleOf(AuthedSession auth, String sessionId) {
        JsonNode session = findSession(sessions(auth), sessionId);
        return session == null ? null : session.path("title").asText();
    }

    /** 幂等创建第二个学生账号 student-b，用于跨用户越权测试（演示账号只有 student/admin）。 */
    private void ensureStudentB() {
        if (userAccountRepository.findByUsername("student-b").isPresent()) {
            return;
        }
        UserAccount user = new UserAccount();
        user.setUsername("student-b");
        user.setDisplayName("Demo Student B");
        user.setPassword(passwordEncoder.encode("student-b123"));
        user.setRoles(Set.of("ROLE_USER"));
        userAccountRepository.save(user);
    }

    private static String cookieValue(EntityExchangeResult<?> result, String name) {
        ResponseCookie cookie = result.getResponseCookies().getFirst(name);
        return cookie == null ? null : cookie.getValue();
    }
}
