package com.peeragent.agent.service.mcp;

import com.peeragent.agent.domain.AlertRecord;
import com.peeragent.agent.domain.PsychologicalReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 日志预警实现。
 *
 * <p>用于本地演示或无 SMTP 环境时验证高风险链路是否被触发。</p>
 *
 * <p>【日志预警实现】
 * 功能定位：MCP_EMAIL_MODE=log（默认）时，以 warn 级别打印预警摘要，只验证链路不真正发送。</p>
 * 实现细节：
 * 1. 数据来源/存储介质：无外部依赖，直接读取 AlertRecord 的收件人与 PsychologicalReport 的字段。
 * 2. 核心读写流程：notify() 用 log.warn 输出收件人 / 报告ID / 用户名 / 判断摘要。
 * 3. 与上下层模块的衔接：由 McpToolConfig 在 mcp.email.mode=log 时实例化（默认兜底实现），
 *    注入 ToolOrchestrationService。
 * 4. 配置项：mcp.email.mode=log。
 * 5. 边界与错误处理：永不抛异常，天然适合 dry-run 演示与链路验证。
 */
public class LogAlertNotifier implements AlertNotifier {

    private static final Logger log = LoggerFactory.getLogger(LogAlertNotifier.class);

    @Override
    public void notify(AlertRecord alertRecord, PsychologicalReport report) {
        log.warn(
                "High risk alert dry-run: recipient={}, reportId={}, user={}, summary={}",
                alertRecord.getRecipient(),
                report.getId(),
                report.getUser().getUsername(),
                report.getSummary());
    }
}
