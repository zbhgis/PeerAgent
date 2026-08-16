package com.peeragent.agent.controller;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.security.CurrentUser;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 【认证相关接口实现】
 * 功能定位：认证相关接口。login/logout 由 Security 过滤器链处理，这里只提供当前用户信息与公开配置。
 *
 * 实现细节：
 * 1. 端点与权限：GET /api/auth/me（当前用户信息）与 GET /api/auth/config（公开配置）均 permitAll，
 *    未登录访问不触发重定向；login POST /api/auth/login 与登出 POST /api/auth/logout 由
 *    SecurityConfig 的 formLogin/logout 过滤器链处理，登录端点豁免 CSRF，成功下发 SESSION + XSRF-TOKEN Cookie。
 * 2. 请求→处理→响应链路：/me → CurrentUser 为 null 时返回 401 {"message":"未登录"}，否则返回用户 JSON；
 *    /config → 读取 PeerAgentProperties.ui.showDemoAccounts，返回登录页是否展示演示账号。
 * 3. 入参/出参：/me 出参 {id, username, displayName, roles}（与 /api/profile 一致）；
 *    /config 出参 {showDemoAccounts: boolean}。
 * 4. 与服务的衔接：无 service 依赖；CurrentUser 由 security 包从认证主体解析，配置来自 PeerAgentProperties。
 * 5. 边界与错误处理：匿名访问 /me 返回 401 而非重定向（便于前端判断登录态）；/config 完全公开，供登录页启动时拉取。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final PeerAgentProperties properties;

    public AuthController(PeerAgentProperties properties) {
        this.properties = properties;
    }

    /**
     * 当前登录用户信息，结构与 /api/profile 保持一致；匿名返回 401。
     */
    @GetMapping("/me")
    public ResponseEntity<Object> me(@AuthenticationPrincipal CurrentUser currentUser) {
        if (currentUser == null) {
            return ResponseEntity.status(401).body(Map.of("message", "未登录"));
        }
        return ResponseEntity.ok(Map.of(
                "id", currentUser.getId(),
                "username", currentUser.getUsername(),
                "displayName", currentUser.getDisplayName(),
                "roles", currentUser.getAuthorities()));
    }

    /**
     * 登录页公开配置。
     */
    @GetMapping("/config")
    public Map<String, Object> config() {
        return Map.of("showDemoAccounts", properties.getUi().isShowDemoAccounts());
    }
}
