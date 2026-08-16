package com.peeragent.agent.dto;

import com.peeragent.agent.domain.AlertRecord;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.domain.ToolStatus;
import java.time.Instant;

/**
 * 【邮件/预警记录响应 DTO】
 * 功能定位：管理员后台邮件/预警记录响应。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/admin/alerts 的列表元素。
 * 2. 字段语义：recipient 为预警接收人；status 为投递状态；errorMessage 记录投递失败原因；attempts 为已尝试次数。
 * 3. 组装：from(AlertRecord) 从关联 report 扁平化学生、风险与会话信息。
 * 4. 消费方：管理员后台预警记录列表，排查高风险预警是否成功送达。
 */
public record AlertRecordResponse(
        /** 预警记录主键 id */
        Long id,
        /** 关联报告主键 id */
        Long reportId,
        /** 学生用户 id */
        Long userId,
        /** 学生用户名 */
        String username,
        /** 触发预警的会话公开 id，会话缺失时为 null */
        String sessionId,
        /** 风险等级：LOW / MEDIUM / HIGH */
        RiskLevel riskLevel,
        /** 报告评估摘要 */
        String summary,
        /** 预警接收人（邮箱等） */
        String recipient,
        /** 投递状态：PENDING / SUCCESS / FAILED / SKIPPED */
        ToolStatus status,
        /** 投递失败原因，成功时为 null */
        String errorMessage,
        /** 已尝试投递次数 */
        int attempts,
        /** 记录创建时间 */
        Instant createdAt,
        /** 记录最后更新时间 */
        Instant updatedAt
) {
    public static AlertRecordResponse from(AlertRecord alert) {
        var report = alert.getReport();
        return new AlertRecordResponse(
                alert.getId(),
                report.getId(),
                report.getUser().getId(),
                report.getUser().getUsername(),
                report.getSession() == null ? null : report.getSession().getPublicId(),
                report.getRiskLevel(),
                report.getSummary(),
                alert.getRecipient(),
                alert.getStatus(),
                alert.getErrorMessage(),
                alert.getAttempts(),
                alert.getCreatedAt(),
                alert.getUpdatedAt());
    }
}
