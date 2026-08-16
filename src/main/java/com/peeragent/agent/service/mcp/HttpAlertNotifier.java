package com.peeragent.agent.service.mcp;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.AlertRecord;
import com.peeragent.agent.domain.PsychologicalReport;
import java.util.Map;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 通过 HTTP MCP 服务发送高风险预警。
 *
 * <p>【HTTP 模式预警实现】
 * 功能定位：MCP_EMAIL_MODE=http 时，把预警信息 POST 到 mcp.email.url 的 /send 端点，由远端服务投递。</p>
 * 实现细节：
 * 1. 数据来源/存储介质：WebClient 以 mcp.email.url 为 baseUrl；payload 含收件人、报告ID/用户ID/用户名、
 *    风险等级、判断摘要与对话内容。
 * 2. 核心读写流程：notify() 组装 payload 后 POST {url}/send，忽略响应体（toBodilessEntity）。
 * 3. 与上下层模块的衔接：由 McpToolConfig 在 mcp.email.mode=http 时实例化并注入 ToolOrchestrationService。
 * 4. 配置项：mcp.email.mode=http、mcp.email.url（默认 http://localhost:8082）。
 * 5. 边界与错误处理：HTTP 调用异常向上抛出，由编排层捕获并重试、把 AlertRecord 状态置 FAILED。
 */
public class HttpAlertNotifier implements AlertNotifier {

    private final WebClient webClient;

    public HttpAlertNotifier(WebClient.Builder webClientBuilder, PeerAgentProperties properties) {
        this.webClient = webClientBuilder.baseUrl(properties.getMcp().getEmail().getUrl()).build();
    }

    /**
     * 把预警信息 POST 到 {baseUrl}/send：payload 含收件人、报告关键字段与风险摘要，忽略响应体。
     */
    @Override
    public void notify(AlertRecord alertRecord, PsychologicalReport report) {
        webClient.post()
                .uri("/send")
                .bodyValue(Map.of(
                        "recipient", alertRecord.getRecipient(),
                        "reportId", report.getId(),
                        "userId", report.getUser().getId(),
                        "username", report.getUser().getUsername(),
                        "riskLevel", report.getRiskLevel().name(),
                        "summary", report.getSummary(),
                        "content", report.getContent()))
                .retrieve()
                .toBodilessEntity()
                .block();
    }
}
