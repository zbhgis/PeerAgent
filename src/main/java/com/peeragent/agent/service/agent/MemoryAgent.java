package com.peeragent.agent.service.agent;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.ChatMessage;
import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.repository.ChatMessageRepository;
import com.peeragent.agent.service.PrivacySanitizer;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.memory.ShortTermMemoryService;
import com.peeragent.agent.service.memory.ShortTermMemoryService.MemoryMessage;
import com.peeragent.agent.service.memory.UserProfileMemoryService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：记忆 Agent，是 Agent Loop 的第一个环节，负责装载对话历史与用户画像记忆。
 * 实现细节：
 * 1. 输入/触发条件：supports() 返回 !context.memoryLoaded()，即 loop 第一步必定由本 Agent 执行。
 * 2. 核心逻辑/状态转换：先读 Redis 短期记忆（shortTermMemoryService.recent），Redis 为空时从 MySQL
 *    取最近 20 条（recentHistory）并回填 Redis 短期记忆；随后召回用户画像
 *    （userProfileMemoryService.profileBrief）并调用模型摘要历史（summarizeMemory）。
 * 3. 与其他 Agent 的衔接/数据流：写入 context.previousHistory（原始历史）、context.modelHistory
 *    （追加当前输入并按 historyLimit*2 截断）、context.memoryBrief（画像+历史合并摘要），
 *    markMemoryLoaded() 后交给 SupervisorAgent 路由。
 * 4. 边界/错误处理：所有消息经 PrivacySanitizer.sanitize 脱敏；模型摘要失败时静默降级为
 *    "无相关历史记忆。"；session.getId() 为 null（新会话未落库）时返回空历史。
 * 5. 与模型调用/AI 相关的细节：summarizeMemory 用 AiClient.complete 单次调用提取 1-3 条中文要点，
 *    prompt 明确禁止输出风险等级、诊断结论或后台标签。
 */
/**
 * 记忆 Agent。
 *
 * <p>优先读取 Redis 短期记忆和用户画像；短期记忆过期时，从 MySQL 长期聊天记录恢复最近上下文。</p>
 */
@Component
public class MemoryAgent implements PeerAgentAgent {

    private final ChatMessageRepository chatMessageRepository;
    private final ShortTermMemoryService shortTermMemoryService;
    private final PeerAgentProperties properties;
    private final PrivacySanitizer privacySanitizer;
    private final AiClient aiClient;
    private final UserProfileMemoryService userProfileMemoryService;

    public MemoryAgent(
            ChatMessageRepository chatMessageRepository,
            ShortTermMemoryService shortTermMemoryService,
            PeerAgentProperties properties,
            PrivacySanitizer privacySanitizer,
            AiClient aiClient,
            UserProfileMemoryService userProfileMemoryService
    ) {
        this.chatMessageRepository = chatMessageRepository;
        this.shortTermMemoryService = shortTermMemoryService;
        this.properties = properties;
        this.privacySanitizer = privacySanitizer;
        this.aiClient = aiClient;
        this.userProfileMemoryService = userProfileMemoryService;
    }

    @Override
    public AgentName name() {
        return AgentName.MEMORY_AGENT;
    }

    @Override
    public boolean supports(AgentContext context) {
        return !context.memoryLoaded();
    }

    /**
     * 读取 Redis/MySQL 对话历史、召回用户画像并生成记忆摘要，全部写入 context 后标记 memoryLoaded。
     */
    @Override
    public AgentDecision act(AgentContext context) {
        List<MemoryMessage> redisHistory = shortTermMemoryService.recent(context.session().getPublicId());
        List<AiMessage> previousHistory;
        String source;
        if (!redisHistory.isEmpty()) {
            previousHistory = redisHistory.stream()
                    .map(this::toAiMessage)
                    .toList();
            source = "Redis";
        } else {
            List<ChatMessage> databaseHistory = recentHistory(context.session());
            shortTermMemoryService.refresh(context.session().getPublicId(), databaseHistory.stream()
                    .map(message -> new MemoryMessage(message.getRole(), message.getContent()))
                    .toList());
            previousHistory = databaseHistory.stream()
                    .map(this::toAiMessage)
                    .toList();
            source = "MySQL";
        }

        String profileBrief = userProfileMemoryService.profileBrief(context.user(), context.modelInput());
        String historyBrief = summarizeMemory(previousHistory, context.modelInput());
        context.setPreviousHistory(previousHistory);
        context.setModelHistory(withCurrentUser(previousHistory, context.modelInput()));
        context.setMemoryBrief(combineMemoryBrief(profileBrief, historyBrief));
        context.markMemoryLoaded();
        return AgentDecision.continueWith(
                AgentAction.READ_MEMORY,
                "%s loaded %d messages; memory brief prepared".formatted(source, previousHistory.size()));
    }

