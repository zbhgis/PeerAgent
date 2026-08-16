package com.peeragent.agent.service.agent;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：Agent Loop 中每一步可执行的动作枚举。
 * 实现细节：
 * 1. 五个动作与五个 Agent 职责一一对应：READ_MEMORY（MemoryAgent）、ROUTE_INTENT（SupervisorAgent）、
 *    RETRIEVE_KNOWLEDGE（KnowledgeAgent）、ASSESS_RISK（RiskGuardianAgent）、
 *    PLAN_RESPONSE（CompanionAgent/CounselorAgent）。
 * 2. 由各 Agent 在 act() 返回的 AgentDecision.action 中携带，记录进 AgentStep 轨迹，
 *    用于调试与后续可视化 trace；本身不承载任何执行业务逻辑。
 */
/**
 * Agent loop 中每一步可执行的动作。
 */
public enum AgentAction {
    READ_MEMORY,
    ROUTE_INTENT,
    RETRIEVE_KNOWLEDGE,
    ASSESS_RISK,
    PLAN_RESPONSE
}
