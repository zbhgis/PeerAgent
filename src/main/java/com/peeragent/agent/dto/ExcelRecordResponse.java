package com.peeragent.agent.dto;

import com.peeragent.agent.domain.EmotionLabel;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.PsychologicalReport;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.domain.ToolStatus;
import java.time.Instant;

/**
 * 【Excel 写入记录响应 DTO】
 * 功能定位：管理员后台 Excel 写入数据响应，记录已进入 Excel 写入链路的高危报告明细。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/admin/excel-records 的列表元素。
 * 2. 与 ReportResponse 的区别：额外包含 content（报告原始内容），excelStatus 表示该条记录的 Excel 写入状态。
 * 3. 组装：from(PsychologicalReport) 扁平化关联字段，sessionId 取 session.publicId（可为 null）。
 * 4. 消费方：管理员后台 Excel 记录列表，核对哪些高危报告已写入 Excel。
 */
public record ExcelRecordResponse(
        /** 关联报告主键 id */
        Long reportId,
        /** 学生用户 id */
        Long userId,
        /** 学生用户名 */
        String username,
        /** 触发报告的会话公开 id，会话缺失时为 null */
        String sessionId,
        /** 路由意图：CHAT / CONSULT / RISK */
        IntentType intent,
        /** 后台情绪标签 */
        EmotionLabel emotion,
        /** 情绪评估分数 */
        double emotionScore,
        /** 风险等级：LOW / MEDIUM / HIGH */
        RiskLevel riskLevel,
        /** 评估置信度 */
        double confidence,
        /** 后台评估摘要 */
        String summary,
        /** 报告原始内容（区别于摘要） */
        String content,
        /** 该记录对应的 Excel 写入状态 */
        ToolStatus excelStatus,
        /** 报告创建时间 */
        Instant createdAt
) {
    public static ExcelRecordResponse from(PsychologicalReport report) {
        return new ExcelRecordResponse(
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
                report.getContent(),
                report.getExcelStatus(),
                report.getCreatedAt());
    }
}
