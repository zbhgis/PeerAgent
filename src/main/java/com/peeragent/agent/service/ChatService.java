package com.peeragent.agent.service;

import com.peeragent.agent.config.PeerAgentProperties;
import com.peeragent.agent.domain.ChatMessage;
import com.peeragent.agent.domain.ChatSession;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.MessageRole;
import com.peeragent.agent.domain.PsychologicalReport;
import com.peeragent.agent.domain.RiskLevel;
import com.peeragent.agent.domain.UserAccount;
import com.peeragent.agent.dto.ChatRequest;
import com.peeragent.agent.dto.ChatSessionSummary;
import com.peeragent.agent.dto.ChatStreamEvent;
import com.peeragent.agent.dto.ConversationMessageResponse;
import com.peeragent.agent.repository.ChatMessageRepository;
import com.peeragent.agent.repository.ChatSessionRepository;
import com.peeragent.agent.repository.PsychologicalReportRepository;
import com.peeragent.agent.repository.UserAccountRepository;
import com.peeragent.agent.service.ai.AiClient;
import com.peeragent.agent.service.ai.AiMessage;
import com.peeragent.agent.service.ai.ModelProviderService;
import com.peeragent.agent.service.ai.PromptTemplates;
import com.peeragent.agent.service.knowledge.SearchResult;
import com.peeragent.agent.service.agent.AgentRunResult;
import com.peeragent.agent.service.agent.AgentRuntimeService;
import com.peeragent.agent.service.memory.ShortTermMemoryService;
import com.peeragent.agent.service.memory.UserProfileMemoryService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
/**
 * 【学生聊天主流程服务实现】
 * 功能定位：学生端一轮聊天的总控入口，负责会话落库、Agent loop 执行、后台报告触发与 SSE 流式回复推送。
 * <p>负责会话落库、模型流式调用和后台报告触发；意图路由、记忆读取、RAG 与风险评估
 * 由 AgentRuntimeService 中的多 Agent loop 完成。</p>
 * 实现细节：
 * 1. 触发入口/调用链：Controller 调用 streamChat(userId, request)（对应 POST /api/chat/stream）→
 *    prepare() 同步准备（boundedElastic 线程）→ streamPrepared() 流式推送 → aiClient.stream() 逐 token 输出；
 *    多 Agent loop 顺序为 MemoryAgent→SupervisorAgent→KnowledgeAgent→RiskGuardianAgent→
 *    CompanionAgent/CounselorAgent，见 AgentRuntimeService（MAX_STEPS=8）。
 * 2. 核心处理步骤：
 *    (1) prepare()：输入 trim + PrivacySanitizer 脱敏（modelInput）→ 校验用户 → resolveSession 解析/新建会话
 *        → agentRuntimeService.run() 执行 Agent loop → saveMessage 落库用户消息 → agentRunTraceService.saveRun()
 *        保存运行轨迹 → rememberUserProfile() 更新用户画像；
 *    (2) 若 agentRun.requiresReport()（intent 非 CHAT 且有评估）→ saveReport() 写 PsychologicalReport 并拿到 reportId；
 *    (3) streamPrepared()：先发 meta 事件（会话 id），再发 token 事件（模型逐 token 内容）；模型完成且助手回复
 *        非空时落库助手消息，若存在 reportId 则异步触发 ToolOrchestrationService.handleAsync()（写 Excel、高风险
 *        发预警），最后发 done 事件。
 * 3. 数据流转：入参 (userId, ChatRequest{message, sessionId}) → 脱敏后的 modelInput 进入 Agent loop →
 *    AgentRunResult{intent, riskLevel, assessment, retrievedKnowledge, modelHistory, responseMessages,
 *    memoryBrief, steps} → PreparedConversation{user, session, intent, riskLevel, messages, reportId} →
 *    SSE 事件流 ServerSentEvent&lt;ChatStreamEvent&gt;。
 * 4. SSE 事件结构（ChatStreamEvent）：meta(sessionId) 最先返回会话 id；token(content) 逐片段推送模型输出；
 *    done 表示本轮正常结束；error(content) 在准备/流式阶段失败时推送（sessionId 可能为 null）。
 * 5. 边界与错误处理：
 *    - 用户不存在 / sessionId 无效：prepare() 抛 IllegalArgumentException，由 streamChat 统一转为 error 事件；
 *    - 模型流 45 秒无输出：aiClient.stream() 加 .timeout(Duration.ofSeconds(45)) 触发 error 事件；
 *    - 模型无返回内容：switchIfEmpty 触发 error 事件；
 *    - 工具链在 done 前异步执行，不打断学生端对话体验，执行失败不抛给前端；
 *    - 数据库读写与 Agent loop 全部放在 Schedulers.boundedElastic() 执行，避免阻塞 WebFlux 响应线程；
 *    - 学生端不展示风险评估标签：buildMessages 只把检索片段作为系统上下文，assessment 只进后台报告。
 * 6. 会话历史：sessionHistory(userId)（对应 GET /api/chat/sessions）按 updatedAt 倒序返回当前用户会话摘要；
 *    新会话首条用户消息落库时自动用其前 20 字生成标题（见 saveMessage），替代默认 "New conversation"。
 */
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private final UserAccountRepository userAccountRepository;
    private final ChatSessionRepository chatSessionRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final PsychologicalReportRepository reportRepository;
    private final PeerAgentProperties properties;
    private final ToolOrchestrationService toolOrchestrationService;
    private final PrivacySanitizer privacySanitizer;
    private final ShortTermMemoryService shortTermMemoryService;
    private final UserProfileMemoryService userProfileMemoryService;
    private final AgentRuntimeService agentRuntimeService;
    private final AgentRunTraceService agentRunTraceService;
    private final AiClient aiClient;
    private final ModelProviderService modelProviderService;

    public ChatService(
            UserAccountRepository userAccountRepository,
            ChatSessionRepository chatSessionRepository,
            ChatMessageRepository chatMessageRepository,
            PsychologicalReportRepository reportRepository,
            PeerAgentProperties properties,
            ToolOrchestrationService toolOrchestrationService,
            PrivacySanitizer privacySanitizer,
            ShortTermMemoryService shortTermMemoryService,
            UserProfileMemoryService userProfileMemoryService,
            AgentRuntimeService agentRuntimeService,
            AgentRunTraceService agentRunTraceService,
            AiClient aiClient,
            ModelProviderService modelProviderService
    ) {
        this.userAccountRepository = userAccountRepository;
        this.chatSessionRepository = chatSessionRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.reportRepository = reportRepository;
        this.properties = properties;
        this.toolOrchestrationService = toolOrchestrationService;
        this.privacySanitizer = privacySanitizer;
        this.shortTermMemoryService = shortTermMemoryService;
        this.userProfileMemoryService = userProfileMemoryService;
        this.agentRuntimeService = agentRuntimeService;
        this.agentRunTraceService = agentRunTraceService;
        this.aiClient = aiClient;
        this.modelProviderService = modelProviderService;
    }

    /**
     * SSE 聊天入口：异步执行 prepare() 后用 flatMapMany 展开为事件流。
     * <p>数据库读写与 Agent loop 在 boundedElastic 线程池执行；准备或流式阶段的任何异常统一收敛为
     * error 事件（ChatStreamEvent.error），保证前端始终能收到确定性的结束信号。</p>
     *
     * @param userId  当前登录学生 id
     * @param request 请求体（message + 可选 sessionId）
     * @return ServerSentEvent&lt;ChatStreamEvent&gt; 事件流：meta → token* → done / error
     */
    public Flux<ServerSentEvent<ChatStreamEvent>> streamChat(Long userId, ChatRequest request) {
        // 聊天接口使用 SSE 流式返回；数据库读写放到 boundedElastic，避免阻塞响应线程。
        return Mono.fromCallable(() -> prepare(userId, request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(this::streamPrepared)
                .onErrorResume(exception -> Flux.just(event(
                        "error",
                        ChatStreamEvent.error(null, "服务暂时不可用：" + exception.getMessage()))));
    }

    /**
     * 学生会话历史列表（按最近活跃倒序）。
     * @param userId 当前学生 id
     * @return 会话摘要列表（publicId/title/updatedAt）
     */
    public List<ChatSessionSummary> sessionHistory(Long userId) {
        return chatSessionRepository.findByUser_IdOrderByUpdatedAtDesc(userId).stream()
                .map(ChatSessionSummary::from)
                .toList();
    }

    /**
     * 【会话历史消息读取实现】
     * 学生读取自己某会话的完整历史消息（时间正序）。
     * @param userId 当前登录学生 id
     * @param publicId 会话 publicId
     * @return 会话消息列表（ConversationMessageResponse，按 createdAt 正序）
     * @throws IllegalArgumentException 会话不存在或不属于该学生时抛出（复用现有 resolveSession 语义）
     */
    @Transactional(readOnly = true)
    public List<ConversationMessageResponse> sessionMessages(Long userId, String publicId) {
        // 归属校验：必须用 findByPublicIdAndUser_Id（防止越权读他人会话），
        // 会话不存在或不属于当前用户时直接抛 IllegalArgumentException。
        ChatSession session = chatSessionRepository.findByPublicIdAndUser_Id(publicId, userId)
                .orElseThrow(() -> new IllegalArgumentException("Session not found"));
        return chatMessageRepository.findBySession_PublicIdOrderByCreatedAtAsc(publicId).stream()
                .map(ConversationMessageResponse::from)
                .toList();
    }

    /**
     * 同步准备阶段：脱敏输入、校验用户、解析会话并执行 Agent loop，产出可流式回复的上下文。
     * <p>执行顺序：PrivacySanitizer 脱敏（modelInput）→ 用户校验 → resolveSession → agentRuntimeService.run()
     * → 用户消息落库 → 运行轨迹保存 → 用户画像记忆更新 → 按需写心理报告。用户消息先落库再保存轨迹，
     * 使轨迹能引用到触发它的 ChatMessage。返回 PreparedConversation 供流式阶段消费。</p>
     */
    private PreparedConversation prepare(Long userId, ChatRequest request) {
        String input = request.message().trim();
        String modelInput = privacySanitizer.sanitize(input);
        UserAccount user = userAccountRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));
        // 【按用户模型路由绑定实现】把当前用户 id 绑定到线程上下文，使 SwitchableAiClient
        // 在 Agent loop 内按该用户的 modelProvider 路由；prepare 在 boundedElastic 线程同步执行，
        // 故 try 块内所有 AiClient.complete 调用都能读到当前用户，finally 清理避免线程复用串号。
        modelProviderService.bindCurrentUser(user.getId());
        try {
            ChatSession session = resolveSession(user, request.sessionId());
            Instant startedAt = Instant.now();
            AgentRunResult agentRun = agentRuntimeService.run(user, session, input, modelInput);
            Instant completedAt = Instant.now();
            ChatMessage userMessage = saveMessage(user, session, MessageRole.USER, input);
            agentRunTraceService.saveRun(user, session, userMessage, input, agentRun, startedAt, completedAt);
            rememberUserProfile(user, session, input, agentRun.memoryBrief());

            PsychologicalReport report = null;
            if (agentRun.requiresReport()) {
                report = saveReport(user, session, input, agentRun.intent(), agentRun.assessment());
            }

            RiskLevel riskLevel = agentRun.riskLevel() == null ? RiskLevel.LOW : agentRun.riskLevel();
            List<AiMessage> messages = agentRun.responseMessages().isEmpty()
                    ? buildMessages(user, agentRun.intent(), riskLevel, agentRun.retrievedKnowledge(), agentRun.modelHistory())
                    : agentRun.responseMessages();
            Long reportId = report == null ? null : report.getId();
            return new PreparedConversation(user, session, agentRun.intent(), riskLevel, messages, reportId);
        } finally {
            modelProviderService.clearCurrentUser();
        }
    }

    /**
     * 流式推送阶段：把 PreparedConversation 组装为 meta → token* → done 的 SSE 事件序列。
     * <p>token 流由 aiClient.stream() 产生，逐片段拼接进 assistantReply；45 秒超时或模型无内容时发 error 事件。
     * done 事件在 boundedElastic 线程中触发：助手回复非空则落库，reportId 非空则异步启动工具链
     * （ToolOrchestrationService：写 Excel，高风险再发邮件/HTTP 预警），不阻塞学生端对话体验。</p>
     */
    private Flux<ServerSentEvent<ChatStreamEvent>> streamPrepared(PreparedConversation prepared) {
        StringBuilder assistantReply = new StringBuilder();
        Flux<ServerSentEvent<ChatStreamEvent>> meta = Flux.just(event(
                "meta",
                ChatStreamEvent.meta(prepared.session().getPublicId())));

        // 【按用户模型路由绑定实现】streamPrepared 与 prepare 可能运行在不同 boundedElastic
        // 线程上，故此处再次绑定当前用户，供 SwitchableAiClient.stream 在调用点解析 provider；
        // provider 解析发生在 stream() 同步调用期，返回的 Flux 已绑定到具体客户端，随后即可清理。
        modelProviderService.bindCurrentUser(prepared.user().getId());
        Flux<String> tokenFlux;
        try {
            tokenFlux = aiClient.stream(prepared.messages());
        } finally {
            modelProviderService.clearCurrentUser();
        }

        Flux<ServerSentEvent<ChatStreamEvent>> tokens = tokenFlux
                .doOnNext(assistantReply::append)
                .map(token -> event("token", ChatStreamEvent.token(prepared.session().getPublicId(), token)))
                .timeout(Duration.ofSeconds(45))
                .onErrorResume(exception -> Flux.just(event(
                        "error",
                        ChatStreamEvent.error(prepared.session().getPublicId(), "模型响应超时或失败，请稍后重试。"))))
                .switchIfEmpty(Flux.just(event(
                        "error",
                        ChatStreamEvent.error(prepared.session().getPublicId(), "模型没有返回内容，请稍后重试。"))));

        Mono<ServerSentEvent<ChatStreamEvent>> done = Mono.fromCallable(() -> {
            if (!assistantReply.isEmpty()) {
                saveMessage(prepared.user(), prepared.session(), MessageRole.ASSISTANT, assistantReply.toString());
            }
            // 工具链在模型回复完成后异步执行，不打断学生端正在进行的对话体验。
            if (prepared.reportId() != null) {
                toolOrchestrationService.handleAsync(prepared.reportId());
            }
            return event("done", ChatStreamEvent.done(prepared.session().getPublicId()));
        }).subscribeOn(Schedulers.boundedElastic());

        return meta.concatWith(tokens).concatWith(done);
    }

    /**
     * 会话解析：sessionId 非空时按「publicId + 当前用户」查找已有会话（找不到抛异常）；
     * 为空时新建会话（publicId 取 UUID 去横线，标题保留默认 "New conversation"，
     * 待首条用户消息落库时由 saveMessage 自动生成为前 20 字）。
     */
    private ChatSession resolveSession(UserAccount user, String publicId) {
        if (publicId != null && !publicId.isBlank()) {
            return chatSessionRepository.findByPublicIdAndUser_Id(publicId, user.getId())
                    .orElseThrow(() -> new IllegalArgumentException("Session not found"));
        }
        ChatSession session = new ChatSession();
        session.setPublicId(UUID.randomUUID().toString().replace("-", ""));
        session.setUser(user);
        // 标题不在此预置：保留默认 "New conversation"，由 saveMessage 在首条用户消息后自动生成前 20 字标题。
        return chatSessionRepository.save(session);
    }

    /**
     * 消息落库：保存 ChatMessage 到数据库（角色区分 USER/ASSISTANT）、touch 会话更新时间，
     * 并同步追加到 Redis 短期记忆（ShortTermMemoryService，按会话 publicId 区分）。
     * <p>首条 USER 消息（会话标题仍为默认 "New conversation"）时，用本条消息前 20 字自动生成会话标题，
     * 替代默认标题；已有标题的会话不重复覆盖。</p>
     */
    private ChatMessage saveMessage(UserAccount user, ChatSession session, MessageRole role, String content) {
        ChatMessage message = new ChatMessage();
        message.setUser(user);
        message.setSession(session);
        message.setRole(role);
        message.setContent(content);
        chatMessageRepository.save(message);
        // 【会话标题自动生成实现】仅首条用户消息触发：标题仍为默认值时，用本条消息前 20 字作为会话标题。
        if (role == MessageRole.USER && "New conversation".equals(session.getTitle())
                && content != null && !content.isBlank()) {
            session.setTitle(content.length() > 20 ? content.substring(0, 20) : content);
        }
        session.touch();
        chatSessionRepository.save(session);
        shortTermMemoryService.append(session.getPublicId(), role, content);
        return message;
    }

    /**
     * 用户画像记忆：把本轮输入与 Agent 给出的 memoryBrief 交给 UserProfileMemoryService 抽取
     * 稳定偏好并入库；失败仅记 debug 日志，不影响聊天主流程。
     */
    private void rememberUserProfile(UserAccount user, ChatSession session, String input, String memoryBrief) {
        try {
            userProfileMemoryService.rememberUserInput(user, session, input, memoryBrief);
        } catch (Exception exception) {
            log.debug("User profile memory update skipped: {}", exception.getMessage());
        }
    }

    /**
     * 心理报告落库：把评估结果（PsychologyAssessment 的情绪标签/分数/风险等级/置信度/摘要）与
     * 原始输入、会话、意图组装为 PsychologicalReport 写入数据库，返回报告 id 供工具链异步使用。
     */
    private PsychologicalReport saveReport(
            UserAccount user,
            ChatSession session,
            String content,
            IntentType intent,
            PsychologyAssessment assessment
    ) {
        PsychologicalReport report = new PsychologicalReport();
        report.setUser(user);
        report.setSession(session);
        report.setContent(content);
        report.setIntent(intent);
        report.setEmotion(assessment.emotion());
        report.setEmotionScore(assessment.emotionScore());
        report.setRiskLevel(assessment.risk());
        report.setConfidence(assessment.confidence());
        report.setSummary(assessment.summary());
        return reportRepository.save(report);
    }

    /**
     * 组装模型上下文：把检索片段拼成系统提示词上下文（PromptTemplates.answerSystemPrompt，
     * 附带 intent/riskLevel/displayName），并追加最近 messageWindowLimit() 条历史消息。
     * 检索与后台评估信息只作为上下文，不直接暴露给学生端。
     */
    private List<AiMessage> buildMessages(
            UserAccount user,
            IntentType intent,
            RiskLevel riskLevel,
            List<SearchResult> retrieved,
            List<AiMessage> history
    ) {
        // 检索片段只作为系统上下文给模型使用，不直接展示后台评估信息给学生。
        String context = String.join("\n\n", retrieved.stream()
                .map(result -> "- [" + result.source() + "] " + result.content())
                .toList());
        List<AiMessage> messages = new ArrayList<>();
        messages.add(PromptTemplates.answerSystemPrompt(intent, riskLevel, context, user.getDisplayName()));

        int limit = messageWindowLimit();
        history.stream()
                .skip(Math.max(0, history.size() - limit))
                .forEach(messages::add);
        return messages;
    }

    /**
     * 历史窗口大小：配置 history-limit 以「轮次」计，此处乘 2 保留用户与助手两侧消息。
     */
    private int messageWindowLimit() {
        // history-limit 以轮次理解，这里乘 2 保留用户和助手两侧消息。
        return Math.max(2, properties.getChat().getHistoryLimit() * 2);
    }

    /**
     * 构建带事件名的 SSE 消息：ServerSentEvent.builder(data).event(name)，name 即 meta/token/done/error。
     */
    private ServerSentEvent<ChatStreamEvent> event(String name, ChatStreamEvent data) {
        return ServerSentEvent.builder(data).event(name).build();
    }

    /**
     * 准备阶段与流式阶段之间的内部载体：携带会话、意图、风险等级、模型消息列表与可选的报告 id。
     */
    private record PreparedConversation(
            UserAccount user,
            ChatSession session,
            IntentType intent,
            RiskLevel riskLevel,
            List<AiMessage> messages,
            Long reportId
    ) {
    }
}
