package com.peeragent.agent.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.peeragent.agent.domain.IntentType;
import com.peeragent.agent.domain.RiskLevel;

@JsonInclude(JsonInclude.Include.NON_NULL)
/**
 * 【SSE 流式聊天事件 DTO】
 * 功能定位：POST /api/chat/stream 的 SSE 流事件体。meta 先返回会话 id，token 持续返回模型片段，done 表示本轮结束。
 *
 * 实现细节：
 * 1. 序列化结构：每个事件作为一条 SSE data 输出，Jackson 序列化为 JSON；
 *    @JsonInclude(NON_NULL) 使值为 null 的字段不输出，减小载荷。
 * 2. 事件类型（type 字段，前端 app.js 据此分发处理）：
 *    - meta：content 为空串，携带新会话 sessionId，前端据此创建/定位会话；
 *    - token：content 为模型逐字片段，前端做打字机效果；
 *    - done：本轮正常结束，content 为空串；
 *    - error：content 为错误描述，终止本轮。
 * 3. 字段语义：intent（路由意图）与 riskLevel（风险等级）为预留字段，当前各静态工厂均置 null，
 *    因 @JsonInclude(NON_NULL) 不会出现在 JSON 中。
 * 4. 构建方式：由静态工厂 meta/token/done/error 构造，ChatService 在流中按序发出。
 * 5. 消费方：前端 app.js 解析 SSE 后按 type 分支处理。
 */
public record ChatStreamEvent(
        /** 事件类型：meta / token / done / error */
        String type,
        /** 会话公开 id */
        String sessionId,
        /** 事件负载：token/error 为文本内容，meta/done 为空串 */
        String content,
        /** 预留字段：路由意图（CHAT / CONSULT / RISK），当前恒为 null */
        IntentType intent,
        /** 预留字段：风险等级（LOW / MEDIUM / HIGH），当前恒为 null */
        RiskLevel riskLevel
) {
    public static ChatStreamEvent meta(String sessionId) {
        return new ChatStreamEvent("meta", sessionId, "", null, null);
    }

    public static ChatStreamEvent token(String sessionId, String content) {
        return new ChatStreamEvent("token", sessionId, content, null, null);
    }

    public static ChatStreamEvent done(String sessionId) {
        return new ChatStreamEvent("done", sessionId, "", null, null);
    }

    public static ChatStreamEvent error(String sessionId, String content) {
        return new ChatStreamEvent("error", sessionId, content, null, null);
    }
}
