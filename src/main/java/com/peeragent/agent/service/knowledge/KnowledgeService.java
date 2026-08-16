package com.peeragent.agent.service.knowledge;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.KnowledgeChunk;
import com.peeragent.agent.repository.KnowledgeChunkRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
/**
 * RAG 知识库核心服务。
 *
 * <p>负责知识入库、向量写入、检索排序和命中上下文扩展，是咨询/风险回答的知识来源。</p>
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：知识库的「入库 + 混合检索」核心。负责知识切块入库、向量/倒排双路召回、
 * 归一化融合、二阶段重排与命中上下文扩展，是咨询（CONSULT）/ 风险（RISK）链路的知识来源。
 * 实现细节：
 * 1. 检索流程：query →（上层 KnowledgeAgent 已完成意图路由，仅咨询/风险进入本服务）
 *    → 候选召回（Chroma 向量 + BM25 倒排，候选数 = max(topK*4, 20, reranker-candidate-limit)）
 *    → 双路归一化融合（mergeHybridResults）→ KnowledgeReranker 二阶段重排
 *    → 命中最佳片段上下文扩展（expandBestContext）→ 返回 topK 结果。
 * 2. 向量库与倒排的分工：ChromaGateway（语义召回）负责「意思相近但用词不同」的命中，
 *    Bm25Scorer（关键词召回）负责专有名词、术语的精确命中；两路并行召回后融合。
 *    Chroma 可用（peeragent.knowledge.use-chroma=true 且服务可达）时优先走向量；
 *    Chroma 返回空或不可用时自动回退到本地 embedding 余弦检索（retrieveByEmbedding）；
 *    embedding 也未配置（无 API key）时仅剩 BM25 关键词路，保证知识库永远可用。
 * 3. 混合融合策略：两路分数各自按本路最大分归一化，叠加排名衰减（1/(rank+1)），
 *    再按 VECTOR_WEIGHT=0.65 / BM25_WEIGHT=0.35 加权得到混合分，取 topK 进重排。
 * 4. chunk 切分与入库：KnowledgeChunker 按 peeragent.knowledge.chunk-size（默认 512）
 *    切块、chunk-overlap（默认 64）重叠；同一 source 重新入库时先清旧数据（DB + Chroma
 *    同步删）再全量重建，并把每个 chunk 镜像到 Chroma，本地库与向量库通过 chunkId 关联。
 * 5. 上下文扩展：检索命中后取最佳片段的前后相邻 chunk（sourceIndex±1）拼接
 *    （expandBestContext / expand），缓解切块边界导致的上下文断裂；扩展后按 chunkId 去重。
 * 6. 边界与性能考虑：embedding 失败、JSON 序列化失败、向量维度不匹配均被安全降级
 *    （吞异常返回空/0，不抛给上层）；检索为纯内存 + 外部向量库，chunk 数量增大时
 *    findAll() 全量加载是主要性能瓶颈。
 */
public class KnowledgeService {

    private static final double VECTOR_WEIGHT = 0.65;
    private static final double BM25_WEIGHT = 0.35;

    private final KnowledgeChunkRepository knowledgeChunkRepository;
    private final PeerAgentProperties properties;
    private final ChromaGateway chromaGateway;
    private final EmbeddingClient embeddingClient;
    private final KnowledgeReranker knowledgeReranker;
    private final ObjectMapper objectMapper;
    private final KnowledgeChunker chunker = new KnowledgeChunker();
    private final Bm25Scorer bm25Scorer = new Bm25Scorer();

    public KnowledgeService(
            KnowledgeChunkRepository knowledgeChunkRepository,
            PeerAgentProperties properties,
            ChromaGateway chromaGateway,
            EmbeddingClient embeddingClient,
            KnowledgeReranker knowledgeReranker,
            ObjectMapper objectMapper
    ) {
        this.knowledgeChunkRepository = knowledgeChunkRepository;
        this.properties = properties;
        this.chromaGateway = chromaGateway;
        this.embeddingClient = embeddingClient;
        this.knowledgeReranker = knowledgeReranker;
        this.objectMapper = objectMapper;
    }

