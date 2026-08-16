package com.peeragent.agent.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.server.WebFilterExchange;
import org.springframework.security.web.server.authentication.ServerAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 登录成功处理器。
 *
 * <p>返回 200 + 用户信息 JSON（结构同 /api/profile）；若表单含
 * {@code remember-me=on|true} 则额外签发记住我 Cookie。remember-me 字段通过
 * {@link ServerWebExchange#getFormData()} 读取（表单体只解析一次并被缓存，登录
 * 转换器已触发解析）。</p>
 *
 * 【JsonLoginSuccessHandler 实现】
 * 功能定位：formLogin 认证成功后返回 200 JSON 用户信息（前端无需重定向即可拿到
 * 会话建立结果），并负责「记住我」Cookie 的条件签发。
 * 实现细节：
 * 1. 接线位置：{@code SecurityConfig.securityFilterChain} 的
 *    {@code formLogin(...).authenticationSuccessHandler(loginSuccessHandler)}。
 * 2. 核心机制：认证通过后 principal 即 {@link CurrentUser}（由
 *    CurrentUserDetailsService 装配），从中取 id/username/displayName/roles 组装
 *    响应体；随后用 {@code exchange.getFormData()} 读取表单的 remember-me 参数——
 *    登录表单已被 UserPasswordAuthenticationToken 的转换器解析并缓存，此处读取
 *    不会重复消费请求体。
 * 3. 数据流：表单登录 → ReactiveAuthenticationManager 校验 → 成功处理器 →
 *    （可选）issueRememberMe 写签名 Cookie → JsonResponses 写 200 JSON。
 * 4. 安全边界：签发 remember-me 是「已凭密码成功认证」后的强信任操作，Cookie 为
 *    HttpOnly；响应体只含展示信息，不含密码散列。
 */
@Component
public class JsonLoginSuccessHandler implements ServerAuthenticationSuccessHandler {

    private static final String REMEMBER_ME_PARAM = "remember-me";

    private final ServerRememberMeServices rememberMeServices;
    private final ObjectMapper objectMapper;

    public JsonLoginSuccessHandler(ServerRememberMeServices rememberMeServices, ObjectMapper objectMapper) {
        this.rememberMeServices = rememberMeServices;
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> onAuthenticationSuccess(WebFilterExchange webFilterExchange, Authentication authentication) {
        ServerWebExchange exchange = webFilterExchange.getExchange();
        CurrentUser user = (CurrentUser) authentication.getPrincipal();
        Map<String, Object> body = Map.of(
                "id", user.getId(),
                "username", user.getUsername(),
                "displayName", user.getDisplayName(),
                "roles", user.getAuthorities());

        // 表单含 remember-me=on|true 时先签发记住我 Cookie（写到响应头），
        // 再统一写 200 JSON 响应体。
        return exchange.getFormData()
                .flatMap(formData -> {
                    String rememberMe = formData.getFirst(REMEMBER_ME_PARAM);
                    if ("on".equalsIgnoreCase(rememberMe) || "true".equalsIgnoreCase(rememberMe)) {
                        return rememberMeServices.issueRememberMe(exchange, user.getUsername());
                    }
                    return Mono.empty();
                })
                .then(JsonResponses.write(exchange.getResponse(), HttpStatus.OK, body, objectMapper));
    }
}
