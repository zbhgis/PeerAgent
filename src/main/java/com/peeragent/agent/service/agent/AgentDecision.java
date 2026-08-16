package com.peeragent.agent.service.agent;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：单个 Agent 执行一步后返回的决策摘要（不可变 record）。
 * 实现细节：
 * 1. action 标识本次执行的动作；observation 为动作结果摘要（调试与可视化 trace 用）；
 *    complete 标记是否结束本轮 Agent Loop。
 * 2. 两个工厂方法：continueWith() 返回 complete=false，表示继续交给下一个 Agent；
 *    finish() 返回 complete=true，AgentRuntimeService 据此调用 context.finish() 结束循环。
 */
/**
 * 单个 Agent 执行一步后返回的决策摘要。
 *
 * @param action 当前执行的动作
 * @param observation 动作结果摘要，用于后续调试和可视化 trace
 * @param complete 是否结束本轮 agent loop
 */
public record AgentDecision(
        AgentAction action,
        String observation,
        boolean complete
) {
    public static AgentDecision continueWith(AgentAction action, String observation) {
        return new AgentDecision(action, observation, false);
    }

    public static AgentDecision finish(AgentAction action, String observation) {
        return new AgentDecision(action, observation, true);
    }
}
