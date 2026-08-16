package com.peeragent.agent.service.ai;

import java.util.List;
import reactor.core.publisher.Flux;

/**
 * 【模型运行时切换实现】
 * 功能定位：实现 AiClient 接口，内部同时持有 ollama 与 openai 两个模型客户端，
 * 根据 ModelProviderService 记录的当前 provider 把 complete/stream 路由到对应客户端，
 * 使"对话框切换模型"无需重启即可生效。
 * 实现细节：
 * 1. 构造：两个 SpringAiChatClient（OllamaChatModel、OpenAiChatModel 各一），
 *    由 AiClientConfig 创建后传入；openai 在未配置 OPENAI_API_KEY 时为 null。
 * 2. 路由：complete/stream 时调用 modelProviderService.currentProvider()（读请求线程
 *    上下文中的 userId，见 ModelProviderService 的 ThreadLocal 说明），"ollama" 走本地
 *    客户端，"openai" 走在线客户端，其余抛 IllegalArgumentException。
 * 3. 线程安全：provider 由 ModelProviderService 按请求线程上下文解析，无共享可变状态，
 *    切换后下一轮请求即走新 provider。
 * 4. 边界：openai 客户端在无 API Key 时不装配（AiClientConfig 处理），路由到 openai 时
 *    若无可用客户端则抛清晰异常提示配置，避免运行期静默失败。
 */
public class SwitchableAiClient implements AiClient {

    private final AiClient ollamaClient;
    private final AiClient openaiClient; // 可为 null（未配置 OPENAI_API_KEY）
    private final ModelProviderService modelProviderService;

    public SwitchableAiClient(AiClient ollamaClient, AiClient openaiClient, ModelProviderService modelProviderService) {
        this.ollamaClient = ollamaClient;
        this.openaiClient = openaiClient;
        this.modelProviderService = modelProviderService;
    }

    @Override
    public String complete(List<AiMessage> messages) {
        return resolve().complete(messages);
    }

    @Override
    public Flux<String> stream(List<AiMessage> messages) {
        return resolve().stream(messages);
    }

    /**
     * 按当前用户 provider 解析目标客户端：openai 未装配时抛清晰异常；其余兜底 ollama。
     */
    private AiClient resolve() {
        String provider = modelProviderService.currentProvider();
        if (ModelProviderService.OPENAI.equals(provider)) {
            if (openaiClient == null) {
                throw new IllegalStateException("当前用户选择了 openai，但未配置 OPENAI_API_KEY，无法调用在线模型。");
            }
            return openaiClient;
        }
        if (ModelProviderService.OLLAMA.equals(provider)) {
            return ollamaClient;
        }
        throw new IllegalArgumentException("不支持的模型 provider：" + provider);
    }
}
