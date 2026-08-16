package com.peeragent.agent.service.agent;

import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.domain.UserAccount;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：多 Agent 协同 Loop 的运行时调度器，编排 6 个专家 Agent 按协作优先级处理一轮学生输入。
 * 实现细节：
 * 1. 输入/触发条件：由 ChatService.prepare() 调用 run(user, session, originalInput, modelInput)；
 *    originalInput 为学生原始输入，modelInput 为 PrivacySanitizer 净化后的模型输入。
 * 2. 核心逻辑/状态转换：最多循环 MAX_STEPS=8 步；每步用 nextAgent() 按 agents 列表顺序找到第一个
 *    supports(context)==true 的 Agent 执行 act(context)，结果封装为 AgentStep 记入 context；
 *    当 AgentDecision.complete()==true 时调用 context.finish() 提前结束。
 * 3. 与其他 Agent 的衔接/数据流：共享 AgentContext 贯穿整个 loop，各 Agent 只更新自己负责的字段，
 *    靠 memoryLoaded / intentRouted / knowledgeHandled / riskAssessed / responsePlanned 五个状态位
 *    驱动流转；最终返回 AgentRunResult 快照供 ChatService 做流式回复、后台报告与工具链。
 * 4. 边界/错误处理：8 步内若无任何 Agent 能接手（异常状态位组合），抛出 IllegalStateException 快速失败；
 *    CHAT 意图在 SupervisorAgent 中已跳过 Knowledge/RiskGuardian，loop 通常 3-4 步内结束。
 * 5. 与模型调用/AI 相关的细节：本类不直接调用模型，所有 AiClient 调用都发生在各专家 Agent 内部，
 *    这里只负责调度顺序与步数上限控制。
 */
/**
 * PeerAgent Agent Loop 运行时。
 *
 * <p>每轮学生输入都会进入有限步循环：读取记忆、主控路由、知识检索、风险守护和回复规划。
 * 这里不是无限自主循环，而是受步数限制的安全 agent loop，适合心理安全场景。</p>
 */
@Service
public class AgentRuntimeService {

    private static final int MAX_STEPS = 8;

    private final List<PeerAgentAgent> agents;

    /**
     * 构造注入 6 个专家 Agent；注入顺序即 loop 内的协作优先级，
     * 每个 Agent 通过 supports(context) 判断当前上下文是否应由自己接手。
     */
    public AgentRuntimeService(
            MemoryAgent memoryAgent,
            SupervisorAgent supervisorAgent,
            KnowledgeAgent knowledgeAgent,
            RiskGuardianAgent riskGuardianAgent,
            CompanionAgent companionAgent,
            CounselorAgent counselorAgent
    ) {
        // 顺序就是 Supervisor 架构下的协作优先级；每个 Agent 通过 supports 判断是否该接手。
        this.agents = List.of(
                memoryAgent,
                supervisorAgent,
                knowledgeAgent,
                riskGuardianAgent,
                companionAgent,
                counselorAgent);
    }

    /**
     * 执行一轮 Agent Loop。
     * 入参：user 学生账号、session 当前会话、originalInput 原始输入、modelInput 净化后输入。
     * 核心步骤：构造 AgentContext → 最多 8 步循环，每步选取首个 supports 的 Agent 执行 act →
     * 决策 complete 即 finish 提前结束 → 返回 AgentRunResult 快照。
     */
    public AgentRunResult run(UserAccount user, ChatSession session, String originalInput, String modelInput) {
        AgentContext context = new AgentContext(user, session, originalInput, modelInput);
        for (int step = 1; step <= MAX_STEPS && !context.finished(); step++) {
            PeerAgentAgent agent = nextAgent(context);
            AgentDecision decision = agent.act(context);
            context.addStep(AgentStep.of(step, agent.name(), decision));
            if (decision.complete()) {
                context.finish();
            }
        }
        return AgentRunResult.from(context);
    }

    private PeerAgentAgent nextAgent(AgentContext context) {
        return agents.stream()
                .filter(agent -> agent.supports(context))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No agent can handle current context."));
    }
}
