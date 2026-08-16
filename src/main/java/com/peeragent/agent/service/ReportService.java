package com.peeragent.agent.service;

import com.peeragent.agent.domain.ChatMessage;
import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.domain.PsychologicalReport;
import com.peeragent.agent.domain.ToolStatus;
import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.dto.AlertRecordResponse;
import com.peeragent.agent.dto.AgentRunTraceResponse;
import com.peeragent.agent.dto.ConversationResponse;
import com.peeragent.agent.dto.ExcelRecordResponse;
import com.peeragent.agent.repository.AlertRecordRepository;
import com.peeragent.agent.repository.ChatMessageRepository;
import com.peeragent.agent.repository.ChatSessionRepository;
import com.peeragent.agent.repository.PsychologicalReportRepository;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
/**
 * 【管理员后台数据查询服务实现】
 * 功能定位：封装心理报告列表、Excel 写入记录、预警记录与完整会话读取的管理员查询逻辑。
 * <p>封装报告列表、Excel 写入记录、预警记录和完整会话读取逻辑。</p>
 * 实现细节：
 * 1. 触发入口/调用链：由 AdminController（如 /api/admin/reports、/api/admin/excel-records、
 *    /api/admin/alert-records、/api/admin/conversations/{sessionId}）调用；会话读取会委托
 *    AgentRunTraceService.tracesForSession() 一并返回 Agent 运行轨迹。
 * 2. 核心处理步骤：
 *    (1) myReports(userId)：学生端查看自己的心理报告（Top50 按创建时间倒序，无学生身份过滤，因为按 userId 查询）；
 *    (2) latestReports / excelRecords / alertRecords：管理员后台查询，统一用 isStudentReport 过滤，
 *        避免管理员测试消息混入统计大屏；
 *    (3) conversation(sessionId)：按 publicId 查会话 → 校验为学生账号 → 查会话消息（时间正序）
 *        + Agent 运行轨迹，组装 ConversationResponse 返回。
 * 3. 数据流转：入参（userId / sessionId）→ 各 Repository 查询（psychologicalReportRepository、
 *    alertRecordRepository、chatMessageRepository、agentRunTraceService）→ 出参 PsychologicalReport 列表
 *    或 DTO（ExcelRecordResponse / AlertRecordResponse / ConversationResponse）。
 * 4. 边界与错误处理：所有查询方法均为 @Transactional(readOnly = true) 只读事务；
 *    会话不存在或非学生会话统一按 NOT_FOUND 处理（ResponseStatusException），减少后台数据误展示；
 *    isStudentUser 用 user.getRoles() 是否包含 ROLE_ADMIN 判定学生身份。
 */
public class ReportService {

    private static final String ROLE_ADMIN = "ROLE_ADMIN";

    private final PsychologicalReportRepository psychologicalReportRepository;
    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final AlertRecordRepository alertRecordRepository;
    private final AgentRunTraceService agentRunTraceService;

    public ReportService(
            PsychologicalReportRepository psychologicalReportRepository,
            ChatSessionRepository chatSessionRepository,
            ChatMessageRepository chatMessageRepository,
            AlertRecordRepository alertRecordRepository,
            AgentRunTraceService agentRunTraceService
    ) {
        this.psychologicalReportRepository = psychologicalReportRepository;
        this.chatSessionRepository = chatSessionRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.alertRecordRepository = alertRecordRepository;
        this.agentRunTraceService = agentRunTraceService;
    }

    /**
     * 学生端「我的报告」：按 userId 查询最近 50 条心理报告（创建时间倒序）。
     */
    @Transactional(readOnly = true)
    public List<PsychologicalReport> myReports(Long userId) {
        return psychologicalReportRepository.findTop50ByUser_IdOrderByCreatedAtDesc(userId);
    }

    /**
     * 管理员「最新报告」：取最近 100 条报告并按学生身份过滤，避免管理员测试消息混入统计大屏。
     */
    @Transactional(readOnly = true)
    public List<PsychologicalReport> latestReports() {
        // 管理员后台只展示学生对话产生的报告，避免管理员测试消息混入统计大屏。
        return psychologicalReportRepository.findTop100ByOrderByCreatedAtDesc().stream()
                .filter(ReportService::isStudentReport)
                .toList();
    }

    /**
     * 管理员「Excel 写入记录」：查询 Excel 状态为 SUCCESS 的最近 100 条报告并转 ExcelRecordResponse。
     */
    @Transactional(readOnly = true)
    public List<ExcelRecordResponse> excelRecords() {
        return psychologicalReportRepository
                .findTop100ByExcelStatusOrderByCreatedAtDesc(ToolStatus.SUCCESS)
                .stream()
                .filter(ReportService::isStudentReport)
                .map(ExcelRecordResponse::from)
                .toList();
    }

    /**
     * 管理员「预警记录」：查询最近 100 条预警（AlertRecord），仅保留学生报告对应的记录。
     */
    @Transactional(readOnly = true)
    public List<AlertRecordResponse> alertRecords() {
        return alertRecordRepository.findTop100ByOrderByCreatedAtDesc().stream()
                .filter(alertRecord -> isStudentReport(alertRecord.getReport()))
                .map(AlertRecordResponse::from)
                .toList();
    }

    /**
     * 管理员「会话详情」：按 publicId 查会话并校验为学生会话，随后读取该会话全部消息
     * （创建时间正序）与 Agent 运行轨迹，组装 ConversationResponse。非学生会话统一按
     * NOT_FOUND 处理，减少后台数据误展示。
     */
    @Transactional(readOnly = true)
    public ConversationResponse conversation(String sessionId) {
        ChatSession session = chatSessionRepository.findByPublicId(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Conversation not found"));
        // 管理员只能查看学生会话；非学生会话统一按不存在处理，减少后台数据误展示。
        if (!isStudentUser(session.getUser())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found");
        }
        List<ChatMessage> messages = chatMessageRepository.findBySession_PublicIdOrderByCreatedAtAsc(sessionId);
        List<AgentRunTraceResponse> runTraces = agentRunTraceService.tracesForSession(sessionId);
        return ConversationResponse.from(session, messages, runTraces);
    }

    /**
     * 报告是否属于学生：报告非空且其用户为学生账号。
     */
    private static boolean isStudentReport(PsychologicalReport report) {
        return report != null && isStudentUser(report.getUser());
    }

    /**
     * 用户是否为学生：用户非空且角色列表中不含 ROLE_ADMIN。
     */
    private static boolean isStudentUser(UserAccount user) {
        return user != null && !user.getRoles().contains(ROLE_ADMIN);
    }
}
