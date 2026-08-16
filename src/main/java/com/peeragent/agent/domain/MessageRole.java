package com.peeragent.agent.domain;

/**
 * 【MessageRole 消息角色枚举】
 * 功能定位：标识一条 ChatMessage 在会话中的角色，与模型上下文的 role 一一对应。
 * 实现细节：
 * 1. 三种取值：USER（学生输入）、ASSISTANT（助手/模型回复）、SYSTEM（系统消息）。
 * 2. ChatMessage.role 以 @Enumerated(EnumType.STRING) 存为字符串列（长度 20），
 *    新增枚举值不影响存量数据，且保证可读性。
 * 3. 使用方：构建模型上下文时按角色组织消息；后台会话回看时区分发言方。
 */
/**
 * 会话消息角色，和模型上下文中的 role 一一对应。
 */
public enum MessageRole {
    /** 学生（用户）输入。 */
    USER,
    /** 助手 / 大模型回复。 */
    ASSISTANT,
    /** 系统消息（提示、中间信息等）。 */
    SYSTEM
}
