package com.peeragent.agent.service.agent;

import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.service.PsychologyAssessment;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.knowledge.SearchResult;
import java.util.List;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：Agent Loop 完成后的结构化结果快照（不可变 record），供 ChatService 消费。
 * 实现细节：
 * 1. 输入/触发条件：由 AgentRuntimeService.run() 末尾调用 AgentRunResult.from(context) 生成，
 *    一次性拷贝 AgentContext 中全部决策结果。
 * 2. 核心逻辑/状态转换：requiresReport() 判断是否生成后台心理报告——intent 非空且非 CHAT、
 *    且 assessment 不为空时返回 true；ChatService 据此走报告落库与工具链。
 * 3. 与其他 Agent 的衔接/数据流：ChatService 消费 responseMessages 做流式回复、modelHistory
 *    兜底组装 prompt、retrievedKnowledge 拼接 RAG 上下文、riskLevel 用于前端风险提示。
 * 4. 边界/错误处理：List 字段来自 context 的 List.copyOf 结果，天然不可变，可安全跨线程传递。
 * 5. 与模型调用/AI 相关的细节：本类不调用模型，只承载各 Agent 的模型决策结果。
 */
/**
 * Agent loop 完成后的结构化结果。
 */
public record AgentRunResult(
        IntentType intent,
        RiskLevel riskLevel,
        PsychologyAssessment assessment,
        List<SearchResult> retrievedKnowledge,
        List<AiMessage> modelHistory,
        List<AiMessage> responseMessages,
        String memoryBrief,
        String knowledgeQuery,
        String responsePlan,
        AgentName responseAgent,
        List<AgentStep> steps
) {
    /**
     * 将 AgentContext 当前快照逐字段拷贝为不可变 AgentRunResult，供 ChatService 消费。
     */
    public static AgentRunResult from(AgentContext context) {
        return new AgentRunResult(
                context.intent(),
                context.riskLevel(),
                context.assessment(),
                context.retrievedKnowledge(),
                context.modelHistory(),
                context.responseMessages(),
                context.memoryBrief(),
                context.knowledgeQuery(),
                context.responsePlan(),
                context.responseAgent(),
                context.steps()
        );
    }

    public boolean requiresReport() {
        return intent != null && intent != IntentType.CHAT && assessment != null;
    }
}
