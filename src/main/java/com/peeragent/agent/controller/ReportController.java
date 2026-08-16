package com.peeragent.agent.controller;

import com.peeragent.agent.dto.ConversationResponse;
import com.peeragent.agent.dto.AlertRecordResponse;
import com.peeragent.agent.dto.AgentRunTraceResponse;
import com.peeragent.agent.dto.AgentRunTraceSummaryResponse;
import com.peeragent.agent.dto.ExcelRecordResponse;
import com.peeragent.agent.dto.ReportResponse;
import com.peeragent.agent.security.CurrentUser;
import com.peeragent.agent.service.AgentRunTraceService;
import com.peeragent.agent.service.ReportService;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
/**
 * 【报告查询接口实现】
 * 功能定位：报告、Excel 记录、邮件/预警记录和完整会话查询接口。管理员后台的数据列表和详情弹窗主要由这些接口驱动。
 *
 * 实现细节：
 * 1. 端点与权限：GET /api/admin/reports、/api/admin/excel-records、/api/admin/alerts、/api/admin/conversations/**、
 *    /api/admin/run-traces 均仅 ROLE_ADMIN 可访问（SecurityConfig hasRole("ADMIN")）；
 *    GET /api/reports/me 按当前用户返回本人报告，但 /api/reports/** 前缀在现有安全配置中同样要求 ROLE_ADMIN，
 *    因此实际只有管理员能到达（注释以实际代码为准）。所有端点均为 GET，无需 CSRF。
 * 2. 请求→处理→响应链路：无请求体，路径参数 {sessionId}/{traceId} 定位记录 → ReportService / AgentRunTraceService
 *    查询 → DTO.from(...) 组装为列表或详情。
 * 3. 入参/出参：出参 ReportResponse（对话报告）、ExcelRecordResponse（Excel 写入记录）、AlertRecordResponse（预警记录）、
 *    ConversationResponse（含 messages 与 runTraces 的完整会话）、AgentRunTraceResponse / AgentRunTraceSummaryResponse（多 Agent 运行轨迹）。
 * 4. 与服务的衔接：ReportService 负责报告、Excel、预警、会话查询；AgentRunTraceService 负责运行轨迹；
 *    myReports 按当前用户 id 过滤，设计上实现学生数据隔离。
 * 5. 边界与错误处理：会话或轨迹不存在时由服务层返回空结果；学生按安全配置无法直接访问 /api/reports/** 与 /api/admin/**。
 */
public class ReportController {

    private final ReportService reportService;
    private final AgentRunTraceService agentRunTraceService;

    public ReportController(ReportService reportService, AgentRunTraceService agentRunTraceService) {
        this.reportService = reportService;
        this.agentRunTraceService = agentRunTraceService;
    }

    /**
     * 返回当前用户本人的报告列表（按 CurrentUser.id 过滤）。
     *
     * <p>注意：/api/reports/** 前缀在 SecurityConfig 中要求 ROLE_ADMIN，
     * 因此该端点实际仅管理员可到达，数据仍按"当前登录用户"过滤。</p>
     */
    @GetMapping("/reports/me")
    public List<ReportResponse> myReports(@AuthenticationPrincipal CurrentUser currentUser) {
        return reportService.myReports(currentUser.getId()).stream()
                .map(ReportResponse::from)
                .toList();
    }

    @GetMapping("/admin/reports")
    public List<ReportResponse> latestReports() {
        // 管理员统计大屏使用这个接口作为对话报告主数据源。
        return reportService.latestReports().stream()
                .map(ReportResponse::from)
                .toList();
    }

    @GetMapping("/admin/excel-records")
    public List<ExcelRecordResponse> excelRecords() {
        return reportService.excelRecords();
    }

    @GetMapping("/admin/alerts")
    public List<AlertRecordResponse> alertRecords() {
        return reportService.alertRecords();
    }

    @GetMapping("/admin/conversations/{sessionId}")
    public ConversationResponse conversation(@PathVariable String sessionId) {
        // 点开任一后台记录时读取完整会话，便于辅导员回看上下文。
        return reportService.conversation(sessionId);
    }

    @GetMapping("/admin/conversations/{sessionId}/run-traces")
    public List<AgentRunTraceResponse> conversationRunTraces(@PathVariable String sessionId) {
        return agentRunTraceService.tracesForSession(sessionId);
    }

    @GetMapping("/admin/run-traces")
    public List<AgentRunTraceSummaryResponse> latestRunTraces() {
        return agentRunTraceService.latestTraces();
    }

    @GetMapping("/admin/run-traces/{traceId}")
    public AgentRunTraceResponse runTrace(@PathVariable String traceId) {
        return agentRunTraceService.trace(traceId);
    }
}
