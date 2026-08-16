package com.peeragent.agent.service.knowledge;

import java.util.List;

/**
 * 文本向量化接口。
 *
 * <p>KnowledgeService 不直接依赖具体 embedding 服务，方便后续替换实现。</p>
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：RAG 向量路与 embedding 实现的解耦点 —— 检索方（KnowledgeService）只面向
 * 该接口编程，具体实现（当前为 OpenAiEmbeddingClient）可整体替换。
 * 实现细节：
 * 1. embed(text)：把文本转成浮点向量列表；约定「空列表 = 无向量 = 该文本不可用于
 *    向量检索」，这是全局降级协议：无 API key / 服务异常时返回空列表，上层自动走
 *    本地/BM25 兜底，而不是抛异常。
 * 2. modelName()：返回当前使用的 embedding 模型名，用于日志与运维确认。
 */
public interface EmbeddingClient {

    List<Double> embed(String text);

    String modelName();
}