    /**
     * 知识入库入口（同一 source 全量重建）。
     *
     * @param source  知识来源名（文件名或管理员指定的 source，会展示在后台列表）
     * @param content 原始文本内容（未切块）
     * @return 切分出的 chunk 数量
     * 核心步骤：1) KnowledgeChunker 按 chunk-size/chunk-overlap 切块；
     * 2) 删除该 source 的旧 chunk（DB deleteBySource + Chroma deleteSource 同步删）；
     * 3) 逐个写入 KnowledgeChunk（含 embedding JSON；无向量配置时留空，检索走本地兜底）；
     * 4) 镜像到 Chroma（仅 use-chroma=true 时）。
     * 整个方法在事务内执行，保证「清旧 + 重建」的原子性。
     */
    @Transactional
    public int ingest(String source, String content) {
        // 同一 source 重新上传时先清旧数据，保证后台知识库展示的是最新文件内容。
        List<String> chunks = chunker.chunk(
                content,
                properties.getKnowledge().getChunkSize(),
                properties.getKnowledge().getChunkOverlap());
        knowledgeChunkRepository.deleteBySource(source);
        chromaGateway.deleteSource(source);
        for (int index = 0; index < chunks.size(); index++) {
            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setSource(source);
            chunk.setSourceIndex(index);
            chunk.setContent(chunks.get(index));
            // 有 embedding 配置时写入向量；没有配置时保持为空，检索会自动走本地兜底。
            chunk.setEmbeddingJson(serializeEmbedding(safeEmbedding(chunks.get(index))));
            KnowledgeChunk saved = knowledgeChunkRepository.save(chunk);
            chromaGateway.mirror(saved);
        }
        return chunks.size();
    }

    /**
     * 检索入口：混合召回 → 双路融合 → 二阶段重排 → 上下文扩展。
     *
     * @param query 用户改写后的检索 query（上层已做意图路由，仅咨询/风险进入）
     * @param topK  期望返回的结果条数
     * @return 扩展后的 topK 个 SearchResult
     * 核心步骤：1) 参数校验，空 query 或 topK<=0 直接返回空列表；
     * 2) 候选上限 = max(topK*4, 20, reranker-candidate-limit)，保证 reranker 有足够候选；
     * 3) 向量路（retrieveByVector：Chroma 优先，失败回退本地 embedding）+ BM25 关键词路并行召回；
     * 4) mergeHybridResults 双路归一化融合；5) KnowledgeReranker 按语义相关性二阶段重排；
     * 6) expandBestContext 对最佳命中做相邻上下文扩展后返回。
     */
    @Transactional(readOnly = true)
    public List<SearchResult> retrieve(String query, int topK) {
        if (topK <= 0 || query == null || query.isBlank()) {
            return List.of();
        }
        int candidateLimit = Math.max(Math.max(topK * 4, 20), properties.getKnowledge().getRerankerCandidateLimit());
        List<KnowledgeChunk> chunks = knowledgeChunkRepository.findAll();
        List<SearchResult> vectorResults = retrieveByVector(query, candidateLimit, chunks);
        List<SearchResult> bm25Results = bm25Scorer.rank(query, chunks, candidateLimit);
        List<SearchResult> hybridCandidates = mergeHybridResults(vectorResults, bm25Results, candidateLimit);
        List<SearchResult> reranked = knowledgeReranker.rerank(query, hybridCandidates, topK);
        return expandBestContext(reranked, topK);
    }

    /**
     * 向量召回：Chroma 优先；Chroma 返回空（未启用/服务不可达/无命中）时，
     * 回退到本地 embedding 余弦检索（retrieveByEmbedding），保证向量路永远可用。
     */
    private List<SearchResult> retrieveByVector(String query, int limit, List<KnowledgeChunk> chunks) {
        List<SearchResult> chromaResults = chromaGateway.query(query, limit);
        if (!chromaResults.isEmpty()) {
            return chromaResults;
        }
        return retrieveByEmbedding(query, limit, chunks);
    }

