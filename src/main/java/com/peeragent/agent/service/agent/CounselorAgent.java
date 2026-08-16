package com.peeragent.agent.service.agent;

import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.ai.PromptTemplates;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：心理支持 Agent，是 CONSULT/RISK 意图场景的最终回复 Agent。
 * 实现细节：
 * 1. 输入/触发条件：supports() 返回 riskAssessed() && intent != CHAT && !responsePlanned()，
 *    即知识检索与风险守护全部完成后才执行。
 * 2. 核心逻辑/状态转换：responseAgent 设为 COUNSELOR_AGENT，planResponse 结合记忆、RAG 命中与
 *    风险评估生成 2-3 句支持策略，buildResponseMessages 组装最终回复消息，
 *    返回 AgentDecision.finish() 结束本轮 loop。
 * 3. 与其他 Agent 的衔接/数据流：回复消息由 answerSystemPrompt（含 intent/riskLevel/RAG 上下文）、
 *    CounselorAgent 系统提示与完整 modelHistory 组成；ChatService 据此流式输出，高风险时
 *    同时触发后台报告、Excel 与预警工具链（ToolOrchestrationService）。
 * 4. 边界/错误处理：retrievedKnowledge 为空时 RAG 上下文为空串不影响回复；模型失败回退
 *    默认共情策略文案；prompt 禁止输出后台标签/风险等级/分数/报告口吻。
 * 5. 与模型调用/AI 相关的细节：planResponse 一次 AiClient.complete 生成 ≤500 字支持策略，
 *    高风险时要求优先保护学生安全；最终回复由 ChatService 流式调用模型生成。
 */
/**
 * 心理支持 Agent。
 *
 * <p>处理咨询和风险场景，回复会结合 RAG 知识与 RiskGuardian 的后台评估结果。</p>
 */
@Component
public class CounselorAgent implements PeerAgentAgent {

    private final AiClient aiClient;

    public CounselorAgent(AiClient aiClient) {
        this.aiClient = aiClient;
    }

    @Override
    public AgentName name() {
        return AgentName.COUNSELOR_AGENT;
    }

    @Override
    public boolean supports(AgentContext context) {
        return context.riskAssessed()
                && context.intent() != IntentType.CHAT
                && !context.responsePlanned();
    }

    /**
     * 生成心理支持回复策略并组装回复消息，返回 finish 决策结束本轮 loop。
     */
    @Override
    public AgentDecision act(AgentContext context) {
        context.setResponseAgent(AgentName.COUNSELOR_AGENT);
        String plan = planResponse(context);
        context.setResponsePlan(plan);
        context.setResponseMessages(buildResponseMessages(context, plan));
        context.markResponsePlanned();
        return AgentDecision.finish(
                AgentAction.PLAN_RESPONSE,
                "support response planned by model with risk=%s".formatted(context.riskLevel()));
    }

    /**
     * 结合记忆摘要、风险守护结果与知识库命中，调用模型生成 2-3 句 ≤500 字的支持回复策略；
     * 高风险时优先保护学生安全，失败回退默认共情文案。
     * 对外身份约束：模型必须自称 PeerAgent，不得泄露内部组件名。
     */
    private String planResponse(AgentContext context) {
        try {
            String plan = aiClient.complete(List.of(
                    AiMessage.system("""
                    你是 PeerAgent。CounselorAgent 只是系统内部的一个代码组件名，不是你的身份。你的对外身份永远是 PeerAgent。
                    你负责心理支持式回应策略，不直接给诊断。
                            请结合记忆摘要、风险守护结果和知识库命中，制定 2-3 句回复策略。
                            高风险时必须优先保护学生安全。
                            不要输出后台标签、风险等级、分数或报告口吻。
                            """),
                    AiMessage.user("""
                            记忆摘要：
                            %s

                            当前输入：
                            %s

                            风险守护结果：
                            %s

                            知识库 query：
                            %s

                            知识库命中：
                            %s
                            """.formatted(
                            context.memoryBrief(),
                            context.modelInput(),
                            context.assessment() == null ? "无" : context.assessment().summary(),
                            context.knowledgeQuery(),
                            formatKnowledge(context)))
            )).trim();
            return plan.isBlank() ? "先共情，再给出具体支持步骤；高风险时优先安全。" : shorten(plan, 500);
        } catch (Exception ignored) {
            return "先共情，再给出具体支持步骤；高风险时优先安全。";
        }
    }

    /**
     * 组装最终回复消息列表：answerSystemPrompt（带 intent/riskLevel/RAG 上下文）+ CounselorAgent
     * 系统提示（记忆摘要+检索 query+回复策略）+ 完整 modelHistory。
     * 对外身份约束：模型必须自称 PeerAgent，不得泄露内部组件名。
     */
    private List<AiMessage> buildResponseMessages(AgentContext context, String plan) {
        String knowledgeContext = String.join("\n\n", context.retrievedKnowledge().stream()
                .map(result -> "- [" + result.source() + "] " + result.content())
                .toList());
        List<AiMessage> messages = new ArrayList<>();
        messages.add(PromptTemplates.answerSystemPrompt(
                context.intent(),
                context.riskLevel(),
                knowledgeContext,
                context.user().getDisplayName()));
        messages.add(AiMessage.system("""
                当前回复由系统内部组件 CounselorAgent 处理，但你对用户的身份始终是 PeerAgent，绝不在回复中提及或自称 CounselorAgent。
                记忆摘要：
                %s

                KnowledgeAgent 检索 query：
                %s

                回复策略：
                %s
                """.formatted(context.memoryBrief(), context.knowledgeQuery(), plan)));
        messages.addAll(context.modelHistory());
        return messages;
    }

    private String formatKnowledge(AgentContext context) {
        if (context.retrievedKnowledge().isEmpty()) {
            return "无";
        }
        return String.join("\n", context.retrievedKnowledge().stream()
                .limit(4)
                .map(result -> "- " + result.content())
                .toList());
    }

    private String shorten(String value, int maxLength) {
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }
}