    private List<ChatMessage> recentHistory(ChatSession session) {
        if (session.getId() == null) {
            return List.of();
        }
        List<ChatMessage> history = chatMessageRepository.findTop20BySession_IdOrderByCreatedAtDesc(session.getId());
        Collections.reverse(history);
        return history;
    }

    private List<AiMessage> withCurrentUser(List<AiMessage> previousHistory, String currentInput) {
        List<AiMessage> history = new ArrayList<>(previousHistory);
        history.add(AiMessage.user(currentInput));
        int limit = Math.max(2, properties.getChat().getHistoryLimit() * 2);
        return history.stream()
                .skip(Math.max(0, history.size() - limit))
                .toList();
    }

    /**
     * 调用模型从最近对话中提取 1-3 条对当前输入有用的记忆要点，返回 ≤400 字中文摘要；
     * 历史为空或模型调用失败时返回默认文案"无相关历史记忆。"。
     */
    private String summarizeMemory(List<AiMessage> history, String currentInput) {
        if (history.isEmpty()) {
            return "无相关历史记忆。";
        }
        try {
            String summary = aiClient.complete(List.of(
                    AiMessage.system("""
                            你是 PeerAgent 的 MemoryAgent。
                            你的任务是从最近对话中提取对当前输入有用的短期/长期记忆。
                            只输出 1-3 条中文要点，不要输出风险等级、诊断结论或后台标签。
                            如果历史与当前输入无关，只输出：无相关历史记忆。
                            """),
                    AiMessage.user("""
                            当前输入：
                            %s

                            最近历史：
                            %s
                            """.formatted(currentInput, formatHistory(history)))
            )).trim();
            return summary.isBlank() ? "无相关历史记忆。" : shorten(summary, 400);
        } catch (Exception ignored) {
            return "无相关历史记忆。";
        }
    }

    /**
     * 合并用户画像摘要与最近对话摘要两段文案，去重空占位文案后拼接为 memoryBrief。
     */
    private String combineMemoryBrief(String profileBrief, String historyBrief) {
        boolean hasProfile = profileBrief != null && !profileBrief.equals("无已保存用户画像。");
        boolean hasHistory = historyBrief != null && !historyBrief.equals("无相关历史记忆。");
        if (!hasProfile && !hasHistory) {
            return "无相关历史记忆。";
        }
        if (hasProfile && hasHistory) {
            return """
                    用户画像：
                    %s

                    最近对话记忆：
                    %s
                    """.formatted(profileBrief, historyBrief).trim();
        }
        if (hasProfile) {
            return "用户画像：\n" + profileBrief;
        }
        return "最近对话记忆：\n" + historyBrief;
    }

    private String formatHistory(List<AiMessage> history) {
        return String.join("\n", history.stream()
                .skip(Math.max(0, history.size() - 12))
                .map(message -> message.role() + ": " + message.content())
                .toList());
    }

    private String shorten(String value, int maxLength) {
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private AiMessage toAiMessage(ChatMessage chatMessage) {
        String content = privacySanitizer.sanitize(chatMessage.getContent());
        return switch (chatMessage.getRole()) {
            case ASSISTANT -> AiMessage.assistant(content);
            case SYSTEM -> AiMessage.system(content);
            case USER -> AiMessage.user(content);
        };
    }

    private AiMessage toAiMessage(MemoryMessage memoryMessage) {
        String content = privacySanitizer.sanitize(memoryMessage.content());
        return switch (memoryMessage.role()) {
            case ASSISTANT -> AiMessage.assistant(content);
            case SYSTEM -> AiMessage.system(content);
            case USER -> AiMessage.user(content);
        };
    }
}
