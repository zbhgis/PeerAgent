package com.peeragent.agent.service.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.KnowledgeChunk;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
/**
 * Chroma 向量库网关。
 *
 * <p>当 use-chroma=true 时，把知识库切块镜像到外部向量库，并优先从 Chroma 检索。</p>
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：对 Chroma REST API 的薄封装 —— 集合懒创建（ensureCollection）、chunk 镜像
 * （mirror）、按 source 删除（deleteSource）、向量检索（query）。它是 RAG 检索链路的
 * 语义召回路，配置项为 peeragent.knowledge.chroma-base-url / chroma-collection / use-chroma。
 * 实现细节：
 * 1. 通过 WebClient（baseUrl = chroma-base-url，默认 http://localhost:18000）调用
 *    /api/v1/collections 系列端点，collection 名默认 peeragent_knowledge。
 * 2. 所有写操作（add/delete/创建 collection）都用 .onErrorComplete() 吞掉异常 ——
 *    本地数据库仍是主存储，Chroma 只是可选检索加速层，写失败不影响主链路。
 * 3. query 的降级：Chroma 调用异常或响应不可解析时返回空列表，由 KnowledgeService
 *    回退到本地 embedding 余弦检索；include=documents/metadatas/distances 只取需要的字段。
 * 4. 距离转分数：Chroma 返回的是 L2/余弦距离，这里用 score = 1.0 - distance 转成相似度。
 * 5. 并发考虑：collectionEnsured 用 volatile 缓存「集合已确保存在」状态，
 *    避免每次调用都重复请求创建集合；即便请求失败也置 true（幂等容忍）。
 */
public class ChromaGateway {

    private final PeerAgentProperties properties;
    private final WebClient webClient;
    private volatile boolean collectionEnsured;

    public ChromaGateway(PeerAgentProperties properties, WebClient.Builder webClientBuilder) {
        this.properties = properties;
        this.webClient = webClientBuilder.baseUrl(properties.getKnowledge().getChromaBaseUrl()).build();
    }

    /**
     * 把单个 chunk 镜像（add）到 Chroma，id 用 chunk 的数据库主键，metadata 带 source/sourceIndex。
     * use-chroma=false 时直接跳过；写失败被 onErrorComplete 吞掉，不影响本地入库。
     */
    public void mirror(KnowledgeChunk chunk) {
        if (!properties.getKnowledge().isUseChroma()) {
            return;
        }
        // 本地数据库仍是主存储；Chroma 只是可选检索加速层。
        ensureCollection();
        Map<String, Object> body = Map.of(
                "ids", List.of(String.valueOf(chunk.getId())),
                "documents", List.of(chunk.getContent()),
                "metadatas", List.of(Map.of(
                        "source", chunk.getSource(),
                        "sourceIndex", chunk.getSourceIndex()))
        );
        webClient.post()
                .uri("/api/v1/collections/{collection}/add", properties.getKnowledge().getChromaCollection())
                .bodyValue(body)
                .retrieve()
                .toBodilessEntity()
                .onErrorComplete()
                .block();
    }

    /**
     * Chroma 向量检索：n_results=topK，返回 documents/metadatas/distances 并转成 SearchResult。
     * use-chroma=false 或调用/解析异常时返回空列表，交给 KnowledgeService 回退本地检索。
     */
    public List<SearchResult> query(String text, int topK) {
        if (!properties.getKnowledge().isUseChroma()) {
            return List.of();
        }
        ensureCollection();
        Map<String, Object> body = Map.of(
                "query_texts", List.of(text),
                "n_results", topK,
                "include", List.of("documents", "metadatas", "distances")
        );
        try {
            JsonNode response = webClient.post()
                    .uri("/api/v1/collections/{collection}/query", properties.getKnowledge().getChromaCollection())
                    .bodyValue(body)
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .block();
            return parseResults(response);
        } catch (Exception ignored) {
            // 外部向量库不可用时返回空结果，让 KnowledgeService 回退到本地检索。
            return List.of();
        }
    }

    /**
     * 按 source 删除 Chroma 中的全部镜像 chunk，与 KnowledgeService.ingest 的清旧同步。
     * use-chroma=false 或删除失败时静默跳过（onErrorComplete）。
     */
    public void deleteSource(String source) {
        if (!properties.getKnowledge().isUseChroma()) {
            return;
        }
        ensureCollection();
        Map<String, Object> body = Map.of("where", Map.of("source", source));
        webClient.post()
                .uri("/api/v1/collections/{collection}/delete", properties.getKnowledge().getChromaCollection())
                .bodyValue(body)
                .retrieve()
                .toBodilessEntity()
                .onErrorComplete()
                .block();
    }

    /**
     * 解析 Chroma query 响应：取第 0 组（单 query 文本）的 documents/ids/metadatas/distances，
     * 逐条组装 SearchResult，score = 1.0 - distance；id 非数字时置空（退化为内容去重键）。
     */
    private List<SearchResult> parseResults(JsonNode response) {
        if (response == null) {
            return List.of();
        }
        List<SearchResult> results = new ArrayList<>();
        JsonNode docs = response.path("documents").path(0);
        JsonNode ids = response.path("ids").path(0);
        JsonNode metadatas = response.path("metadatas").path(0);
        JsonNode distances = response.path("distances").path(0);
        for (int i = 0; i < docs.size(); i++) {
            Long id = parseId(ids.path(i).asText());
            double score = 1.0 - distances.path(i).asDouble(1.0);
            String source = metadatas.path(i).path("source").asText("chroma");
            results.add(new SearchResult(id, source, docs.path(i).asText(), score));
        }
        return results;
    }

    /** 把 Chroma 的字符串 id 解析为 Long；解析失败返回 null（不阻断整批结果）。 */
    private Long parseId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * 确保 collection 已创建：首次调用时 POST /api/v1/collections 创建（同名则幂等成功），
     * 之后由 volatile collectionEnsured 短路；创建失败也置 true，避免重复打失败请求。
     */
    private void ensureCollection() {
        if (collectionEnsured) {
            return;
        }
        try {
            webClient.post()
                    .uri("/api/v1/collections")
                    .bodyValue(Map.of("name", properties.getKnowledge().getChromaCollection()))
                    .retrieve()
                    .toBodilessEntity()
                    .onErrorComplete()
                    .block();
        } finally {
            collectionEnsured = true;
        }
    }
}
