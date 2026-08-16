package com.peeragent.agent.config;

import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.ModelProviderService;
import com.peeragent.agent.service.ai.SpringAiChatClient;
import com.peeragent.agent.service.ai.SwitchableAiClient;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring AI 大模型客户端装配配置。
 *
 * <p>同时装配本地 Ollama 与（可选的）OpenAI 客户端，包装为可运行时切换的
 * {@link AiClient}，让业务服务只依赖统一的 {@link AiClient} 接口。</p>
 *
 * 【AiClientConfig 实现】
 * 功能定位：装配 Ollama 与 OpenAI 两个聊天模型，包装为 {@link SwitchableAiClient}
 * 供业务层按用户 provider 运行时切换，无需重启。
 * 实现细节：
 * 1. 核心机制：{@link #aiClient} 是装配入口——ollama 客户端始终装配（本地模型兜底）；
 *    openai 客户端仅在 {@code OPENAI_API_KEY} 非空时装配，未配置时 openaiClient 为 null，
 *    运行时切换到 openai 才由 SwitchableAiClient 抛清晰异常（而非启动即失败）。
 * 2. 模型参数接线：temperature 与 maxTokens 取自
 *    {@code peeragent.ai.temperature / peeragent.ai.max-tokens}（或环境变量
 *    PEERAGENT_AI_TEMPERATURE / PEERAGENT_AI_MAX_TOKENS），地址/模型名取自
 *    Ollama/OpenAi 子配置（OLLAMA_BASE_URL、OLLAMA_MODEL、OPENAI_API_KEY、
 *    OPENAI_MODEL 等环境变量覆盖）；Ollama 额外固定 topP=0.85、repeatPenalty=1.12
 *    作为本地模型生成稳定性调优。
 * 3. 数据流：聊天服务（ChatService）→ AiClient（SwitchableAiClient）→ 按当前用户
 *    provider 路由到 SpringAiChatClient（Ollama/OpenAI）→ ChatModel → 模型服务；
 *    SSE 流式输出经 ChatModel stream 透传。
 * 4. 安全边界：API Key 只存内存不在日志打印；openai 未配置仅影响"切换到 openai"，
 *    默认 ollama 路径始终可用，不再因缺 key 阻断启动。
 */
@Configuration
public class AiClientConfig {

    @Bean
    public AiClient aiClient(PeerAgentProperties properties, ModelProviderService modelProviderService) {
        // 【双客户端装配实现】ollama 始终装配作为本地兜底；openai 仅在配置了
        // OPENAI_API_KEY 时装配，否则 openaiClient 为 null（运行时切换才报错）。
        OllamaChatModel ollamaModel = ollamaChatModel(properties);
        AiClient ollamaClient = new SpringAiChatClient(ollamaModel, ollamaModel);

        AiClient openaiClient = null;
        if (!properties.getAi().getOpenai().getApiKey().isBlank()) {
            OpenAiChatModel openaiModel = openAiChatModel(properties);
            openaiClient = new SpringAiChatClient(openaiModel, openaiModel);
        }

        return new SwitchableAiClient(ollamaClient, openaiClient, modelProviderService);
    }

    private OllamaChatModel ollamaChatModel(PeerAgentProperties properties) {
        PeerAgentProperties.Ollama ollama = properties.getAi().getOllama();
        OllamaApi api = OllamaApi.builder()
                .baseUrl(ollama.getBaseUrl())
                .build();
        OllamaOptions options = OllamaOptions.builder()
                .model(ollama.getModel())
                .temperature(properties.getAi().getTemperature())
                .numPredict(properties.getAi().getMaxTokens())
                .topP(0.85)
                .repeatPenalty(1.12)
                .build();
        return OllamaChatModel.builder()
                .ollamaApi(api)
                .defaultOptions(options)
                .build();
    }

    private OpenAiChatModel openAiChatModel(PeerAgentProperties properties) {
        PeerAgentProperties.OpenAi openai = properties.getAi().getOpenai();
        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(openai.getBaseUrl())
                .apiKey(openai.getApiKey())
                .build();
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(openai.getModel())
                .temperature(properties.getAi().getTemperature())
                .maxTokens(properties.getAi().getMaxTokens())
                .build();
        return OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(options)
                .build();
    }
}
