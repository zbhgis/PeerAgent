package com.peeragent.agent.dto;

import com.peeragent.agent.domain.ChatMessage;
import com.peeragent.agent.domain.ChatSession;
import java.time.Instant;
import java.util.List;

/**
 * 【完整会话响应 DTO】
 * 功能定位：管理员查看完整会话的响应体，含会话元信息、全部消息与多 Agent 运行轨迹。
 *
 * 实现细节：
 * 1. 序列化结构：GET /api/admin/conversations/{sessionId} 的响应体，
 *    {sessionId, title, userId, username, displayName, createdAt, updatedAt, messages[], runTraces[]}。
 * 2. 字段语义：messages 为 ConversationMessageResponse 列表（会话内全部消息）；runTraces 为该会话关联的多 Agent 运行轨迹。
 * 3. 组装：from(ChatSession, List<ChatMessage>, List<AgentRunTraceResponse>) 由 ReportService 调用，
 *    sessionId 取 ChatSession 的公开 id（publicId）。
 * 4. 消费方：管理员后台会话详情弹窗，用于回看学生完整对话上下文与 agent 运行过程。
 */
public record ConversationResponse(
        /** 会话公开 id（publicId） */
        String sessionId,
        /** 会话标题 */
        String title,
        /** 学生用户 id */
        Long userId,
        /** 学生用户名 */
        String username,
        /** 学生显示名 */
        String displayName,
        /** 会话创建时间 */
        Instant createdAt,
        /** 会话最后更新时间 */
        Instant updatedAt,
        /** 会话内全部消息（按时间顺序） */
        List<ConversationMessageResponse> messages,
        /** 会话关联的多 Agent 运行轨迹 */
        List<AgentRunTraceResponse> runTraces
) {
    public static ConversationResponse from(
            ChatSession session,
            List<ChatMessage> messages,
            List<AgentRunTraceResponse> runTraces
    ) {
        return new ConversationResponse(
                session.getPublicId(),
                session.getTitle(),
                session.getUser().getId(),
                session.getUser().getUsername(),
                session.getUser().getDisplayName(),
                session.getCreatedAt(),
                session.getUpdatedAt(),
                messages.stream()
                        .map(ConversationMessageResponse::from)
                        .toList(),
                runTraces);
    }
}
