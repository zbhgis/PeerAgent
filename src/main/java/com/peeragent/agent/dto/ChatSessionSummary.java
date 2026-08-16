package com.peeragent.agent.dto;

import com.peeragent.agent.domain.ChatSession;
import java.time.Instant;

/**
 * 【会话历史摘要 DTO】
 * 功能定位：会话历史摘要，供学生端左栏会话列表使用。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/chat/sessions 的列表元素。
 * 2. 字段语义：publicId 为前端寻址会话的标识；title 为会话标题（首条消息前 20 字或默认）；
 *    updatedAt 为最近活跃时间。
 * 3. 组装：from(ChatSession) 直接拷贝实体字段，不暴露数据库自增 id。
 * 4. 消费方：前端会话历史列表按 updatedAt 倒序展示。
 */
public record ChatSessionSummary(
        /** 前端寻址会话的标识 */
        String publicId,
        /** 会话标题（首条消息前 20 字或默认 "New conversation"） */
        String title,
        /** 最近活跃时间 */
        Instant updatedAt
) {
    public static ChatSessionSummary from(ChatSession session) {
        return new ChatSessionSummary(session.getPublicId(), session.getTitle(), session.getUpdatedAt());
    }
}
