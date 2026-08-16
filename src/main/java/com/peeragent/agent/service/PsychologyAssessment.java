package com.peeragent.agent.service;

import com.peeragent.agent.domain.EmotionLabel;
import com.peeragent.agent.domain.RiskLevel;

/**
 * 【后台心理状态评估结果值对象】
 * 功能定位：封装一次心理评估的不可变结果，供 PsychologicalReport 落库与后台工具链消费。
 * <p>该对象只在服务端报告和工具链中使用，不作为学生端消息内容。</p>
 * 实现细节：
 * 1. 触发入口/调用链：由 PsychologicalAssessmentService.assess() 返回，经 AgentContext.assessment
 *    流转到 ChatService.saveReport()，最终进入 PsychologicalReport 与 ToolOrchestrationService 工具链。
 * 2. 字段语义：emotion 为情绪标签（EmotionLabel：NORMAL/ANXIETY/DEPRESSED/HIGH_RISK）；
 *    emotionScore 为情绪分数（0.0~4.0，越高风险越大）；risk 为风险等级（RiskLevel：LOW/MEDIUM/HIGH）；
 *    confidence 为置信度（0.0~1.0）；summary 为一句话评估结论。
 * 3. 边界与错误处理：record 天然不可变，字段语义由 EmotionLabel/RiskLevel 枚举保证；
 *    该对象不进入学生端 SSE 事件（ChatStreamEvent 不含评估字段），仅服务端内部使用。
 */
public record PsychologyAssessment(
        EmotionLabel emotion,
        double emotionScore,
        RiskLevel risk,
        double confidence,
        String summary
) {
}
