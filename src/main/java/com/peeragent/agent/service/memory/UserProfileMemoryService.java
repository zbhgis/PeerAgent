package com.peeragent.agent.service.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.domain.UserMemoryItem;
import com.peeragent.agent.domain.UserMemoryType;
import com.peeragent.agent.repository.UserMemoryItemRepository;
import com.peeragent.agent.repository.UserAccountRepository;
import com.peeragent.agent.service.PrivacySanitizer;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.memory.UserMemoryChromaGateway.UserMemoryMatch;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
/**
 * 用户画像长期记忆服务。
 *
 * <p>从学生对话中抽取稳定偏好和可复用背景，写入关系库作为可审计记录，
 * 同时镜像到 Chroma 做语义召回。</p>
 *
 * <p>【用户画像记忆实现】
 * 功能定位：每轮对话后用大模型从输入中抽取稳定画像候选，可信候选写入 MySQL（user_memory_items 表）作为
 * 可审计记录，并镜像到 Chroma 供按当前输入做语义召回。</p>
 * 实现细节：
 * 1. 数据来源/存储介质：AiClient 调用大模型抽取 UserMemoryType 枚举（PREFERENCE / COMMUNICATION_STYLE /
 *    SUPPORT_NEED / PERSONAL_CONTEXT / WELLBEING_PATTERN）对应的 JSON 候选；MySQL 持久化 UserMemoryItem
 *    权威记录，UserMemoryChromaGateway 维护 Chroma 语义检索索引。
 * 2. 核心读写流程：rememberUserInput() 先经 PrivacySanitizer 脱敏、长度不足 6 直接丢弃；LLM 抽取候选后按
 *    confidence >= MIN_CONFIDENCE(0.55)、摘要长度 4~80、屏蔽敏感词等规则校验；upsert() 按「类型+摘要归一化」
 *    去重，命中则 refreshSeen() 更新证据与置信度，未命中则新建；最后 prune() 将每人条目裁剪到 40 条上限。
 * 3. 与上下层模块的衔接：MemoryAgent 每轮调用 profileBrief(user, currentInput) 生成画像摘要并入记忆 brief；
 *    对话流程结束后调用 rememberUserInput() 写入画像；画像管理接口经 memoriesForUser() 查询、deleteMemory()
 *    删除（同步删除 Chroma 向量）。
 * 4. 配置项：memory.use-chroma 控制是否启用语义索引，memory.top-k 控制每轮语义召回条数（默认 6）；LLM 抽取
 *    失败时走 fallbackCandidates() 关键词规则兜底。
 * 5. 边界与错误处理：LLM 抽取失败自动降级为关键词兜底；手机号/学号/证件号/姓名/诊断结论/风险等级等敏感
 *    内容在写入前被过滤；Chroma 无结果或不可用时 recallMemories() 回退到按更新时间取最近 12 条。
 */
public class UserProfileMemoryService {

    private static final int PROFILE_BRIEF_LIMIT = 8;
    private static final int MAX_MEMORY_ITEMS = 40;
    private static final double MIN_CONFIDENCE = 0.55;

    private final UserMemoryItemRepository userMemoryItemRepository;
    private final UserAccountRepository userAccountRepository;
    private final UserMemoryChromaGateway userMemoryChromaGateway;
    private final PeerAgentProperties properties;
    private final AiClient aiClient;
    private final ObjectMapper objectMapper;
    private final PrivacySanitizer privacySanitizer;

    public UserProfileMemoryService(
            UserMemoryItemRepository userMemoryItemRepository,
            UserAccountRepository userAccountRepository,
            UserMemoryChromaGateway userMemoryChromaGateway,
            PeerAgentProperties properties,
            AiClient aiClient,
            ObjectMapper objectMapper,
            PrivacySanitizer privacySanitizer
    ) {
        this.userMemoryItemRepository = userMemoryItemRepository;
        this.userAccountRepository = userAccountRepository;
        this.userMemoryChromaGateway = userMemoryChromaGateway;
        this.properties = properties;
        this.aiClient = aiClient;
        this.objectMapper = objectMapper;
        this.privacySanitizer = privacySanitizer;
    }

    @Transactional(readOnly = true)
    public List<UserMemoryItem> memoriesForUser(Long userId) {
        return userMemoryItemRepository.findByUser_IdOrderByUpdatedAtDesc(userId);
    }

    @Transactional(readOnly = true)
    public String profileBrief(UserAccount user) {
        return profileBrief(user, "");
    }

    /**
     * 按当前输入语义召回画像并格式化为多行要点摘要：先查 Chroma，无结果回退最近 12 条；
     * 最多输出 PROFILE_BRIEF_LIMIT(8) 条「类型标签：摘要」，供 MemoryAgent 拼入记忆 brief。
     */
    @Transactional(readOnly = true)
    public String profileBrief(UserAccount user, String currentInput) {
        List<UserMemoryItem> memories = recallMemories(user, currentInput);
        if (memories.isEmpty()) {
            return "无已保存用户画像。";
        }
        return String.join("\n", memories.stream()
                .limit(PROFILE_BRIEF_LIMIT)
                .map(memory -> "- %s：%s".formatted(typeLabel(memory.getType()), memory.getSummary()))
                .toList());
    }

