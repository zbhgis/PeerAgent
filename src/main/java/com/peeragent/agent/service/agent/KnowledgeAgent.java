package com.peeragent.agent.service.agent;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.knowledge.KnowledgeService;
import com.peeragent.agent.service.knowledge.SearchResult;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 【多 Agent 协同 Loop 实现】
 * 功能定位：知识库 Agent，是 Agent Loop 的第三个环节，负责改写检索词并执行 Chroma/RAG 检索。
 * 实现细节：
 * 1. 输入/触发条件：supports() 返回 intentRouted() && !knowledgeHandled() && intent != CHAT，
 *    普通闲聊不检索知识库，只有 CONSULT/RISK 场景才进入。
 * 2. 核心逻辑/状态转换：rewriteQuery 改写检索词 → knowledgeService.retrieve 首次检索 →
 *    isKnowledgeEnough 判断结果是否足够 → 不足时 refineQuery 二次检索并择优覆盖。
 * 3. 与其他 Agent 的衔接/数据流：检索 query 与结果分别写入 context.knowledgeQuery /
 *    context.retrievedKnowledge，markKnowledgeHandled() 后供 RiskGuardianAgent 评估、
 *    CounselorAgent 组装回复 prompt 使用。
 * 4. 边界/错误处理：模型改写失败时回退原始输入（rewriteQuery）或上次 query（refineQuery）；
 *    二次检索为空则保留首次结果；query 超过 60 字截断；结果只取前 4 条格式化为模型输入。
 * 5. 与模型调用/AI 相关的细节：最多三次独立 AiClient.complete 调用——改写 query、判断
 *    SUFFICIENT/INSUFFICIENT、二次改写 query；任何一次失败都降级而不是中断 loop。
 */
/**
 * 知识库 Agent。
 *
 * <p>只有心理咨询和风险场景才检索 Chroma/RAG，普通学习闲聊不会被强行转成心理测评。</p>
 */
@Component
public class KnowledgeAgent implements PeerAgentAgent {

    private final KnowledgeService knowledgeService;
    private final PeerAgentProperties properties;
    private final AiClient aiClient;

    public KnowledgeAgent(KnowledgeService knowledgeService, PeerAgentProperties properties, AiClient aiClient) {
        this.knowledgeService = knowledgeService;
        this.properties = properties;
        this.aiClient = aiClient;
    }

    @Override
    public AgentName name() {
        return AgentName.KNOWLEDGE_AGENT;
    }

    @Override
    public boolean supports(AgentContext context) {
        return context.intentRouted()
                && !context.knowledgeHandled()
                && context.intent() != IntentType.CHAT;
    }

    /**
     * 改写查询词→首次检索→判断充足性→必要时二次检索并择优，结果写入 context 后标记 knowledgeHandled。
     */
    @Override
    public AgentDecision act(AgentContext context) {
        String query = rewriteQuery(context);
        List<SearchResult> retrieved = knowledgeService.retrieve(query, properties.getKnowledge().getTopK());
        String observation = "query=%s; retrieved=%d".formatted(query, retrieved.size());
        if (!isKnowledgeEnough(context, retrieved)) {
            String refinedQuery = refineQuery(context, query, retrieved);
            if (!refinedQuery.equals(query)) {
                List<SearchResult> refined = knowledgeService.retrieve(refinedQuery, properties.getKnowledge().getTopK());
                if (!refined.isEmpty()) {
                    query = refinedQuery;
                    retrieved = refined;
                    observation = "query=%s; refined=true; retrieved=%d".formatted(query, retrieved.size());
                }
            }
        }
        context.setKnowledgeQuery(query);
        context.setRetrievedKnowledge(retrieved);
        context.markKnowledgeHandled();
        return AgentDecision.continueWith(
                AgentAction.RETRIEVE_KNOWLEDGE,
                observation);
    }

    /**
     * 调用模型把青少年输入改写成 ≤40 字的中文检索词（结合记忆摘要）；
     * 模型失败或输出为空时回退使用原始输入。
     */
    private String rewriteQuery(AgentContext context) {
        try {
            String query = aiClient.complete(List.of(
                    AiMessage.system("""
                            你是 PeerAgent 的 KnowledgeAgent。
                            你的任务是把青少年输入改写成适合检索心理知识库的中文查询词。
                            只输出查询词本身，不要解释，不要超过 40 个字。
                            聚焦心理支持、校园求助流程、风险处理或情绪调节知识。
                            """),
                    AiMessage.user("""
                            记忆摘要：
                            %s

                            当前输入：
                            %s
                            """.formatted(context.memoryBrief(), context.modelInput()))
            )).trim();
            return normalizeQuery(query, context.modelInput());
        } catch (Exception ignored) {
            return context.modelInput();
        }
    }

    /**
     * 调用模型判断检索结果是否足以支撑后续心理关怀回答，返回 SUFFICIENT 判定；
     * 结果为空直接返回 false，模型调用失败时保守返回 true（不阻塞回答流程）。
     */
    private boolean isKnowledgeEnough(AgentContext context, List<SearchResult> results) {
        if (results.isEmpty()) {
            return false;
        }
        try {
            String decision = aiClient.complete(List.of(
                    AiMessage.system("""
                            你是 PeerAgent 的 KnowledgeAgent。
                            判断检索结果是否足以支持后续心理关怀回答。
                            只输出 SUFFICIENT 或 INSUFFICIENT。
                            """),
                    AiMessage.user("""
                            当前输入：
                            %s

                            检索结果：
                            %s
                            """.formatted(context.modelInput(), formatResults(results)))
            )).trim().toUpperCase();
            return decision.contains("SUFFICIENT") && !decision.contains("INSUFFICIENT");
        } catch (Exception ignored) {
            return true;
        }
    }

    /**
     * 基于上一次 query 与检索结果，调用模型生成更具体的二次检索词；
     * 失败时回退使用上一次 query。
     */
    private String refineQuery(AgentContext context, String previousQuery, List<SearchResult> results) {
        try {
            String query = aiClient.complete(List.of(
                    AiMessage.system("""
                            你是 PeerAgent 的 KnowledgeAgent。
                            上一次检索信息不足，请给出一个新的、更具体的中文检索 query。
                            只输出查询词本身，不要解释，不要超过 40 个字。
                            """),
                    AiMessage.user("""
                            当前输入：
                            %s

                            上一次 query：
                            %s

                            上一次结果：
                            %s
                            """.formatted(context.modelInput(), previousQuery, formatResults(results)))
            )).trim();
            return normalizeQuery(query, previousQuery);
        } catch (Exception ignored) {
            return previousQuery;
        }
    }

    private String formatResults(List<SearchResult> results) {
        if (results.isEmpty()) {
            return "无";
        }
        return String.join("\n", results.stream()
                .limit(4)
                .map(result -> "- " + result.content())
                .toList());
    }

    /**
     * 清洗模型输出的查询词：去除"查询词：/query:"等前缀与换行，空则回退 fallback，超 60 字截断。
     */
    private String normalizeQuery(String value, String fallback) {
        String query = value
                .replace("查询词：", "")
                .replace("query:", "")
                .replace("Query:", "")
                .replaceAll("[\\r\\n]+", " ")
                .trim();
        if (query.isBlank()) {
            return fallback;
        }
        return query.length() > 60 ? query.substring(0, 60) : query;
    }
}
