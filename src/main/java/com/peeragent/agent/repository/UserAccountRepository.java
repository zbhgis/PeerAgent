package com.peeragent.agent.repository;

import com.peeragent.agent.domain.UserAccount;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 【UserAccountRepository 用户账号数据访问接口】
 * 功能定位：对 user_accounts 表的 Spring Data JPA 仓库，提供登录认证与账号管理查询。
 * 实现细节：
 * 1. 继承 JpaRepository&lt;UserAccount, Long&gt;，主键类型 Long，自动获得按 id 的增删改查与分页。
 * 2. 派生查询 findByUsername：登录认证时按唯一登录名加载账号，返回 Optional（无此用户时为空）。
 * 3. 使用方：SecurityConfig 登录流程加载账号并做 BCrypt 密码比对；DataInitializer 播种演示账号时判断是否已存在。
 * 4. 边界：username 列唯一，故 findByUsername 结果唯一；加载结果不含 roles 之外的级联数据（懒加载按需取）。
 */
/**
 * 用户账号的数据访问接口。
 */
public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {

    /** 登录认证时按用户名加载账号。 */
    Optional<UserAccount> findByUsername(String username);
}
