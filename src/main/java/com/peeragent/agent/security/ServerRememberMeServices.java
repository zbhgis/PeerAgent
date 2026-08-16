package com.peeragent.agent.security;

import com.peeragent.agent.config.PeerAgentProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpCookie;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * WebFlux 自定义「记住我」服务：签发 / 校验 / 清除签名 Cookie。
 *
 * <p>Spring Security WebFlux 没有内置 rememberMe，这里用
 * {@code base64(username) : base64(过期时间戳) : base64(HMAC-SHA256 签名)} 三段
 * base64url 编码实现 token 化记住我。签名密钥来自
 * {@code peeragent.security.remember-me-key}，为空时启动生成随机密钥（演示环境，
 * 重启失效）。校验通过后按用户名加载用户并构造认证对象。</p>
 *
 * 【ServerRememberMeServices 实现】
 * 功能定位：remember-me 令牌的生命周期管理——签发写入 Cookie、从请求解析并做
 * HMAC 签名与过期双重校验、校验失败/用户失效时惰性清除 Cookie。
 * 实现细节：
 * 1. Cookie 格式：三段 base64url（无 padding）拼接：{@code base64url(username):
 *    base64url(expiryMillis):base64url(sig)}；签名输入为「usernamePart:expiryPart」
 *    原文，密钥为配置的 remember-me-key（UTF-8 字节），算法 HmacSHA256。
 * 2. 核心机制：签名用 {@link Mac#doFinal} 计算，比对用 {@link MessageDigest#isEqual}
 *    （常数时间比较，防时序攻击）；过期判断为「expiryMillis < now」即失效。
 * 3. 数据流/调用链：签发由 {@link JsonLoginSuccessHandler} 在登录成功且表单含
 *    remember-me=on|true 时触发；解析由 {@link RememberMeWebFilter} 在安全链
 *    AUTHENTICATION 之后调用 {@link #resolveRememberMe}，经 {@link #findUser}
 *    走 {@link ReactiveUserDetailsService}（即 CurrentUserDetailsService，boundedElastic
 *    线程池上的阻塞 JPA 查询）加载用户并组装认证对象。
 * 4. 安全边界/设计取舍：① {@link #findUser} 用 {@code Mono.defer(...)} 惰性清除——
 *    只有当用户不存在/被禁用时订阅才执行 clearRememberMe（写 Expired Cookie），
 *    正常路径零额外写响应；② Cookie 为 HttpOnly + SameSite=Lax + path=/，JS 不可读，
 *    降低 XSS 窃取面；③ 过期或签名不匹配时静默视为「无 remember-me」，不抛异常，
 *    由后续授权规则决定是否 401；④ 解析异常（非法 base64/字段数不对）统一捕获
 *    IllegalArgumentException 返回空，绝不让攻击者输入触发异常响应。
 * 5. 配置项与环境变量：密钥 peeragent.security.remember-me-key /
 *    PEERAGENT_REMEMBER_ME_KEY（空则 SecureRandom 生成 32 字节随机密钥并 warn 提示，
 *    重启后旧 Cookie 全部失效）；有效期 peeragent.security.remember-me-validity-days
 *    （默认 7 天，在构造函数中换算为秒）。
 */
@Component
public class ServerRememberMeServices {

    private static final Logger log = LoggerFactory.getLogger(ServerRememberMeServices.class);

    public static final String COOKIE_NAME = "remember-me";

    private static final int COOKIE_PARTS = 3;
    private static final long SECONDS_PER_DAY = 86400L;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final ReactiveUserDetailsService userDetailsService;
    private final String key;
    private final long validitySeconds;

    public ServerRememberMeServices(PeerAgentProperties properties, ReactiveUserDetailsService userDetailsService) {
        this.userDetailsService = userDetailsService;
        this.validitySeconds = properties.getSecurity().getRememberMeValidityDays() * SECONDS_PER_DAY;
        this.key = resolveKey(properties.getSecurity().getRememberMeKey());
    }

    /**
     * 解析签名密钥：配置了 peeragent.security.remember-me-key 则直接用；否则
     * SecureRandom 生成 32 字节随机密钥（演示环境，重启后所有已签发的 Cookie 失效）。
     */
    private static String resolveKey(String configuredKey) {
        if (configuredKey != null && !configuredKey.isBlank()) {
            return configuredKey;
        }
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String generated = Base64.getEncoder().encodeToString(random);
        log.warn("未配置 peeragent.security.remember-me-key，已自动生成演示密钥（重启后失效）；"
                + "生产环境请配置 PEERAGENT_REMEMBER_ME_KEY");
        return generated;
    }

    /** 签发记住我 Cookie，有效期来自配置。 */
    public Mono<Void> issueRememberMe(ServerWebExchange exchange, String username) {
        // 过期时间 = 当前时间 + 配置天数换算的毫秒数；encodeCookie 内部完成三段
        // base64url 编码与 HMAC 签名，addCookie 直接写入响应头。
        long expiryMillis = System.currentTimeMillis() + validitySeconds * 1000;
        exchange.getResponse().addCookie(buildCookie(encodeCookie(username, expiryMillis), Duration.ofSeconds(validitySeconds)));
        return Mono.empty();
    }

    /** 从请求 Cookie 解析并校验，返回认证对象；无 Cookie 或校验失败返回空。 */
    public Mono<Authentication> resolveRememberMe(ServerWebExchange exchange) {
        // 无 Cookie → 直接返回空（保持匿名）；有 Cookie 但结构/签名/过期校验不过 →
        // 顺带清除失效 Cookie 并返回空；全部通过 → 按用户名加载用户构造认证对象。
        HttpCookie cookie = exchange.getRequest().getCookies().getFirst(COOKIE_NAME);
        if (cookie == null) {
            return Mono.empty();
        }
        Optional<RememberMeCookie> parsed = decodeCookie(cookie.getValue());
        if (parsed.isEmpty()) {
            clearRememberMe(exchange);
            return Mono.empty();
        }
        return findUser(exchange, parsed.get().username());
    }

    /** 清除记住我 Cookie。 */
    public Mono<Void> clearRememberMe(ServerWebExchange exchange) {
        exchange.getResponse().addCookie(buildCookie("", Duration.ZERO));
        return Mono.empty();
    }

    /**
     * 按用户名加载用户并构造认证对象；用户不存在或已被禁用时用 {@code Mono.defer}
     * 惰性清除 Cookie —— 只有订阅发生（即确实失败）时才执行 clearRememberMe，
     * 正常路径不触发任何额外的响应写入。
     */
    private Mono<Authentication> findUser(ServerWebExchange exchange, String username) {
        return userDetailsService.findByUsername(username)
                .filter(UserDetails::isEnabled)
                .map(this::toAuthentication)
                .switchIfEmpty(Mono.defer(() -> clearRememberMe(exchange)).then(Mono.empty()))
                .onErrorResume(UsernameNotFoundException.class,
                        ex -> Mono.defer(() -> clearRememberMe(exchange)).then(Mono.empty()));
    }

    /** 将 UserDetails 包装为已认证令牌：credentials 置空，仅携带权限列表。 */
    private Authentication toAuthentication(UserDetails user) {
        return new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities());
    }

    /** 构造 remember-me Cookie：HttpOnly（防 JS 读取）+ SameSite=Lax + path=/ + maxAge。 */
    private ResponseCookie buildCookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .path("/")
                .maxAge(maxAge)
                .sameSite("Lax")
                .build();
    }

    /**
     * 编码三段式 Cookie 值：username、过期时间戳、HMAC-SHA256 签名各自 base64url
     * 编码后用冒号拼接；签名输入为前两段原文的拼接串，保证用户名与过期时间不可篡改。
     */
    private String encodeCookie(String username, long expiryMillis) {
        String usernamePart = ENCODER.encodeToString(username.getBytes(StandardCharsets.UTF_8));
        String expiryPart = ENCODER.encodeToString(Long.toString(expiryMillis).getBytes(StandardCharsets.UTF_8));
        String signaturePart = ENCODER.encodeToString(mac(usernamePart + ":" + expiryPart));
        return usernamePart + ":" + expiryPart + ":" + signaturePart;
    }

    /**
     * 解码并校验 Cookie 值：字段数必须为 3，签名用常数时间比较 {@code MessageDigest.isEqual}
     * 防时序攻击，过期时间戳不得早于当前时间；任一步骤失败（含非法 base64 / 非法数字）
     * 捕获 IllegalArgumentException 统一返回空。
     */
    private Optional<RememberMeCookie> decodeCookie(String value) {
        try {
            String[] parts = value.split(":");
            if (parts.length != COOKIE_PARTS) {
                return Optional.empty();
            }
            String usernamePart = parts[0];
            String expiryPart = parts[1];
            if (!MessageDigest.isEqual(mac(usernamePart + ":" + expiryPart), DECODER.decode(parts[2]))) {
                return Optional.empty();
            }
            String username = new String(DECODER.decode(usernamePart), StandardCharsets.UTF_8);
            long expiryMillis = Long.parseLong(new String(DECODER.decode(expiryPart), StandardCharsets.UTF_8));
            if (expiryMillis < System.currentTimeMillis()) {
                return Optional.empty();
            }
            return Optional.of(new RememberMeCookie(username, expiryMillis));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    /** 用配置密钥对输入串计算 HMAC-SHA256；密钥缺失等安全异常直接抛出（配置错误应尽早暴露）。 */
    private byte[] mac(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("无法计算 remember-me 签名", ex);
        }
    }

    private record RememberMeCookie(String username, long expiryMillis) {
    }
}
