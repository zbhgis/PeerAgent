package com.peeragent.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
/**
 * 共享 WebClient.Builder。
 *
 * <p>模型服务、embedding 服务和 HTTP MCP 工具都复用这个 Builder，便于统一扩展超时、
 * 日志或代理设置。</p>
 *
 * 【WebClientConfig 实现】
 * 功能定位：提供一个全局共享的 {@link WebClient.Builder} 单例 Bean，供多处 HTTP
 * 调用方注入后 {@code build()} 各自带不同 baseUrl 的客户端实例。
 * 实现细节：
 * 1. 核心机制：{@code WebClient.builder()} 返回一个 Builder 单例；Spring 会把
 *    Spring Boot 自动配置补充的默认 exchange strategies / codecs / filters 注入，
 *    各调用方（OpenAiEmbeddingClient、HttpExcelReportWriter、HttpAlertNotifier 等）
 *    注入同一 Builder 后各自 build 独立客户端。
 * 2. 设计取舍：在此集中成 Bean 的意义在于——日后统一加全局超时、重试或日志 filter
 *    时只改一处；当前为零配置最小实现，超时等走各调用方自身的默认值。
 * 3. 数据流：调用方构造时 {@code builder.baseUrl(url).build()} → 每次 HTTP 调用
 *    经 Reactor Netty 发出，不影响安全过滤器链。
 */
public class WebClientConfig {

    @Bean
    public WebClient.Builder webClientBuilder() {
        return WebClient.builder();
    }
}
