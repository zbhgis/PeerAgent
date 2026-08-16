package com.peeragent.agent.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.WebFilterExchange;
import org.springframework.security.web.server.authentication.ServerAuthenticationFailureHandler;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * 登录失败处理器：401 + 统一文案，不泄露账号是否存在。
 *
 * 【JsonLoginFailureHandler 实现】
 * 功能定位：formLogin 认证失败（密码错误、账号不存在、账号禁用等）时返回统一
 * 401 JSON，替代 Spring 默认重定向到登录页带错误参数的行为。
 * 实现细节：
 * 1. 接线位置：{@code SecurityConfig.securityFilterChain} 的
 *    {@code formLogin(...).authenticationFailureHandler(loginFailureHandler)}。
 * 2. 核心机制：实现 {@link ServerAuthenticationFailureHandler#onAuthenticationFailure}，
 *    忽略具体的 {@link AuthenticationException} 类型（BadCredentials /
 *    UsernameNotFound / Disabled 等），一律返回
 *    {@code {"message":"账号或密码错误"}} 的 401。
 * 3. 安全边界：不区分「账号不存在」与「密码错误」，从响应侧杜绝账号枚举；
 *    真实异常已由 AuthenticationManager 记入日志，便于运维排查。
 */
@Component
public class JsonLoginFailureHandler implements ServerAuthenticationFailureHandler {

    private final ObjectMapper objectMapper;

    public JsonLoginFailureHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> onAuthenticationFailure(WebFilterExchange webFilterExchange, AuthenticationException exception) {
        return JsonResponses.write(webFilterExchange.getExchange().getResponse(), HttpStatus.UNAUTHORIZED,
                Map.of("message", "账号或密码错误"), objectMapper);
    }
}
