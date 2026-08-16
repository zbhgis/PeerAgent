package com.peeragent.agent.dto;

import com.peeragent.agent.domain.ChatMessage;
import com.peeragent.agent.domain.MessageRole;
import java.time.Instant;

/**
 * 【会话单条消息响应 DTO】
 * 功能定位：管理员查看完整会话时的单条消息响应，嵌套在 ConversationResponse.messages 中。
 *
 * 实现细节：
 * 1. 序列化结构：{id, role, content, createdAt}。
 * 2. 字段语义：role 为消息角色（USER 学生输入 / ASSISTANT 助手回复 / SYSTEM 系统消息），
 *    content 为消息文本，createdAt 为发送时间。
 * 3. 组装：from(ChatMessage) 直接拷贝实体字段，无额外加工。
 * 4. 消费方：管理员后台会话详情弹窗逐条展示，按 role 区分发言方。
 */
public record ConversationMessageResponse(
        /** 消息数据库主键 id */
        Long id,
        /** 消息角色：USER 学生输入 / ASSISTANT 助手回复 / SYSTEM 系统消息 */
        MessageRole role,
        /** 消息文本内容 */
        String content,
        /** 消息创建时间 */
        Instant createdAt
) {
    public static ConversationMessageResponse from(ChatMessage message) {
        return new ConversationMessageResponse(
                message.getId(),
                message.getRole(),
                message.getContent(),
                message.getCreatedAt());
    }
}
