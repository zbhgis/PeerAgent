package com.peeragent.agent.dto;

import com.peeragent.agent.domain.AgentRunTraceStep;
import com.peeragent.agent.service.agent.AgentAction;
import com.peeragent.agent.service.agent.AgentName;
import java.time.Instant;

/**
 * 【Agent 运行轨迹单步响应 DTO】
 * 功能定位：管理员查看 agent run trace 时的单步轨迹，嵌套于 AgentRunTraceResponse.steps 中。
 *
 * 实现细节：
 * 1. 序列化结构：{step, agent, action, observation, createdAt}。
 * 2. 字段语义：step 为步骤序号（从 1 递增）；agent 为执行 Agent（MEMORY_AGENT / SUPERVISOR_AGENT /
 *    KNOWLEDGE_AGENT / RISK_GUARDIAN_AGENT / COMPANION_AGENT / COUNSELOR_AGENT）；
 *    action 为该步动作（READ_MEMORY / ROUTE_INTENT / RETRIEVE_KNOWLEDGE / ASSESS_RISK / PLAN_RESPONSE）；
 *    observation 为动作产出观察（如路由结果、检索命中数等）。
 * 3. 组装：from(AgentRunTraceStep) 直接拷贝实体字段。
 * 4. 消费方：管理员后台轨迹详情，按步骤还原 agent loop 执行流水。
 */
public record AgentRunTraceStepResponse(
        /** 步骤序号（从 1 递增） */
        int step,
        /** 执行该步的 Agent 名称 */
        AgentName agent,
        /** 该步执行的动作 */
        AgentAction action,
        /** 动作产出观察（如路由结果、检索命中数） */
        String observation,
        /** 步骤创建时间 */
        Instant createdAt
) {
    public static AgentRunTraceStepResponse from(AgentRunTraceStep step) {
        return new AgentRunTraceStepResponse(
                step.getStepNumber(),
                step.getAgent(),
                step.getAction(),
                step.getObservation(),
                step.getCreatedAt());
    }
}
