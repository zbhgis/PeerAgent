package com.peeragent.agent.service.mcp;

import com.peeragent.agent.domain.PsychologicalReport;

/**
 * 心理报告写入 Excel 的工具接口。
 *
 * <p>本地文件写入和远程 MCP 写入都实现这个接口。</p>
 *
 * <p>【Excel 报告写入抽象】
 * 功能定位：屏蔽「local / http / mcp」三种写入模式的差异，让 ToolOrchestrationService 无感知地按同一契约写报告。</p>
 * 实现细节：
 * 1. 唯一契约 write(PsychologicalReport)：把一条心理风险报告完整写入目标 Excel。
 * 2. 实现类：LocalExcelReportWriter（POI 本地文件）、HttpExcelReportWriter（HTTP POST /write）、
 *    McpExcelReportWriter（经 McpToolClient 调 peeragent_write_excel_report 工具）。
 * 3. 与上下层模块的衔接：McpToolConfig 按 mcp.excel.mode 选择实现并注入 ToolOrchestrationService；
 *    ToolOrchestrationService 在报告生成后调用 write() 并把成功/失败记录到报告 Excel 状态。
 * 4. 配置项：mcp.excel.mode（local|http|mcp），对应选择三个实现类。
 * 5. 边界与错误处理：写入失败由实现类抛出异常，编排层捕获后置报告 Excel 状态为 FAILED。
 */
public interface ExcelReportWriter {

    void write(PsychologicalReport report);
}
