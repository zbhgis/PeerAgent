package com.peeragent.agent.repository;

import com.peeragent.agent.domain.AlertRecord;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【AlertRecordRepository 预警发送记录数据访问接口】
 * 功能定位：对 alert_records 表的 Spring Data JPA 仓库，服务单报告预警明细与管理员后台预警列表。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;AlertRecord, Long&gt;，主键类型 Long。
 * 2. findByReport_Id：按报告 id 取该报告的所有预警记录（一条报告可能对应多个收件人），
 *    用于报告详情页展示各收件人的发送状态/重试次数。
 * 3. findTop100ByOrderByCreatedAtDesc：管理员后台预警总览，最近 100 条，借助 @EntityGraph
 *    一次加载 report + report.user + report.session，避免懒加载 N+1 反复查询。
 * 4. 边界：查询结果按收件人维度展开；需要报告、学生账号、会话信息时务必走带 EntityGraph 的查询方法。
 */
/**
 * 预警发送记录的数据访问接口。
 */
public interface AlertRecordRepository extends JpaRepository<AlertRecord, Long> {

    /** 取某心理报告的全部预警发送记录（每个收件人一条）。 */
    List<AlertRecord> findByReport_Id(Long reportId);

    /**
     * 管理员后台列表需要同时展示报告、学生账号和会话 id，使用 EntityGraph 避免懒加载反复查询。
     */
    @EntityGraph(attributePaths = {"report", "report.user", "report.session"})
    List<AlertRecord> findTop100ByOrderByCreatedAtDesc();
}
