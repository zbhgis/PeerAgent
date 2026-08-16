package com.peeragent.agent.controller;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.security.CurrentUser;
import com.peeragent.agent.service.ai.ModelProviderService;
import java.util.Locale;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/agent")
/**
 * 智能体运行状态接口。
 *
 * <p>前端用它展示当前 provider、项目模型名称、RAG 参数和模型连接模式。</p>
 */
public class AgentStatusController {

    private final PeerAgentProperties properties;
    private final ModelProviderService modelProviderService;

    public AgentStatusController(PeerAgentProperties properties, ModelProviderService modelProviderService) {
        this.properties = properties;
        this.modelProviderService = modelProviderService;
    }

    @GetMapping("/status")
    public AgentStatusResponse status(@AuthenticationPrincipal CurrentUser currentUser) {
        // realModelEnabled 只表示当前使用真实模型客户端，不代表业务评估一定会展示给学生。
        String provider = properties.getAi().getProvider().toLowerCase(Locale.ROOT);
        boolean realModelEnabled = "ollama".equals(provider) || "openai".equals(provider);
        // 【模型切换状态返回实现】currentProvider 反映当前登录用户的选择；匿名时
        // currentUser 为 null，用全局配置 provider 兜底。provider 字段仍保留为全局启动配置。
        String currentProvider = currentUser == null
                ? provider
                : modelProviderService.currentProvider(currentUser.getId());
        return new AgentStatusResponse(
                provider,
                modelName(provider),
                realModelEnabled,
                properties.getKnowledge().isUseChroma(),
                properties.getKnowledge().getTopK(),
                properties.getKnowledge().isRerankerEnabled(),
                properties.getKnowledge().getRerankerCandidateLimit(),
                properties.getMemory().isUseChroma(),
                properties.getMemory().getTopK(),
                realModelEnabled ? "正在使用真实大模型客户端。" : "当前模型 provider 配置不受支持。",
                currentProvider
        );
    }

    private String modelName(String provider) {
        if ("ollama".equals(provider)) {
            return properties.getAi().getOllama().getModel();
        }
        if ("openai".equals(provider)) {
            return properties.getAi().getOpenai().getModel();
        }
        return "unknown";
    }

    /**
     * 前端状态栏需要的最小状态信息。
     */
    public record AgentStatusResponse(
            String provider,
            String model,
            boolean realModelEnabled,
            boolean chromaEnabled,
            int ragTopK,
            boolean rerankerEnabled,
            int rerankerCandidateLimit,
            boolean memoryChromaEnabled,
            int memoryTopK,
            String note,
            String currentProvider
    ) {
    }
}
