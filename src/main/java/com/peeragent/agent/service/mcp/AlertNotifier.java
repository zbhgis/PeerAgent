package com.peeragent.agent.service.mcp;

import com.peeragent.agent.domain.AlertRecord;
import com.peeragent.agent.domain.PsychologicalReport;

/**
 * 高风险预警通知接口。
 *
 * <p>具体实现可以是日志、SMTP 邮件或 HTTP MCP 服务。</p>
 *
 * <p>【高风险预警抽象】
 * 功能定位：屏蔽「log / smtp / http / mcp」四种预警投递方式的差异，让 ToolOrchestrationService 无感知通知。</p>
 * 实现细节：
 * 1. 唯一契约 notify(AlertRecord, PsychologicalReport)：对一条预警记录 + 对应风险报告发起通知。
 * 2. 实现类：LogAlertNotifier（warn 日志）、SmtpAlertNotifier（Spring Mail）、HttpAlertNotifier（HTTP POST /send）、
 *    McpAlertNotifier（经 McpToolClient 调 peeragent_send_risk_alert 工具）。
 * 3. 与上下层模块的衔接：McpToolConfig 按 mcp.email.mode 选择实现；ToolOrchestrationService 对每个收件人
 *    循环调用 notify() 并做独立重试（mcp.email.max-retries）与状态落库。
 * 4. 配置项：mcp.email.mode（log|smtp|http|mcp），对应选择四个实现类。
 * 5. 边界与错误处理：投递异常由实现类抛出，编排层捕获后把 AlertRecord 状态置 FAILED 并记录错误信息。
 */
public interface AlertNotifier {

    void notify(AlertRecord alertRecord, PsychologicalReport report);
}
