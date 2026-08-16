package com.peeragent.agent.controller;

import com.peeragent.agent.dto.KnowledgeIngestRequest;
import com.peeragent.agent.dto.KnowledgeIngestResponse;
import com.peeragent.agent.service.knowledge.KnowledgeFileService;
import com.peeragent.agent.service.knowledge.KnowledgeService;
import jakarta.validation.Valid;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/admin/knowledge")
/**
 * 【管理员知识库维护接口实现】
 * 功能定位：管理员知识库维护接口。支持直接写入文本，也支持上传 PDF、Markdown、txt 文件作为 RAG 知识库来源。
 *
 * 实现细节：
 * 1. 端点与权限：POST /api/admin/knowledge（JSON 文本入库）、POST /api/admin/knowledge/file（multipart 文件入库）。
 *    前缀 /api/admin/** 仅 ROLE_ADMIN 可访问（SecurityConfig hasRole("ADMIN")）；写请求需携带 X-XSRF-TOKEN（CSRF）。
 * 2. 请求→处理→响应链路：JSON 接口 → 校验 KnowledgeIngestRequest → knowledgeService.ingest(source, content) 切块入库；
 *    文件接口 → DataBufferUtils 流式合并 FilePart 为 byte[] → knowledgeFileService.ingest(filename, bytes) 按扩展名解析切块。
 * 3. 入参/出参：JSON 入参 KnowledgeIngestRequest{source 必填且 ≤180、content 必填}；文件入参 multipart 字段 "file"。
 *    出参均为 KnowledgeIngestResponse{source, chunks}。
 * 4. 与服务的衔接：KnowledgeService 负责文本切块与入库，KnowledgeFileService 负责按文件类型解析；
 *    入库内容最终作为 RAG 检索语料供 KnowledgeAgent 使用。
 * 5. 边界与错误处理：文件读取失败抛 IllegalArgumentException（由全局异常转 4xx）；
 *    DataBuffer 在 finally 中 release，避免缓冲泄漏。
 */
public class KnowledgeController {

    private final KnowledgeService knowledgeService;
    private final KnowledgeFileService knowledgeFileService;

    public KnowledgeController(KnowledgeService knowledgeService, KnowledgeFileService knowledgeFileService) {
        this.knowledgeService = knowledgeService;
        this.knowledgeFileService = knowledgeFileService;
    }

    /**
     * 直接以 JSON 文本追加一段知识库内容（适合脚本或调试时写入一段知识）。
     */
    @PostMapping
    public KnowledgeIngestResponse ingest(@Valid @RequestBody KnowledgeIngestRequest request) {
        // JSON 接口适合脚本或调试时直接写入一段知识。
        int chunks = knowledgeService.ingest(request.source(), request.content());
        return new KnowledgeIngestResponse(request.source(), chunks);
    }

    /**
     * 上传 PDF / Markdown / txt 文件作为知识库来源，返回文件名与切块数量。
     */
    @PostMapping(value = "/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<KnowledgeIngestResponse> ingestFile(@RequestPart("file") FilePart file) {
        // WebFlux 的 FilePart 是流式数据，这里合并成 byte[] 后交给文件解析服务。
        return DataBufferUtils.join(file.content())
                .map(dataBuffer -> {
                    byte[] bytes = readBytes(dataBuffer);
                    int chunks = knowledgeFileService.ingest(file.filename(), bytes);
                    return new KnowledgeIngestResponse(file.filename(), chunks);
                });
    }

    /**
     * 将 WebFlux DataBuffer 的内容读入 byte[]，并在 finally 中释放缓冲区。
     */
    private byte[] readBytes(DataBuffer dataBuffer) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream(dataBuffer.readableByteCount());
            dataBuffer.asInputStream().transferTo(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalArgumentException("文件读取失败：" + exception.getMessage());
        } finally {
            DataBufferUtils.release(dataBuffer);
        }
    }
}
