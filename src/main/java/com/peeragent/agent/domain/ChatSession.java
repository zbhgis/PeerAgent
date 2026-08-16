package com.peeragent.agent.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 【ChatSession 会话实体】
 * 功能定位：映射会话表 chat_sessions，承载学生与智能体之间一次连续对话的元信息。
 * 实现细节：
 * 1. 表名 chat_sessions；主键 id 自增。publicId 唯一且非空（长度 64），暴露给前端使用，
 *    数据库自增 id 只在服务端内部关联。
 * 2. user 多对一关联所属学生账号（懒加载、非空，外键 user_id），同一学生可拥有多个会话。
 * 3. title 为会话标题，默认 "New conversation"；createdAt 创建时间（不可更新）；
 *    updatedAt 最近活跃时间，新增消息时通过 touch() 刷新，供后台列表按最近活跃排序。
 * 4. 被 ChatMessage（session）、PsychologicalReport（session）、UserMemoryItem（sourceSession）、
 *    AgentRunTrace（session）等多处多对一引用。
 * 5. 边界：前端只接触 publicId；查询必须用 findByPublicIdAndUser_Id 校验会话归属，防止越权访问他人会话。
 */
@Entity
@Table(name = "chat_sessions")
/**
 * 一次连续对话会话。
 *
 * <p>publicId 暴露给前端使用，数据库自增 id 只在服务端内部关联。</p>
 */
public class ChatSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 对外暴露的会话标识，前端用它寻址会话，唯一且非空。 */
    @Column(nullable = false, unique = true, length = 64)
    private String publicId;

    /** 会话所属学生账号，懒加载非空引用，外键 user_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    /** 会话标题，默认 "New conversation"。 */
    @Column(nullable = false, length = 120)
    private String title = "New conversation";

    /** 创建时间，不可更新。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    /** 最近活跃时间，addMessage 时由 touch() 刷新，后台按此排序。 */
    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public void setPublicId(String publicId) {
        this.publicId = publicId;
    }

    public UserAccount getUser() {
        return user;
    }

    public void setUser(UserAccount user) {
        this.user = user;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void touch() {
        // 每次新增消息时更新时间，后台列表可以按最近活跃排序。
        this.updatedAt = Instant.now();
    }
}
