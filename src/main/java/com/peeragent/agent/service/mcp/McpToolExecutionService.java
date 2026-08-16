package com.peeragent.agent.service.mcp;

import com.peeragent.agent.config.PeerAgentProperties;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * 【MCP 工具执行服务实现】
 * 功能定位：MCP Server 侧工具的真实执行体——把 peeragent_write_excel_report 落地为本地 Excel 追加写入、
 * 把 peeragent_send_risk_alert 落地为日志或 SMTP 邮件投递；被 PeerAgentMcpTools 的 @Tool 方法委托调用。
 * 实现细节：
 * 1. 数据来源/存储介质：Excel 写入目标为 mcp.excel.local-path（默认 ./data/peeragent-reports.xlsx），
 *    使用 Apache POI（XSSFWorkbook / WorkbookFactory）读写；预警投递使用 Spring JavaMailSender。
 * 2. 核心读写流程：writeExcelReport() 在 excelLock 串行化下「建目录 -> 打开/新建工作簿 -> 无表头则写 12 列
 *    表头 -> 追加一行报告数据 -> autoSizeColumn 自适应列宽 -> 覆写回文件」；sendRiskAlert() 先检查
 *    mcp.email.mcp-server-delivery-mode，log 模式仅打 warn 日志，smtp 模式用 SimpleMailMessage 发中文邮件。
 * 3. 与上下层模块的衔接：本服务是 MCP 协议的「出口实现」，由 PeerAgentMcpTools 通过 @Tool 方法调用，
 *    MethodToolCallbackProvider 将其注册进 Spring AI MCP Server；不感知 MCP 协议细节。
 * 4. 配置项：mcp.excel.local-path（Excel 文件路径）、mcp.email.from（发件人）、
 *    mcp.email.mcp-server-delivery-mode（投递方式 log|smtp，默认 log）。
 * 5. 边界与错误处理：Excel 写入失败包装为 IllegalStateException 向上抛给 MCP 框架；synchronized 串行化
 *    防止并发写坏工作簿；createDirectories 保证父目录存在。
 */
@Service
public class McpToolExecutionService {

    private static final Logger logger = LoggerFactory.getLogger(McpToolExecutionService.class);

    private final Path excelPath;
    private final Object excelLock = new Object();
    private final JavaMailSender mailSender;
    private final PeerAgentProperties properties;

    public McpToolExecutionService(JavaMailSender mailSender, PeerAgentProperties properties) {
        this.mailSender = mailSender;
        this.properties = properties;
        this.excelPath = Path.of(properties.getMcp().getExcel().getLocalPath());
    }

    /**
     * 把一条心理风险报告写入本地 Excel：串行化打开工作簿 -> 无表头补表头 -> 追加 12 列数据行 -> 自适应列宽
     * -> 覆写文件；失败统一包装为 IllegalStateException 上抛。
     */
    public String writeExcelReport(
            Long reportId,
            Long userId,
            String username,
            String sessionId,
            String intent,
            String emotion,
            double emotionScore,
            String riskLevel,
            double confidence,
            String summary,
            String content,
            String createdAt
    ) {
        synchronized (excelLock) {
            try {
                if (excelPath.getParent() != null) {
                    Files.createDirectories(excelPath.getParent());
                }
                Workbook workbook = openWorkbook();
                Sheet sheet = workbook.getNumberOfSheets() == 0
                        ? workbook.createSheet("reports")
                        : workbook.getSheetAt(0);
                if (sheet.getPhysicalNumberOfRows() == 0) {
                    writeHeader(sheet.createRow(0));
                }
                Row row = sheet.createRow(sheet.getLastRowNum() + 1);
                cell(row, 0).setCellValue(nullSafe(reportId));
                cell(row, 1).setCellValue(nullSafe(userId));
                cell(row, 2).setCellValue(nullSafe(username));
                cell(row, 3).setCellValue(nullSafe(sessionId));
                cell(row, 4).setCellValue(nullSafe(intent));
                cell(row, 5).setCellValue(nullSafe(emotion));
                cell(row, 6).setCellValue(emotionScore);
                cell(row, 7).setCellValue(nullSafe(riskLevel));
                cell(row, 8).setCellValue(confidence);
                cell(row, 9).setCellValue(nullSafe(summary));
                cell(row, 10).setCellValue(nullSafe(content));
                cell(row, 11).setCellValue(nullSafe(createdAt));
                for (int i = 0; i < 12; i++) {
                    sheet.autoSizeColumn(i);
                }
                try (OutputStream outputStream = Files.newOutputStream(excelPath)) {
                    workbook.write(outputStream);
                }
                workbook.close();
                return "Excel report written: " + reportId;
            } catch (Exception exception) {
                throw new IllegalStateException("Failed to write report through MCP tool", exception);
            }
        }
    }

