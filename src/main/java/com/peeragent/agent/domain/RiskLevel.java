package com.peeragent.agent.domain;

/**
 * 【RiskLevel 风险等级枚举】
 * 功能定位：后台心理状态评估的风险分级，驱动预警工具链与管理员统计。
 * 实现细节：
 * 1. 三级：LOW（低风险，常规记录）、MEDIUM（中风险，需关注）、HIGH（高风险，触发 Excel 写入与邮件/HTTP 预警）。
 * 2. PsychologicalReport.riskLevel 与 AgentRunTrace.riskLevel 均以字符串存列（长度 20）。
 * 3. 由 RiskGuardianAgent 结合模型评估与高风险词库硬兜底得出；学生端不展示该等级。
 */
/**
 * 后台风险等级，用于工具链判断和管理员统计。
 */
public enum RiskLevel {
    /** 低风险：常规对话，仅记录。 */
    LOW,
    /** 中风险：需要关注。 */
    MEDIUM,
    /** 高风险：进入预警链路（Excel + 邮件/HTTP MCP）。 */
    HIGH
}
