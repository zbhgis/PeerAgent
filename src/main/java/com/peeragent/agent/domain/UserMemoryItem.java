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
 * 【UserMemoryItem 用户画像记忆实体】
 * 功能定位：映射用户长期画像记忆表 user_memory_items，保存从对话中抽取的稳定偏好、沟通方式、支持需求等。
 * 实现细节：
 * 1. 表名 user_memory_items；主键 id 自增。user 非空懒加载外键（user_id）；sourceSession 可空外键
 *    （source_session_id），记录该条记忆最近一次来源会话。
 * 2. type 为记忆类型枚举（UserMemoryType，字符串存列，长度 40），默认 PREFERENCE；summary 为大文本摘要，
 *    evidence 为大文本证据（可空，记录支持该记忆的原文证据）。
 * 3. 时效字段：confidence 置信度（默认 0.7，refreshSeen 时取历史与新增置信度较大者）、createdAt（不可更新）、
 *    updatedAt（记忆内容更新时间）、lastSeenAt（最近一次在对话中被印证的时间）。
 * 4. 使用方：UserProfileMemoryService 维护；MySQL 保存可审计记录，Chroma 负责语义召回；原始完整对话仍以
 *    ChatMessage 为权威记录。查询场景 findTop12ByUser_IdOrderByUpdatedAtDesc 用于画像展示/记忆注入。
 * 5. 边界：evidence 可能为空；sourceSession 为可空关联；多次印证同一记忆走 refreshSeen 合并而不是新增重复行。
 */
@Entity
@Table(name = "user_memory_items")
/**
 * 用户长期画像记忆。
 *
 * <p>保存从对话中抽取出的稳定偏好、沟通方式、支持需求和可复用背景，
 * 原始完整对话仍由 ChatMessage 作为权威记录。</p>
 */
public class UserMemoryItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 记忆所属学生账号，非空懒加载引用，外键 user_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    /** 记忆最近一次来源会话，可空，外键 source_session_id。 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_session_id")
    private ChatSession sourceSession;

    /** 记忆类型：PREFERENCE / COMMUNICATION_STYLE / SUPPORT_NEED / PERSONAL_CONTEXT / WELLBEING_PATTERN。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private UserMemoryType type = UserMemoryType.PREFERENCE;

    /** 记忆摘要（画像内容），大文本。 */
    @Lob
    @Column(nullable = false)
    private String summary;

    /** 支撑该记忆的原文证据，大文本，可空。 */
    @Lob
    private String evidence;

    /** 置信度，默认 0.7；多次印证时取历史与新增的较大值。 */
    @Column(nullable = false)
    private double confidence = 0.7;

    /** 首次创建时间，不可更新。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    /** 内容最后更新时间（新增证据/置信度变化时刷新）。 */
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    /** 最近一次在对话中被印证的时间，用于记忆老化/排序。 */
    @Column(nullable = false)
    private Instant lastSeenAt = Instant.now();

    public Long getId() {
        return id;
    }

    public UserAccount getUser() {
        return user;
    }

    public void setUser(UserAccount user) {
        this.user = user;
    }

    public ChatSession getSourceSession() {
        return sourceSession;
    }

    public void setSourceSession(ChatSession sourceSession) {
        this.sourceSession = sourceSession;
    }

    public UserMemoryType getType() {
        return type;
    }

    public void setType(UserMemoryType type) {
        this.type = type;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public String getEvidence() {
        return evidence;
    }

    public void setEvidence(String evidence) {
        this.evidence = evidence;
    }

    public double getConfidence() {
        return confidence;
    }

    public void setConfidence(double confidence) {
        this.confidence = confidence;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public void refreshSeen(ChatSession session, String evidence, double confidence) {
        this.sourceSession = session;
        this.evidence = evidence;
        this.confidence = Math.max(this.confidence, confidence);
        this.updatedAt = Instant.now();
        this.lastSeenAt = Instant.now();
    }
}