    /**
     * 本地向量检索兜底：对 query 求 embedding，与库内每个 chunk 的 embeddingJson
     * 做余弦相似度（cosine）。query 无向量（无 API key）或 chunk 无向量时直接跳过，
     * 只保留 score>0 的结果并按分降序截取 topK。
     */
    private List<SearchResult> retrieveByEmbedding(String query, int topK, List<KnowledgeChunk> chunks) {
        List<Double> queryEmbedding = safeEmbedding(query);
        if (queryEmbedding.isEmpty()) {
            return List.of();
        }
        return chunks.stream()
                .map(chunk -> new SearchResult(
                        chunk.getId(),
                        chunk.getSource(),
                        chunk.getContent(),
                        cosine(queryEmbedding, parseEmbedding(chunk.getEmbeddingJson()))))
                .filter(result -> result.score() > 0.0)
                .sorted(Comparator.comparingDouble(SearchResult::score).reversed())
                .limit(topK)
                .toList();
    }

    /**
     * 混合结果融合：向量路与 BM25 路按 chunkId/source+content 去重合并。
     * 两路分数分别除以本路最大值归一化，叠加排名衰减后写入 HybridCandidate，
     * 最终以 VECTOR_WEIGHT*vectorScore + BM25_WEIGHT*bm25Score 输出并按分降序取 topK。
     */
    private List<SearchResult> mergeHybridResults(
            List<SearchResult> vectorResults,
            List<SearchResult> bm25Results,
            int topK
    ) {
        Map<String, HybridCandidate> candidates = new LinkedHashMap<>();
        double maxVectorScore = maxScore(vectorResults);
        double maxBm25Score = maxScore(bm25Results);
        mergeRoute(candidates, vectorResults, maxVectorScore, true);
        mergeRoute(candidates, bm25Results, maxBm25Score, false);
        return candidates.values().stream()
                .map(HybridCandidate::toSearchResult)
                .sorted(Comparator.comparingDouble(SearchResult::score).reversed())
                .limit(topK)
                .toList();
    }

    /**
     * 单路融合：把一路检索结果按「归一化分数(0.85) + 排名衰减(0.15)」折算成 routeScore，
     * 归并进候选 Map（按 candidateKey 去重）。vectorRoute=true 写入 vectorScore，
     * 否则写入 bm25Score；同一候选两路都命中时各自取最大值（Math.max）。
     */
    private void mergeRoute(
            Map<String, HybridCandidate> candidates,
            List<SearchResult> results,
            double maxScore,
            boolean vectorRoute
    ) {
        if (results.isEmpty() || maxScore <= 0.0) {
            return;
        }
        for (int rank = 0; rank < results.size(); rank++) {
            SearchResult result = results.get(rank);
            double normalizedScore = Math.max(0.0, result.score()) / maxScore;
            double rankBoost = 1.0 / (rank + 1.0);
            double routeScore = normalizedScore * 0.85 + rankBoost * 0.15;
            HybridCandidate candidate = candidates.computeIfAbsent(candidateKey(result), key -> new HybridCandidate(result));
            if (vectorRoute) {
                candidate.vectorScore = Math.max(candidate.vectorScore, routeScore);
            } else {
                candidate.bm25Score = Math.max(candidate.bm25Score, routeScore);
            }
        }
    }

    /** 取一路结果中的最大正分，用于归一化；无正分或为空时返回 0。 */
    private double maxScore(List<SearchResult> results) {
        return results.stream()
                .mapToDouble(SearchResult::score)
                .filter(score -> score > 0.0)
                .max()
                .orElse(0.0);
    }

    /** 候选去重键：有 chunkId 用 id 前缀，外部检索结果（无 id）退化为 source+content 组合。 */
    private String candidateKey(SearchResult result) {
        if (result.chunkId() != null) {
            return "id:" + result.chunkId();
        }
        return "content:" + result.source() + ":" + result.content();
    }

    /**
     * 上下文扩展：仅对排名第一的最佳命中做相邻 chunk 拼接（expand），
     * 其余结果按原顺序补齐并跳过与被扩展片段相同的 chunk，最终截断到 topK。
     */
    private List<SearchResult> expandBestContext(List<SearchResult> ranked, int topK) {
        if (ranked.isEmpty()) {
            return ranked;
        }
        // 命中片段前后各补一段，减少切块边界导致的上下文断裂。
        SearchResult best = ranked.get(0);
        SearchResult expanded = expand(best);
        List<SearchResult> results = new ArrayList<>();
        results.add(expanded);
        ranked.stream()
                .skip(1)
                .filter(result -> !sameChunk(result, expanded))
                .limit(Math.max(0, topK - 1))
                .forEach(results::add);
        return results;
    }

