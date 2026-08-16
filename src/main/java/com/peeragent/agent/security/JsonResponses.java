package com.peeragent.agent.security;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import reactor.core.publisher.Mono;

/**
 * 安全层 JSON 响应写入工具。
 *
 * <p>安全过滤器链在 MVC 之外，需手动写状态码、Content-Type 与 JSON 体。</p>
 *
 * 【JsonResponses 实现】
 * 功能定位：安全过滤器链（entry point / 登录成功 / 登录失败 / 登出成功）共用的
 * 响应写入工具，避免各处重复「setStatusCode + setContentType + writeWith」样板。
 * 实现细节：
 * 1. 核心机制：静态方法 {@link #write} 依次设置状态码与 {@code application/json}
 *    头，用注入的 ObjectMapper 把 body 序列化为字节，再经
 *    {@code response.bufferFactory().wrap(bytes)} 包装后
 *    {@code writeWith(Mono.just(...))} 写入——这是 WebFlux 手写响应的标准写法。
 * 2. 序列化失败（如 body 含无法序列化的对象）直接 {@code Mono.error} 上抛，由
 *    WebFlux 全局错误处理兜底，保证响应不会半写。
 * 3. 包级私有工具类：final + 私有构造器，仅供 security 包内部四个处理器/入口点调用。
 */
final class JsonResponses {

    private JsonResponses() {
    }

    static Mono<Void> write(ServerHttpResponse response, HttpStatus status, Object body, ObjectMapper mapper) {
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        try {
            byte[] bytes = mapper.writeValueAsBytes(body);
            return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
        } catch (JsonProcessingException ex) {
            return Mono.error(ex);
        }
    }
}
