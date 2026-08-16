package com.peeragent.agent.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.WebFilterExchange;
import org.springframework.security.web.server.authentication.logout.ServerLogoutSuccessHandler;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * 登出成功处理器：清除记住我 Cookie，返回 200 JSON。
 *
 * 【JsonLogoutSuccessHandler 实现】
 * 功能定位：POST /api/auth/logout 成功后的响应处理——先清除 remember-me Cookie
 * （会话 Cookie 由 Security 的 LogoutWebFilter 自行失效），再返回 200 JSON。
 * 实现细节：
 * 1. 接线位置：{@code SecurityConfig.securityFilterChain} 的
 *    {@code logout(...).logoutUrl("/api/auth/logout").logoutSuccessHandler(...)}。
 * 2. 核心机制：实现 {@link ServerLogoutSuccessHandler#onLogoutSuccess}，调用
 *    {@link ServerRememberMeServices#clearRememberMe} 写入 maxAge=0 的过期 Cookie
 *    使浏览器丢弃本地 remember-me；随后 JsonResponses 写
 *    {@code {"message":"已退出"}} 的 200 JSON。
 * 3. 数据流：POST /api/auth/logout → Security 使会话失效 → 本处理器清 remember-me
 *    → 返回 200；前端收到 200 后清理本地会话状态并跳转登录页。
 * 4. 安全边界：登出必须同时清掉两套凭证（SESSION Cookie 由框架处理、remember-me
 *    由本处理器处理），否则「退出登录后刷新页面又被记住我自动登录」。
 */
@Component
public class JsonLogoutSuccessHandler implements ServerLogoutSuccessHandler {

    private final ServerRememberMeServices rememberMeServices;
    private final ObjectMapper objectMapper;

    public JsonLogoutSuccessHandler(ServerRememberMeServices rememberMeServices, ObjectMapper objectMapper) {
        this.rememberMeServices = rememberMeServices;
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> onLogoutSuccess(WebFilterExchange exchange, Authentication authentication) {
        return rememberMeServices.clearRememberMe(exchange.getExchange())
                .then(JsonResponses.write(exchange.getExchange().getResponse(), HttpStatus.OK,
                        Map.of("message", "已退出"), objectMapper));
    }
}
