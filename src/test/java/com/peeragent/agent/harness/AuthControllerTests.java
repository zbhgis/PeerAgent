package com.peeragent.agent.harness;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;

/**
 * 会话认证核心行为测试（spec §7.1 后端 8 项）。
 *
 * <p>WebTestClient 每次 exchange 独立不自动保存 Cookie，故显式取出 SESSION 并携带；
 * CSRF 走 plain {@code ServerCsrfTokenRequestAttributeHandler}，写请求的
 * X-XSRF-TOKEN 头直接携带 XSRF-TOKEN Cookie 原始值（登录 POST 已豁免 CSRF，
 * 不测登录本身）。H2 库名使用独立 mem 库，避免与 ApiSseHarnessTests 冲突。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:peeragent-auth-tests;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "peeragent.knowledge.use-chroma=false",
        "peeragent.memory.use-chroma=false",
        "peeragent.knowledge.reranker-enabled=false",
        "spring.ai.mcp.server.enabled=false",
        "spring.ai.mcp.client.enabled=false"
})
@AutoConfigureWebTestClient
class AuthControllerTests {

    @Autowired
    private WebTestClient webTestClient;

    // ---- §7.1.1 登录成功 ----

    @Test
    void studentLoginReturns200WithUserJsonAndSessionCookie() {
        EntityExchangeResult<byte[]> result = webTestClient.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("username", "student")
                        .with("password", "student123"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.username").isEqualTo("student")
                .jsonPath("$.displayName").isEqualTo("Demo Student")
                .jsonPath("$.roles[*].authority").value(hasItem("ROLE_USER"))
                .returnResult();
        assertThat(cookieValue(result, "SESSION")).isNotBlank();
    }

    // ---- §7.1.2 登录失败（统一文案，不泄露账号是否存在） ----

    @Test
    void loginWithWrongPasswordReturns401UnifiedMessage() {
        loginExpectFailure("student", "wrong-password");
    }

    @Test
    void loginWithUnknownUserReturns401UnifiedMessage() {
        loginExpectFailure("nobody", "whatever123");
    }

    private void loginExpectFailure(String username, String password) {
        webTestClient.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("username", username)
                        .with("password", password))
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.message").isEqualTo("账号或密码错误");
    }

    // ---- §7.1.3 /api/auth/me ----

    @Test
    void meWithoutLoginReturns401NotLoggedIn() {
        webTestClient.get()
                .uri("/api/auth/me")
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.message").isEqualTo("未登录");
    }

    @Test
    void meAfterLoginReturns200UserInfo() {
        AuthedSession auth = login("student", "student123");
        webTestClient.get()
                .uri("/api/auth/me")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.username").isEqualTo("student")
                .jsonPath("$.roles[*].authority").value(hasItem("ROLE_USER"));
    }

    // ---- §7.1.4 角色隔离 ----

    @Test
    void studentCannotAccessAdminReports() {
        AuthedSession auth = login("student", "student123");
        webTestClient.get()
                .uri("/api/admin/reports")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void adminCanAccessAdminReports() {
        AuthedSession auth = login("admin", "admin123");
        webTestClient.get()
                .uri("/api/admin/reports")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isOk();
    }

    // ---- §7.1.5 登出 ----

    @Test
    void logoutDestroysSessionSoOldSessionCookieIsRejected() {
        AuthedSession auth = login("student", "student123");

        webTestClient.post()
                .uri("/api/auth/logout")
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .header("X-XSRF-TOKEN", auth.csrf())
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.message").isEqualTo("已退出");

        webTestClient.get()
                .uri("/api/auth/me")
                .cookie("SESSION", auth.session())
                .exchange()
                .expectStatus().isUnauthorized()
                .expectBody()
                .jsonPath("$.message").isEqualTo("未登录");
    }

    // ---- §7.1.6 CSRF ----

    @Test
    void writeRequestWithoutCsrfTokenIsForbidden() {
        webTestClient.post()
                .uri("/api/auth/logout")
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void authenticatedChatStreamWithoutCsrfTokenIsForbidden() {
        AuthedSession auth = login("student", "student123");
        webTestClient.post()
                .uri("/api/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"message\":\"hi\"}")
                .cookie("SESSION", auth.session())
                .cookie("XSRF-TOKEN", auth.csrf())
                .exchange()
                .expectStatus().isForbidden();
    }

    // ---- §7.1.7 记住我 ----

    @Test
    void loginWithRememberMeOnIssuesRememberMeCookie() {
        EntityExchangeResult<byte[]> result = loginForm("student", "student123", "on");
        assertThat(cookieValue(result, "remember-me")).isNotBlank().contains(":");
        assertThat(cookieValue(result, "SESSION")).isNotBlank();
    }

    @Test
    void loginWithoutRememberMeIssuesNoRememberMeCookie() {
        EntityExchangeResult<byte[]> result = loginForm("student", "student123", null);
        assertThat(result.getResponseCookies().getFirst("remember-me")).isNull();
        assertThat(cookieValue(result, "SESSION")).isNotBlank();
    }

    /**
     * 回归测试：记住我 Cookie 在多次自动登录请求间必须保持有效。
     *
     * <p>旧缺陷：{@code ServerRememberMeServices.findUser} 用急切求值的
     * {@code switchIfEmpty(clearRememberMe(exchange)...)}，导致每次自动登录响应都带
     * {@code Set-Cookie: remember-me=; Max-Age=0} 删除头，浏览器据此删掉 Cookie，
     * 第二次请求 401；已改为 {@code Mono.defer} 惰性清除（仅用户不存在/被禁用时）。
     * 这里用仅 remember-me（无 SESSION，模拟浏览器重启后只剩记住我 Cookie）连续两次
     * 自动登录锁定行为，并断言自动登录响应不再下发 remember-me Set-Cookie。</p>
     */
    @Test
    void rememberMeCookieSurvivesRepeatedAutoLoginRequests() {
        EntityExchangeResult<byte[]> loginResult = loginForm("student", "student123", "on");
        String rememberMe = cookieValue(loginResult, "remember-me");
        assertThat(rememberMe).isNotBlank();

        // 第一次自动登录：仅携带 remember-me，不带 SESSION
        EntityExchangeResult<byte[]> firstAutoLogin = webTestClient.get()
                .uri("/api/auth/me")
                .cookie("remember-me", rememberMe)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.username").isEqualTo("student")
                .returnResult();
        // 回归点：自动登录响应不得含 remember-me Set-Cookie（旧缺陷会在此删除 Cookie）
        assertThat(rememberMeSetCookies(firstAutoLogin)).isEmpty();

        // 第二次自动登录：同一 Cookie 仍有效
        webTestClient.get()
                .uri("/api/auth/me")
                .cookie("remember-me", rememberMe)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.username").isEqualTo("student");
    }

    // ---- §7.1.8 新端点可测性：公开配置 ----

    @Test
    void configEndpointExposesShowDemoAccounts() {
        webTestClient.get()
                .uri("/api/auth/config")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.showDemoAccounts").isEqualTo(true);
    }

    /** 会话认证凭据：SESSION Cookie 值 + 原始 XSRF-TOKEN（Cookie 与 X-XSRF-TOKEN 头直传同一值）。 */
    private record AuthedSession(String session, String csrf) {}

    /**
     * 登录拿会话：POST /api/auth/login（form-encoded，登录 POST 豁免 CSRF）→ 200 +
     * SESSION Cookie；再匿名 GET /api/auth/config 取原始 XSRF-TOKEN Cookie 值。
     */
    private AuthedSession login(String username, String password) {
        EntityExchangeResult<byte[]> loginResult = loginForm(username, password, null);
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

    /** 提交登录表单（remember-me 可选），断言成功 200，返回完整响应用于 Cookie 断言。 */
    private EntityExchangeResult<byte[]> loginForm(String username, String password, String rememberMe) {
        BodyInserters.FormInserter<String> form = BodyInserters.fromFormData("username", username)
                .with("password", password);
        if (rememberMe != null) {
            form.with("remember-me", rememberMe);
        }
        return webTestClient.post()
                .uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .returnResult();
    }

    private static String cookieValue(EntityExchangeResult<?> result, String name) {
        ResponseCookie cookie = result.getResponseCookies().getFirst(name);
        return cookie == null ? null : cookie.getValue();
    }

    /** 响应 Set-Cookie 头中以 remember-me= 开头的条目（签发或删除）。 */
    private static List<String> rememberMeSetCookies(EntityExchangeResult<?> result) {
        return result.getResponseHeaders().getOrDefault(HttpHeaders.SET_COOKIE, List.of()).stream()
                .filter(header -> header.startsWith("remember-me="))
                .toList();
    }
}