    /**
     * 对话结束后抽取并写入画像：脱敏输入 -> LLM/兜底抽取候选 -> 校验 -> upsert（去重或新建）-> prune 限流。
     * 整条链路在事务内执行，MySQL 与 Chroma 保持同步。
     */
    @Transactional
    public void rememberUserInput(
            UserAccount user,
            ChatSession session,
            String input,
            String memoryBrief
    ) {
        String sanitizedInput = privacySanitizer.sanitize(input);
        if (sanitizedInput.length() < 6) {
            return;
        }
        List<MemoryCandidate> candidates = extractCandidates(sanitizedInput, memoryBrief);
        if (candidates.isEmpty()) {
            return;
        }
        List<UserMemoryItem> existing = userMemoryItemRepository.findByUser_IdOrderByUpdatedAtDesc(user.getId());
        for (MemoryCandidate candidate : candidates) {
            if (!isUsable(candidate)) {
                continue;
            }
            upsert(user, session, candidate, existing);
        }
        prune(user.getId());
    }

    /**
     * 用户删除单条画像：先校验归属权（仅本人可删），同步删除 Chroma 向量与 MySQL 记录。
     */
    @Transactional
    public void deleteMemory(Long userId, Long memoryId) {
        UserMemoryItem memory = userMemoryItemRepository.findById(memoryId)
                .orElseThrow(() -> new IllegalArgumentException("Memory item not found"));
        if (!memory.getUser().getId().equals(userId)) {
            throw new IllegalArgumentException("Memory item not found");
        }
        userMemoryChromaGateway.delete(memory.getId());
        userMemoryItemRepository.delete(memory);
    }

    /**
     * 画像召回：优先按当前输入语义查 Chroma（memory.top-k 条），按 memoryId 回查 MySQL 并校验归属；
     * Chroma 无匹配或查询结果为空时，回退到按更新时间取最近 12 条。
     */
    private List<UserMemoryItem> recallMemories(UserAccount user, String currentInput) {
        List<UserMemoryMatch> matches = userMemoryChromaGateway.query(
                user.getId(),
                currentInput,
                properties.getMemory().getTopK());
        if (matches.isEmpty()) {
            return userMemoryItemRepository.findTop12ByUser_IdOrderByUpdatedAtDesc(user.getId());
        }
        List<Long> ids = matches.stream()
                .map(UserMemoryMatch::memoryId)
                .distinct()
                .toList();
        Map<Long, UserMemoryItem> byId = new LinkedHashMap<>();
        userMemoryItemRepository.findAllById(ids).forEach(item -> {
            if (item.getUser().getId().equals(user.getId())) {
                byId.put(item.getId(), item);
            }
        });
        List<UserMemoryItem> recalled = ids.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .toList();
        if (recalled.isEmpty()) {
            return userMemoryItemRepository.findTop12ByUser_IdOrderByUpdatedAtDesc(user.getId());
        }
        return recalled;
    }

    /**
     * 抽取画像候选：调用大模型（system 约束只输出 JSON 数组，type/summary/evidence/confidence）抽取；
     * 调用失败时降级为 fallbackCandidates() 关键词兜底规则。
     */
    private List<MemoryCandidate> extractCandidates(String input, String memoryBrief) {
        try {
            return parseCandidates(aiClient.complete(List.of(
                    AiMessage.system("""
                            你是 PeerAgent 的用户画像记忆抽取器。
                            只提取对后续对话有稳定帮助的长期记忆：用户偏好、沟通风格、支持需求、个人背景、反复出现的状态模式。
                            不要保存诊断结论、风险等级、手机号、学号、证件号、真实姓名、详细地址或一次性的临时任务。
                            若没有值得长期保存的信息，只输出 []。
                            必须只输出 JSON 数组，每项字段：
                            type: PREFERENCE | COMMUNICATION_STYLE | SUPPORT_NEED | PERSONAL_CONTEXT | WELLBEING_PATTERN
                            summary: 30 字以内中文摘要
                            evidence: 60 字以内脱敏证据
                            confidence: 0 到 1 的数字
                            """),
                    AiMessage.user("""
                            已有记忆摘要：
                            %s

                            本轮用户输入：
                            %s
                            """.formatted(memoryBrief, input))
            )).trim());
        } catch (Exception ignored) {
            return fallbackCandidates(input);
        }
    }

    /**
     * 解析大模型 JSON 输出：剥离代码围栏后按数组逐项解析，type 非法或 summary 为空则丢弃该候选。
     */
    private List<MemoryCandidate> parseCandidates(String response) throws Exception {
        String json = stripCodeFence(response);
        JsonNode root = objectMapper.readTree(json);
        if (!root.isArray()) {
            return List.of();
        }
        List<MemoryCandidate> candidates = new ArrayList<>();
        for (JsonNode node : root) {
            UserMemoryType type = parseType(node.path("type").asText());
            String summary = clean(node.path("summary").asText());
            String evidence = clean(node.path("evidence").asText());
            double confidence = clamp(node.path("confidence").asDouble(0.0));
            if (type != null && !summary.isBlank()) {
                candidates.add(new MemoryCandidate(type, summary, evidence, confidence));
            }
        }
        return candidates;
    }

