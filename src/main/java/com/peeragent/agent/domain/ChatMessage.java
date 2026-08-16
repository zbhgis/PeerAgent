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
 * 【ChatMessage 聊天消息实体】
 * 功能定位：映射消息表 chat_messages，保存会话中的学生输入、助手回复与系统消息。
 * 实现细节：
 * 1. 表名 chat_messages；主键 id 自增。session 与 user 均为非空懒加载外键（session_id / user_id）。
 * 2. role 为消息角色枚举（USER/ASSISTANT/SYSTEM），以字符串存列 role（长度 20），与模型上下文的 role 一一对应。
 * 3. content 用 @Lob 存大文本正文；createdAt 创建时间（不可更新）。
 * 4. 使用方：Service 层取最近 20 条构建模型上下文（findTop20BySession_IdOrderByCreatedAtDesc 后反转为时间正序），
 *    管理员按会话 publicId 读取完整会话回看（findBySession_PublicIdOrderByCreatedAtAsc）。
 * 5. 边界：content 为长文本，避免在统计/聚合查询中加载；消息只增不删，历史以本表为权威记录。
 */
@Entity
@Table(name = "chat_messages")
/**
 * 单条会话消息。
 *
 * <p>保存学生输入、助手回复和必要的系统消息，用于后续上下文构建和管理员完整会话回看。</p>
 */
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属会话，懒加载非空引用，外键 session_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id")
    private ChatSession session;

    /** 消息所属学生账号，懒加载非空引用，外键 user_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    /** 消息角色：USER（学生输入）/ ASSISTANT（助手回复）/ SYSTEM（系统消息），字符串存列。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MessageRole role;

    /** 消息正文，大文本。 */
    @Lob
    @Column(nullable = false)
    private String content;

    /** 发送时间，不可更新。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() {
        return id;
    }

    public ChatSession getSession() {
        return session;
    }

    public void setSession(ChatSession session) {
        this.session = session;
    }

    public UserAccount getUser() {
        return user;
    }

    public void setUser(UserAccount user) {
        this.user = user;
    }

    public MessageRole getRole() {
        return role;
    }

    public void setRole(MessageRole role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
