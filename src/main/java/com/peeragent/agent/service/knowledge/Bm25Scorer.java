package com.peeragent.agent.service.knowledge;

import com.peeragent.agent.domain.KnowledgeChunk;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight BM25 scorer for keyword retrieval.
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：检索链路的倒排关键词召回路 —— 对库内全部 chunk 计算 BM25 分数，
 * 与向量路（Chroma / 本地 embedding）互补：向量负责语义相似，BM25 负责
 * 专有名词、术语、症状名称等关键词的精确命中。
 * 实现细节：
 * 1. 参数：K1=1.5（词频饱和控制）、B=0.75（长度归一化强度），为经典 BM25 默认值；
 *    idf 采用平滑形式 log(1 + (N - df + 0.5) / (df + 0.5))，避免 df=N 时除零。
 * 2. 单次调用现场构建语料统计（buildCorpusStats）：每个 chunk 的 term 频率、长度、
 *    全语料平均长度、每个 term 的文档频率；rank() 对每个 chunk 按 query terms 求分，
 *    仅保留 score>0 的结果并按分降序截取 limit 条。
 * 3. 中文分词策略（tokenize）：先按「非汉字/字母/数字」切出词，再对相邻两个汉字
 *    生成二元组（bigram）—— 无需分词器即可对中文做关键词匹配，代价是词典略大。
 * 4. 边界：空 query / 空语料 / 空分词结果直接返回空列表；term 未命中（tf=0）跳过。
 */
public class Bm25Scorer {

    private static final double K1 = 1.5;
    private static final double B = 0.75;

    /**
     * 对全部 chunk 计算 BM25 分数并返回 top limit。
     *
     * @param query  检索 query（未分词，方法内统一小写化处理）
     * @param chunks 候选 chunk 全集（来自 KnowledgeChunkRepository.findAll）
     * @param limit  最多返回条数
     * @return score>0 的结果，按分降序截取 limit 条
     * 核心步骤：1) 前置校验；2) tokenize(query)；3) buildCorpusStats 建语料统计；
     * 4) 逐 chunk 计算 score；5) 过滤 + 排序 + 截断。
     */
    public List<SearchResult> rank(String query, List<KnowledgeChunk> chunks, int limit) {
        if (limit <= 0 || query == null || query.isBlank() || chunks.isEmpty()) {
            return List.of();
        }
        List<String> queryTerms = tokenize(query);
        if (queryTerms.isEmpty()) {
            return List.of();
        }
        CorpusStats stats = buildCorpusStats(chunks);
        return chunks.stream()
                .map(chunk -> new SearchResult(
                        chunk.getId(),
                        chunk.getSource(),
                        chunk.getContent(),
                        score(queryTerms, stats, chunk)))
                .filter(result -> result.score() > 0.0)
                .sorted(Comparator.comparingDouble(SearchResult::score).reversed())
                .limit(limit)
                .toList();
    }

    /**
     * 一次性构建语料统计：term 频率（逐 chunk）、chunk 长度、全语料平均长度、
     * term 文档频率（用去重集合统计，避免重复计数），返回不可变 CorpusStats。
     */
    private CorpusStats buildCorpusStats(List<KnowledgeChunk> chunks) {
        Map<Long, Map<String, Integer>> termFrequencies = new HashMap<>();
        Map<Long, Integer> lengths = new HashMap<>();
        Map<String, Integer> documentFrequencies = new HashMap<>();
        int totalLength = 0;

        for (KnowledgeChunk chunk : chunks) {
            List<String> terms = tokenize(chunk.getContent());
            Map<String, Integer> frequencies = new HashMap<>();
            for (String term : terms) {
                frequencies.merge(term, 1, Integer::sum);
            }
            Long key = chunk.getId();
            termFrequencies.put(key, frequencies);
            lengths.put(key, terms.size());
            totalLength += terms.size();

            Set<String> uniqueTerms = new HashSet<>(terms);
            for (String term : uniqueTerms) {
                documentFrequencies.merge(term, 1, Integer::sum);
            }
        }

        double averageLength = chunks.isEmpty() ? 0.0 : totalLength / (double) chunks.size();
        return new CorpusStats(chunks.size(), averageLength, termFrequencies, lengths, documentFrequencies);
    }

    /**
     * 计算单个 chunk 相对 query 的 BM25 分数：对 query 每个去重 term 累加
     * idf * (tf*(K1+1)) / (tf + K1*(1-B + B*len/avgLen))。
     * 无词频 / 零长度 / 平均长度为零时返回 0。
     */
    private double score(List<String> queryTerms, CorpusStats stats, KnowledgeChunk chunk) {
        Map<String, Integer> frequencies = stats.termFrequencies().getOrDefault(chunk.getId(), Map.of());
        int length = stats.lengths().getOrDefault(chunk.getId(), 0);
        if (frequencies.isEmpty() || length == 0 || stats.averageLength() == 0.0) {
            return 0.0;
        }

        double score = 0.0;
        for (String term : new HashSet<>(queryTerms)) {
            int tf = frequencies.getOrDefault(term, 0);
            if (tf == 0) {
                continue;
            }
            int df = stats.documentFrequencies().getOrDefault(term, 0);
            double idf = Math.log(1.0 + (stats.documentCount() - df + 0.5) / (df + 0.5));
            double denominator = tf + K1 * (1.0 - B + B * length / stats.averageLength());
            score += idf * (tf * (K1 + 1.0)) / denominator;
        }
        return score;
    }

    /**
     * 轻量分词：1) 小写化并把连续空白压成一个空格；2) 按非汉字/字母/数字切出词；
     * 3) 对每个相邻「汉字-汉字」对生成二元组（中文 bigram），提升中文关键词召回。
     */
    private List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        List<String> terms = new ArrayList<>();
        for (String token : normalized.split("[^\\p{IsHan}a-z0-9]+")) {
            if (!token.isBlank()) {
                terms.add(token);
            }
        }
        for (int i = 0; i < normalized.length() - 1; i++) {
            char first = normalized.charAt(i);
            char second = normalized.charAt(i + 1);
            if (isChinese(first) && isChinese(second)) {
                terms.add("" + first + second);
            }
        }
        return terms;
    }

    /** 判断字符是否属于 CJK 统一表意文字（含扩展 A/B 区），用于中文 bigram 生成。 */
    private boolean isChinese(char value) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(value);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B;
    }

    private record CorpusStats(
            int documentCount,
            double averageLength,
            Map<Long, Map<String, Integer>> termFrequencies,
            Map<Long, Integer> lengths,
            Map<String, Integer> documentFrequencies
    ) {
    }
}
