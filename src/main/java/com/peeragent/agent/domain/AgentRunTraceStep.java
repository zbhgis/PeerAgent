package com.peeragent.agent.domain;

import com.peeragent.agent.service.agent.AgentAction;
import com.peeragent.agent.service.agent.AgentName;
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
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 【AgentRunTraceStep Agent 运行轨迹步骤实体】
 * 功能定位：映射 Agent loop 单步运行记录表 agent_run_trace_steps，记录每个专家 Agent 的动作与观察结果。
 * 实现细节：
 * 1. 表名 agent_run_trace_steps，建有索引 idx_agent_run_trace_step_trace（trace_id + step_number 联合）；主键 id 自增。
 * 2. trace 为非空懒加载外键（trace_id），指向所属 AgentRunTrace；stepNumber 为轨迹内步序号（从 1 开始递增）。
 * 3. agent 为执行 Agent（AgentName 枚举：MEMORY_AGENT/SUPERVISOR_AGENT/KNOWLEDGE_AGENT/
 *    RISK_GUARDIAN_AGENT/COMPANION_AGENT/COUNSELOR_AGENT，字符串存列，长度 40）；
 *    action 为动作（AgentAction 枚举：READ_MEMORY/ROUTE_INTENT/RETRIEVE_KNOWLEDGE/ASSESS_RISK/PLAN_RESPONSE）。
 * 4. observation 为大文本观察结果（该步执行后的结论/中间产物）；createdAt 创建时间（不可更新）。
 * 5. 使用方：AgentRunTraceService 记录每一步；管理员按 trace 查看逐步轨迹，用于调试与可视化；
 *    步骤随 trace 级联保存（AgentRunTrace 侧 CascadeType.ALL + orphanRemoval）。
 * 6. 边界：stepNumber 唯一性由 (trace_id, step_number) 联合索引约束，须在保存前保证递增不重复。
 */
@Entity
@Table(
        name = "agent_run_trace_steps",
        indexes = @Index(name = "idx_agent_run_trace_step_trace", columnList = "trace_id, step_number")
)
/**
 * Agent loop 中的单步运行记录。
 */
public class AgentRunTraceStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属运行轨迹，非空懒加载引用，外键 trace_id。 */
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "trace_id")
    private AgentRunTrace trace;

    /** 轨迹内步序号，从 1 开始递增，与 trace_id 构成联合索引。 */
    @Column(name = "step_number", nullable = false)
    private int stepNumber;

    /** 执行本步的 Agent 名称（AgentName 枚举），字符串存列，长度 40。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private AgentName agent;

    /** 本步执行的动作（AgentAction 枚举），字符串存列，长度 40。 */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private AgentAction action;

    /** 观察结果（本步结论/中间产物），大文本。 */
    @Lob
    @Column(nullable = false)
    private String observation;

    /** 本步创建时间，不可更新。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public Long getId() {
        return id;
    }

    public AgentRunTrace getTrace() {
        return trace;
    }

    public void setTrace(AgentRunTrace trace) {
        this.trace = trace;
    }

    public int getStepNumber() {
        return stepNumber;
    }

    public void setStepNumber(int stepNumber) {
        this.stepNumber = stepNumber;
    }

    public AgentName getAgent() {
        return agent;
    }

    public void setAgent(AgentName agent) {
        this.agent = agent;
    }

    public AgentAction getAction() {
        return action;
    }

    public void setAction(AgentAction action) {
        this.action = action;
    }

    public String getObservation() {
        return observation;
    }

    public void setObservation(String observation) {
        this.observation = observation;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