    /**
     * 单条扩展：按 chunk 的 source + sourceIndex±1 从数据库取相邻 chunk，
     * 用空行（\n\n）拼接成扩展上下文，弥补切块边界造成的语义断裂。
     * 无 chunkId（如 Chroma 外部结果）时原样返回。
     */
    private SearchResult expand(SearchResult result) {
        if (result.chunkId() == null) {
            return result;
        }
        return knowledgeChunkRepository.findById(result.chunkId())
                .map(chunk -> {
                    List<KnowledgeChunk> neighbors = knowledgeChunkRepository
                            .findBySourceAndSourceIndexBetweenOrderBySourceIndexAsc(
                                    chunk.getSource(),
                                    Math.max(0, chunk.getSourceIndex() - 1),
                                    chunk.getSourceIndex() + 1);
                    String expandedContent = String.join("\n\n", neighbors.stream()
                            .map(KnowledgeChunk::getContent)
                            .toList());
                    return new SearchResult(chunk.getId(), chunk.getSource(), expandedContent, result.score());
                })
                .orElse(result);
    }

    /** 判断两个结果是否来自同一 chunk（均有 chunkId 且相等）。 */
    private boolean sameChunk(SearchResult result, SearchResult expanded) {
        return result.chunkId() != null && result.chunkId().equals(expanded.chunkId());
    }

    /**
     * 安全 embedding 调用：任何异常都吞掉并返回空向量，
     * 使 embedding 服务不可用不影响知识库检索（后续会回退到本地/BM25 兜底）。
     */
    private List<Double> safeEmbedding(String text) {
        try {
            return embeddingClient.embed(text);
        } catch (Exception ignored) {
            // embedding 失败不影响知识库可用性，后续会回退到本地检索。
            return List.of();
        }
    }

    /** 向量序列化为 JSON 字符串落库（embeddingJson）；空向量或序列化失败返回 null。 */
    private String serializeEmbedding(List<Double> embedding) {
        if (embedding == null || embedding.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(embedding);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 从 JSON 反序列化向量；为空或解析失败返回空列表（该 chunk 视为无向量，余弦分恒为 0）。 */
    private List<Double> parseEmbedding(String embeddingJson) {
        if (embeddingJson == null || embeddingJson.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(embeddingJson, new TypeReference<>() {
            });
        } catch (Exception ignored) {
            return List.of();
        }
    }

    /**
     * 余弦相似度：两向量任一为空或维度不一致时返回 0（视为完全不相关），
     * 任一向量模长为 0 时同样返回 0，避免除零。
     */
    private double cosine(List<Double> left, List<Double> right) {
        if (left.isEmpty() || right.isEmpty() || left.size() != right.size()) {
            return 0.0;
        }
        double dot = 0.0;
        double leftNorm = 0.0;
        double rightNorm = 0.0;
        for (int i = 0; i < left.size(); i++) {
            double a = left.get(i);
            double b = right.get(i);
            dot += a * b;
            leftNorm += a * a;
            rightNorm += b * b;
        }
        if (leftNorm == 0.0 || rightNorm == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }

    /**
     * 混合候选中间结构：同一 chunk 同时容纳向量分（vectorScore）与 BM25 分（bm25Score），
     * toSearchResult() 按固定权重（0.65/0.35）加权输出最终混合分。
     */
    private static class HybridCandidate {
        private final SearchResult result;
        private double vectorScore;
        private double bm25Score;

        private HybridCandidate(SearchResult result) {
            this.result = result;
        }

        private SearchResult toSearchResult() {
            double score = vectorScore * VECTOR_WEIGHT + bm25Score * BM25_WEIGHT;
            return new SearchResult(result.chunkId(), result.source(), result.content(), score);
        }
    }
}
