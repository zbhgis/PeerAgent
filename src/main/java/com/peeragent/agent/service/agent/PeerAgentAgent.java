package com.peeragent.agent.service.agent;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：所有专家 Agent 的统一 SPI 接口，是 Agent Loop 的可插拔扩展点。
 * 实现细节：
 * 1. 三个方法各司其职：name() 返回身份标识；supports(context) 判断当前上下文是否应由自己接手；
 *    act(context) 执行职责并返回 AgentDecision。
 * 2. 调用方式：AgentRuntimeService.nextAgent() 按 agents 列表顺序过滤 supports()，
 *    第一个返回 true 的 Agent 的 act() 被执行。
 * 3. 当前实现类：MemoryAgent、SupervisorAgent、KnowledgeAgent、RiskGuardianAgent、
 *    CompanionAgent、CounselorAgent；新增专家只需实现本接口并注入 AgentRuntimeService。
 */
/**
 * PeerAgent 专业 Agent 接口。
 *
 * <p>每个 Agent 只负责一个清晰职责，由 AgentRuntimeService 按上下文状态循环选择下一步。</p>
 */
public interface PeerAgentAgent {

    AgentName name();

    boolean supports(AgentContext context);

    AgentDecision act(AgentContext context);
}
