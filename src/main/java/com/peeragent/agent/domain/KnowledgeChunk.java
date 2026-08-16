package com.peeragent.agent.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * 【KnowledgeChunk 知识库切块实体】
 * 功能定位：映射知识库切块表 knowledge_chunks，保存 RAG 知识库中按来源切分的内容单元。
 * 实现细节：
 * 1. 表名 knowledge_chunks；主键 id 自增。source 为来源标识（唯一性语义由应用保证，长度 180），
 *    sourceIndex 为来源内的切块序号（默认 0），用于恢复相邻上下文。
 * 2. content 为大文本（LONGTEXT）切块正文；embeddingJson 为大文本向量序列化（可空，供 Chroma/本地检索使用）。
 * 3. createdAt 创建时间（不可更新）。
 * 4. 使用方：KnowledgeIngestionService 启动时按 source 补齐/刷新内置知识库、管理员追加知识库；
 *    KnowledgeAgent 检索命中后用 findBySourceAndSourceIndexBetween 取相邻切块补齐上下文；
 *    countBySource 判断来源是否入库，deleteBySource 清理同名旧切块。
 * 5. 边界：source 非全局唯一列，同 source 下按 sourceIndex 有序；embeddingJson 可空（未生成向量时）。
 */
@Entity
@Table(name = "knowledge_chunks")
/**
 * 知识库切块。
 *
 * <p>每个上传文件会被拆成多个 chunk；sourceIndex 用于恢复相邻上下文。</p>
 */
public class KnowledgeChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 来源标识（内置文档名或上传来源），长度 180，同来源下按 sourceIndex 排序。 */
    @Column(nullable = false, length = 180)
    private String source;

    /** 来源内切块序号，从 0 开始，默认 0；用于相邻上下文补齐。 */
    @Column(nullable = false, columnDefinition = "integer default 0")
    private int sourceIndex;

    /** 切块正文，LONGTEXT 大文本。 */
    @Lob
    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String content;

    /** 向量序列化（JSON），可空；未启用向量化或向量暂缺时为 null。 */
    @Lob
    private String embeddingJson;

    /** 入库时间，不可更新。 */
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    public Long getId() {
        return id;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public int getSourceIndex() {
        return sourceIndex;
    }

    public void setSourceIndex(int sourceIndex) {
        this.sourceIndex = sourceIndex;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getEmbeddingJson() {
        return embeddingJson;
    }

    public void setEmbeddingJson(String embeddingJson) {
        this.embeddingJson = embeddingJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
