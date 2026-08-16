package com.peeragent.agent.service.knowledge;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.repository.KnowledgeChunkRepository;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

@Service
/**
 * 内置知识库初始化服务。
 *
 * <p>启动时补齐 classpath:knowledge 下的默认文档；已有上传文档不会被清空。</p>
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：应用启动时把 src/main/resources/knowledge/ 下的内置 Markdown 文档
 * 按 source 补齐到 RAG 知识库，保证开箱即用；不覆盖管理员手动上传的内容。
 * 实现细节：
 * 1. 加载范围：PathMatchingResourcePatternResolver 匹配 classpath*:knowledge/*.*，
 *    classpath*: 前缀支持未来从多个 jar / 目录合并加载知识文件。
 * 2. source 使用资源文件名（resource.getFilename()），文件内容按 UTF-8 读取。
 * 3. 补齐判定（shouldIngestBundledSource）：该 source 在库中 chunk 数为 0 时必然入库；
 *    否则用当前 chunk-size/chunk-overlap 对文件内容重新切块，若切块数与库内现有数不一致
 *    （文件被更新过）则重新入库。注意：数量一致视为未变化，不会重写（简单幂等）。
 * 4. 失败策略：classpath 加载异常直接抛 IllegalStateException 终止启动，
 *    避免内置知识库缺失时静默运行。
 */
public class KnowledgeIngestionService {

    private final KnowledgeChunkRepository knowledgeChunkRepository;
    private final KnowledgeService knowledgeService;
    private final PeerAgentProperties properties;
    private final KnowledgeChunker chunker = new KnowledgeChunker();

    public KnowledgeIngestionService(
            KnowledgeChunkRepository knowledgeChunkRepository,
            KnowledgeService knowledgeService,
            PeerAgentProperties properties
    ) {
        this.knowledgeChunkRepository = knowledgeChunkRepository;
        this.knowledgeService = knowledgeService;
        this.properties = properties;
    }

    /**
     * 同步内置知识：遍历 classpath*:knowledge 下所有文件，按 source 补齐入库。
     * 核心步骤：1) 解析 classpath 资源；2) 读取 UTF-8 内容；
     * 3) shouldIngestBundledSource 判断是否需要入库；4) 需要则委托 knowledgeService.ingest。
     */
    public void syncClasspathKnowledge() {
        try {
            // classpath*: 支持未来从多个 jar 或目录中合并加载知识文件。
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath*:knowledge/*.*");
            for (Resource resource : resources) {
                String source = resource.getFilename();
                if (source == null || source.isBlank()) {
                    continue;
                }
                String content = StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
                if (shouldIngestBundledSource(source, content)) {
                    knowledgeService.ingest(source, content);
                }
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to load bundled knowledge base", exception);
        }
    }

    /**
     * 判断内置 source 是否需要重新入库：库内无该 source 的 chunk，或
     * 按当前切块参数算出的 chunk 数与库内现有数不一致（文件被更新过）时返回 true。
     */
    private boolean shouldIngestBundledSource(String source, String content) {
        long existingChunks = knowledgeChunkRepository.countBySource(source);
        if (existingChunks == 0) {
            return true;
        }
        int expectedChunks = chunker.chunk(
                content,
                properties.getKnowledge().getChunkSize(),
                properties.getKnowledge().getChunkOverlap()).size();
        return existingChunks != expectedChunks;
    }
}
