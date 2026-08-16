package com.peeragent.agent.service.ai;

import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.repository.UserAccountRepository;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 【模型提供方管理实现】
 * 功能定位：管理当前用户的模型 provider（ollama/openai），支持查询与切换，
 * 切换结果持久化到 UserAccount.modelProvider（下次登录保持）。
 * 实现细节：
 * 1. 默认值：用户未设置（null/空串）时按 "ollama"（本地模型）处理——满足"默认为本地模型"。
 * 2. 查询 currentProvider(userId)：读 UserAccount.modelProvider，空则返回 "ollama"。
 * 3. 切换 switchProvider(userId, provider)：仅接受 ollama/openai（大小写不敏感），
 *    校验通过后写入并保存实体，返回规范化后的 provider；非法取值抛 IllegalArgumentException。
 * 4. 请求级路由：本类维护一个 ThreadLocal&lt;Long&gt; 记录当前请求的用户 id，由 ChatService
 *    在 prepare/streamPrepared 阶段调用 bindCurrentUser/clearCurrentUser 绑定与清理，
 *    SwitchableAiClient 通过无参 currentProvider() 读取，从而在 Agent loop 内部按用户路由，
 *    而无需把 userId 层层传入 AiClient 接口。未绑定时（如 RAG 评测、测试注入 mock AiClient）
 *    返回 OLLAMA 默认值。
 * 5. 边界：非法 provider 抛 IllegalArgumentException（由全局异常处理转 400）；ThreadLocal
 *    必须在 finally 中清理，避免线程池复用导致跨请求串号。
 */
@Service
public class ModelProviderService {

    public static final String OLLAMA = "ollama";
    public static final String OPENAI = "openai";

    private final UserAccountRepository userAccountRepository;

    /**
     * 当前请求用户 id 的线程上下文：ChatService 绑定后，SwitchableAiClient 据此解析
     * 该用户的模型 provider。未绑定（如评测/测试链路）时无参路由返回 OLLAMA 兜底。
     */
    private static final ThreadLocal<Long> CURRENT_USER_ID = new ThreadLocal<>();

    public ModelProviderService(UserAccountRepository userAccountRepository) {
        this.userAccountRepository = userAccountRepository;
    }

    /**
     * 查询指定用户的模型 provider：数据库值为 null/空串时兜底返回 ollama（默认本地模型）。
     */
    public String currentProvider(Long userId) {
        UserAccount user = userAccountRepository.findById(userId).orElse(null);
        String provider = user == null ? null : user.getModelProvider();
        if (provider == null || provider.isBlank()) {
            return OLLAMA;
        }
        return provider.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 切换指定用户的模型 provider：仅接受 ollama/openai，校验通过后持久化到
     * user_accounts.model_provider，返回规范化后的 provider。
     *
     * @throws IllegalArgumentException 用户不存在或 provider 非法
     */
    @Transactional
    public String switchProvider(Long userId, String provider) {
        String normalized = normalize(provider);
        UserAccount user = userAccountRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));
        user.setModelProvider(normalized);
        userAccountRepository.save(user);
        return normalized;
    }

    /**
     * 绑定当前请求用户 id 到线程上下文，供 SwitchableAiClient 做按用户路由。
     * 由 ChatService 在 prepare/streamPrepared 阶段调用。
     */
    public void bindCurrentUser(Long userId) {
        CURRENT_USER_ID.set(userId);
    }

    /**
     * 清理线程上下文，避免 boundedElastic 线程复用导致跨请求串号。
     */
    public void clearCurrentUser() {
        CURRENT_USER_ID.remove();
    }

    /**
     * 无参路由入口：读取线程上下文中的 userId 解析 provider；未绑定则返回 ollama 默认值。
     * 供 SwitchableAiClient.complete/stream 调用。
     */
    public String currentProvider() {
        Long userId = CURRENT_USER_ID.get();
        return userId == null ? OLLAMA : currentProvider(userId);
    }

    /**
     * 规范化并校验 provider：仅接受 ollama/openai（大小写不敏感），其余抛 IllegalArgumentException。
     */
    private String normalize(String provider) {
        if (provider == null || provider.isBlank()) {
            throw new IllegalArgumentException("模型 provider 不能为空，仅支持 ollama/openai。");
        }
        String normalized = provider.trim().toLowerCase(Locale.ROOT);
        if (!OLLAMA.equals(normalized) && !OPENAI.equals(normalized)) {
            throw new IllegalArgumentException("不支持的模型 provider：" + provider + "，仅支持 ollama/openai。");
        }
        return normalized;
    }
}
