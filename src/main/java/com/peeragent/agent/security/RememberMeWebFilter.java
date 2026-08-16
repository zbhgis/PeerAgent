package com.peeragent.agent.security;

import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * 记住我自动登录过滤器。
 *
 * <p>三条路径都保证继续调用下游链（绝不返回空序列导致请求挂起）：</p>
 * <ul>
 *   <li>已有认证上下文（会话已登录）→ 直接放行；</li>
 *   <li>上下文为空或未认证但携带有效 remember-me Cookie → 建立认证上下文后放行；</li>
 *   <li>匿名且无 Cookie（或 Cookie 无效）→ 保持匿名放行，由后续 entry point /
 *   授权规则决定 401。</li>
 * </ul>
 *
 * <p>注意：本类不标注 {@code @Component}，由 {@code SecurityConfig} 在安全链内
 * 直接 {@code new} 构造并 {@code addFilterAfter} 注册，避免作为 WebFilter bean 被
 * Spring Boot 额外注册进主过滤器链导致每请求执行两次。</p>
 *
 * 【RememberMeWebFilter 实现】
 * 功能定位：把 remember-me Cookie 恢复出的认证对象写进 Reactive SecurityContext，
 * 使「已登录会话过期但 remember-me 仍有效」的请求免登录通过授权检查。
 * 实现细节：
 * 1. 注册位置：在 {@code SecurityConfig.securityFilterChain} 中由
 *    {@code addFilterAfter(rememberMeWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)}
 *    插入——AUTHENTICATION（会话/表单认证）之后、AUTHORIZATION 之前执行，从而只
 *    覆盖「会话未恢复出认证」的情况，避免重复认证。
 * 2. 核心机制：{@link #filter} 先经 {@link ReactiveSecurityContextHolder#getContext()}
 *    读取（并 {@code defaultIfEmpty} 兜底空上下文）判断是否已认证；未认证时走
 *    {@link #tryAutoLogin}，成功则 {@code context.setAuthentication(...)} 后以
 *    {@code contextWrite(ReactiveSecurityContextHolder.withSecurityContext(...))}
 *    把新上下文向下游传播。
 * 3. 关键陷阱：不能用 {@code switchIfEmpty} 包 {@code chain.filter(...)}——下游链返回
 *    {@code Mono<Void>}，其空完成会被误判为「无值」而再次调用下游链，导致已认证请求
 *    响应被写两次。这里用 {@code Optional} 哨兵把「有/无认证」归一到有值序列，保证
 *    chain.filter 恰好调用一次。
 * 4. 安全边界：remember-me 恢复的认证是「记住我」强度，仅够通过 authenticated()
 *    检查；用户被禁用/删除时 ServerRememberMeServices 会惰性清除 Cookie 并保持匿名。
 */
public class RememberMeWebFilter implements WebFilter {

    private final ServerRememberMeServices rememberMeServices;

    public RememberMeWebFilter(ServerRememberMeServices rememberMeServices) {
        this.rememberMeServices = rememberMeServices;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        // 第一步：读取当前 SecurityContext（defaultIfEmpty 兜底一个空上下文）。
        // 已认证 → 直接放行；否则尝试用 remember-me Cookie 自动登录。
        return ReactiveSecurityContextHolder.getContext()
                .defaultIfEmpty(new SecurityContextImpl())
                .flatMap(context -> {
                    if (context.getAuthentication() != null) {
                        return chain.filter(exchange);
                    }
                    return tryAutoLogin(exchange, chain, context);
                });
    }

    /**
     * 尝试从 remember-me Cookie 自动登录：成功则把认证写入 SecurityContext 并继续
     * 下游链；失败（无 Cookie / 校验不过）则原样放行，绝不返回空序列。
     *
     * <p>注意不能用 {@code switchIfEmpty} 包 {@code chain.filter(...)}：后者是
     * {@code Mono<Void>}，空完成会被 {@code switchIfEmpty} 误判为「无值」而再次调用
     * 下游链，导致每个已认证请求的响应被写入两次。这里用 {@code Optional} 哨兵把
     * 「有认证 / 无认证」归一到有值上，下游链只调用一次。</p>
     */
    private Mono<Void> tryAutoLogin(ServerWebExchange exchange, WebFilterChain chain, SecurityContext context) {
        return rememberMeServices.resolveRememberMe(exchange)
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty())
                .flatMap(authentication -> {
                    if (authentication.isEmpty()) {
                        return chain.filter(exchange);
                    }
                    context.setAuthentication(authentication.get());
                    return chain.filter(exchange)
                            .contextWrite(ReactiveSecurityContextHolder.withSecurityContext(Mono.just(context)));
                });
    }
}
