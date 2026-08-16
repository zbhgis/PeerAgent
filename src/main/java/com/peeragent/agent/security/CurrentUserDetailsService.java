package com.peeragent.agent.security;

import com.peeragent.agent.repository.UserAccountRepository;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
/**
 * 登录认证时的账号加载服务。
 *
 * <p>项目使用响应式 WebFlux，但 JPA 是阻塞访问，因此查询放到 boundedElastic 线程池。</p>
 *
 * 【CurrentUserDetailsService 实现】
 * 功能定位：认证管道的用户来源——把阻塞式 JPA 账号查询适配为
 * {@link ReactiveUserDetailsService}，供
 * {@code UserDetailsRepositoryReactiveAuthenticationManager} 在登录、以及
 * ServerRememberMeServices 在 remember-me 恢复时调用。
 * 实现细节：
 * 1. 核心机制：{@code Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())}
 *    把 JPA 同步查询包成异步 Mono，并调度到 boundedElastic 线程池执行，避免阻塞
 *    Netty 事件循环线程。
 * 2. 数据流：查询 {@link UserAccountRepository#findByUsername} → 命中则映射为
 *    {@link CurrentUser} 并上转型为 {@link UserDetails}；未命中抛
 *    {@link UsernameNotFoundException}（认证管理器转成 BadCredentialsException 语义，
 *    remember-me 侧则触发 Cookie 惰性清除）。
 * 3. 安全边界：异常信息含用户名仅写入日志用于排查；对外响应统一由
 *    JsonLoginFailureHandler 给出「账号或密码错误」，不泄露账号是否存在。
 */
public class CurrentUserDetailsService implements ReactiveUserDetailsService {

    private final UserAccountRepository userAccountRepository;

    public CurrentUserDetailsService(UserAccountRepository userAccountRepository) {
        this.userAccountRepository = userAccountRepository;
    }

    @Override
    public Mono<UserDetails> findByUsername(String username) {
        // 阻塞 JPA 查询封装进 Mono 并切到 boundedElastic 线程池执行；
        // 查不到账号时抛 UsernameNotFoundException，由上层决定失败语义。
        return Mono.fromCallable(() -> userAccountRepository.findByUsername(username)
                        .map(CurrentUser::new)
                        .map(UserDetails.class::cast)
                        .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username)))
                .subscribeOn(Schedulers.boundedElastic());
    }
}
