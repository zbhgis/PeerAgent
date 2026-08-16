package com.peeragent.agent.dto;

import com.peeragent.agent.domain.UserMemoryItem;
import com.peeragent.agent.domain.UserMemoryType;
import java.time.Instant;

/**
 * 【用户画像记忆响应 DTO】
 * 功能定位：用户画像记忆响应，学生端查看自己对话中沉淀的长期画像记忆。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/profile/memory 的列表元素。
 * 2. 字段语义：type 为记忆类别（PREFERENCE / COMMUNICATION_STYLE / SUPPORT_NEED / PERSONAL_CONTEXT / WELLBEING_PATTERN）；
 *    summary 为记忆摘要；evidence 为支撑该记忆的对话原文；confidence 为置信度；lastSeenAt 为最近一次被召回的时间。
 * 3. 组装：from(UserMemoryItem) 直接拷贝实体字段。
 * 4. 消费方：前端画像记忆面板展示；删除单条时以 id 调用 DELETE /api/profile/memory/{id}。
 */
public record UserMemoryItemResponse(
        /** 记忆主键 id */
        Long id,
        /** 记忆类别：PREFERENCE / COMMUNICATION_STYLE / SUPPORT_NEED / PERSONAL_CONTEXT / WELLBEING_PATTERN */
        UserMemoryType type,
        /** 记忆摘要 */
        String summary,
        /** 支撑该记忆的对话原文证据 */
        String evidence,
        /** 记忆置信度 */
        double confidence,
        /** 创建时间 */
        Instant createdAt,
        /** 最后更新时间 */
        Instant updatedAt,
        /** 最近一次被语义召回的时间 */
        Instant lastSeenAt
) {
    public static UserMemoryItemResponse from(UserMemoryItem item) {
        return new UserMemoryItemResponse(
                item.getId(),
                item.getType(),
                item.getSummary(),
                item.getEvidence(),
                item.getConfidence(),
                item.getCreatedAt(),
                item.getUpdatedAt(),
                item.getLastSeenAt());
    }
}
