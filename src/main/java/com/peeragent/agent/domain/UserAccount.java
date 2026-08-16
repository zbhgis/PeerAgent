package com.peeragent.agent.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * 【UserAccount 用户账号实体】
 * 功能定位：映射系统账号表 user_accounts，区分学生账号（聊天）与管理员账号（后台查看、工具状态、知识库维护）。
 * 实现细节：
 * 1. 表名 user_accounts；主键 id 自增（IDENTITY）。username 唯一且非空（登录标识），password 非空（BCrypt 密文）。
 * 2. roles 为角色集合 Set&lt;String&gt;（ROLE_ADMIN/ROLE_USER），经 @ElementCollection 落入关联表
 *    user_account_roles（user_id + role 两列），EAGER 随账号加载；由 DataInitializer 播种演示账号
 *    （admin/admin123 含 ROLE_ADMIN，student/student123 仅 ROLE_USER）。
 * 3. displayName 为展示名；enabled 控制账号是否可登录；createdAt 创建时间（updatable=false 不可更新）。
 * 4. 使用方：SecurityConfig 登录认证（按 username 加载、BCrypt 比对）、ReportService / AgentRunTraceService
 *    （用 roles 是否含 ROLE_ADMIN 判定学生身份）、ChatController（管理员标识）。
 * 5. 边界：password 永远存 BCrypt 密文而非明文；roles 集合元素列显式声明非空，勿向集合写入空值。
 */
@Entity
@Table(name = "user_accounts")
/**
 * 系统账号。
 *
 * <p>学生账号用于聊天，管理员账号用于查看后台记录、工具状态和知识库维护。</p>
 */
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 登录名，唯一且非空，认证时按它加载账号。 */
    @Column(nullable = false, unique = true, length = 80)
    private String username;

    /** 登录密码，BCrypt 加密后存储，永不保存明文。 */
    @Column(nullable = false)
    private String password;

    /** 展示名称，聊天界面与后台列表可见。 */
    @Column(nullable = false, length = 120)
    private String displayName;

    /** 角色集合（ROLE_ADMIN / ROLE_USER），映射到独立关联表 user_account_roles。 */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_account_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role", nullable = false)
    private Set<String> roles = new HashSet<>();

    /** 账号是否启用，默认 true；停用后应拒绝登录。 */
    @Column(nullable = false)
    private boolean enabled = true;

    /**
     * 【模型提供方切换字段】
     * 用户当前选择的模型提供方：ollama（本地）或 openai（在线），默认本地。
     * 实现细节：新账号创建时默认 "ollama"；存量行因 ddl-auto=update 加列时可能为 null，
     * 业务层（ModelProviderService）统一按 "ollama" 兜底，故列保持可空以避免升级时
     * 对已有行加 NOT NULL 列失败。
     */
    @Column(length = 20)
    private String modelProvider = "ollama";

    /** 账号创建时间，创建后不可修改。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public Set<String> getRoles() {
        return roles;
    }

    public void setRoles(Set<String> roles) {
        this.roles = roles;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** 用户当前选择的模型提供方（ollama/openai），默认 ollama。 */
    public String getModelProvider() {
        return modelProvider;
    }

    public void setModelProvider(String modelProvider) {
        this.modelProvider = modelProvider;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
