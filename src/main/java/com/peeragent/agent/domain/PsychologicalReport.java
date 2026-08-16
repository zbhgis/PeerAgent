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
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 【PsychologicalReport 心理状态报告实体】
 * 功能定位：映射后台心理状态报告表 psychological_reports，记录后台评估结果与工具执行状态（学生端不展示）。
 * 实现细节：
 * 1. 表名 psychological_reports；主键 id 自增。user 非空懒加载外键（user_id）；session 可空外键（session_id），
 *    为空表示不绑定具体会话的报告。
 * 2. 评估字段：content（@Lob 大文本）、intent（IntentType 枚举字符串）、emotion（EmotionLabel 枚举字符串）、
 *    emotionScore（情绪分数 double）、riskLevel（RiskLevel 枚举字符串）、confidence（置信度 double）、
 *    summary（摘要，长度 500）。
 * 3. 工具状态字段：excelStatus 默认 PENDING、emailStatus 默认 SKIPPED（ToolStatus 枚举字符串）、
 *    toolError（工具错误信息，长度 500）；高风险链路为 写入报告 -> 写入 Excel -> Excel 成功后发预警 -> 更新状态。
 * 4. 使用方：RiskGuardianAgent 后台评估落库、ReportService 高风险写 Excel/发预警、管理员后台报告列表
 *    （findTop100ByOrderByCreatedAtDesc）、Excel 写入记录页（findTop100ByExcelStatusOrderByCreatedAtDesc）。
 * 5. 边界：本表只服务后台，不参与学生端展示；创建时间 createdAt 不可更新。
 */
@Entity
@Table(name = "psychological_reports")
/**
 * 后台心理状态报告。
 *
 * <p>报告记录的是后台评估和工具执行状态，不会作为学生端展示内容。</p>
 */
public class PsychologicalReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 报告所属学生账号，非空懒加载引用，外键 user_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    /** 关联会话，可空；无会话的报告该字段为 null。 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id")
    private ChatSession session;

    /** 报告正文，大文本，后台评估的详细内容。 */
    @Lob
    @Column(nullable = false)
    private String content;

    /** 业务意图：CHAT / CONSULT / RISK，字符串存列。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private IntentType intent;

    /** 情绪标签：NORMAL / ANXIETY / DEPRESSED / HIGH_RISK，仅后台使用。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EmotionLabel emotion;

    /** 情绪分数，连续值，供后台统计。 */
    @Column(nullable = false)
    private double emotionScore;

    /** 风险等级：LOW / MEDIUM / HIGH，驱动工具链与管理员统计。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RiskLevel riskLevel;

    /** 评估置信度，0~1 之间的连续值。 */
    @Column(nullable = false)
    private double confidence;

    /** 摘要文本，便于后台列表快速浏览，长度上限 500。 */
    @Column(length = 500)
    private String summary;

    /** Excel 写入状态，默认 PENDING。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ToolStatus excelStatus = ToolStatus.PENDING;

    /** 邮件预警状态，默认 SKIPPED（低风险或未启用时不发送）。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ToolStatus emailStatus = ToolStatus.SKIPPED;

    /** 工具执行失败时的错误信息，长度上限 500。 */
    @Column(length = 500)
    private String toolError;

    /** 报告创建时间，不可更新。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() {
        return id;
    }

    public UserAccount getUser() {
        return user;
    }

    public void setUser(UserAccount user) {
        this.user = user;
    }

    public ChatSession getSession() {
        return session;
    }

    public void setSession(ChatSession session) {
        this.session = session;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public IntentType getIntent() {
        return intent;
    }

    public void setIntent(IntentType intent) {
        this.intent = intent;
    }

    public EmotionLabel getEmotion() {
        return emotion;
    }

    public void setEmotion(EmotionLabel emotion) {
        this.emotion = emotion;
    }

    public double getEmotionScore() {
        return emotionScore;
    }

    public void setEmotionScore(double emotionScore) {
        this.emotionScore = emotionScore;
    }

    public RiskLevel getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(RiskLevel riskLevel) {
        this.riskLevel = riskLevel;
    }

    public double getConfidence() {
        return confidence;
    }

    public void setConfidence(double confidence) {
        this.confidence = confidence;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public ToolStatus getExcelStatus() {
        return excelStatus;
    }

    public void setExcelStatus(ToolStatus excelStatus) {
        this.excelStatus = excelStatus;
    }

    public ToolStatus getEmailStatus() {
        return emailStatus;
    }

    public void setEmailStatus(ToolStatus emailStatus) {
        this.emailStatus = emailStatus;
    }

    public String getToolError() {
        return toolError;
    }

    public void setToolError(String toolError) {
        this.toolError = toolError;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
