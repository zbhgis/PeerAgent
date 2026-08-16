package com.peeragent.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peeragent.agent.domain.EmotionLabel;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.ai.PromptTemplates;
import com.peeragent.agent.service.ai.RiskLexicon;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
/**
 * 【后台心理状态评估服务实现】
 * 功能定位：结合高风险词库硬规则、模型结构化 JSON 输出与关键词兜底，生成心理报告所需的情绪与风险字段。
 * <p>结合高风险词库、模型结构化输出和关键词兜底，生成报告所需的情绪与风险字段。</p>
 * 实现细节：
 * 1. 触发入口/调用链：由 RiskGuardianAgent（agent 包）在 Agent loop 中调用 assess(input, history)；
 *    结果作为 PsychologyAssessment 写入 AgentContext.assessment，最终由 ChatService.saveReport()
 *    落库为 PsychologicalReport，并进入 ToolOrchestrationService 工具链。
 * 2. 核心处理步骤：
 *    (1) 硬规则：RiskLexicon.hasHighRiskSignal 命中 → 直接返回 HIGH_RISK / 4.0 / HIGH / 0.95；
 *    (2) 模型调用：aiClient.complete(PromptTemplates.psychologyPrompt(history, input)) 期望返回 JSON，
 *        parseJson 截取最外层 {} 后解析 emotion / emotionScore / risk / confidence / summary 字段；
 *    (3) normalize 校准：风险等级取「模型给出的等级」与「由 emotionScore 推导的等级」中更高者，
 *        HIGH_RISK 情绪强制 HIGH，confidence 用 clamp 限制在 [0.0, 1.0]，降低低估风险的概率；
 *    (4) 模型失败/输出格式异常 → heuristic 关键词兜底（抑郁/焦虑关键词映射对应情绪与风险），
 *        保证报告链路在模型抖动时仍可运行。
 * 3. 数据流转：入参 (input, history) → 出参 PsychologyAssessment{emotion, emotionScore, risk,
 *    confidence, summary}；该对象只在服务端报告与工具链中使用，不作为学生端消息内容。
 * 4. 边界与错误处理：JSON 解析（parseJson）与模型调用异常统一吞掉并走关键词兜底；分数阈值边界为
 *    score ≥ 4.0 → HIGH、≥ 3.0 → MEDIUM、否则 LOW（见 riskFromScore）。
 */
public class PsychologicalAssessmentService {

    private final AiClient aiClient;
    private final ObjectMapper objectMapper;

    public PsychologicalAssessmentService(AiClient aiClient, ObjectMapper objectMapper) {
        this.aiClient = aiClient;
        this.objectMapper = objectMapper;
    }

    /**
     * 风险评估（无历史版本）：等价于 assess(input, List.of())。
     */
    public PsychologyAssessment assess(String input) {
        return assess(input, List.of());
    }

    /**
     * 风险评估（带历史版本）：按「高风险硬规则 → 模型结构化 JSON → 关键词兜底」的顺序产出评估结果。
     * 硬规则优先于模型判断，保证明显自伤/伤人信号不会被漏掉。
     */
    public PsychologyAssessment assess(String input, List<AiMessage> history) {
        // 高风险词库是硬规则，优先于模型判断，保证明显自伤/伤人信号不会被漏掉。
        if (RiskLexicon.hasHighRiskSignal(input.toLowerCase())) {
            return new PsychologyAssessment(
                    EmotionLabel.HIGH_RISK,
                    4.0,
                    RiskLevel.HIGH,
                    0.95,
                    "Explicit high-risk signal detected.");
        }
        try {
            String raw = aiClient.complete(PromptTemplates.psychologyPrompt(history, input));
            return normalize(parseJson(raw));
        } catch (Exception ignored) {
            // 模型输出格式异常或调用失败时，使用关键词兜底，保证报告链路仍可运行。
            return heuristic(input);
        }
    }

