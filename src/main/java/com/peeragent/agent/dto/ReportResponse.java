package com.peeragent.agent.dto;

import com.peeragent.agent.domain.EmotionLabel;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.PsychologicalReport;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.domain.ToolStatus;
import java.time.Instant;

/**
 * 【后台心理报告列表响应 DTO】
 * 功能定位：后台心理报告列表响应，供管理员大屏与学生本人报告列表展示。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/admin/reports（管理员全局）与 GET /api/reports/me（当前用户）的列表元素。
 * 2. 字段语义：intent/emotion/emotionScore/riskLevel/confidence 为后台心理状态评估结果（仅后台使用，学生端不展示）；
 *    excelStatus/emailStatus 为高危工具链（Excel 写入/邮件预警）执行状态；summary 为评估摘要。
 * 3. 组装：from(PsychologicalReport) 扁平化关联字段，sessionId 取 session.publicId（session 可为 null 时为 null）。
 * 4. 消费方：管理员后台统计大屏与报告列表；学生端不展示评估字段。
 */
public record ReportResponse(
        /** 报告主键 id */
        Long id,
        /** 学生用户 id */
        Long userId,
        /** 学生用户名 */
        String username,
        /** 触发报告的会话公开 id，会话缺失时为 null */
        String sessionId,
        /** 路由意图：CHAT / CONSULT / RISK */
        IntentType intent,
        /** 后台情绪标签：NORMAL / ANXIETY / DEPRESSED / HIGH_RISK */
        EmotionLabel emotion,
        /** 情绪评估分数 */
        double emotionScore,
        /** 风险等级：LOW / MEDIUM / HIGH */
        RiskLevel riskLevel,
        /** 评估置信度 */
        double confidence,
        /** 后台评估摘要 */
        String summary,
        /** Excel 写入工具执行状态：PENDING / SUCCESS / FAILED / SKIPPED */
        ToolStatus excelStatus,
        /** 邮件/预警工具执行状态 */
        ToolStatus emailStatus,
        /** 报告创建时间 */
        Instant createdAt
) {
    public static ReportResponse from(PsychologicalReport report) {
        return new ReportResponse(
                report.getId(),
                report.getUser().getId(),
                report.getUser().getUsername(),
                report.getSession() == null ? null : report.getSession().getPublicId(),
                report.getIntent(),
                report.getEmotion(),
                report.getEmotionScore(),
                report.getRiskLevel(),
                report.getConfidence(),
                report.getSummary(),
                report.getExcelStatus(),
                report.getEmailStatus(),
                report.getCreatedAt());
    }
}
