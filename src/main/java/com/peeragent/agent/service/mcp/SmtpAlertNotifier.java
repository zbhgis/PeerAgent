package com.peeragent.agent.service.mcp;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.AlertRecord;
import com.peeragent.agent.domain.PsychologicalReport;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * SMTP 邮件预警实现。
 *
 * <p>高风险报告触发后，把摘要信息发送给配置的辅导员或心理中心邮箱。</p>
 *
 * <p>【SMTP 邮件预警实现】
 * 功能定位：MCP_EMAIL_MODE=smtp 时，用 Spring JavaMailSender 发送中文高危预警邮件给收件人。</p>
 * 实现细节：
 * 1. 数据来源/存储介质：JavaMailSender 发送 SimpleMailMessage；发件人取 mcp.email.from。
 * 2. 核心读写流程：notify() 组装 发件人/收件人/主题（含用户名）/正文（报告ID、对话内容、情绪、风险等级、
 *    判断摘要等）后调用 mailSender.send()。
 * 3. 与上下层模块的衔接：由 McpToolConfig 在 mcp.email.mode=smtp 时实例化并注入 ToolOrchestrationService；
 *    收件人列表由编排层逐一遍历并独立落库。
 * 4. 配置项：mcp.email.mode=smtp、mcp.email.from、mcp.email.recipients。
 * 5. 边界与错误处理：发送异常向上抛出，由编排层捕获并重试、把 AlertRecord 状态置 FAILED。
 */
public class SmtpAlertNotifier implements AlertNotifier {

    private final JavaMailSender mailSender;
    private final PeerAgentProperties properties;

    public SmtpAlertNotifier(JavaMailSender mailSender, PeerAgentProperties properties) {
        this.mailSender = mailSender;
        this.properties = properties;
    }

    /**
     * 组装并发送预警邮件：发件人取 mcp.email.from，收件人为预警记录的 recipient，
     * 正文含报告/情绪/风险等级等摘要信息。
     */
    @Override
    public void notify(AlertRecord alertRecord, PsychologicalReport report) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.getMcp().getEmail().getFrom());
        message.setTo(alertRecord.getRecipient());
        message.setSubject("【高危心理预警】学生用户 %s 存在高风险信号".formatted(report.getUser().getUsername()));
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

                """.formatted(
                report.getId(),
                report.getUser().getUsername(),
                report.getUser().getDisplayName(),
                report.getContent(),
                report.getEmotion(),
                report.getEmotionScore(),
                report.getRiskLevel(),
                report.getSummary()));
        mailSender.send(message);
    }
}
