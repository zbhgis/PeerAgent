package com.peeragent.agent.service;

import org.springframework.stereotype.Service;

@Service
/**
 * 【输入隐私脱敏服务实现】
 * 功能定位：对发送给模型和评估链路的文本做轻量脱敏，降低手机号/学号/证件号/姓名等敏感标识进入上下文的概率。
 * <p>对发送给模型和评估链路的文本做轻量脱敏，降低敏感标识进入上下文的概率。</p>
 * 实现细节：
 * 1. 触发入口/调用链：ChatService.prepare() 对用户原始输入 sanitize() 后作为 modelInput 传入
 *    AgentRuntimeService.run() 与多 Agent loop（SupervisorAgent/KnowledgeAgent/RiskGuardianAgent 等
 *    只消费脱敏文本）。
 * 2. 核心处理步骤：依次正则替换——手机号（1[3-9] 开头共 11 位数字）→ [手机号]；学号（含「学号/student id」
 *    前缀的 6~20 位标识）→ [学号]；证件号（15~18 位数字或 X，含「身份证/id card」前缀）→ [证件号]；
 *    「我叫/我是 + 2~4 字中文姓名」→ [姓名]。
 * 3. 数据流转：入参原始文本 → 出参脱敏文本；null 或空白输入返回 ""。
 * 4. 边界与错误处理：仅做轻量正则替换，保留语义内容，不保证覆盖所有隐私形态；
 *    脱敏结果只用于模型上下文，用户原始输入仍由 ChatService 原样落库（saveMessage 使用 input）。
 */
public class PrivacySanitizer {

    /**
     * 脱敏入口：对文本依次应用手机号/学号/证件号/姓名的正则替换；null 或空白输入返回 ""。
     */
    public String sanitize(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        // 模型侧只需要语义，不需要手机号、学号、证件号等敏感标识。
        String sanitized = text;
        sanitized = sanitized.replaceAll("1[3-9]\\d{9}", "[手机号]");
        sanitized = sanitized.replaceAll("(?i)(学号|student\\s*id)[:：\\s]*[A-Za-z0-9_-]{6,20}", "$1:[学号]");
        sanitized = sanitized.replaceAll("(?i)(身份证|id\\s*card)[:：\\s]*[0-9xX]{15,18}", "$1:[证件号]");
        sanitized = sanitized.replaceAll("我叫[\\u4e00-\\u9fa5]{2,4}", "我叫[姓名]");
        sanitized = sanitized.replaceAll("我是[\\u4e00-\\u9fa5]{2,4}", "我是[姓名]");
        return sanitized;
    }
}
