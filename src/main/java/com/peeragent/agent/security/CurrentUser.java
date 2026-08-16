package com.peeragent.agent.security;

import com.peeragent.agent.domain.UserAccount;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Spring Security 使用的当前用户对象。
 *
 * <p>在 UserDetails 中保留数据库用户 id 和显示名，业务接口可直接拿到当前账号信息。</p>
 *
 * 【CurrentUser 实现】
 * 功能定位：把 JPA 实体 {@link com.peeragent.agent.domain.UserAccount} 适配为
 * Security 的 {@link UserDetails}，让认证上下文携带业务需要的 id 与 displayName。
 * 实现细节：
 * 1. 数据流：登录/remember-me 认证时由 {@link CurrentUserDetailsService#findByUsername}
 *    构造；成功处理后 principal 即为本对象（见 JsonLoginSuccessHandler 强转使用）。
 * 2. 权限映射：{@code user.getRoles()}（如 "ROLE_ADMIN"/"ROLE_USER"）逐个包成
 *    {@link SimpleGrantedAuthority} 并收集为不可变 Set，供 hasRole("ADMIN") 等
 *    授权表达式使用。
 * 3. 安全边界：password 字段原样持有散列值仅用于框架比对，任何业务 DTO / JSON
 *    序列化均不得暴露它；enabled 直接透传 {@code user.isEnabled()}，供
 *    UserDetailsService 的 enabled 过滤与认证判定使用。
 */
public class CurrentUser implements UserDetails {

    private final Long id;
    private final String username;
    private final String password;
    private final String displayName;
    private final boolean enabled;
    private final Set<GrantedAuthority> authorities;

    public CurrentUser(UserAccount user) {
        this.id = user.getId();
        this.username = user.getUsername();
        this.password = user.getPassword();
        this.displayName = user.getDisplayName();
        this.enabled = user.isEnabled();
        this.authorities = user.getRoles().stream()
                .map(SimpleGrantedAuthority::new)
                .collect(Collectors.toUnmodifiableSet());
    }

    public Long getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
