package com.peeragent.agent.repository;

import com.peeragent.agent.domain.AgentRunTrace;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【AgentRunTraceRepository Agent 运行轨迹数据访问接口】
 * 功能定位：对 agent_run_traces 表的 Spring Data JPA 仓库，服务管理员后台轨迹总览、会话轨迹与单条详情。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;AgentRunTrace, Long&gt;，主键类型 Long。
 * 2. findTop100ByOrderByStartedAtDesc：管理员后台最新 100 条运行轨迹总览（按开始时间倒序），
 *    @EntityGraph 预加载 user + session + triggerMessage，避免列表页 N+1。
 * 3. findBySession_PublicIdOrderByStartedAtAsc：按会话 publicId 读取该会话下每轮输入的 agent trace
 *    （时间正序），管理员查看完整会话时附带使用；EntityGraph 额外加载 steps 供逐步展示。
 * 4. findByTraceId：按唯一 traceId 读取单条轨迹详情，EntityGraph 加载 user/session/triggerMessage/steps。
 * 5. 边界：steps 为大文本观察记录，批量加载时注意体积；traceId 列唯一，可按其精确定位。
 */
/**
 * Agent run trace 数据访问接口。
 */
public interface AgentRunTraceRepository extends JpaRepository<AgentRunTrace, Long> {

    /** 管理员后台最新运行轨迹列表。 */
    @EntityGraph(attributePaths = {"user", "session", "triggerMessage"})
    List<AgentRunTrace> findTop100ByOrderByStartedAtDesc();

    /** 管理员查看完整会话时，附带读取该会话下每轮输入的 agent trace。 */
    @EntityGraph(attributePaths = {"user", "session", "triggerMessage", "steps"})
    List<AgentRunTrace> findBySession_PublicIdOrderByStartedAtAsc(String publicId);

    /** 管理员打开单条运行轨迹详情。 */
    @EntityGraph(attributePaths = {"user", "session", "triggerMessage", "steps"})
    Optional<AgentRunTrace> findByTraceId(String traceId);
}
