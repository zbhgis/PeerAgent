package com.peeragent.agent.controller;

import com.peeragent.agent.security.CurrentUser;
import com.peeragent.agent.service.ai.ModelProviderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 【模型提供方切换接口实现】
 * 功能定位：提供 GET/PUT /api/agent/model，让前端查询与切换当前登录用户的模型
 * provider（ollama/openai），切换结果由 ModelProviderService 持久化。
 * 实现细节：
 * 1. 端点与权限：位于 /api/agent 下，命中 SecurityConfig 的 /api/** authenticated 规则，
 *    需登录；当前用户由 @AuthenticationPrincipal 注入。
 * 2. 请求→处理→响应链路：GET 返回 {"provider":"..."}（当前用户选择，默认 ollama）；
 *    PUT 接收 {"provider":"ollama"|"openai"}，经 @Valid 非空校验 + ModelProviderService
 *    取值校验后持久化，返回新 provider；非法取值抛 IllegalArgumentException → 400。
 * 3. 入参/出参：入参 ModelProviderRequest{provider}；出参 Map{"provider"}，与 GET 结构一致。
 * 4. 与服务的衔接：仅依赖 ModelProviderService；切换后下一轮对话经 SwitchableAiClient 立即走新 provider。
 * 5. 边界与错误处理：provider 为空由 @NotBlank 拦截（400）；非法取值由 normalize 拦截（400）。
 */
@RestController
@RequestMapping("/api/agent")
public class AgentModelController {

    private final ModelProviderService modelProviderService;

    public AgentModelController(ModelProviderService modelProviderService) {
        this.modelProviderService = modelProviderService;
    }

    /**
     * 查询当前用户的模型 provider。
     */
    @GetMapping("/model")
    public Map<String, String> current(@AuthenticationPrincipal CurrentUser currentUser) {
        return Map.of("provider", modelProviderService.currentProvider(currentUser.getId()));
    }

    /**
     * 切换当前用户的模型 provider，持久化后返回新 provider。
     */
    @PutMapping("/model")
    public Map<String, String> switchProvider(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody ModelProviderRequest request) {
        String provider = modelProviderService.switchProvider(currentUser.getId(), request.provider());
        return Map.of("provider", provider);
    }

    /**
     * PUT /api/agent/model 请求体：provider 为 ollama 或 openai，必填。
     */
    public record ModelProviderRequest(
            /** 目标模型提供方：ollama（本地）或 openai（在线），必填 */
            @NotBlank String provider
    ) {
    }
}
