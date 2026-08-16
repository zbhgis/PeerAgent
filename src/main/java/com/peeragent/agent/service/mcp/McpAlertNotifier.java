package com.peeragent.agent.service.mcp;

import com.peeragent.agent.domain.AlertRecord;
import com.peeragent.agent.domain.PsychologicalReport;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 【MCP 模式预警实现】
 * 功能定位：MCP_EMAIL_MODE=mcp 时，把预警信息组装成 payload，经 McpToolClient 调用远端 MCP Server
 * 暴露的 peeragent_send_risk_alert 工具完成投递。
 * 实现细节：
 * 1. 数据来源/存储介质：AlertRecord + PsychologicalReport 字段映射为 LinkedHashMap payload（10 个字段）。
 * 2. 核心读写流程：notify() 组装 recipient/reportId/userId/username/displayName/riskLevel/emotion/
 *    emotionScore/summary/content 后调用 mcpToolClient.call(McpToolNames.SEND_RISK_ALERT, payload)。
 * 3. 与上下层模块的衔接：由 McpToolConfig 在 mcp.email.mode=mcp 时实例化并注入 ToolOrchestrationService；
 *    McpToolClient 依赖 Spring AI MCP Client（需 MCP_CLIENT_ENABLED=true）。
 * 4. 配置项：mcp.email.mode=mcp 触发本实现，远端地址由 MCP_SERVER_URL 决定。
 * 5. 边界与错误处理：MCP 客户端未启用或工具不存在时由 McpToolClient 抛 IllegalStateException，
 *    编排层捕获后把 AlertRecord 状态置 FAILED。
 */
public class McpAlertNotifier implements AlertNotifier {

    private final McpToolClient mcpToolClient;

    public McpAlertNotifier(McpToolClient mcpToolClient) {
        this.mcpToolClient = mcpToolClient;
    }

    /**
     * 把预警记录与报告转成 10 字段 payload 并经 MCP 客户端调用远端 send_risk_alert 工具。
     */
    @Override
    public void notify(AlertRecord alertRecord, PsychologicalReport report) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recipient", alertRecord.getRecipient());
        payload.put("reportId", report.getId());
        payload.put("userId", report.getUser().getId());
        payload.put("username", report.getUser().getUsername());
        payload.put("displayName", report.getUser().getDisplayName());
        payload.put("riskLevel", report.getRiskLevel().name());
        payload.put("emotion", report.getEmotion().name());
        payload.put("emotionScore", report.getEmotionScore());
        payload.put("summary", report.getSummary());
        payload.put("content", report.getContent());
        mcpToolClient.call(McpToolNames.SEND_RISK_ALERT, payload);
    }
}
