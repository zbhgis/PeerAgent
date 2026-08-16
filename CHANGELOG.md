# Changelog

本项目所有重要变更记录于此，格式参考 Keep a Changelog。

## [Unreleased]

## [0.1.0] - 2026-08-16
### Added
- 会话认证系统：Session/Cookie 登录、登出、CSRF、remember-me（签名 Cookie）
- 前端全面重设计：ChatGPT 简洁风（登录页 / 会话列表 / 管理后台）
- 会话历史：列表 + 标题自动生成 + 切换回显历史消息
- 模型运行时切换：本地（ollama）/ 在线（openai），按用户持久化
- 折叠侧边栏、输入框模型切换下拉
- 知识库管理、用户画像记忆、风险报告 → Excel → 邮件/HTTP/MCP 预警链
- 多 Agent 协同 Loop：Memory / Supervisor / Knowledge / RiskGuardian / Companion / Counselor
- 动态路由 RAG：CHAT/CONSULT/RISK 意图路由，闲聊不检索
- SSE 流式输出（/api/chat/stream）
### Fixed
- WebFlux 阻塞调用（block()）修复
- 模型身份泄露（模型自称 CompanionAgent 而非 PeerAgent）
