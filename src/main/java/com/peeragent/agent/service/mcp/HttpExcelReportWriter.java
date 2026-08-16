package com.peeragent.agent.service.mcp;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.PsychologicalReport;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 通过 HTTP MCP 服务写入 Excel 记录。
 *
 * <p>【HTTP 模式 Excel 写入实现】
 * 功能定位：MCP_EXCEL_MODE=http 时，把心理报告 POST 到 mcp.excel.url 的 /write 端点，由远端服务完成写入。</p>
 * 实现细节：
 * 1. 数据来源/存储介质：WebClient 以 mcp.excel.url 为 baseUrl；payload 与 MCP 模式一致（12 个字段）。
 * 2. 核心读写流程：write() 组装 payload 后 POST {url}/write，忽略响应体（toBodilessEntity）。
 * 3. 与上下层模块的衔接：由 McpToolConfig 在 mcp.excel.mode=http 时实例化并注入 ToolOrchestrationService。
 * 4. 配置项：mcp.excel.mode=http、mcp.excel.url（默认 http://localhost:8081）。
 * 5. 边界与错误处理：HTTP 调用失败抛出的异常由编排层捕获，报告 Excel 状态置 FAILED。
 */
public class HttpExcelReportWriter implements ExcelReportWriter {

    private final WebClient webClient;

    public HttpExcelReportWriter(WebClient.Builder webClientBuilder, PeerAgentProperties properties) {
        this.webClient = webClientBuilder.baseUrl(properties.getMcp().getExcel().getUrl()).build();
    }

    /**
     * 把报告转成 12 字段 payload 并 POST 到 {baseUrl}/write，忽略响应体；失败异常上抛给编排层。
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

        webClient.post()
                .uri("/write")
                .bodyValue(payload)
                .retrieve()
                .toBodilessEntity()
                .block();
    }
}
