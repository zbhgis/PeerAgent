package com.peeragent.agent.service.mcp;

/**
 * 【MCP 工具名常量】
 * 功能定位：集中定义 PeerAgent 对外暴露的标准 MCP 工具名，服务端注册（PeerAgentMcpTools 的 @Tool 注解）
 * 与客户端调用（McpToolClient / McpExcelReportWriter / McpAlertNotifier）都引用此处常量，避免工具名字符串散落。
 * 实现细节：
 * 1. WRITE_EXCEL_REPORT：peeragent_write_excel_report，把心理风险报告写入 Excel 工作簿。
 * 2. SEND_RISK_ALERT：peeragent_send_risk_alert，向辅导员/管理员发送高危心理预警。
 * 3. 私有构造函数阻止实例化，本类仅作常量宿主，无状态无逻辑。
 */
public final class McpToolNames {

    public static final String WRITE_EXCEL_REPORT = "peeragent_write_excel_report";
    public static final String SEND_RISK_ALERT = "peeragent_send_risk_alert";

    private McpToolNames() {
    }
}
