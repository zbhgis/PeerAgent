package com.peeragent.agent.service.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 【MCP 工具客户端实现】
 * 功能定位：在 MCP 客户端模式下，按工具名从 Spring AI 的 SyncMcpToolCallbackProvider 找到对应 ToolCallback，
 * 把参数 Map 序列化为 JSON 后执行远端 MCP Server 的工具调用；供 McpExcelReportWriter / McpAlertNotifier 复用。
 * 实现细节：
 * 1. 数据来源/存储介质：通过 ObjectProvider 惰性获取 SyncMcpToolCallbackProvider（由 Spring AI MCP WebFlux
 *    Client 提供），不强制 MCP 客户端必须在启动期就绪。
 * 2. 核心读写流程：call() 用 ObjectMapper 把参数 Map 序列化为 JSON 后交给 ToolCallback.call()；
 *    findTool() 遍历 getToolCallbacks() 按 toolDefinition.name() 精确匹配工具名。
 * 3. 与上下层模块的衔接：由 McpToolConfig 注册为 Bean 并注入 McpExcelReportWriter / McpAlertNotifier；
 *    工具名常量来自 McpToolNames；底层链路是 Spring AI MCP Client -> MCP 协议 -> 远端 MCP Server。
 * 4. 配置项：依赖 MCP_CLIENT_ENABLED=true 与 MCP_SERVER_URL 启用 Spring AI MCP 客户端。
 * 5. 边界与错误处理：MCP 客户端未启用时 getIfAvailable 抛 IllegalStateException 提示开启开关；
 *    工具名不存在同样抛 IllegalStateException；参数序列化失败抛 IllegalArgumentException。
 */
public class McpToolClient {

    private final ObjectProvider<SyncMcpToolCallbackProvider> toolCallbackProvider;
    private final ObjectMapper objectMapper;

    public McpToolClient(
            ObjectProvider<SyncMcpToolCallbackProvider> toolCallbackProvider,
            ObjectMapper objectMapper
    ) {
        this.toolCallbackProvider = toolCallbackProvider;
        this.objectMapper = objectMapper;
    }

    /**
     * 调用远端 MCP 工具：先按工具名找到 ToolCallback，再把参数 Map 序列化为 JSON 执行。
     */
    public String call(String toolName, Map<String, Object> arguments) {
        ToolCallback callback = findTool(toolName);
        try {
            return callback.call(objectMapper.writeValueAsString(arguments));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Failed to serialize MCP tool arguments for " + toolName, exception);
        }
    }

    /**
     * 按工具名查找 ToolCallback：MCP 客户端未启用或目标工具未被远端暴露时抛出 IllegalStateException。
     */
    private ToolCallback findTool(String toolName) {
        SyncMcpToolCallbackProvider mcpToolCallbackProvider = toolCallbackProvider.getIfAvailable(() -> {
            throw new IllegalStateException(
                    "Spring AI MCP client is not available. Set MCP_CLIENT_ENABLED=true before using MCP tool mode.");
        });
        for (ToolCallback callback : mcpToolCallbackProvider.getToolCallbacks()) {
            if (toolName.equals(callback.getToolDefinition().name())) {
                return callback;
            }
        }
        throw new IllegalStateException("MCP tool is not available: " + toolName);
    }
}
