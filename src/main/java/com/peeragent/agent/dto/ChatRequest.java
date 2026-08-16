package com.peeragent.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 【学生发起聊天请求 DTO】
 * 功能定位：POST /api/chat/stream 的请求体，携带会话标识与学生本轮输入。
 *
 * 实现细节：
 * 1. 序列化结构：前端以 JSON 提交，字段与 record 组件一一对应，形如 {"sessionId":"...","message":"..."}。
 * 2. 字段语义：sessionId 为空时服务端创建新会话，非空时继续已有会话；message 为必填的学生输入。
 * 3. 校验：message 由 @NotBlank 拒绝空串、@Size(max = 4000) 限制长度，违反时由全局异常处理返回 400。
 * 4. 消费方：前端 app.js 在提交聊天时构造本结构发送到 /api/chat/stream。
 *
 * @param sessionId 为空时创建新会话；非空时继续已有会话
 * @param message 学生本轮输入，必填且最长 4000 字
 */
public record ChatRequest(
        /** 会话公开 id；为空时创建新会话，非空时继续已有会话 */
        String sessionId,
        /** 学生本轮输入，必填（@NotBlank），最长 4000 字（@Size） */
        @NotBlank @Size(max = 4000) String message
) {
}
