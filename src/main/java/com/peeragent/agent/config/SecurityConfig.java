package com.peeragent.agent.config;

import com.peeragent.agent.security.CurrentUserDetailsService;
import com.peeragent.agent.security.JsonAuthenticationEntryPoint;
import com.peeragent.agent.security.JsonLoginFailureHandler;
import com.peeragent.agent.security.JsonLoginSuccessHandler;
import com.peeragent.agent.security.JsonLogoutSuccessHandler;
import com.peeragent.agent.security.RememberMeWebFilter;
import com.peeragent.agent.security.ServerRememberMeServices;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.authentication.UserDetailsRepositoryReactiveAuthenticationManager;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.csrf.CookieServerCsrfTokenRepository;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.security.web.server.csrf.CsrfWebFilter;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher.MatchResult;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import reactor.core.publisher.Mono;

/**
 * WebFlux 安全配置。
 *
 * <p>会话（Session/Cookie）认证：formLogin + JSON 登录成功/失败处理器 + logout +
 * 自定义 WebFlux remember-me（签名 Cookie）+ CSRF（Cookie Token 仓库）+ 401 JSON
 * 入口点。管理员接口要求 ADMIN 角色，普通 API 要求已登录用户。</p>
 *
 * 【SecurityConfig 实现】
 * 功能定位：WebFlux 安全过滤器链（SecurityWebFilterChain）的唯一组装中心，负责
 * 认证方式、CSRF、remember-me、logout 与授权规则的装配与顺序排布。
 * 实现细节：
 * 1. CSRF 接线：{@code CookieServerCsrfTokenRepository.withHttpOnlyFalse()} 把
 *    XSRF-TOKEN 写入非 HttpOnly Cookie（前端 JS 可读）；请求头处理器用
 *    {@code ServerCsrfTokenRequestAttributeHandler}（plain 模式，直传请求里的原始
 *    token 值，不做表单/请求体解析）；{@link #requiresCsrfProtection} 自定义豁免规则。
 * 2. 登录 POST 豁免 CSRF：前端 boot 阶段 GET /me 拿到 XSRF-TOKEN Cookie 后登录，
 *    但纯 curl 演示（README）登录不携带 token，故对 {@code POST /api/auth/login}
 *    放行；其余非安全方法仍走 {@link CsrfWebFilter#DEFAULT_CSRF_MATCHER}。
 * 3. Remember-me：WebFlux 无内置，由 {@code RememberMeWebFilter}（本类局部 new，
 *    不标 @Component）通过 {@code addFilterAfter(rememberMeWebFilter,
 *    SecurityWebFiltersOrder.AUTHENTICATION)} 注册在认证过滤器之后、授权之前，
 *    保证一次请求只执行一次。
 * 4. CSRF Cookie 下发：{@link #csrfCookieWebFilter()} 作为普通 WebFilter bean 注册
 *    进主过滤器链（在 WebFilterChainProxy @Order(-100) 之后），订阅 CsrfToken Mono
 *    触发 CookieServerCsrfTokenRepository.saveToken 写入 Set-Cookie。
 * 5. 认证与授权：formLogin 指向 POST /api/auth/login（form-encoded），JSON 处理器
 *    族负责 200/401 响应；授权规则为 /actuator/health、/h2-console/**、
 *    /api/auth/login|me|config 免登录，/api/admin/**、/api/reports/** 需 ROLE_ADMIN，
 *    /api/** 需已登录，其余放行。
 * 6. 配置项与环境变量：认证信息（账号/密码）来自数据库；remember-me 密钥与有效期见
 *    {@link PeerAgentProperties.Security}（peeragent.security.remember-me-key /
 *    PEERAGENT_REMEMBER_ME_KEY、peeragent.security.remember-me-validity-days）。
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    /**
     * 组装并返回安全过滤器链：CSRF 仓库/请求头处理器/豁免匹配器 → formLogin（JSON
     * 处理器）→ logout → remember-me 过滤器（插在 AUTHENTICATION 之后）→ 授权规则。
     * 方法内通过 {@code http.xxx(...)} 向 ServerHttpSecurity 声明式注册各部件，
     * 各处理器/服务均为注入的 Spring Bean，本方法只负责把它们接线进链。
     */
    @Bean
    public SecurityWebFilterChain securityFilterChain(
            ServerHttpSecurity http,
            ReactiveAuthenticationManager authenticationManager,
            JsonAuthenticationEntryPoint authenticationEntryPoint,
            JsonLoginSuccessHandler loginSuccessHandler,
            JsonLoginFailureHandler loginFailureHandler,
            JsonLogoutSuccessHandler logoutSuccessHandler,
            ServerRememberMeServices rememberMeServices
    ) {
        RememberMeWebFilter rememberMeWebFilter = new RememberMeWebFilter(rememberMeServices);
        return http.csrf(csrf -> csrf
                        .csrfTokenRepository(CookieServerCsrfTokenRepository.withHttpOnlyFalse())
                        .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(SecurityConfig::requiresCsrfProtection))
                .authenticationManager(authenticationManager)
                .formLogin(form -> form
                        .loginPage("/api/auth/login")
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .authenticationSuccessHandler(loginSuccessHandler)
                        .authenticationFailureHandler(loginFailureHandler))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(logoutSuccessHandler))
                .addFilterAfter(rememberMeWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .authorizeExchange(auth -> auth
                        .pathMatchers("/actuator/health", "/h2-console/**").permitAll()
                        .pathMatchers("/api/auth/login", "/api/auth/me", "/api/auth/config").permitAll()
                        .pathMatchers("/api/admin/**").hasRole("ADMIN")
                        .pathMatchers("/api/reports/**").hasRole("ADMIN")
                        .pathMatchers("/api/**").authenticated()
                        .anyExchange().permitAll())
                .build();
    }

    /**
     * 登录接口豁免 CSRF：前端 boot 阶段 GET /me 拿到 XSRF-TOKEN Cookie 后登录，但
     * 纯 curl 演示（README）登录不携带 token，故对登录 POST 放行；其余非安全方法仍
     * 走默认 CSRF 校验。
     */
    private static Mono<MatchResult> requiresCsrfProtection(ServerWebExchange exchange) {
        if (HttpMethod.POST.equals(exchange.getRequest().getMethod())
                && "/api/auth/login".equals(exchange.getRequest().getPath().value())) {
            return MatchResult.notMatch();
        }
        return CsrfWebFilter.DEFAULT_CSRF_MATCHER.matches(exchange);
    }

    /**
     * 订阅 CsrfToken 以触发 {@code CookieServerCsrfTokenRepository.saveToken} 下发
     * XSRF-TOKEN Cookie。
     *
     * <p>WebFlux 的 CsrfWebFilter 只把 CsrfToken 的 Mono 放进 exchange attribute，
     * 不订阅；Cookie 仓库的 saveToken（写入 Set-Cookie）仅在 token Mono 被订阅时
     * 执行。纯 JSON SPA 无模板渲染去订阅它，故需此过滤器主动订阅。作为普通 WebFilter
     * bean 注册到主过滤器链，其顺序在安全链（WebFilterChainProxy，@Order -100）之后，
     * 因此运行时 exchange 中已有 CsrfWebFilter 放入的 token 属性。</p>
     */
    @Bean
    public WebFilter csrfCookieWebFilter() {
        return (exchange, chain) -> exchange
                .<Mono<CsrfToken>>getAttributeOrDefault(CsrfToken.class.getName(), Mono.empty())
                .then(chain.filter(exchange));
    }

    @Bean
    public ReactiveAuthenticationManager authenticationManager(
            CurrentUserDetailsService userDetailsService,
            PasswordEncoder passwordEncoder
    ) {
        // UserDetailsRepositoryReactiveAuthenticationManager 基于 ReactiveUserDetailsService
        // 加载账号并做密码比对；这里显式注入 BCryptPasswordEncoder 完成校验。
        UserDetailsRepositoryReactiveAuthenticationManager manager =
                new UserDetailsRepositoryReactiveAuthenticationManager(userDetailsService);
        manager.setPasswordEncoder(passwordEncoder);
        return manager;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        // BCrypt 单向散列：数据库存的是散列值，登录时比对散列而非明文。
        return new BCryptPasswordEncoder();
    }
}
