package com.peeragent.agent.dto;

import com.peeragent.agent.domain.AgentRunTrace;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.service.agent.AgentName;
import java.time.Instant;

/**
 * 【Agent 运行轨迹列表项响应 DTO】
 * 功能定位：管理员后台运行轨迹列表项（不含 steps 明细，载荷更小）。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/admin/run-traces 的列表元素；相比 AgentRunTraceResponse 省略 memoryBrief、
 *    knowledgeQuery、responsePlan 与 steps 明细。
 * 2. 字段语义：responseAgent 为最终回复 Agent；stepCount 为该轮执行总步数；startedAt/completedAt 为起止时间。
 * 3. 组装：from(AgentRunTrace) 扁平化 session/user/triggerMessage 关联字段。
 * 4. 消费方：管理员后台运行轨迹列表页；点击行后以 {traceId} 请求详情。
 */
public record AgentRunTraceSummaryResponse(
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
        /** 最终生成回复的 Agent（通常为 COMPANION_AGENT / COUNSELOR_AGENT） */
        AgentName responseAgent,
        /** 该轮执行总步数 */
        int stepCount,
        /** 开始时间 */
        Instant startedAt,
        /** 完成时间 */
        Instant completedAt
) {
    public static AgentRunTraceSummaryResponse from(AgentRunTrace trace) {
        return new AgentRunTraceSummaryResponse(
                trace.getTraceId(),
                trace.getSession().getPublicId(),
                trace.getUser().getId(),
                trace.getUser().getUsername(),
                trace.getUser().getDisplayName(),
                trace.getTriggerMessage() == null ? null : trace.getTriggerMessage().getId(),
                trace.getInput(),
                trace.getIntent(),
                trace.getRiskLevel(),
                trace.getResponseAgent(),
                trace.getStepCount(),
                trace.getStartedAt(),
                trace.getCompletedAt());
    }
}
