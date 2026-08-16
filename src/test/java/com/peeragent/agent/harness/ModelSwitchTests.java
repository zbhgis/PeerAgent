package com.peeragent.agent.harness;

import static org.assertj.core.api.Assertions.assertThat;

import com.peeragent.agent.repository.UserAccountRepository;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;

/**
 * 运行时模型切换能力测试（Task A：默认 ollama、按用户持久化、非法拒绝、按用户隔离）。
 *
 * <p>模型切换不调用真实模型，纯持久化 + 校验，故无需 {@code @MockBean}。
 * WebTestClient 每次 exchange 独立不自动保存 Cookie，故显式取出 SESSION 并携带；
 * CSRF 走 plain {@code ServerCsrfTokenRequestAttributeHandler}，PUT 是写请求，
 * 必须带 X-XSRF-TOKEN 头（直传 GET /api/auth/config 下发的 XSRF-TOKEN Cookie 原始值）。
 * H2 库名使用独立 mem 库，避免与其他 harness 测试共享数据导致串号；同一 context
 * 内各测试方法共享该库，故 {@link #resetDemoUsersToDefaultProvider()} 在每例前把
 * 两个演示账号的 model_provider 清回默认（null），保证断言不依赖执行顺序。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:peeragent-model-switch-tests;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "peeragent.knowledge.use-chroma=false",
        "peeragent.memory.use-chroma=false",
        "peeragent.knowledge.reranker-enabled=false",
        "spring.ai.mcp.server.enabled=false",
        "spring.ai.mcp.client.enabled=false"
})
@AutoConfigureWebTestClient
class ModelSwitchTests {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private UserAccountRepository userAccountRepository;

    /** 每例前把 student/admin 的 model_provider 清回 null，等价于"未切换"的默认状态。 */
    @BeforeEach
    void resetDemoUsersToDefaultProvider() {
        resetProvider("student");
        resetProvider("admin");
    }

    private void resetProvider(String username) {
        userAccountRepository.findByUsername(username).ifPresent(user -> {
            user.setModelProvider(null);
            userAccountRepository.save(user);
        });
    }

    /** 1. 默认 ollama：未切换时 GET /api/agent/model 返回 provider=ollama。 */
    @Test
    void defaultProviderIsOllama() {
        AuthedSession auth = login("student", "student123");
        webTestClient.get()
                .uri("/api/agent/model")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.provider").isEqualTo("ollama");
    }

    /** 2. 切换 openai 持久化：PUT → 200 openai，再 GET 仍 openai。 */
    @Test
    void switchToOpenaiPersistsAndReturns() {
        AuthedSession auth = login("student", "student123");

        webTestClient.put()
                .uri("/api/agent/model")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("provider", "openai"))
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .header("X-XSRF-TOKEN", auth.csrf())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.provider").isEqualTo("openai");

        webTestClient.get()
                .uri("/api/agent/model")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.provider").isEqualTo("openai");
    }

    /** 3. 非法 provider 拒绝：gpt-3 不在 ollama/openai 白名单 → 400。 */
    @Test
    void invalidProviderRejectedWith400() {
        AuthedSession auth = login("student", "student123");
        webTestClient.put()
                .uri("/api/agent/model")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("provider", "gpt-3"))
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .header("X-XSRF-TOKEN", auth.csrf())
                .exchange()
                .expectStatus().isBadRequest();
    }

    /** 4. 空 provider 拒绝：@NotBlank 拦截 → 400。 */
    @Test
    void blankProviderRejectedWith400() {
        AuthedSession auth = login("student", "student123");
        webTestClient.put()
                .uri("/api/agent/model")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("provider", ""))
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .header("X-XSRF-TOKEN", auth.csrf())
                .exchange()
                .expectStatus().isBadRequest();
    }

    /** 5. 按用户隔离：student 切 openai 后，admin 的 GET 仍为 ollama。 */
    @Test
    void providerIsIsolatedPerUser() {
        AuthedSession student = login("student", "student123");
        webTestClient.put()
                .uri("/api/agent/model")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("provider", "openai"))
                .cookie("SESSION", student.session())
                .cookie("XSRF-TOKEN", student.csrf())
                .header("X-XSRF-TOKEN", student.csrf())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.provider").isEqualTo("openai");

        AuthedSession admin = login("admin", "admin123");
        webTestClient.get()
                .uri("/api/agent/model")
                .cookie("SESSION", admin.session())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.provider").isEqualTo("ollama");
    }

    /** 6. GET /api/agent/status 含 currentProvider 且与当前用户选择一致。 */
    @Test
    void agentStatusIncludesCurrentProvider() {
        AuthedSession auth = login("student", "student123");
        webTestClient.put()
                .uri("/api/agent/model")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("provider", "openai"))
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .header("X-XSRF-TOKEN", auth.csrf())
                .exchange()
                .expectStatus().isOk();

        webTestClient.get()
                .uri("/api/agent/status")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.currentProvider").isEqualTo("openai");
    }

    /** 7. 未登录 PUT → 401（带合法 CSRF 头仍被认证拦截，证明是登录保护而非 CSRF 误伤）。 */
    @Test
    void unauthenticatedPutIsRejected() {
        // 匿名 GET /api/auth/config 可拿到 XSRF-TOKEN（公开端点），用它带合法 CSRF 头
        EntityExchangeResult<byte[]> config = webTestClient.get()
                .uri("/api/auth/config")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .returnResult();
        String csrf = cookieValue(config, "XSRF-TOKEN");
        assertThat(csrf).isNotBlank();

        webTestClient.put()
                .uri("/api/agent/model")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("provider", "openai"))
                .cookie("XSRF-TOKEN", csrf)
                .header("X-XSRF-TOKEN", csrf)
                .exchange()
                .expectStatus().isUnauthorized();
    }

    /** 会话认证凭据：SESSION Cookie 值 + 原始 XSRF-TOKEN（Cookie 与 X-XSRF-TOKEN 头直传同一值）。 */
    private record AuthedSession(String session, String csrf) {}

    /**
     * 登录拿会话：POST /api/auth/login（form-encoded，登录 POST 豁免 CSRF）→ 200 +
     * SESSION Cookie；再匿名 GET /api/auth/config 取原始 XSRF-TOKEN Cookie 值。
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

    private static String cookieValue(EntityExchangeResult<?> result, String name) {
        ResponseCookie cookie = result.getResponseCookies().getFirst(name);
        return cookie == null ? null : cookie.getValue();
    }
}
