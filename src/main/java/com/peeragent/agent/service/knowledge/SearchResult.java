package com.peeragent.agent.service.knowledge;

/**
 * RAG 检索结果。
 *
 * @param chunkId 数据库切块 id，外部检索结果没有 id 时可以为空
 * @param source 知识来源文件或来源名
 * @param content 命中的文本内容
 * @param score 检索相关性分数，越高越相关
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：检索链路的统一结果载体 —— 向量路（Chroma/本地 embedding）与关键词路
 * （BM25）都产出 SearchResult，经 KnowledgeService 融合、KnowledgeReranker 重排后
 * 交给上层（KnowledgeAgent / 回复 Agent）拼入回答 prompt。
 * 实现细节：
 * 1. chunkId：本地库切块的主键，用于与 KnowledgeChunkRepository 关联、上下文扩展
 *    （expand）以及混合去重键（candidateKey）；Chroma 返回的 id 若无法解析为 Long 则为 null。
 * 2. source：知识来源名（内置文件名或管理员上传文件名），后台可据此展示命中出处。
 * 3. score：各阶段含义不同 —— 初排是「归一化混合分」（0.65 向量 + 0.35 BM25），
 *    重排后是「模型分*0.85 + 归一化初排分*0.15」，调用方只消费相对大小与排序。
 * 4. 以 record 声明：不可变、自动生成 equals/hashCode/toString，天然适合作为
 *    流水线上多阶段传递的值对象。
 */
public record SearchResult(Long chunkId, String source, String content, double score) {
}
