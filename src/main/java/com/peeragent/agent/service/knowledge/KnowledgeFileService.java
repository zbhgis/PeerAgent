package com.peeragent.agent.service.knowledge;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

@Service
/**
 * 管理员文件上传知识库服务。
 *
 * <p>负责文件大小校验、类型识别和文本抽取，抽取后的文本交给 KnowledgeService 处理。</p>
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：管理端「上传文件补充知识库」的入口，只做文件层的校验与文本抽取，
 * 切块、向量化、落库全部委托给 KnowledgeService.ingest。
 * 实现细节：
 * 1. 入口校验：文件非空、大小不超过 10MB（MAX_FILE_BYTES），否则抛 IllegalArgumentException。
 * 2. 类型识别：按扩展名（小写）分派 —— .pdf 走 PDFBox 抽取（extractPdf，try-with-resources
 *    自动关闭 PDDocument）；.md/.markdown/.txt 直接按 UTF-8 解码为文本。
 *    其他扩展名直接拒绝（仅支持 PDF、Markdown 和 txt）。
 * 3. source 清洗（sanitizeSource）：空文件名回退为 "uploaded-knowledge"；把路径分隔符
 *    \ 和 / 替换为 -（避免后台展示本地路径），并截断到 180 字符以内。
 * 4. 抽取结果为空文本时拒绝入库，避免写入无意义 chunk。
 */
public class KnowledgeFileService {

    private static final int MAX_FILE_BYTES = 10 * 1024 * 1024;

    private final KnowledgeService knowledgeService;

    public KnowledgeFileService(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    /**
     * 文件入库入口。
     *
     * @param filename 上传文件名（用于识别类型与生成 source）
     * @param bytes    文件内容
     * @return 入库的 chunk 数量（透传 KnowledgeService.ingest 的返回值）
     * 核心步骤：1) 校验文件非空且 ≤10MB；2) sanitizeSource 生成 source；
     * 3) extractText 按扩展名抽取文本；4) 空文本拒绝；5) 委托 knowledgeService.ingest。
     */
    public int ingest(String filename, byte[] bytes) {
        // 文件上传入口只负责校验和抽取文本，真正切块、向量化、落库交给 KnowledgeService。
        if (bytes.length == 0) {
            throw new IllegalArgumentException("文件内容为空");
        }
        if (bytes.length > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("文件不能超过 10MB");
        }
        String source = sanitizeSource(filename);
        String text = extractText(source, bytes);
        if (text.isBlank()) {
            throw new IllegalArgumentException("没有从文件中解析出可用文本");
        }
        return knowledgeService.ingest(source, text);
    }

    /**
     * 按扩展名抽取文本：pdf → PDFBox，md/markdown/txt → UTF-8 文本，其余抛异常。
     */
    private String extractText(String filename, byte[] bytes) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            return extractPdf(bytes);
        }
        // Markdown 和 txt 都按 UTF-8 文本处理，适合管理员维护轻量知识库。
        if (lower.endsWith(".md") || lower.endsWith(".markdown") || lower.endsWith(".txt")) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        throw new IllegalArgumentException("仅支持 PDF、Markdown 和 txt 文件");
    }

    /**
     * 用 Apache PDFBox 抽取 PDF 文本；解析失败时包装成 IllegalArgumentException。
     */
    private String extractPdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(document);
        } catch (Exception exception) {
            throw new IllegalArgumentException("PDF 文本解析失败：" + exception.getMessage());
        }
    }

    /**
     * source 清洗：空文件名回退 "uploaded-knowledge"，路径分隔符统一替换为 -，
     * 超过 180 字符截断，保证进入 DB / 后台列表的 source 不携带本地路径信息。
     */
    private String sanitizeSource(String filename) {
        String source = filename == null || filename.isBlank() ? "uploaded-knowledge" : filename.trim();
        // source 会进入数据库和后台列表，去掉路径分隔符避免显示本地路径。
        source = source.replaceAll("[\\\\/]+", "-");
        return source.length() > 180 ? source.substring(source.length() - 180) : source;
    }
}