    /**
     * 发送高危风险预警：投递方式为 log 时仅打 warn 日志（dry-run），否则组装中文主题与正文，
     * 通过 JavaMailSender 以 SimpleMailMessage 发邮件给指定收件人。
     */
    public String sendRiskAlert(
            String recipient,
            Long reportId,
            Long userId,
            String username,
            String displayName,
            String riskLevel,
            String emotion,
            double emotionScore,
            String summary,
            String content
    ) {
        if ("log".equalsIgnoreCase(properties.getMcp().getEmail().getMcpServerDeliveryMode())) {
            logger.warn(
                    "MCP risk alert recipient={} reportId={} userId={} username={} riskLevel={} summary={}",
                    recipient, reportId, userId, username, riskLevel, summary);
            return "Risk alert logged: " + reportId;
        }

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.getMcp().getEmail().getFrom());
        message.setTo(recipient);
        message.setSubject("【高危心理预警】学生用户 %s 存在高风险信号".formatted(username));
        message.setText("""
                系统在对话中监测到 1 名学生出现高风险心理状态，请及时关注并干预。

                【预警信息如下】
                报告ID：%s
                用户ID：%s
                学生：%s
                对话内容：%s
                情绪判定：%s
                综合情绪得分：%.2f
                风险等级：%s
                判断摘要：%s
                发送时间：%s

                """.formatted(
                reportId,
                userId,
                nullSafe(displayName),
                nullSafe(content),
                nullSafe(emotion),
                emotionScore,
                nullSafe(riskLevel),
                nullSafe(summary),
                Instant.now()));
        mailSender.send(message);
        return "Risk alert sent: " + reportId;
    }

    /**
     * 打开工作簿：文件不存在时新建空 XSSFWorkbook，已存在时用 WorkbookFactory 打开原文件以追加历史记录。
     */
    private Workbook openWorkbook() throws Exception {
        if (!Files.exists(excelPath)) {
            return new XSSFWorkbook();
        }
        try (InputStream inputStream = Files.newInputStream(excelPath)) {
            return WorkbookFactory.create(inputStream);
        }
    }

    /**
     * 写入首行 12 列中文表头（报告ID/用户ID/账号/会话ID/意图/情绪标签/情绪总分/风险等级/置信度/判断摘要/
     * 对话内容/对话时间），仅在空表时调用一次。
     */
    private void writeHeader(Row row) {
        String[] headers = {
                "报告ID", "用户ID", "账号", "会话ID", "意图", "情绪标签", "情绪总分",
                "风险等级", "置信度", "判断摘要", "对话内容", "对话时间"
        };
        for (int i = 0; i < headers.length; i++) {
            cell(row, i).setCellValue(headers[i]);
        }
    }

    private Cell cell(Row row, int index) {
        return row.createCell(index);
    }

    private String nullSafe(String value) {
        return value == null ? "" : value;
    }

    private long nullSafe(Long value) {
        return value == null ? 0L : value;
    }
}
