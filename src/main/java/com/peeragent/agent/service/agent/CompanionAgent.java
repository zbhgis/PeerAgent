package com.peeragent.agent.service.agent;

import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.ai.PromptTemplates;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：普通陪伴 Agent，是 CHAT 意图场景的最终回复 Agent。
 * 实现细节：
 * 1. 输入/触发条件：supports() 返回 intentRouted() && intent == CHAT && !responsePlanned()；
 *    SupervisorAgent 已为 CHAT 跳过知识与风险环节，因此本 Agent 紧接着执行。
 * 2. 核心逻辑/状态转换：把 riskLevel 固定为 LOW、responseAgent 设为 COMPANION_AGENT，
 *    planResponse 生成一句回复策略，buildResponseMessages 组装最终回复消息，
 *    返回 AgentDecision.finish() 结束本轮 loop。
 * 3. 与其他 Agent 的衔接/数据流：context.responsePlan / responseMessages 写入后，
 *    ChatService 直接用 responseMessages 走 SpringAiChatClient.stream 流式输出给学生端。
 * 4. 边界/错误处理：不生成后台心理报告（requiresReport 因 intent==CHAT 返回 false）；
 *    模型失败时回退默认策略文案，保证普通聊天不因模型故障中断。
 * 5. 与模型调用/AI 相关的细节：planResponse 一次 AiClient.complete 生成 ≤300 字回复策略，
 *    prompt 明确禁止心理评估、风险等级输出与替用户下诊断；最终回复由 ChatService 流式生成。
 */
/**
 * 普通陪伴 Agent。
 *
 * <p>处理学习、生活、编程、校园事务等普通聊天，不生成后台心理报告。</p>
 */
@Component
public class CompanionAgent implements PeerAgentAgent {

    private final AiClient aiClient;

    public CompanionAgent(AiClient aiClient) {
        this.aiClient = aiClient;
    }

    @Override
    public AgentName name() {
        return AgentName.COMPANION_AGENT;
    }

    @Override
    public boolean supports(AgentContext context) {
        return context.intentRouted()
                && context.intent() == IntentType.CHAT
                && !context.responsePlanned();
    }

    /**
     * 固定 LOW 风险、生成普通回复策略并组装回复消息，返回 finish 决策结束本轮 loop。
     */
    @Override
    public AgentDecision act(AgentContext context) {
        context.setRiskLevel(RiskLevel.LOW);
        context.setResponseAgent(AgentName.COMPANION_AGENT);
        String plan = planResponse(context);
        context.setResponsePlan(plan);
        context.setResponseMessages(buildResponseMessages(context, plan));
        context.markResponsePlanned();
        return AgentDecision.finish(AgentAction.PLAN_RESPONSE, "normal companion response planned by model");
    }

    /**
     * 调用模型基于记忆摘要与当前输入生成一句 ≤300 字的普通回复策略；
     * 失败或为空时回退默认文案"围绕用户当前问题直接、自然地回答。"。
     * 对外身份约束：模型必须自称 PeerAgent，不得泄露内部组件名。
     */
    private String planResponse(AgentContext context) {
        try {
            String plan = aiClient.complete(List.of(
                    AiMessage.system("""
                    你是 PeerAgent。CompanionAgent 只是系统内部的一个代码组件名，不是你的身份。你的对外身份永远是 PeerAgent。
                    你负责普通学习、生活、校园事务、编程和日常聊天。
                            请根据当前输入和记忆摘要，制定一句简短回复策略。
                            不要做心理评估，不要输出风险等级，不要替用户下诊断。
                            """),
                    AiMessage.user("""
                            记忆摘要：
                            %s

                            当前输入：
                            %s
                            """.formatted(context.memoryBrief(), context.modelInput()))
            )).trim();
            return plan.isBlank() ? "围绕用户当前问题直接、自然地回答。" : shorten(plan, 300);
        } catch (Exception ignored) {
            return "围绕用户当前问题直接、自然地回答。";
        }
    }

    /**
     * 组装最终回复消息列表：answerSystemPrompt（CHAT/LOW 基础提示）+ CompanionAgent 系统提示
     * （记忆摘要+回复策略）+ 完整 modelHistory。
     * 对外身份约束：模型必须自称 PeerAgent，不得泄露内部组件名。
     */
    private List<AiMessage> buildResponseMessages(AgentContext context, String plan) {
        List<AiMessage> messages = new ArrayList<>();
        messages.add(PromptTemplates.answerSystemPrompt(
                IntentType.CHAT,
                RiskLevel.LOW,
                "",
                context.user().getDisplayName()));
        messages.add(AiMessage.system("""
                当前回复由系统内部组件 CompanionAgent 处理，但你对用户的身份始终是 PeerAgent，绝不在回复中提及或自称 CompanionAgent。
                记忆摘要：
                %s

                回复策略：
                %s
                """.formatted(context.memoryBrief(), plan)));
        messages.addAll(context.modelHistory());
        return messages;
    }

    private String shorten(String value, int maxLength) {
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }
}
