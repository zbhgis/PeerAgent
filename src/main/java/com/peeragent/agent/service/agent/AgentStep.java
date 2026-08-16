package com.peeragent.agent.service.agent;

import java.time.Instant;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：Agent Loop 中单步执行轨迹的不可变记录（record）。
 * 实现细节：
 * 1. 输入/触发条件：of() 由 AgentRuntimeService.run() 每步调用，用 AgentDecision 的 action /
 *    observation 生成，并打上 Instant.now() 时间戳。
 * 2. 核心逻辑/状态转换：step 为 1..MAX_STEPS 的步号，agent 标识执行者，action 为执行的动作。
 * 3. 与其他 Agent 的衔接/数据流：目前仅保留在 AgentRunResult.steps 中返回给调用方；
 *    后续如需在管理员后台展示 agent trace，可直接持久化本对象。
 * 4. 边界/错误处理：observation 为决策摘要文本，仅用于调试与可视化，不参与业务判断。
 */
/**
 * Agent loop 的一步执行轨迹。
 *
 * <p>当前先保留在本轮运行结果中，后续如果要在管理员后台展示 agent trace，可以直接持久化这个对象。</p>
 */
public record AgentStep(
        int step,
        AgentName agent,
        AgentAction action,
        String observation,
        Instant createdAt
) {
    public static AgentStep of(int step, AgentName agent, AgentDecision decision) {
        return new AgentStep(step, agent, decision.action(), decision.observation(), Instant.now());
    }
}
