package com.peeragent.agent.config;

import com.peeragent.agent.service.knowledge.EmbeddingClient;
import com.peeragent.agent.service.knowledge.OpenAiEmbeddingClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

@Configuration
/**
 * RAG 向量化客户端配置。
 *
 * <p>KnowledgeService 通过 EmbeddingClient 获取文本向量；如果没有配置 API Key，
 * 客户端会返回空向量并触发本地检索兜底。</p>
 *
 * 【EmbeddingConfig 实现】
 * 功能定位：装配 {@link EmbeddingClient}（当前为 {@link OpenAiEmbeddingClient}），
 * 供 RAG 切块入库与查询时的文本向量化使用。
 * 实现细节：
 * 1. 核心机制：单一 {@link #embeddingClient} Bean 注入
 *    {@code PeerAgentProperties}（读 {@code peeragent.embedding.*}：
 *    baseUrl/apiKey/model，环境变量 PEERAGENT_EMBEDDING_BASE_URL /
 *    PEERAGENT_EMBEDDING_API_KEY / PEERAGENT_EMBEDDING_MODEL 可覆盖）与共享
 *    {@code WebClient.Builder}，构造 OpenAiEmbeddingClient。
 * 2. 设计取舍：未配置 apiKey 时不报错，由客户端返回空向量并让 KnowledgeService
 *    走本地关键词/无向量检索兜底，保证零配置演示可用；生产接 Chroma 时配置真实
 *    key 即可切换为语义向量。
 * 3. 数据流：KnowledgeService → EmbeddingClient.embed → OpenAI Embedding API →
 *    向量写 Chroma / 用于检索；向量化失败不阻断聊天主链路。
 */
public class EmbeddingConfig {

    @Bean
    public EmbeddingClient embeddingClient(
            PeerAgentProperties properties,
            WebClient.Builder webClientBuilder
    ) {
        return new OpenAiEmbeddingClient(properties, webClientBuilder);
    }
}
