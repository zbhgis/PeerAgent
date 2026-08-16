package com.peeragent.agent.dto;

import com.peeragent.agent.domain.AgentRunTrace;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.service.agent.AgentName;
import java.time.Instant;
import java.util.List;

/**
 * 【Agent 运行轨迹详情响应 DTO】
 * 功能定位：管理员查看 agent run trace 详情的响应体，还原一次对话内多 Agent 协作全过程。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/admin/run-traces/{traceId} 的响应体，及
 *    GET /api/admin/conversations/{sessionId}/run-traces 的列表元素。
 * 2. 字段语义：input 为该轮输入；intent/riskLevel 为路由与风险评估结果；memoryBrief 为记忆召回摘要；
 *    knowledgeQuery 为改写后的检索 query；responsePlan 为回复策略；responseAgent 为最终回复 Agent；
 *    steps 为按执行顺序排列的 AgentRunTraceStepResponse 步骤列表。
 * 3. 组装：from(AgentRunTrace) 扁平化 session/user/triggerMessage 关联字段，steps 逐条转换。
 * 4. 消费方：管理员后台轨迹详情弹窗，逐步骤回看 agent 分工与执行顺序。
 */
public record AgentRunTraceResponse(
        /** 运行轨迹公开 id */
        String traceId,
        /** 会话公开 id */
        String sessionId,
        /** 学生用户 id */
        Long userId,
        /** 学生用户名 */
        String username,
        /** 学生显示名 */
        String displayName,
        /** 触发该轮运行的会话消息 id，消息缺失时为 null */
        Long triggerMessageId,
        /** 该轮输入文本 */
        String input,
        /** 路由意图：CHAT / CONSULT / RISK */
        IntentType intent,
        /** 风险等级：LOW / MEDIUM / HIGH */
        RiskLevel riskLevel,
        /** 记忆召回摘要 */
        String memoryBrief,
        /** 改写后的知识检索 query */
        String knowledgeQuery,
        /** 回复策略（由 Supervisor/Companion/Counselor 规划） */
        String responsePlan,
        /** 最终生成回复的 Agent（通常为 COMPANION_AGENT / COUNSELOR_AGENT） */
        AgentName responseAgent,
        /** 该轮执行总步数 */
        int stepCount,
        /** 开始时间 */
        Instant startedAt,
        /** 完成时间 */
        Instant completedAt,
        /** 按执行顺序排列的步骤明细 */
        List<AgentRunTraceStepResponse> steps
) {
    public static AgentRunTraceResponse from(AgentRunTrace trace) {
        return new AgentRunTraceResponse(
                trace.getTraceId(),
                trace.getSession().getPublicId(),
                trace.getUser().getId(),
                trace.getUser().getUsername(),
                trace.getUser().getDisplayName(),
                trace.getTriggerMessage() == null ? null : trace.getTriggerMessage().getId(),
                trace.getInput(),
                trace.getIntent(),
                trace.getRiskLevel(),
                trace.getMemoryBrief(),
                trace.getKnowledgeQuery(),
                trace.getResponsePlan(),
                trace.getResponseAgent(),
                trace.getStepCount(),
                trace.getStartedAt(),
                trace.getCompletedAt(),
                trace.getSteps().stream()
                        .map(AgentRunTraceStepResponse::from)
                        .toList());
    }
}
