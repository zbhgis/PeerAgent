package com.peeragent.agent.domain;

/**
 * 【EmotionLabel 情绪标签枚举】
 * 功能定位：后台心理状态识别的情绪分类标签。
 * 实现细节：
 * 1. 四种取值：NORMAL（正常）、ANXIETY（焦虑）、DEPRESSED（低落/抑郁）、HIGH_RISK（高危）。
 * 2. PsychologicalReport.emotion 以字符串存列（长度 20），配合 emotionScore 记录后台评估结论。
 * 3. 使用方：RiskGuardianAgent 后台评估与管理员后台报告；标签只用于报告与后台，不直接展示给学生。
 */
/**
 * 后台情绪标签。
 *
 * <p>这些标签只用于报告和管理员后台，不直接展示给学生。</p>
 */
public enum EmotionLabel {
    /** 正常情绪状态。 */
    NORMAL,
    /** 焦虑。 */
    ANXIETY,
    /** 低落 / 抑郁倾向。 */
    DEPRESSED,
    /** 高危，需立即关注与预警。 */
    HIGH_RISK
}
