package com.peeragent.agent.dto;

/**
 * 【统一提示消息 DTO】
 * 功能定位：统一的简单提示响应体，用于异常或轻量接口返回文本消息。
 *
 * 实现细节：
 * 1. 序列化结构：单字段 JSON {"message":"..."}，由 ApiExceptionHandler 在 400/4xx/5xx 时统一返回。
 * 2. 字段语义：message 为面向调用方/前端的文本提示或错误描述。
 * 3. 消费方：前端读取 message 字段展示提示或错误信息。
 */
public record ApiMessage(String message) {
}
