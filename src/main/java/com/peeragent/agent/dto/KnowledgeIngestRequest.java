package com.peeragent.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 【知识库文本入库请求 DTO】
 * 功能定位：管理员通过 JSON 追加知识库内容的请求体。
 *
 * 实现细节：
 * 1. 序列化结构：POST /api/admin/knowledge 的请求体，形如 {"source":"...","content":"..."}。
 * 2. 字段语义：source 为知识来源标识（文件名/主题名），content 为待入库的知识文本。
 * 3. 校验：source 与 content 均 @NotBlank；source 另有 @Size(max = 180) 长度限制，违反时返回 400。
 * 4. 消费方：管理员后台或脚本调用，成功后返回 KnowledgeIngestResponse{source, chunks}。
 *
 * @param source 知识来源标识（文件名/主题名），必填且最长 180 字
 * @param content 待入库的知识文本，必填
 */
public record KnowledgeIngestRequest(
        /** 知识来源标识（文件名/主题名），必填（@NotBlank），最长 180 字（@Size） */
        @NotBlank @Size(max = 180) String source,
        /** 待入库的知识文本，必填（@NotBlank） */
        @NotBlank String content
) {
}
