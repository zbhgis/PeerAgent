package com.peeragent.agent.dto;

/**
 * 【知识库入库结果 DTO】
 * 功能定位：知识库入库结果，返回数据来源和切块数量。
 *
 * 实现细节：
 * 1. 序列化结构：POST /api/admin/knowledge 与 POST /api/admin/knowledge/file 的响应体，
 *    形如 {"source":"...","chunks":n}。
 * 2. 字段语义：source 回显来源标识（JSON 的 source 或上传的文件名），chunks 为本次入库生成的切块数。
 * 3. 消费方：管理员后台与脚本，据此判断入库是否生效。
 */
public record KnowledgeIngestResponse(
        /** 来源标识回显（JSON 的 source 或上传的文件名） */
        String source,
        /** 本次入库生成的切块数量 */
        int chunks
) {
}
