package com.peeragent.agent.service.agent;

import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.service.PsychologicalAssessmentService;
import com.peeragent.agent.service.PsychologyAssessment;
import org.springframework.stereotype.Component;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：风险守护 Agent，是 Agent Loop 的第四个环节，负责后台心理状态评估与高风险硬兜底。
 * 实现细节：
 * 1. 输入/触发条件：supports() 返回 knowledgeHandled() && !riskAssessed() && intent != CHAT，
 *    即知识检索完成后、且非闲聊场景才执行评估。
 * 2. 核心逻辑/状态转换：调用 PsychologicalAssessmentService.assess(modelInput, modelHistory) 得到
 *    情绪标签/情绪分数/风险等级/置信度/摘要；若意图为 RISK 但模型评级非 HIGH，则强制提升为 HIGH，
 *    并把 emotionScore 抬升到至少 4.0（硬兜底，安全优先）。
 * 3. 与其他 Agent 的衔接/数据流：评估结果写入 context.assessment / context.riskLevel，
 *    markRiskAssessed() 后交 CounselorAgent 组装支持回复；ChatService 依据 riskLevel
 *    决定后台报告、Excel 与预警工具链是否触发。
 * 4. 边界/错误处理：RISK 意图 + 模型非 HIGH → 强制 HIGH 覆盖，实现"安全判断不能完全交给
 *    自由生成模型"的规则级兜底。
 * 5. 与模型调用/AI 相关的细节：评估由 PsychologicalAssessmentService（内部 AiClient）完成，
 *    本类只做基于意图的规则修正，不直接调用模型。
 */
/**
 * 风险守护 Agent。
 *
 * <p>负责后台心理状态评估和高风险硬兜底；安全判断不能完全交给自由生成模型。</p>
 */
@Component
public class RiskGuardianAgent implements PeerAgentAgent {

    private final PsychologicalAssessmentService assessmentService;

    public RiskGuardianAgent(PsychologicalAssessmentService assessmentService) {
        this.assessmentService = assessmentService;
    }

    @Override
    public AgentName name() {
        return AgentName.RISK_GUARDIAN_AGENT;
    }

    @Override
    public boolean supports(AgentContext context) {
        return context.knowledgeHandled()
                && !context.riskAssessed()
                && context.intent() != IntentType.CHAT;
    }

    /**
     * 执行后台心理状态评估；RISK 意图但模型评级非 HIGH 时强制提升为 HIGH 并抬高情绪分数。
     */
    @Override
    public AgentDecision act(AgentContext context) {
        PsychologyAssessment assessment = assessmentService.assess(context.modelInput(), context.modelHistory());
        if (context.intent() == IntentType.RISK && assessment.risk() != RiskLevel.HIGH) {
            assessment = new PsychologyAssessment(
                    assessment.emotion(),
                    Math.max(assessment.emotionScore(), 4.0),
                    RiskLevel.HIGH,
                    assessment.confidence(),
                    assessment.summary());
        }
        context.setAssessment(assessment);
        context.setRiskLevel(assessment.risk());
        context.markRiskAssessed();
        return AgentDecision.continueWith(
                AgentAction.ASSESS_RISK,
                "risk=%s, emotion=%s".formatted(assessment.risk(), assessment.emotion()));
    }
}
