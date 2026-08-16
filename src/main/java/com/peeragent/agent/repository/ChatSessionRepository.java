package com.peeragent.agent.repository;

import com.peeragent.agent.domain.ChatSession;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【ChatSessionRepository 会话数据访问接口】
 * 功能定位：对 chat_sessions 表的 Spring Data JPA 仓库，提供会话归属校验与详情加载。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;ChatSession, Long&gt;，主键类型 Long。
 * 2. findByPublicIdAndUser_Id：按前端 publicId + 用户 id 双条件查询，用于"学生继续对话时校验会话属于当前用户"，
 *    防止越权访问他人会话；返回 Optional。
 * 3. findByUser_IdOrderByUpdatedAtDesc：按所属用户 id 查询该学生全部会话，并按最近活跃时间（updatedAt）倒序，
 *    供学生端左栏会话历史列表使用；返回 List。
 * 4. findByPublicId：按 publicId 查询并借助 @EntityGraph(attributePaths = "user") 一次连表加载所属用户
 *    （避免 N+1 懒加载），供管理员查看会话详情。
 * 5. 使用方：ChatController 继续会话、会话历史列表、管理员会话回看；ChatMessage 等多对一引用本表。
 * 6. 边界：publicId 列唯一；是否属于某用户的判定必须由业务层主动调用 findByPublicIdAndUser_Id 完成。
 */
/**
 * 会话的数据访问接口。
 */
public interface ChatSessionRepository extends JpaRepository<ChatSession, Long> {

    /** 学生继续对话时，必须校验会话属于当前用户。 */
    Optional<ChatSession> findByPublicIdAndUser_Id(String publicId, Long userId);

    /** 学生会话历史列表：按最近活跃时间倒序。 */
    List<ChatSession> findByUser_IdOrderByUpdatedAtDesc(Long userId);

    /** 管理员查看会话详情时需要连同用户信息一起加载。 */
    @EntityGraph(attributePaths = "user")
    Optional<ChatSession> findByPublicId(String publicId);
}
