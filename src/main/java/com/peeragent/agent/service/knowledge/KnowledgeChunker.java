package com.peeragent.agent.service.knowledge;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识库文本切块器。
 *
 * <p>优先在换行、句号和英文标点附近切分，减少单个片段语义被截断。</p>
 *
 * 【动态路由 RAG 检索实现】
 * 功能定位：把原始知识文本切成固定大小、带重叠的 chunk，是入库（ingest）的前置步骤。
 * 实现细节：
 * 1. 切分参数来自 peeragent.knowledge.chunk-size（默认 512）与 chunk-overlap（默认 64）；
 *    内部对 chunk-size 有下限保护（至少 120），overlap 限制在 [0, size/2]。
 * 2. 优先在自然边界切分：在目标终点往前找最近的换行符 \n、中文句号 。、英文句点 .、
 *    问号 ?，若边界距起点超过 size/2 则在此切开；找不到合适边界才按固定长度硬切，
 *    避免把一句完整的话拦腰截断。
 * 3. 相邻 chunk 之间重叠 safeOverlap 个字符（上次结尾回退 overlap），保证切块边界
 *    附近的内容不会丢失上下文，配合 KnowledgeService.expand 进一步缓解边界断裂。
 * 4. 边界与性能：输入先统一 \r\n → \n 并 trim；空文本返回空列表。
 */
public class KnowledgeChunker {

    /**
     * 按自然边界切块。
     *
     * @param content  原始文本
     * @param chunkSize 目标块大小（字符数，配置 peeragent.knowledge.chunk-size）
     * @param overlap   相邻块重叠字符数（配置 peeragent.knowledge.chunk-overlap）
     * @return 切分后的文本块列表；空文本返回空列表
     */
    public List<String> chunk(String content, int chunkSize, int overlap) {
        String text = content.replace("\r\n", "\n").trim();
        if (text.isBlank()) {
            return List.of();
        }
        List<String> chunks = new ArrayList<>();
        int safeSize = Math.max(120, chunkSize);
        int safeOverlap = Math.max(0, Math.min(overlap, safeSize / 2));
        int index = 0;
        while (index < text.length()) {
            int end = Math.min(text.length(), index + safeSize);
            if (end < text.length()) {
                // 尽量在自然边界切开，找不到合适边界时才按固定长度切。
                int boundary = Math.max(
                        Math.max(text.lastIndexOf("\n", end), text.lastIndexOf("。", end)),
                        Math.max(text.lastIndexOf(".", end), text.lastIndexOf("?", end)));
                if (boundary > index + safeSize / 2) {
                    end = boundary + 1;
                }
            }
            chunks.add(text.substring(index, end).trim());
            if (end >= text.length()) {
                break;
            }
            index = Math.max(0, end - safeOverlap);
        }
        return chunks;
    }
}
