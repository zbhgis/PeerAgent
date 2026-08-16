package com.peeragent.agent.service.mcp;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Service;

/**
 * 【PeerAgent MCP 工具注册实现】
 * 功能定位：用 Spring AI 的 @Tool 注解声明 PeerAgent 对外暴露的两个标准 MCP 工具（写 Excel 报告、发高危预警），
 * 由 McpToolConfig 的 MethodToolCallbackProvider 注册进 Spring AI MCP Server，供客户端（MCP/HTTP 模式）调用。
 * 实现细节：
 * 1. 数据来源/存储介质：无自身存储；两个 @Tool 方法全部委托给 McpToolExecutionService 完成 Excel 与邮件落地。
 * 2. 核心读写流程：writeExcelReport() / sendRiskAlert() 仅做参数透传（含 @ToolParam 描述），
 *    把执行结果字符串返回给调用方。
 * 3. 与上下层模块的衔接：本类是 MCP Server 侧的工具门面，参数由 MCP 协议反序列化注入；工具名与
 *    McpToolNames.WRITE_EXCEL_REPORT / SEND_RISK_ALERT 保持一致，客户端经 McpToolClient 同名调用。
 * 4. 配置项：无直接配置，投递细节由 McpToolExecutionService 内的 mcp.excel.* / mcp.email.* 控制。
 * 5. 边界与错误处理：异常沿委托链向上抛给 MCP 框架，由框架编码为工具错误响应返回给调用方。
 */
@Service
public class PeerAgentMcpTools {

    private final McpToolExecutionService executionService;

    public PeerAgentMcpTools(McpToolExecutionService executionService) {
        this.executionService = executionService;
    }

    /**
     * MCP 工具 peeragent_write_excel_report：透传 12 个报告字段到 McpToolExecutionService 写入 Excel。
     */
    @Tool(
            name = McpToolNames.WRITE_EXCEL_REPORT,
            description = "Write a PeerAgent psychological risk report to the configured Excel workbook."
    )
    public String writeExcelReport(
            @ToolParam(description = "Internal report id") Long reportId,
            @ToolParam(description = "Internal user id") Long userId,
            @ToolParam(description = "Student username") String username,
            @ToolParam(description = "Public chat session id") String sessionId,
            @ToolParam(description = "Classified intent") String intent,
            @ToolParam(description = "Classified emotion label") String emotion,
            @ToolParam(description = "Emotion score") double emotionScore,
            @ToolParam(description = "Risk level") String riskLevel,
            @ToolParam(description = "Assessment confidence") double confidence,
            @ToolParam(description = "Risk assessment summary") String summary,
            @ToolParam(description = "Original conversation content") String content,
            @ToolParam(description = "Report creation timestamp") String createdAt
    ) {
        return executionService.writeExcelReport(
                reportId,
                userId,
                username,
                sessionId,
                intent,
                emotion,
                emotionScore,
                riskLevel,
                confidence,
                summary,
                content,
                createdAt);
    }

    /**
     * MCP 工具 peeragent_send_risk_alert：透传收件人与报告信息到 McpToolExecutionService 完成预警投递。
     */
    @Tool(
            name = McpToolNames.SEND_RISK_ALERT,
            description = "Send a PeerAgent high-risk psychological alert to a counselor or administrator."
    )
    public String sendRiskAlert(
            @ToolParam(description = "Alert recipient email address") String recipient,
            @ToolParam(description = "Internal report id") Long reportId,
            @ToolParam(description = "Internal user id") Long userId,
            @ToolParam(description = "Student username") String username,
            @ToolParam(description = "Student display name") String displayName,
            @ToolParam(description = "Risk level") String riskLevel,
            @ToolParam(description = "Classified emotion label") String emotion,
            @ToolParam(description = "Emotion score") double emotionScore,
            @ToolParam(description = "Risk assessment summary") String summary,
            @ToolParam(description = "Original conversation content") String content
    ) {
        return executionService.sendRiskAlert(
                recipient,
                reportId,
                userId,
                username,
                displayName,
                riskLevel,
                emotion,
                emotionScore,
                summary,
                content);
    }
}
