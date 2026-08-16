package com.peeragent.agent.service.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.peeragent.agent.config.PeerAgentProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * OpenAI 兼容 embedding 客户端。
 *
 * <p>用于把上传知识和查询文本转换成向量；未配置 API Key 时保持无副作用返回空结果。</p>
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：EmbeddingClient 接口的 OpenAI 兼容实现 —— 调用 /v1/embeddings 接口把
 * 文本转成 float 向量；无 API key 时优雅降级返回空向量，让 RAG 走本地检索。
 * 实现细节：
 * 1. 配置来自 peeragent.embedding.base-url（默认 https://api.openai.com）、
 *    api-key（默认空）、model（默认 text-embedding-3-small）；有 key 时才带
 *    Authorization: Bearer 头，否则不带头（兼容本地 OpenAI 兼容服务）。
 * 2. 请求体固定 model + input + encoding_format=float；取响应 data[0].embedding 数组。
 * 3. 降级路径：api-key 为空、文本为空、响应结构异常（无 data/embedding 或非数组）时
 *    一律返回空列表 —— 这是全局约定（空 = 无向量），KnowledgeService 会自动回退
 *    到本地 embedding / BM25 检索，绝不把异常抛给业务层。
 * 4. 同步阻塞：.block() 等待响应，适合知识检索这种低频同步调用场景。
 */
public class OpenAiEmbeddingClient implements EmbeddingClient {

    private final PeerAgentProperties properties;
    private final WebClient webClient;

    public OpenAiEmbeddingClient(PeerAgentProperties properties, WebClient.Builder webClientBuilder) {
        this.properties = properties;
        WebClient.Builder builder = webClientBuilder.baseUrl(properties.getEmbedding().getBaseUrl());
        if (!properties.getEmbedding().getApiKey().isBlank()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getEmbedding().getApiKey());
        }
        this.webClient = builder.build();
    }

    /**
     * 文本 → 向量。无 API key / 空文本 / 响应异常时返回空列表（走全局降级协议）。
     * 核心步骤：1) 前置校验（key 与文本）；2) POST /v1/embeddings；
     * 3) 提取 data[0].embedding 并转为 List<Double>。
     */
    @Override
    public List<Double> embed(String text) {
        // API Key 为空时直接返回空向量，让 RAG 使用本地检索兜底。
        if (properties.getEmbedding().getApiKey().isBlank() || text == null || text.isBlank()) {
            return List.of();
        }
        Map<String, Object> body = Map.of(
                "model", properties.getEmbedding().getModel(),
                "input", text,
                "encoding_format", "float"
        );
        JsonNode response = webClient.post()
                .uri("/v1/embeddings")
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .block();
        JsonNode embedding = response == null
                ? null
                : response.path("data").path(0).path("embedding");
        // 服务端响应异常时不抛给业务层，返回空结果交给 KnowledgeService 回退。
        if (embedding == null || !embedding.isArray()) {
            return List.of();
        }
        List<Double> values = new ArrayList<>(embedding.size());
        embedding.forEach(value -> values.add(value.asDouble()));
        return values;
    }

    /** 返回当前 embedding 模型名（peeragent.embedding.model），供日志/运维展示。 */
    @Override
    public String modelName() {
        return properties.getEmbedding().getModel();
    }
}