    /**
     * LLM 不可用时的关键词兜底抽取：命中「请记住 / 我喜欢 / 我希望你」等显式记忆表达时，
     * 以 0.6 置信度生成一条 PREFERENCE 候选，保证无模型环境下画像链路仍可用。
     */
    private List<MemoryCandidate> fallbackCandidates(String input) {
        String normalized = input.toLowerCase(Locale.ROOT);
        if (containsAny(
                normalized,
                "以后请",
                "以后帮我",
                "请记住",
                "记住我",
                "我喜欢",
                "我不喜欢",
                "我更喜欢",
                "我希望你",
                "以后不要",
                "请不要")) {
            return List.of(new MemoryCandidate(
                    UserMemoryType.PREFERENCE,
                    shorten(input, 60),
                    shorten(input, 80),
                    0.6));
        }
        return List.of();
    }

    /**
     * 画像入库（去重或新建）：同「类型+归一化摘要」则复用旧条目刷新证据/置信度/时间戳，
     * 否则新建 UserMemoryItem；无论哪种路径都同步 mirror 到 Chroma。
     */
    private void upsert(
            UserAccount user,
            ChatSession session,
            MemoryCandidate candidate,
            List<UserMemoryItem> existing
    ) {
        String normalizedSummary = normalize(candidate.summary());
        for (UserMemoryItem item : existing) {
            if (item.getType() == candidate.type() && normalize(item.getSummary()).equals(normalizedSummary)) {
                item.refreshSeen(session, candidate.evidence(), candidate.confidence());
                UserMemoryItem saved = userMemoryItemRepository.save(item);
                userMemoryChromaGateway.mirror(saved);
                return;
            }
        }
        UserMemoryItem item = new UserMemoryItem();
        item.setUser(userAccountRepository.getReferenceById(user.getId()));
        item.setSourceSession(session);
        item.setType(candidate.type());
        item.setSummary(candidate.summary());
        item.setEvidence(candidate.evidence());
        item.setConfidence(candidate.confidence());
        UserMemoryItem saved = userMemoryItemRepository.save(item);
        userMemoryChromaGateway.mirror(saved);
        existing.add(saved);
    }

    /**
     * 画像限流：每人条目超过 MAX_MEMORY_ITEMS(40) 时，按更新时间从旧到新删除超限部分（同步删 Chroma）。
     */
    private void prune(Long userId) {
        List<UserMemoryItem> all = userMemoryItemRepository.findByUser_IdOrderByUpdatedAtDesc(userId);
        if (all.size() <= MAX_MEMORY_ITEMS) {
            return;
        }
        all.stream()
                .skip(MAX_MEMORY_ITEMS)
                .forEach(this::deletePrunedMemory);
    }

    private void deletePrunedMemory(UserMemoryItem item) {
        userMemoryChromaGateway.delete(item.getId());
        userMemoryItemRepository.delete(item);
    }

    /**
     * 候选可用性校验：置信度须 >= 0.55，摘要长度须在 4~80 之间，
     * 且不得含手机号/学号/证件号/姓名/诊断/风险等级等敏感或结论性内容。
     */
    private boolean isUsable(MemoryCandidate candidate) {
        if (candidate.confidence() < MIN_CONFIDENCE) {
            return false;
        }
        String summary = candidate.summary();
        if (summary.length() < 4 || summary.length() > 80) {
            return false;
        }
        return !containsAny(summary, "[手机号]", "[学号]", "[证件号]", "[姓名]", "诊断为", "风险等级");
    }

    private UserMemoryType parseType(String value) {
        try {
            return UserMemoryType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String stripCodeFence(String response) {
        if (response.startsWith("```")) {
            return response.replaceFirst("(?s)^```(?:json)?\\s*", "")
                    .replaceFirst("(?s)\\s*```$", "")
                    .trim();
        }
        return response;
    }

    private String clean(String value) {
        return shorten(value == null ? "" : value.replaceAll("\\s+", " ").trim(), 120);
    }

    private String shorten(String value, int maxLength) {
        return value.length() > maxLength ? value.substring(0, maxLength) : value;
    }

    private double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private boolean containsAny(String value, String... needles) {
        for (String needle : needles) {
            if (value.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String normalize(String value) {
        return value.toLowerCase(Locale.ROOT)
                .replaceAll("[\\p{Punct}\\s，。！？、；：“”‘’（）【】《》]", "");
    }

    private String typeLabel(UserMemoryType type) {
        return switch (type) {
            case PREFERENCE -> "偏好";
            case COMMUNICATION_STYLE -> "沟通方式";
            case SUPPORT_NEED -> "支持需求";
            case PERSONAL_CONTEXT -> "个人背景";
            case WELLBEING_PATTERN -> "状态模式";
        };
    }

    private record MemoryCandidate(
            UserMemoryType type,
            String summary,
            String evidence,
            double confidence
    ) {
    }
}
