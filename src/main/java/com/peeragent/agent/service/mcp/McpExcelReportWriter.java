package com.peeragent.agent.service.mcp;

import com.peeragent.agent.domain.PsychologicalReport;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【MCP 模式 Excel 写入实现】
 * 功能定位：MCP_EXCEL_MODE=mcp 时，把心理报告字段组装成 payload，经 McpToolClient 调用远端 MCP Server
 * 暴露的 peeragent_write_excel_report 工具完成写入。
 * 实现细节：
 * 1. 数据来源/存储介质：PsychologicalReport 字段映射为 LinkedHashMap payload（保持字段顺序），
 *    远端落地由 MCP Server 侧执行。
 * 2. 核心读写流程：write() 组装 reportId/userId/username/sessionId/intent/emotion/emotionScore/riskLevel/
 *    confidence/summary/content/createdAt 后调用 mcpToolClient.call(McpToolNames.WRITE_EXCEL_REPORT, payload)。
 * 3. 与上下层模块的衔接：由 McpToolConfig 在 mcp.excel.mode=mcp 时实例化并注入 ToolOrchestrationService；
 *    McpToolClient 依赖 Spring AI MCP Client（需 MCP_CLIENT_ENABLED=true）。
 * 4. 配置项：mcp.excel.mode=mcp 触发本实现，远端地址由 MCP_SERVER_URL 决定。
 * 5. 边界与错误处理：MCP 客户端未启用或工具不存在时由 McpToolClient 抛 IllegalStateException，
 *    编排层捕获后置报告 Excel 状态为 FAILED。
 */
public class McpExcelReportWriter implements ExcelReportWriter {

    private final McpToolClient mcpToolClient;

    public McpExcelReportWriter(McpToolClient mcpToolClient) {
        this.mcpToolClient = mcpToolClient;
    }

    /**
     * 把报告转成 12 字段 payload 并经 MCP 客户端调用远端 write_excel_report 工具。
     */
    @Override
    public void write(PsychologicalReport report) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reportId", report.getId());
        payload.put("userId", report.getUser().getId());
        payload.put("username", report.getUser().getUsername());
        payload.put("sessionId", report.getSession() == null ? "" : report.getSession().getPublicId());
        payload.put("intent", report.getIntent().name());
        payload.put("emotion", report.getEmotion().name());
        payload.put("emotionScore", report.getEmotionScore());
        payload.put("riskLevel", report.getRiskLevel().name());
        payload.put("confidence", report.getConfidence());
        payload.put("summary", report.getSummary());
        payload.put("content", report.getContent());
        payload.put("createdAt", report.getCreatedAt().toString());
        mcpToolClient.call(McpToolNames.WRITE_EXCEL_REPORT, payload);
    }
}
