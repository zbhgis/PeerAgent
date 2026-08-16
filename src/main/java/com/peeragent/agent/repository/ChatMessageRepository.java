package com.peeragent.agent.repository;

import com.peeragent.agent.domain.ChatMessage;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【ChatMessageRepository 聊天消息数据访问接口】
 * 功能定位：对 chat_messages 表的 Spring Data JPA 仓库，提供模型上下文取数与管理员会话回看。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;ChatMessage, Long&gt;，主键类型 Long。
 * 2. findTop20BySession_IdOrderByCreatedAtDesc：按 session_id 取该会话最近 20 条消息（时间倒序），
 *    供 Service 层构建模型上下文；Service 会再反转为时间正序交给模型。
 * 3. findBySession_PublicIdOrderByCreatedAtAsc：按会话 publicId 读取完整会话消息（时间正序），
 *    供管理员点开记录时完整回看。
 * 4. 边界：content 为 @Lob 大文本，列表接口注意控制条数（Top20/Top 限制）避免一次加载过重。
 */
/**
 * 聊天消息的数据访问接口。
 */
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    /** 取最近消息用于模型上下文，Service 层会再反转为时间正序。 */
    List<ChatMessage> findTop20BySession_IdOrderByCreatedAtDesc(Long sessionId);

    /** 管理员点开记录时读取完整会话。 */
    List<ChatMessage> findBySession_PublicIdOrderByCreatedAtAsc(String publicId);
}
