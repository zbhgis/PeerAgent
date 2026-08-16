package com.peeragent.agent.domain;

/**
 * 【UserMemoryType 用户画像记忆类型枚举】
 * 功能定位：区分用户画像中长期记忆的语义类别，便于分类抽取、检索与展示。
 * 实现细节：
 * 1. 五种取值：PREFERENCE（偏好）、COMMUNICATION_STYLE（沟通方式）、SUPPORT_NEED（支持需求）、
 *    PERSONAL_CONTEXT（个人背景）、WELLBEING_PATTERN（身心状态模式）。
 * 2. UserMemoryItem.type 以字符串存列（长度 40），默认 PREFERENCE。
 * 3. 使用方：记忆抽取 Agent 按类别落库，Chroma 语义召回与画像展示按类型聚合。
 */
/**
 * 用户画像记忆类型。
 */
public enum UserMemoryType {
    /** 稳定偏好，如喜欢的交流语气。 */
    PREFERENCE,
    /** 沟通方式，如习惯简洁表达。 */
    COMMUNICATION_STYLE,
    /** 支持需求，如需要倾听或具体建议。 */
    SUPPORT_NEED,
    /** 个人背景，如学业、家庭等可复用上下文。 */
    PERSONAL_CONTEXT,
    /** 身心状态模式，如周期性焦虑、睡眠问题等。 */
    WELLBEING_PATTERN
}
