package com.peeragent.agent.service.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.domain.UserMemoryItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
/**
 * 用户画像记忆 Chroma 网关。
 *
 * <p>MySQL/H2 保存可审计的画像条目；Chroma 只保存语义检索索引，
 * 用于按当前输入召回相关长期记忆。</p>
 *
 * <p>【画像向量召回实现】
 * 功能定位：把 UserProfileMemoryService 写入的画像条目镜像到 Chroma collection，并支持按当前输入做语义
 * 召回与按 memoryId 删除，是用户画像记忆的向量检索网关。</p>
 * 实现细节：
 * 1. 数据来源/存储介质：通过 WebClient 调用 Chroma HTTP API（/api/v1/collections/...），collection 名为
 *    memory.chroma-collection（默认 peeragent_user_memory），是否启用受 memory.use-chroma 开关控制。
 * 2. 核心读写流程：mirror() 按「先删后增」写入画像，document 为「类型：摘要 + 证据」，metadata 含 memoryId /
 *    userId / type / sourceSessionId；query() 带 userId 过滤条件（where）检索 topK 条，把 distance 换算为
 *    score = 1 - distance 返回；delete() 按 memoryId 移除向量。
 * 3. 与上下层模块的衔接：由 UserProfileMemoryService 在 upsert / deleteMemory / prune 时分别调用 mirror() /
 *    delete()，在 profileBrief() 中调用 query() 做语义召回；Chroma 无结果时由 UserProfileMemoryService
 *    回退 MySQL 最近记录。
 * 4. 配置项：memory.use-chroma（是否启用）、memory.chroma-base-url（默认 http://localhost:8000）、
 *    memory.chroma-collection（默认 peeragent_user_memory）、memory.top-k（每轮召回条数）。
 * 5. 边界与错误处理：ensureCollection() 惰性确保 collection 存在，失败也置已检查标记避免重复探测；全部
 *    HTTP 调用 onErrorComplete 静默吞错，query() 异常返回空列表，保证 Chroma 不可用时画像链路不阻断主流程。
 */
public class UserMemoryChromaGateway {

    private final PeerAgentProperties properties;
    private final WebClient webClient;
    private volatile boolean collectionEnsured;

    public UserMemoryChromaGateway(PeerAgentProperties properties, WebClient.Builder webClientBuilder) {
        this.properties = properties;
        this.webClient = webClientBuilder.baseUrl(properties.getMemory().getChromaBaseUrl()).build();
    }

    /**
     * 镜像单条画像到 Chroma：先删同 ID 向量再增（幂等），document 含类型/摘要/证据，metadata 记录
     * memoryId、userId、type 与来源会话；未启用 Chroma 或 ID 为空时直接跳过。
     */
    public void mirror(UserMemoryItem item) {
        if (!properties.getMemory().isUseChroma() || item.getId() == null) {
            return;
        }
        ensureCollection();
        delete(item.getId());
        Map<String, Object> body = Map.of(
                "ids", List.of(chromaId(item.getId())),
                "documents", List.of(document(item)),
                "metadatas", List.of(metadata(item))
        );
        webClient.post()
                .uri("/api/v1/collections/{collection}/add", properties.getMemory().getChromaCollection())
                .bodyValue(body)
                .retrieve()
                .toBodilessEntity()
                .onErrorComplete()
                .block();
    }

    /**
     * 按当前输入语义召回画像：按 userId 过滤、取 topK 条，把 distance 转成 0~1 相似度得分返回；
     * 未启用 Chroma、参数为空或查询异常时返回空列表。
     */
    public List<UserMemoryMatch> query(Long userId, String text, int topK) {
        if (!properties.getMemory().isUseChroma() || userId == null || text == null || text.isBlank()) {
            return List.of();
        }
        ensureCollection();
        Map<String, Object> body = Map.of(
                "query_texts", List.of(text),
                "n_results", Math.max(1, topK),
                "where", Map.of("userId", String.valueOf(userId)),
                "include", List.of("metadatas", "distances")
        );
        try {
            JsonNode response = webClient.post()
                    .uri("/api/v1/collections/{collection}/query", properties.getMemory().getChromaCollection())
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .block();
            return parseMatches(response);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    /**
     * 按画像 memoryId 删除对应 Chroma 向量，保持与 MySQL 记录删除同步；未启用 Chroma 时直接跳过。
     */
    public void delete(Long memoryId) {
        if (!properties.getMemory().isUseChroma() || memoryId == null) {
            return;
        }
        ensureCollection();
        webClient.post()
                .uri("/api/v1/collections/{collection}/delete", properties.getMemory().getChromaCollection())
                .bodyValue(Map.of("ids", List.of(chromaId(memoryId))))
                .retrieve()
                .toBodilessEntity()
                .onErrorComplete()
                .block();
    }

    /**
     * 解析 Chroma 查询响应：取第一组 metadatas/distances，逐条解析 memoryId 并换算相似度得分
     * （score = 1 - distance，distance 缺失按 1.0），非法 memoryId 跳过。
     */
    private List<UserMemoryMatch> parseMatches(JsonNode response) {
        if (response == null) {
            return List.of();
        }
        List<UserMemoryMatch> matches = new ArrayList<>();
        JsonNode metadatas = response.path("metadatas").path(0);
        JsonNode distances = response.path("distances").path(0);
        for (int i = 0; i < metadatas.size(); i++) {
            Long memoryId = parseLong(metadatas.path(i).path("memoryId").asText());
            if (memoryId != null) {
                double score = 1.0 - distances.path(i).asDouble(1.0);
                matches.add(new UserMemoryMatch(memoryId, score));
            }
        }
        return matches;
    }

    private Map<String, Object> metadata(UserMemoryItem item) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("memoryId", String.valueOf(item.getId()));
        metadata.put("userId", String.valueOf(item.getUser().getId()));
        metadata.put("type", item.getType().name());
        ChatSession session = item.getSourceSession();
        if (session != null && session.getPublicId() != null) {
            metadata.put("sourceSessionId", session.getPublicId());
        }
        return metadata;
    }

    private String document(UserMemoryItem item) {
        String evidence = item.getEvidence() == null || item.getEvidence().isBlank()
                ? ""
                : "\n证据：" + item.getEvidence();
        return "%s：%s%s".formatted(item.getType().name(), item.getSummary(), evidence);
    }

    private String chromaId(Long memoryId) {
        return "memory:" + memoryId;
    }

    private Long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 惰性确保 Chroma collection 存在：首次调用时按配置名创建（失败也置标记，后续不再重复探测），
     * 之后每次读写直接使用该 collection。
     */
    private void ensureCollection() {
        if (collectionEnsured) {
            return;
        }
        try {
            webClient.post()
                    .uri("/api/v1/collections")
                    .bodyValue(Map.of("name", properties.getMemory().getChromaCollection()))
                    .retrieve()
                    .toBodilessEntity()
                    .onErrorComplete()
                    .block();
        } finally {
            collectionEnsured = true;
        }
    }

    public record UserMemoryMatch(Long memoryId, double score) {
    }
}
