package com.peeragent.agent.controller;

import com.peeragent.agent.dto.ChatRequest;
import com.peeragent.agent.dto.ChatSessionSummary;
import com.peeragent.agent.dto.ChatStreamEvent;
import com.peeragent.agent.dto.ConversationMessageResponse;
import com.peeragent.agent.security.CurrentUser;
import com.peeragent.agent.service.ChatService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/chat")
/**
 * 【学生聊天接口实现】
 * 功能定位：学生聊天接口。只允许学生账号发起对话，返回 SSE 流式事件供前端逐字显示。
 *
 * 实现细节：
 * 1. 端点与权限：POST /api/chat/stream（produces = text/event-stream），需登录（/api/** authenticated）；
 *    ROLE_ADMIN 账号禁止调用，命中时抛 403 FORBIDDEN。
 * 2. 会话历史：GET /api/chat/sessions 需登录，只返回当前登录用户自己的会话（按 userId 过滤），防止越权查看。
 * 3. 请求→处理→响应链路：前端提交 JSON ChatRequest → Bean Validation 校验 → 管理员拦截检查 →
 *    ChatService.streamChat(...) 返回 Flux<ServerSentEvent<ChatStreamEvent>>，逐事件序列化为 SSE data。
 * 4. 入参/出参：入参 @Valid ChatRequest{sessionId 可选、message 必填且 ≤4000 字}；
 *    出参 ChatStreamEvent{type/sessionId/content/intent/riskLevel}，type 依次为 meta/token/done/error。
 * 5. 与服务的衔接：ChatService 承载 MemoryAgent → SupervisorAgent → KnowledgeAgent → RiskGuardianAgent →
 *    Companion/CounselorAgent 的多 Agent loop；当前用户由 @AuthenticationPrincipal 从登录会话注入。
 * 6. 边界与错误处理：管理员访问返回 403；校验失败由全局异常处理返回 4xx；模型或流程异常由 ChatService
 *    转换为 type=error 的流式事件，保证前端总能收到终止事件。
 */
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    /**
     * 流式发起一轮学生对话。
     *
     * <p>先校验调用者不是管理员（管理员只能查看后台记录），再委托 ChatService 生成 SSE 事件流；
     * meta 事件携带会话 id，token 逐字输出回复，done/error 收尾。</p>
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<ChatStreamEvent>> stream(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody ChatRequest request
    ) {
        // 管理员后台只用于查看记录和工具状态，不能以管理员身份生成学生对话。
        boolean isAdmin = currentUser.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        if (isAdmin) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "管理员账号只能查看后台记录，不能发起学生对话。");
        }
        return chatService.streamChat(currentUser.getId(), request);
    }

    /**
     * 学生会话历史列表。
     *
     * <p>只返回当前登录学生的会话（按 userId 过滤），防止越权查看他人会话。</p>
     */
    @GetMapping("/sessions")
    public List<ChatSessionSummary> sessions(@AuthenticationPrincipal CurrentUser currentUser) {
        return chatService.sessionHistory(currentUser.getId());
    }

    /**
     * 【会话历史消息读取实现】
     * 学生读取自己某会话的历史消息。
     *
     * <p>只允许读取当前登录学生自己的会话（ChatService 内按 userId+publicId 双条件校验），
     * 防止越权查看他人会话。返回该会话全部消息（时间正序），供前端切换会话时回显。</p>
     */
    @GetMapping("/sessions/{publicId}/messages")
    public List<ConversationMessageResponse> sessionMessages(
            @AuthenticationPrincipal CurrentUser currentUser,
            @PathVariable String publicId) {
        return chatService.sessionMessages(currentUser.getId(), publicId);
    }
}
