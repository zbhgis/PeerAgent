package com.peeragent.agent.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 【AlertRecord 预警发送记录实体】
 * 功能定位：映射高风险预警发送记录表 alert_records，跟踪每条预警对不同收件人的投递状态。
 * 实现细节：
 * 1. 表名 alert_records；主键 id 自增。report 为非空懒加载外键（report_id），一条心理报告可对应多条预警记录。
 * 2. recipient 为收件人地址（长度 240）；status 为发送状态（ToolStatus 枚举字符串，长度 20），默认 PENDING；
 *    errorMessage 为失败原因（长度 500，可空）；attempts 为已尝试次数。
 * 3. 时效字段：createdAt 创建时间（不可更新）；updatedAt 更新时间（setStatus/incrementAttempts 时刷新）。
 * 4. 使用方：高风险链路 Excel 成功后逐个收件人发送预警（邮件/HTTP MCP）；后台预警列表
 *    （findTop100ByOrderByCreatedAtDesc）需联表展示报告、学生账号与会话。
 * 5. 边界：每个收件人独立记录状态与重试次数；失败重试通过 incrementAttempts 累加并刷新 updatedAt。
 */
@Entity
@Table(name = "alert_records")
/**
 * 高风险预警发送记录。
 *
 * <p>一条心理报告可能对应多个收件人，每个收件人都有独立的发送状态、重试次数和错误信息。</p>
 */
public class AlertRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 关联的心理报告，非空懒加载引用，外键 report_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "report_id")
    private PsychologicalReport report;

    /** 收件人（邮件地址等），长度 240。 */
    @Column(nullable = false, length = 240)
    private String recipient;

    /** 发送状态：PENDING / SUCCESS / FAILED / SKIPPED，默认 PENDING。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ToolStatus status = ToolStatus.PENDING;

    /** 失败原因，长度 500，可空。 */
    @Column(length = 500)
    private String errorMessage;

    /** 已尝试发送次数。 */
    @Column(nullable = false)
    private int attempts;

    /** 创建时间，不可更新。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    /** 最近更新时间，状态变化或重试时刷新。 */
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() {
        return id;
    }

    public PsychologicalReport getReport() {
        return report;
    }

    public void setReport(PsychologicalReport report) {
        this.report = report;
    }

    public String getRecipient() {
        return recipient;
    }

    public void setRecipient(String recipient) {
        this.recipient = recipient;
    }

    public ToolStatus getStatus() {
        return status;
    }

    public void setStatus(ToolStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public int getAttempts() {
        return attempts;
    }

    public void incrementAttempts() {
        this.attempts++;
        this.updatedAt = Instant.now();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
