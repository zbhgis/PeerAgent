package com.peeragent.agent.repository;

import com.peeragent.agent.domain.PsychologicalReport;
import com.peeragent.agent.domain.ToolStatus;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【PsychologicalReportRepository 心理报告数据访问接口】
 * 功能定位：对 psychological_reports 表的 Spring Data JPA 仓库，服务学生报告查询与管理员后台报告/Excel 记录。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;PsychologicalReport, Long&gt;，主键类型 Long。
 * 2. findTop50ByUser_IdOrderByCreatedAtDesc：按 user_id 取当前用户最近 50 条报告（时间倒序），
 *    保留给接口扩展；@EntityGraph 一次加载 user + session，避免 N+1。
 * 3. findTop100ByOrderByCreatedAtDesc：管理员后台报告总览，最近 100 条，同样 EntityGraph 预加载关联。
 * 4. findTop100ByExcelStatusOrderByCreatedAtDesc：Excel 写入记录页只取指定写入状态的报告
 *    （通常传 SUCCESS），按创建时间倒序。
 * 5. 边界：三个查询均带 Top 上限，防止大文本 content 批量加载过重；仅后台与管理使用，学生端不直接消费。
 */
/**
 * 心理报告的数据访问接口。
 */
public interface PsychologicalReportRepository extends JpaRepository<PsychologicalReport, Long> {

    /** 当前用户自己的报告查询，主要保留给接口扩展。 */
    @EntityGraph(attributePaths = {"user", "session"})
    List<PsychologicalReport> findTop50ByUser_IdOrderByCreatedAtDesc(Long userId);

    /** 管理员后台报告列表。 */
    @EntityGraph(attributePaths = {"user", "session"})
    List<PsychologicalReport> findTop100ByOrderByCreatedAtDesc();

    /** Excel 写入记录页面只需要写入成功的报告。 */
    @EntityGraph(attributePaths = {"user", "session"})
    List<PsychologicalReport> findTop100ByExcelStatusOrderByCreatedAtDesc(ToolStatus excelStatus);
}