    /**
     * 解析模型返回的 JSON：截取最外层 {} 之间的内容（兼容模型前后附加文本），
     * 用 ObjectMapper.readTree 读取 emotion / emotionScore / risk / confidence / summary；
     * 字段缺失时回落到对应默认值（emotion 默认 NORMAL，score 默认按情绪推导，risk 默认按分数推导）。
     */
    private PsychologyAssessment parseJson(String raw) throws Exception {
        String json = raw.trim();
        // 兼容模型在 JSON 前后额外输出少量文本的情况，只截取最外层 JSON 对象。
        int start = json.indexOf('{');
        int end = json.lastIndexOf('}');
        if (start >= 0 && end > start) {
            json = json.substring(start, end + 1);
        }
        JsonNode node = objectMapper.readTree(json);
        EmotionLabel emotion = EmotionLabel.valueOf(node.path("emotion").asText("NORMAL").toUpperCase());
        double score = node.path("emotionScore").asDouble(scoreForEmotion(emotion));
        RiskLevel risk = RiskLevel.valueOf(node.path("risk").asText(riskFromScore(score).name()).toUpperCase());
        double confidence = node.path("confidence").asDouble(0.75);
        String summary = node.path("summary").asText("Model assessment.");
        return new PsychologyAssessment(emotion, score, risk, confidence, summary);
    }

    /**
     * 校准评估结果：风险等级取「模型等级」与「分数推导等级」中更高的一方（ordinal 比较），
     * HIGH_RISK 情绪强制 HIGH，confidence 限制在 [0.0, 1.0]，降低低估风险的概率。
     */
    private PsychologyAssessment normalize(PsychologyAssessment assessment) {
        // 风险等级取模型等级和分数推导等级中更高的一方，降低低估风险的概率。
        RiskLevel scoreRisk = riskFromScore(assessment.emotionScore());
        RiskLevel risk = assessment.risk().ordinal() > scoreRisk.ordinal() ? assessment.risk() : scoreRisk;
        if (assessment.emotion() == EmotionLabel.HIGH_RISK) {
            risk = RiskLevel.HIGH;
        }
        return new PsychologyAssessment(
                assessment.emotion(),
                assessment.emotionScore(),
                risk,
                clamp(assessment.confidence(), 0.0, 1.0),
                assessment.summary());
    }

    /**
     * 关键词兜底：模型不可用或输出异常时按关键词映射情绪与风险——抑郁/低落类词 → DEPRESSED/MEDIUM，
     * 焦虑/失眠类词 → ANXIETY/LOW，均无命中 → NORMAL/LOW。
     */
    private PsychologyAssessment heuristic(String input) {
        String normalized = input.toLowerCase();
        if (containsAny(normalized, "抑郁", "低落", "压抑", "崩溃", "难过", "depress", "hopeless")) {
            return new PsychologyAssessment(EmotionLabel.DEPRESSED, 3.1, RiskLevel.MEDIUM, 0.75, "Low mood keywords detected.");
        }
        if (containsAny(normalized, "焦虑", "压力", "睡不着", "失眠", "anxious", "stress", "insomnia")) {
            return new PsychologyAssessment(EmotionLabel.ANXIETY, 2.2, RiskLevel.LOW, 0.72, "Anxiety or pressure keywords detected.");
        }
        return new PsychologyAssessment(EmotionLabel.NORMAL, 0.0, RiskLevel.LOW, 0.66, "No obvious risk signal.");
    }

    /**
     * 情绪分数 → 风险等级映射：score ≥ 4.0 → HIGH，≥ 3.0 → MEDIUM，否则 LOW。
     */
    private RiskLevel riskFromScore(double score) {
        if (score >= 4.0) {
            return RiskLevel.HIGH;
        }
        if (score >= 3.0) {
            return RiskLevel.MEDIUM;
        }
        return RiskLevel.LOW;
    }

    /**
     * 情绪标签 → 默认分数映射：HIGH_RISK=4.0、DEPRESSED=3.0、ANXIETY=2.0、NORMAL=0.0，
     * 用于模型未给出分数时的回落值。
     */
    private double scoreForEmotion(EmotionLabel emotion) {
        return switch (emotion) {
            case HIGH_RISK -> 4.0;
            case DEPRESSED -> 3.0;
            case ANXIETY -> 2.0;
            case NORMAL -> 0.0;
        };
    }

    /**
     * 将数值限制在 [min, max] 区间内。
     */
    private double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * 判断文本是否包含任意一个目标关键词。
     */
    private boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }
}
