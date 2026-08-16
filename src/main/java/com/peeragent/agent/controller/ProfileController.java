package com.peeragent.agent.controller;

import com.peeragent.agent.security.CurrentUser;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/profile")
/**
 * 【当前登录账号信息接口实现】
 * 功能定位：当前登录账号信息接口。前端通过角色判断展示学生聊天界面还是管理员后台。
 *
 * 实现细节：
 * 1. 端点与权限：GET /api/profile，需登录（/api/** authenticated），学生与管理员均可访问。
 * 2. 请求→处理→响应链路：Spring Security 解析会话 → 注入 CurrentUser → 直接拼装 Map 返回，无 service 依赖。
 * 3. 入参/出参：出参 JSON {id, username, displayName, roles}，与 /api/auth/me 结构一致；
 *    roles 为授权集合（如 [ROLE_STUDENT] / [ROLE_ADMIN]），前端据此切换界面。
 * 4. 与服务的衔接：CurrentUser 由 security 包从认证主体解析提供。
 * 5. 边界与错误处理：未登录访问由 SecurityConfig 的 /api/** authenticated 规则拦截。
 */
public class ProfileController {

    @GetMapping
    public Map<String, Object> profile(@AuthenticationPrincipal CurrentUser currentUser) {
        return Map.of(
                "id", currentUser.getId(),
                "username", currentUser.getUsername(),
                "displayName", currentUser.getDisplayName(),
                "roles", currentUser.getAuthorities());
    }
}
