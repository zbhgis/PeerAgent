package com.peeragent.agent.config;

import com.peeragent.agent.service.mcp.AlertNotifier;
import com.peeragent.agent.service.mcp.ExcelReportWriter;
import com.peeragent.agent.service.mcp.HttpAlertNotifier;
import com.peeragent.agent.service.mcp.HttpExcelReportWriter;
import com.peeragent.agent.service.mcp.LocalExcelReportWriter;
import com.peeragent.agent.service.mcp.LogAlertNotifier;
import com.peeragent.agent.service.mcp.McpAlertNotifier;
import com.peeragent.agent.service.mcp.McpExcelReportWriter;
import com.peeragent.agent.service.mcp.McpToolClient;
import com.peeragent.agent.service.mcp.PeerAgentMcpTools;
import com.peeragent.agent.service.mcp.SmtpAlertNotifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
/**
 * MCP 工具链配置。
 *
 * <p>这里按配置选择 Excel 写入方式和预警通知方式，同时提供独立线程池，
 * 避免后台工具调用阻塞学生端聊天。</p>
 *
 * 【McpToolConfig 实现】
 * 功能定位：装配高风险预警链路的三个关键部件——独立线程池、MCP 工具回调提供器、
 * 按配置分派的 Excel 写入器与邮件预警器。
 * 实现细节：
 * 1. 线程池：{@link #mcpTaskExecutor} 建 {@code peeragent-mcp-} 前缀的
 *    ThreadPoolTaskExecutor（core=2、max=6、queue=200），让 Excel 写入/邮件发送等
 *    阻塞工具调用脱离 Netty 事件循环，不拖慢学生端 SSE 聊天流。
 * 2. 工具注册：{@link #peerAgentMcpToolProvider} 把 {@link PeerAgentMcpTools}
 *    的方法暴露为 Spring AI 可调用工具（供模型在对话中触发预警/写报告）。
 *    {@link #mcpToolClient} 用 ObjectProvider 懒取标准 MCP Client（未启用
 *    MCP_CLIENT_ENABLED 时为 none 缺省），包装成业务层 McpToolClient。
 * 3. 策略分派：{@link #excelReportWriter} 按
 *    {@code peeragent.mcp.excel.mode}（local/http/mcp，环境变量 MCP_EXCEL_MODE）
 *    返回 Local/Http/McpExcelReportWriter；{@link #alertNotifier} 按
 *    {@code peeragent.mcp.email.mode}（log/smtp/http/mcp，MCP_EMAIL_MODE）返回
 *    Log/Smtp/Http/McpAlertNotifier。均为策略对象替换，上层 RiskGuardianAgent 只
 *    依赖接口 ExcelReportWriter / AlertNotifier。
 * 4. 设计取舍：默认 log 模式零外部依赖即可演示完整预警链路；生产用 smtp/http/mcp
 *    需配套 Spring Mail（JavaMailSender 按 spring.mail.* 自动装配）或外部服务地址
 *    （peeragent.mcp.excel.url / peeragent.mcp.email.url）。
 */
public class McpToolConfig {

    @Bean
    public TaskExecutor mcpTaskExecutor() {
        // 后台工具专用线程池：独立于 Netty 事件循环，长耗时写盘/发邮件不阻塞聊天流。
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("peeragent-mcp-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(6);
        executor.setQueueCapacity(200);
        executor.initialize();
        return executor;
    }

    @Bean
    public ToolCallbackProvider peerAgentMcpToolProvider(PeerAgentMcpTools peerAgentMcpTools) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(peerAgentMcpTools)
                .build();
    }

    @Bean
    public McpToolClient mcpToolClient(
            ObjectProvider<SyncMcpToolCallbackProvider> toolCallbackProvider,
            ObjectMapper objectMapper
    ) {
        return new McpToolClient(toolCallbackProvider, objectMapper);
    }

    @Bean
    public ExcelReportWriter excelReportWriter(
            PeerAgentProperties properties,
            WebClient.Builder webClientBuilder,
            McpToolClient mcpToolClient
    ) {
        // 按 peeragent.mcp.excel.mode 选择实现：mcp → 标准 MCP 工具；http →
        // HTTP 服务；其余（含默认 local）→ 本地 XLSX 写入。
        String mode = properties.getMcp().getExcel().getMode();
        if ("mcp".equalsIgnoreCase(mode)) {
            return new McpExcelReportWriter(mcpToolClient);
        }
        if ("http".equalsIgnoreCase(mode)) {
            return new HttpExcelReportWriter(webClientBuilder, properties);
        }
        return new LocalExcelReportWriter(properties);
    }

    @Bean
    public AlertNotifier alertNotifier(
            PeerAgentProperties properties,
            WebClient.Builder webClientBuilder,
            JavaMailSender mailSender,
            McpToolClient mcpToolClient
    ) {
        // 按 peeragent.mcp.email.mode 选择实现：mcp → 标准 MCP 工具；http →
        // HTTP 服务；smtp → JavaMailSender（spring.mail.* 配置）；默认 log 只记日志。
        String mode = properties.getMcp().getEmail().getMode();
        if ("mcp".equalsIgnoreCase(mode)) {
            return new McpAlertNotifier(mcpToolClient);
        }
        if ("http".equalsIgnoreCase(mode)) {
            return new HttpAlertNotifier(webClientBuilder, properties);
        }
        if ("smtp".equalsIgnoreCase(mode)) {
            return new SmtpAlertNotifier(mailSender, properties);
        }
        return new LogAlertNotifier();
    }
}
