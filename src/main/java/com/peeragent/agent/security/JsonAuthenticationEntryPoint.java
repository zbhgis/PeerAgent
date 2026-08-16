package com.peeragent.agent.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 未登录访问受保护接口时的 401 JSON 入口点。
 *
 * 【JsonAuthenticationEntryPoint 实现】
 * 功能定位：当未认证请求命中 {@code /api/**} 等需登录路径时，由授权过滤器触发本
 * 入口点，返回「未登录」的 401 JSON 而非 Spring 默认的 HTML 错误页/跳转登录页。
 * 实现细节：
 * 1. 接线位置：在 {@code SecurityConfig.securityFilterChain} 中通过
 *    {@code formLogin(...).authenticationEntryPoint(authenticationEntryPoint)} 注册，
 *    登录页地址仍为 {@code /api/auth/login}（无 UI 表单，纯 JSON 语义）。
 * 2. 核心机制：实现 {@link ServerAuthenticationEntryPoint#commence}，统一委托
 *    {@link JsonResponses#write} 写 401 + {@code application/json} 响应体
 *    {@code {"message":"未登录"}}；ObjectMapper 由 Spring 注入，与全局 JSON 配置一致。
 * 3. 数据流：认证/授权过滤器判定未认证 → 调用 commence → JsonResponses 写响应 →
 *    过滤器链短路返回（不再继续渲染视图）。
 * 4. 安全边界：统一文案不暴露接口存在性细节；配合登录失败处理器的「账号或密码错误」
 *    文案，避免账号枚举。
 */
@Component
public class JsonAuthenticationEntryPoint implements ServerAuthenticationEntryPoint {

    private final ObjectMapper objectMapper;

    public JsonAuthenticationEntryPoint(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> commence(ServerWebExchange exchange, AuthenticationException ex) {
        return JsonResponses.write(exchange.getResponse(), HttpStatus.UNAUTHORIZED,
                Map.of("message", "未登录"), objectMapper);
    }
}
