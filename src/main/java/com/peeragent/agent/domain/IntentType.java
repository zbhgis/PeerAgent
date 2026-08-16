package com.peeragent.agent.domain;

/**
 * 【IntentType 业务意图枚举】
 * 功能定位：识别用户输入的业务意图，决定走普通陪伴还是心理支持链路。
 * 实现细节：
 * 1. 三种取值：CHAT（闲聊/普通对话）、CONSULT（心理咨询）、RISK（风险信号）。
 * 2. 路由规则：CHAT 不查知识库、不进报告链路；CONSULT/RISK 才进入心理支持、RAG 检索与报告链路。
 * 3. 使用方：SupervisorAgent 调用模型判定，写入 PsychologicalReport.intent 与 AgentRunTrace.intent（字符串存列）。
 */
/**
 * 用户输入的业务意图。
 *
 * <p>CHAT 走普通对话，CONSULT/RISK 才进入心理支持、RAG 和报告链路。</p>
 */
public enum IntentType {
    /** 普通对话/闲聊，不触发 RAG 与报告。 */
    CHAT,
    /** 心理咨询类输入，进入支持链路与报告。 */
    CONSULT,
    /** 风险信号，进入风险评估与预警链路。 */
    RISK
}
