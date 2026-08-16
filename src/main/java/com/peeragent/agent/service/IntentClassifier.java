package com.peeragent.agent.service;

import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.ai.PromptTemplates;
import com.peeragent.agent.service.ai.RiskLexicon;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

@Service
/**
 * 【用户意图分类服务实现】
 * 功能定位：把每轮输入路由到普通聊天（CHAT）、心理支持咨询（CONSULT）或高风险处理链路（RISK）。
 * <p>把每轮输入路由到普通聊天、心理咨询或高风险处理链路。</p>
 * 实现细节：
 * 1. 触发入口/调用链：由 SupervisorAgent（agent 包）在 Agent loop 中调用 classify(input, history)；
 *    结果写入 AgentContext.intent，决定后续走 CompanionAgent（CHAT）还是 CounselorAgent（CONSULT/RISK），
 *    以及是否触发 RAG 检索与后台报告。
 * 2. 核心处理步骤（三级判定，优先级从高到低）：
 *    (1) 硬规则：RiskLexicon.hasHighRiskSignal 命中自杀/自伤等词 → 直接返回 RISK；
 *    (2) 普通任务规则：isClearlyGeneralTask（命中 GENERAL_TASK_WORDS 且无咨询信号）→ 直接返回 CHAT，
 *        避免学习/编程/作业类提问误触发后台心理评估；
 *    (3) 模型判定：aiClient.complete(PromptTemplates.intentPrompt(history, input))，按返回文本是否包含
 *        RISK / CONSULT / CHAT 关键字映射意图；模型调用失败时静默降级到关键词兜底；
 *    (4) 关键词兜底：RiskLexicon.hasConsultSignal(input) 或最近 6 条历史含咨询信号 → CONSULT，否则 CHAT。
 * 3. 数据流转：入参 (input, history) → 归一化 input.toLowerCase(Locale.ROOT) → 规则/模型/兜底三级判定 →
 *    出参 IntentType（CHAT / CONSULT / RISK）。
 * 4. 边界与错误处理：模型调用异常被捕获（catch Exception ignored），保证路由在任何情况下都有确定性结果；
 *    高风险硬规则优先级最高，不会被普通任务规则覆盖。
 */
public class IntentClassifier {

    private static final List<String> GENERAL_TASK_WORDS = List.of(
            "java", "python", "javascript", "代码", "编程", "程序", "算法", "数据库", "spring", "maven",
            "前端", "后端", "项目", "接口", "bug", "报错", "作业", "论文", "翻译", "总结", "解释",
            "怎么写", "如何", "是什么", "为什么", "给我", "帮我", "推荐", "查询", "天气", "路线"
    );

    private final AiClient aiClient;

    public IntentClassifier(AiClient aiClient) {
        this.aiClient = aiClient;
    }

    /**
     * 意图分类（无历史版本）：等价于 classify(input, List.of())。
     */
    public IntentType classify(String input) {
        return classify(input, List.of());
    }

    /**
     * 意图分类（带历史版本）：按「高风险硬规则 → 普通任务规则 → 模型判定 → 关键词兜底」的顺序
     * 返回 CHAT / CONSULT / RISK。模型结果只作软判定，任一层规则命中都会覆盖模型结论。
     */
    public IntentType classify(String input, List<AiMessage> history) {
        String normalized = input.toLowerCase(Locale.ROOT);
        // 高风险表达优先级最高，不交给普通任务规则覆盖。
        if (RiskLexicon.hasHighRiskSignal(normalized)) {
            return IntentType.RISK;
        }
        // 学习、编程、作业等明确普通任务直接走 CHAT，避免误触发后台评估。
        if (isClearlyGeneralTask(normalized)) {
            return IntentType.CHAT;
        }
        try {
            String label = aiClient.complete(PromptTemplates.intentPrompt(history, input)).trim().toUpperCase();
            if (label.contains("RISK")) {
                return IntentType.RISK;
            }
            if (label.contains("CONSULT")) {
                return IntentType.CONSULT;
            }
            if (label.contains("CHAT")) {
                return IntentType.CHAT;
            }
        } catch (Exception ignored) {
            // Keyword fallback keeps the route deterministic when the model is unavailable.
        }
        if (RiskLexicon.hasConsultSignal(normalized) || hasRecentConsultContext(history)) {
            return IntentType.CONSULT;
        }
        return IntentType.CHAT;
    }

    /**
     * 普通任务判定：输入含咨询信号时返回 false（咨询优先于普通任务）；
     * 否则命中 GENERAL_TASK_WORDS（编程/作业/查询类词）即视为普通任务。
     */
    private boolean isClearlyGeneralTask(String input) {
        if (RiskLexicon.hasConsultSignal(input)) {
            return false;
        }
        return GENERAL_TASK_WORDS.stream().anyMatch(input::contains);
    }

    /**
     * 历史咨询上下文判定：检查最近 6 条历史消息中是否出现咨询信号（RiskLexicon 词库）。
     * 用于模型不可用时的兜底路由，使咨询链路在连续对话中保持稳定。
     */
    private boolean hasRecentConsultContext(List<AiMessage> history) {
        if (history == null || history.isEmpty()) {
            return false;
        }
        return history.stream()
                .skip(Math.max(0, history.size() - 6))
                .map(message -> message.content().toLowerCase())
                .anyMatch(RiskLexicon::hasConsultSignal);
    }
}
