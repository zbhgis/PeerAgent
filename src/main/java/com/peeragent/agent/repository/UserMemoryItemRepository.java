package com.peeragent.agent.repository;

import com.peeragent.agent.domain.UserMemoryItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【UserMemoryItemRepository 用户画像记忆数据访问接口】
 * 功能定位：对 user_memory_items 表的 Spring Data JPA 仓库，服务画像记忆的召回、展示与合并更新。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;UserMemoryItem, Long&gt;，主键类型 Long。
 * 2. findTop12ByUser_IdOrderByUpdatedAtDesc：按 user_id 取该用户最近更新的 12 条画像记忆，
 *    供 UserProfileMemoryService 画像展示/记忆注入（Top 上限控制上下文体积）。
 * 3. findByUser_IdOrderByUpdatedAtDesc：按 user_id 取该用户全部画像记忆（时间倒序），
 *    用于完整画像列表/统计等全量场景。
 * 4. 边界：两个查询都按 UserMemoryItem 的懒加载关联 user 过滤；需联表展示来源会话时注意懒加载性能。
 */
/**
 * 用户画像记忆的数据访问接口。
 */
public interface UserMemoryItemRepository extends JpaRepository<UserMemoryItem, Long> {

    /** 取该用户最近更新的 12 条画像记忆，用于画像展示与记忆注入（限制上下文体积）。 */
    List<UserMemoryItem> findTop12ByUser_IdOrderByUpdatedAtDesc(Long userId);

    /** 取该用户全部画像记忆，按更新时间倒序，用于完整画像列表。 */
    List<UserMemoryItem> findByUser_IdOrderByUpdatedAtDesc(Long userId);
}
