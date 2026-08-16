package com.peeragent.agent.service;

import com.peeragent.agent.domain.AgentRunTrace;
import com.peeragent.agent.domain.AgentRunTraceStep;
import com.peeragent.agent.domain.ChatMessage;
import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.dto.AgentRunTraceResponse;
import com.peeragent.agent.dto.AgentRunTraceSummaryResponse;
import com.peeragent.agent.repository.AgentRunTraceRepository;
import com.peeragent.agent.service.agent.AgentRunResult;
import com.peeragent.agent.service.agent.AgentStep;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
/**
 * 【Agent 运行轨迹落库与查询服务实现】
 * 功能定位：记录每轮学生输入触发的 Agent loop 运行轨迹（AgentRunTrace），并为管理员后台提供轨迹查询。
 * <p>写入端由 ChatService 在每轮 Agent loop 完成后调用；查询端供管理员后台与会话详情使用。</p>
 * 实现细节：
 * 1. 触发入口/调用链：
 *    - 写入：ChatService.prepare() 在 agentRuntimeService.run() 返回 AgentRunResult 后调用 saveRun(...)；
 *    - 查询：AdminController 通过 latestTraces() / trace(traceId) 查询；ReportService.conversation()
 *      通过 tracesForSession(sessionId) 读取会话轨迹一并返回。
 * 2. 核心处理步骤：
 *    (1) saveRun：生成 traceId（UUID 去横线）→ 快照 AgentRunResult 的 intent/riskLevel（null 视为 LOW）/
 *        memoryBrief/knowledgeQuery/responsePlan/responseAgent/stepCount 及 startedAt/completedAt →
 *        把 AgentStep 列表逐个转换为 AgentRunTraceStep（stepNumber/agent/action/observation/createdAt）
 *        级联挂到 trace 上 → agentRunTraceRepository.save 整体落库；
 *    (2) 查询方法统一用 isStudentUser 过滤，仅暴露学生会话/学生的轨迹。
 * 3. 数据流转：入参 (user, session, triggerMessage, input, AgentRunResult, startedAt, completedAt) →
 *    AgentRunTrace 实体（含 AgentRunTraceStep 明细）→ 出参 AgentRunTraceSummaryResponse（列表）
 *    / AgentRunTraceResponse（详情）。
 * 4. 边界与错误处理：saveRun 在 @Transactional 中整体落库，steps 级联保存；
 *    trace(traceId) 对不存在的轨迹或非学生轨迹统一返回 ResponseStatusException(NOT_FOUND)，
 *    避免后台数据越权展示。
 */
public class AgentRunTraceService {

    private static final String ROLE_ADMIN = "ROLE_ADMIN";

    private final AgentRunTraceRepository agentRunTraceRepository;

    public AgentRunTraceService(AgentRunTraceRepository agentRunTraceRepository) {
        this.agentRunTraceRepository = agentRunTraceRepository;
    }

    /**
     * 保存一轮 Agent loop 的运行轨迹：生成 traceId 并快照 AgentRunResult 的全部决策字段
     * （意图/风险/记忆摘要/检索 query/回复策略/回复 Agent/步数/起止时间），同时把 AgentStep
     * 列表转换为 AgentRunTraceStep 明细级联落库。整体在单个事务中提交。
     */
    @Transactional
    public AgentRunTrace saveRun(
            UserAccount user,
            ChatSession session,
            ChatMessage triggerMessage,
            String input,
            AgentRunResult agentRun,
            Instant startedAt,
            Instant completedAt
    ) {
        AgentRunTrace trace = new AgentRunTrace();
        trace.setTraceId(UUID.randomUUID().toString().replace("-", ""));
        trace.setUser(user);
        trace.setSession(session);
        trace.setTriggerMessage(triggerMessage);
        trace.setInput(input);
        trace.setIntent(agentRun.intent());
        trace.setRiskLevel(agentRun.riskLevel() == null ? RiskLevel.LOW : agentRun.riskLevel());
        trace.setMemoryBrief(agentRun.memoryBrief());
        trace.setKnowledgeQuery(agentRun.knowledgeQuery());
        trace.setResponsePlan(agentRun.responsePlan());
        trace.setResponseAgent(agentRun.responseAgent());
        trace.setStepCount(agentRun.steps().size());
        trace.setStartedAt(startedAt);
        trace.setCompletedAt(completedAt);
        agentRun.steps().forEach(step -> trace.addStep(toEntity(step)));
        return agentRunTraceRepository.save(trace);
    }

    /**
     * 管理员「最新轨迹」：取最近 100 条轨迹（开始时间倒序），仅保留学生轨迹，转摘要 DTO。
     */
    @Transactional(readOnly = true)
    public List<AgentRunTraceSummaryResponse> latestTraces() {
        return agentRunTraceRepository.findTop100ByOrderByStartedAtDesc().stream()
                .filter(trace -> isStudentUser(trace.getUser()))
                .map(AgentRunTraceSummaryResponse::from)
                .toList();
    }

    /**
     * 按会话 publicId 查询轨迹（开始时间正序），仅保留学生轨迹；供 ReportService.conversation()
     * 组装会话详情时使用。
     */
    @Transactional(readOnly = true)
    public List<AgentRunTraceResponse> tracesForSession(String sessionId) {
        return agentRunTraceRepository.findBySession_PublicIdOrderByStartedAtAsc(sessionId).stream()
                .filter(trace -> isStudentUser(trace.getUser()))
                .map(AgentRunTraceResponse::from)
                .toList();
    }

    /**
     * 按 traceId 查询轨迹详情：不存在或非学生轨迹统一返回 NOT_FOUND，避免后台数据越权展示。
     */
    @Transactional(readOnly = true)
    public AgentRunTraceResponse trace(String traceId) {
        AgentRunTrace trace = agentRunTraceRepository.findByTraceId(traceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run trace not found"));
        if (!isStudentUser(trace.getUser())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Run trace not found");
        }
        return AgentRunTraceResponse.from(trace);
    }

    /**
     * 把 Agent loop 的 AgentStep 运行时对象转换为可持久化的 AgentRunTraceStep 实体；
     * observation 为 null 时落空串。
     */
    private static AgentRunTraceStep toEntity(AgentStep step) {
        AgentRunTraceStep entity = new AgentRunTraceStep();
        entity.setStepNumber(step.step());
        entity.setAgent(step.agent());
        entity.setAction(step.action());
        entity.setObservation(step.observation() == null ? "" : step.observation());
        entity.setCreatedAt(step.createdAt());
        return entity;
    }

    /**
     * 用户是否为学生：用户非空且角色列表中不含 ROLE_ADMIN。
     */
    private static boolean isStudentUser(UserAccount user) {
        return user != null && !user.getRoles().contains(ROLE_ADMIN);
    }
}
