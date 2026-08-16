package com.peeragent.agent.domain;

import com.peeragent.agent.service.agent.AgentName;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Lob;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 【AgentRunTrace Agent 运行轨迹实体】
 * 功能定位：映射一轮学生输入触发的 Agent loop 运行轨迹表 agent_run_traces，记录概要信息与逐步动作。
 * 实现细节：
 * 1. 表名 agent_run_traces，建有三个索引：session_id、user_id、started_at；主键 id 自增；
 *    traceId 唯一且非空（长度 64），作为对外定位单次轨迹的标识。
 * 2. 关联：session（非空懒加载外键 session_id）、user（非空懒加载外键 user_id）、
 *    triggerMessage（可空懒加载外键 trigger_message_id，触发本轮的消息）。
 * 3. 概要字段：input（大文本，学生输入）、intent（IntentType 字符串，可空）、riskLevel（RiskLevel 字符串，
 *    默认 LOW）、memoryBrief（大文本记忆摘要，可空）、knowledgeQuery（检索 query，长度 500，可空）、
 *    responsePlan（大文本回复计划，可空）、responseAgent（最终回复 Agent，AgentName 字符串，长度 40，可空）、
 *    stepCount（步数）、startedAt（开始时间，不可更新）、completedAt（完成时间）。
 * 4. steps 为一对多级联集合（CascadeType.ALL + orphanRemoval，按 stepNumber 升序），由 addStep 双向维护；
 *    每步记录 AgentName + AgentAction + observation。
 * 5. 使用方：AgentRunTraceService 每轮 loop 落库；管理员按 traceId 查详情、按会话 publicId 查轨迹列表、
 *    后台最新 100 条轨迹总览。
 * 6. 边界：每轮输入一条 trace；steps 随 trace 级联增删，勿脱离 trace 单独保存。
 */
@Entity
@Table(
        name = "agent_run_traces",
        indexes = {
                @Index(name = "idx_agent_run_trace_session", columnList = "session_id"),
                @Index(name = "idx_agent_run_trace_user", columnList = "user_id"),
                @Index(name = "idx_agent_run_trace_started_at", columnList = "started_at")
        }
)
/**
 * 一轮学生输入触发的 Agent loop 运行轨迹。
 *
 * <p>概要字段便于管理员快速定位，steps 记录每个专家 Agent 的动作与观察结果。</p>
 */
public class AgentRunTrace {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 轨迹唯一标识（对外定位用），唯一且非空。 */
    @Column(nullable = false, unique = true, length = 64)
    private String traceId;

    /** 触发轨迹的会话，非空懒加载引用，外键 session_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id")
    private ChatSession session;

    /** 触发轨迹的学生账号，非空懒加载引用，外键 user_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private UserAccount user;

    /** 触发本轮 Agent loop 的消息，可空，外键 trigger_message_id。 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "trigger_message_id")
    private ChatMessage triggerMessage;

    /** 学生本轮输入原文，大文本。 */
    @Lob
    @Column(nullable = false)
    private String input;

    /** 路由判定的业务意图（CHAT/CONSULT/RISK），字符串存列，可空。 */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private IntentType intent;

    /** 后台评估的风险等级，默认 LOW。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RiskLevel riskLevel = RiskLevel.LOW;

    /** 记忆摘要（MemoryAgent 召回的用户画像概要），大文本，可空。 */
    @Lob
    private String memoryBrief;

    /** 知识检索 query（KnowledgeAgent 改写后的检索词），长度 500，可空。 */
    @Column(length = 500)
    private String knowledgeQuery;

    /** 回复计划（CompanionAgent/CounselorAgent 生成的策略），大文本，可空。 */
    @Lob
    private String responsePlan;

    /** 最终承担回复的 Agent（AgentName 枚举），字符串存列，长度 40，可空。 */
    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    private AgentName responseAgent;

    /** 实际执行的步数。 */
    @Column(nullable = false)
    private int stepCount;

    /** 开始时间，不可更新。 */
    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    /** 完成时间。 */
    @Column(nullable = false)
    private Instant completedAt;

    /** 逐步运行记录，级联持久化与删除，按 stepNumber 升序。 */
    @OneToMany(mappedBy = "trace", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("stepNumber ASC")
    private List<AgentRunTraceStep> steps = new ArrayList<>();

    public Long getId() {
        return id;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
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

    public ChatMessage getTriggerMessage() {
        return triggerMessage;
    }

    public void setTriggerMessage(ChatMessage triggerMessage) {
        this.triggerMessage = triggerMessage;
    }

    public String getInput() {
        return input;
    }

    public void setInput(String input) {
        this.input = input;
    }

    public IntentType getIntent() {
        return intent;
    }

    public void setIntent(IntentType intent) {
        this.intent = intent;
    }

    public RiskLevel getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(RiskLevel riskLevel) {
        this.riskLevel = riskLevel;
    }

    public String getMemoryBrief() {
        return memoryBrief;
    }

    public void setMemoryBrief(String memoryBrief) {
        this.memoryBrief = memoryBrief;
    }

    public String getKnowledgeQuery() {
        return knowledgeQuery;
    }

    public void setKnowledgeQuery(String knowledgeQuery) {
        this.knowledgeQuery = knowledgeQuery;
    }

    public String getResponsePlan() {
        return responsePlan;
    }

    public void setResponsePlan(String responsePlan) {
        this.responsePlan = responsePlan;
    }

    public AgentName getResponseAgent() {
        return responseAgent;
    }

    public void setResponseAgent(AgentName responseAgent) {
        this.responseAgent = responseAgent;
    }

    public int getStepCount() {
        return stepCount;
    }

    public void setStepCount(int stepCount) {
        this.stepCount = stepCount;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public List<AgentRunTraceStep> getSteps() {
        return List.copyOf(steps);
    }

    public void addStep(AgentRunTraceStep step) {
        steps.add(step);
        step.setTrace(this);
    }
}
