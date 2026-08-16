package com.peeragent.agent.service.agent;

import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.service.IntentClassifier;
import org.springframework.stereotype.Component;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：主控/路由 Agent，是 Agent Loop 的第二个环节，负责把本轮输入分流到不同回复链路。
 * 实现细节：
 * 1. 输入/触发条件：supports() 返回 memoryLoaded() && !intentRouted()，
 *    即 MemoryAgent 装载记忆完成后立即路由。
 * 2. 核心逻辑/状态转换：调用 IntentClassifier.classify(modelInput, modelHistory) 判定
 *    CHAT / CONSULT / RISK 意图并写入 context.intent。
 * 3. 与其他 Agent 的衔接/数据流：若为 CHAT，直接 markKnowledgeHandled() + markRiskAssessed()
 *    跳过 KnowledgeAgent 与 RiskGuardianAgent，交给 CompanionAgent 普通回复；否则进入
 *    知识检索→风险守护→CounselorAgent 心理支持链路。
 * 4. 边界/错误处理：CHAT 短路是本类实现"闲聊不检索知识库、不做心理评估"的关键，
 *    防止普通学习生活聊天被强行转成心理测评。
 * 5. 与模型调用/AI 相关的细节：通过 IntentClassifier（内部 AiClient）做一次意图分类调用，
 *    本类自身不含 prompt 模板。
 */
/**
 * 主控 Agent。
 *
 * <p>Supervisor 负责把本轮输入路由到普通陪伴、心理咨询或风险守护链路。</p>
 */
@Component
public class SupervisorAgent implements PeerAgentAgent {

    private final IntentClassifier intentClassifier;

    public SupervisorAgent(IntentClassifier intentClassifier) {
        this.intentClassifier = intentClassifier;
    }

    @Override
    public AgentName name() {
        return AgentName.SUPERVISOR_AGENT;
    }

    @Override
    public boolean supports(AgentContext context) {
        return context.memoryLoaded() && !context.intentRouted();
    }

    /**
     * 调用 IntentClassifier 判定 CHAT/CONSULT/RISK 意图并写入 context；
     * CHAT 意图时直接跳过知识检索与风险评估两个环节。
     */
    @Override
    public AgentDecision act(AgentContext context) {
        IntentType intent = intentClassifier.classify(context.modelInput(), context.modelHistory());
        context.setIntent(intent);
        context.markIntentRouted();
        if (intent == IntentType.CHAT) {
            context.markKnowledgeHandled();
            context.markRiskAssessed();
        }
        return AgentDecision.continueWith(AgentAction.ROUTE_INTENT, "intent=%s".formatted(intent));
    }
}
