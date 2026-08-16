package com.peeragent.agent.domain;

/**
 * 【ToolStatus 外部工具执行状态枚举】
 * 功能定位：记录 Excel 写入、邮件通知等外部工具的执行状态。
 * 实现细节：
 * 1. 四种取值：PENDING（待执行）、SUCCESS（成功）、FAILED（失败）、SKIPPED（跳过，如低风险不发送邮件）。
 * 2. 使用方：PsychologicalReport.excelStatus / emailStatus、AlertRecord.status 均以字符串存列（长度 20）。
 * 3. 与高风险链路配合：写入报告 -> 写入 Excel（excelStatus）-> Excel 成功后发预警（emailStatus/AlertRecord）-> 更新状态。
 */
/**
 * Excel 写入、邮件通知等外部工具的执行状态。
 */
public enum ToolStatus {
    /** 待执行。 */
    PENDING,
    /** 执行成功。 */
    SUCCESS,
    /** 执行失败，错误信息记录在对应 toolError / errorMessage 字段。 */
    FAILED,
    /** 跳过执行（如低风险不发送邮件预警）。 */
    SKIPPED
}
