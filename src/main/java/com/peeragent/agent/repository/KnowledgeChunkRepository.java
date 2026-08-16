package com.peeragent.agent.repository;

import com.peeragent.agent.domain.KnowledgeChunk;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【KnowledgeChunkRepository 知识库切块数据访问接口】
 * 功能定位：对 knowledge_chunks 表的 Spring Data JPA 仓库，服务知识库切块的入库、检索上下文补齐与清理。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;KnowledgeChunk, Long&gt;，主键类型 Long。
 * 2. findTop20BySourceOrderByCreatedAtDesc：按来源取最近 20 条切块（时间倒序），供来源预览/调试。
 * 3. findBySourceAndSourceIndexBetweenOrderBySourceIndexAsc：检索命中后取某来源 index 区间内的相邻切块
 *    （按 sourceIndex 升序），用于补齐上下文窗口。
 * 4. countBySource：统计某来源已入库切块数，判断内置或上传来源是否已入库。
 * 5. deleteBySource：按来源删除全部旧切块，同名文件重新上传时先清理再入库。
 * 6. 边界：source 非唯一列，删除/统计均按来源整体操作；勿按 id 逐条清理同源切块。
 */
/**
 * 知识库切块的数据访问接口。
 */
public interface KnowledgeChunkRepository extends JpaRepository<KnowledgeChunk, Long> {

    /** 按来源取最近 20 条切块，用于来源内容预览/调试。 */
    List<KnowledgeChunk> findTop20BySourceOrderByCreatedAtDesc(String source);

    /** 检索命中后取相邻切块，用于补齐上下文。 */
    List<KnowledgeChunk> findBySourceAndSourceIndexBetweenOrderBySourceIndexAsc(
            String source,
            int startIndex,
            int endIndex
    );

    /** 判断内置或上传来源是否已经入库。 */
    long countBySource(String source);

    /** 同名文件重新上传时清理旧切块。 */
    void deleteBySource(String source);
}
