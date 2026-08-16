package com.peeragent.agent.config;

import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.repository.UserAccountRepository;
import com.peeragent.agent.service.knowledge.KnowledgeIngestionService;
import java.util.Set;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 启动数据初始化：播种演示账号 + 同步内置知识库。
 *
 * 【DataInitializer 实现】
 * 功能定位：应用启动后（{@link ApplicationRunner}）以最高优先级执行的种子逻辑，
 * 保证首次运行即有可登录的演示账号、RAG 知识库有内置文档可检索。
 * 实现细节：
 * 1. 触发时机：{@code @Order(Ordered.HIGHEST_PRECEDENCE)} 使其在所有其他
 *    ApplicationRunner/CommandLineRunner 之前执行；依赖注入 PasswordEncoder、
 *    UserAccountRepository 与 KnowledgeIngestionService。
 * 2. 核心机制：{@link #seedUsers} 先查 {@code userAccountRepository.count() > 0}
 *    作为幂等闸门——已存在任何用户就跳过播种（避免重复执行重复建号）；
 *    {@link #run} 随后无条件调用 {@code syncClasspathKnowledge()}，由知识库服务
 *    按 source 去重补齐/刷新 classpath 内置文档。
 * 3. 账号设计：admin/ROLE_ADMIN+ROLE_USER 用于后台报告查看；student/ROLE_USER
 *    用于聊天演示。密码经 BCrypt 编码后入库，绝不存明文。
 * 4. 安全边界：演示账号仅限本地/开发环境。对外部署前必须按 README 要求替换本类
 *    的播种机制与 Compose 口令，否则默认口令 admin123/student123 会构成入侵面。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DataInitializer implements ApplicationRunner {

    private final UserAccountRepository userAccountRepository;
    private final PasswordEncoder passwordEncoder;
    private final KnowledgeIngestionService knowledgeIngestionService;

    public DataInitializer(
            UserAccountRepository userAccountRepository,
            PasswordEncoder passwordEncoder,
            KnowledgeIngestionService knowledgeIngestionService
    ) {
        this.userAccountRepository = userAccountRepository;
        this.passwordEncoder = passwordEncoder;
        this.knowledgeIngestionService = knowledgeIngestionService;
    }

    @Override
    public void run(ApplicationArguments args) {
        // 首次启动准备演示账号；内置知识库会按 source 补齐或刷新。
        seedUsers();
        knowledgeIngestionService.syncClasspathKnowledge();
    }

    /** 幂等播种演示账号：库里已有任意用户则整体跳过，避免重复插入。 */
    private void seedUsers() {
        if (userAccountRepository.count() > 0) {
            return;
        }
        // 管理员账号用于后台查看，学生账号用于正常聊天体验。
        UserAccount admin = new UserAccount();
        admin.setUsername("admin");
        admin.setDisplayName("Counselor Admin");
        admin.setPassword(passwordEncoder.encode("admin123"));
        admin.setRoles(Set.of("ROLE_ADMIN", "ROLE_USER"));
        userAccountRepository.save(admin);

        UserAccount student = new UserAccount();
        student.setUsername("student");
        student.setDisplayName("Demo Student");
        student.setPassword(passwordEncoder.encode("student123"));
        student.setRoles(Set.of("ROLE_USER"));
        userAccountRepository.save(student);
    }
}
