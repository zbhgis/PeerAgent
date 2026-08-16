package com.peeragent.agent.service.agent;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：PeerAgent 内部专业智能体名称枚举。
 * 实现细节：
 * 1. 六个枚举值对应 Supervisor 架构下的分工：MEMORY_AGENT、SUPERVISOR_AGENT、KNOWLEDGE_AGENT、
 *    RISK_GUARDIAN_AGENT、COMPANION_AGENT、COUNSELOR_AGENT。
 * 2. 被三处使用：AgentStep.agent 记录每步执行者、AgentContext.responseAgent 标记最终回复 Agent、
 *    PeerAgentAgent.name() 返回 Agent 身份标识。
 */
/**
 * PeerAgent 内部专业智能体名称。
 *
 * <p>多智能体协作采用 Supervisor 统筹、专家 Agent 分工的方式，避免把所有职责继续堆在一个服务里。</p>
 */
public enum AgentName {
    MEMORY_AGENT,
    SUPERVISOR_AGENT,
    KNOWLEDGE_AGENT,
    RISK_GUARDIAN_AGENT,
    COMPANION_AGENT,
    COUNSELOR_AGENT
}
