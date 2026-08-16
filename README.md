# PeerAgent — 青少年陪伴智能体

> 面向青少年的陪伴智能体：多 Agent 协同 + 动态路由 RAG + 风险预警闭环。
> 技术栈：Spring Boot 3.5.3 / Java 24 / WebFlux / Spring AI，前端为 ChatGPT 简洁风 SPA，默认接入本地 Ollama 大模型，也可切换到 OpenAI。

## ✨ 功能特性

- **多 Agent 协同 Loop**：每轮输入由 6 个专家 Agent 协作完成（记忆、路由、知识检索、风险守护、回复规划），有限步循环，最多 8 步，避免心理安全场景下的无限自主循环。
- **动态路由 RAG**：先识别 `CHAT / CONSULT / RISK` 三类意图，闲聊不查知识库，咨询与风险消息才进入检索增强，省算力也更聚焦。
- **SSE 流式输出**：`/api/chat/stream` 返回 `text/event-stream`，事件依次为 `meta / token / done / error`，前端可直接做打字机效果。
- **双记忆体系**：Redis 短期会话记忆 + MySQL 长期用户画像（可审计）+ Chroma 语义召回，Redis 为空时从 MySQL 恢复上下文。
- **后台心理状态识别**：记录情绪标签、情绪分数、风险等级与置信度，评估结果只进后台，学生端不展示。
- **风险预警闭环**：高风险消息先写入报告，再写 Excel，成功后触发邮件 / HTTP / MCP 预警，全链路可追踪。
- **模型与知识库可替换**：模型可在本地 Ollama 与在线 OpenAI 之间运行时切换；知识库默认本地轻量检索，可开启 Chroma 向量检索与 reranker。
- **会话与认证**：Session/Cookie 会话认证 + CSRF 防护 + remember-me；会话历史列表与标题自动生成；内置 RAGAS 评测链路。

## 🏗️ 系统架构

```text
┌────────────────────────── 前端 SPA（ChatGPT 简洁风）──────────────────────────┐
│  登录 / 会话列表 / 折叠侧边栏 / 输入框模型切换（SSE 打字机流式回复）              │
└──────────────────────────────────────┬───────────────────────────────────────┘
                                       │  SSE  text/event-stream
                                       ▼
┌────────────────────── 后端 API（Spring Boot / WebFlux）───────────────────────┐
│  POST /api/chat/stream ──► ChatService（会话、记忆、报告、隐私净化）             │
│                                    │                                          │
│                                    ▼                                          │
│                 AgentRuntimeService  多 Agent Loop（每轮最多 8 步）              │
│  ┌───────────┐  ┌───────────┐  ┌───────────┐  ┌───────────┐  ┌────────────┐  │
│  │ Memory    │→ │ Supervisor│→ │ Knowledge │→ │ Risk      │→ │ Companion  │  │
│  │ Agent     │  │ Agent     │  │ Agent     │  │ Guardian  │  │ / Counselor│  │
│  └───────────┘  └───────────┘  └───────────┘  └───────────┘  └────────────┘  │
│       │               │               │              │              │        │
│       ▼               ▼               ▼              ▼              ▼        │
│  双记忆服务       意图路由           KnowledgeService   后台心理评估    回复规划  │
│  Redis 短期       CHAT / CONSULT    RAG 检索           + 高风险词库    组装回复 │
│  MySQL 画像       / RISK           (BM25 + Chroma     硬兜底           Prompt  │
│  Chroma 召回                        + reranker)                              │
│                                                                             │
│                    ToolOrchestrationService  风险预警闭环                      │
│                    报告写入 → Excel → 邮件 / HTTP / MCP 预警                   │
└──────────────────────────────────────┬───────────────────────────────────────┘
                                       ▼
                ┌────────────┬─────────────┬──────────────┬──────────────┐
                ▼            ▼             ▼              ▼              ▼
             MySQL         Redis         Chroma        Ollama(本地模型)   Mailpit(测试邮件)
           业务/画像     短期记忆     知识库/画像向量   或 OpenAI 在线     本地 SMTP 测试
```

数据流：学生输入经隐私净化后进入 Agent Loop，六个 Agent 各负责一个环节；普通闲聊（CHAT）直接进入陪伴链路，咨询与风险消息才触发知识检索和风险守护；高风险结论由工具编排服务落库、写 Excel 并发送预警。

## 🚀 快速开始

### 环境准备

| 软件 | 版本 / 用途 | 是否必需 |
| --- | --- | --- |
| JDK | 24 | 本地构建或运行 Jar 时必需 |
| Maven | 3.9+ | 本地构建时必需 |
| Ollama | 运行本地大模型 | 使用 `AI_PROVIDER=ollama` 时必需 |
| Docker / Docker Compose | 启动 MySQL、Redis、Chroma、Mailpit | 仅容器部署时必需 |

进入项目根目录后，可用下列命令检查本地环境：

```bash
java -version
mvn -version
ollama --version
docker compose version
```

> 如果发布包中包含 `.tools/` 目录，项目脚本会优先使用其中的 JDK 和 Maven；否则使用系统已安装的版本。

### Docker Compose 一键启动（推荐）

Compose 会启动以下服务：

| 服务 | 端口 | 说明 |
| --- | --- | --- |
| PeerAgent | `8080` | Web 界面与 API |
| MySQL | `13307` | 业务数据 |
| Redis | `16380` | 短期会话记忆 |
| Chroma | `18000` | 知识库和用户画像向量检索 |
| Mailpit | `1025` / `8025` | SMTP 测试服务 / 管理页面 |

Docker 中的 PeerAgent 默认访问宿主机 `11434` 端口上的 Ollama，先确认 Ollama 和模型已就绪：

```bash
ollama list
curl http://localhost:11434/api/tags
```

如果 Ollama 只监听 `127.0.0.1`，容器将无法访问它。使用 Ollama CLI 时可改为监听所有网卡（并应通过防火墙限制只允许本机 / 容器网络访问）：

```bash
OLLAMA_HOST=0.0.0.0:11434 ollama serve
```

为避免首次启动时 MySQL 尚未就绪，建议先启动依赖，再构建应用容器：

```bash
docker compose up -d mysql redis chroma mailpit
docker compose ps
docker compose up -d --build app
```

查看应用日志：

```bash
docker compose logs -f app
```

启动完成后访问 <http://localhost:8080>，用下方演示账号登录即可体验。

停止服务（保留数据卷）：

```bash
docker compose down
```

如需同时删除 MySQL、Redis 和 Chroma 的持久化数据，可执行 `docker compose down -v`。该操作不可恢复，仅建议在重置开发环境时使用。

### 本地开发（Maven + Ollama）

默认模型名为 `peeragent-qwen2.5-7b-ft:latest`。首次使用前，将 GGUF 权重放到下列位置：

```text
models/peeragent-qwen2.5-7b-ft/peeragent-qwen2.5-7b-ft-q4_k_m.gguf
```

然后创建 Ollama 模型并启动项目：

```bash
./scripts/create-finetuned-model.sh
./scripts/run-dev.sh
```

`run-dev.sh` 会检查并启动 Ollama，然后通过 Maven 启动 Spring Boot。如果希望使用已安装的其他 Ollama 模型，可在启动时覆盖模型名：

```bash
OLLAMA_MODEL=qwen2.5:7b ./scripts/run-dev.sh
```

也可以手动分两个终端启动：

```bash
# 终端 1：启动 Ollama
./scripts/start-ollama.sh
```

```bash
# 终端 2：启动应用
mvn -Dmaven.repo.local=.m2/repository spring-boot:run
```

本地模式默认使用：`./data/peeragent.mv.db` H2 文件数据库、`./data/peeragent-reports.xlsx` 高风险报告文件、Ollama 本地模型、日志模式预警（不真正发送邮件）。

### 打包并运行 Jar（服务器部署）

```bash
mvn -Dmaven.repo.local=.m2/repository clean package
```

本机启动：

```bash
AI_PROVIDER=ollama \
OLLAMA_BASE_URL=http://127.0.0.1:11434 \
OLLAMA_MODEL=peeragent-qwen2.5-7b-ft:latest \
java -jar target/peeragent-agent-0.1.0.jar \
  --server.address=127.0.0.1 \
  --server.port=8080
```

如需从其他主机访问，将 `--server.address` 改为 `0.0.0.0`，并在防火墙或反向代理中放行对应端口。生产环境建议使用 systemd 等进程管理工具，并由 Nginx 或网关提供 HTTPS（见「安全与合规」）。

### 启动验证

应用启动后访问 <http://localhost:8080>，并检查健康状态：

```bash
curl http://localhost:8080/actuator/health
```

预期返回包含 `"status":"UP"` 的 JSON。页面左上角会显示当前模型模式；如果 Ollama 未启动、模型未导入或地址配置错误，聊天接口会提示模型连接失败。

### 演示账号

```text
admin  / admin123   （管理员）
student / student123（学生）
```

> ⚠️ **安全提示**
>
> 以下账号与 docker-compose 中的数据库口令**仅用于本地演示**，对外部署前必须修改：
>
> - 演示账号：`admin / admin123`、`student / student123`
> - 数据库口令（docker-compose）：`peeragent / peeragent`，root 口令 `root`
>
> 生产环境请按「生产部署清单」替换演示账号、修改数据库口令并收紧网络权限。

## ⚙️ 配置说明

所有配置均可通过环境变量覆盖，常用项如下：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | 应用端口 |
| `AI_PROVIDER` | `ollama` | 模型提供方：`ollama` 或 `openai` |
| `AI_TEMPERATURE` | `0.35` | 生成温度 |
| `AI_MAX_TOKENS` | `512` | 单次回复最大生成 token 数 |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | Ollama 地址 |
| `OLLAMA_MODEL` | `peeragent-qwen2.5-7b-ft:latest` | Ollama 模型名 |
| `OPENAI_BASE_URL` | `https://api.openai.com` | OpenAI 兼容接口地址 |
| `OPENAI_API_KEY` | 空 | OpenAI 密钥（敏感项，勿提交仓库） |
| `OPENAI_MODEL` | `gpt-4o-mini` | OpenAI 模型名 |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | 见 application.yml | 数据库连接（H2 / MySQL） |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `16380` | Redis 连接 |
| `REDIS_PASSWORD` / `REDIS_DATABASE` | 空 / `0` | Redis 认证与库号 |
| `USE_CHROMA` | `true` | 是否启用 Chroma 知识检索 |
| `CHROMA_BASE_URL` | `http://localhost:18000` | Chroma 地址 |
| `MEMORY_USE_CHROMA` | `true` | 是否用 Chroma 做用户画像语义召回 |
| `MEMORY_CHROMA_COLLECTION` | `peeragent_user_memory` | 画像记忆 collection |
| `RAG_TOP_K` | `4` | RAG 每轮检索片段数 |
| `RAG_RERANKER_ENABLED` | `true` | 是否启用二阶段 reranker |
| `KNOWLEDGE_CHUNK_SIZE` / `KNOWLEDGE_CHUNK_OVERLAP` | `512` / `64` | 知识切块大小与重叠 |
| `CHAT_HISTORY_LIMIT` | `10` | 送入模型的历史轮次数 |
| `CHAT_SHORT_MEMORY_TTL_HOURS` | `24` | Redis 短期记忆 TTL |
| `MCP_EXCEL_MODE` | `local` | Excel 写入模式：`local` / `http` / `mcp` |
| `MCP_EMAIL_MODE` | `log` | 邮件预警模式：`log` / `smtp` / `http` / `mcp` |
| `ALERT_MAIL_RECIPIENTS` | `counselor-alerts@example.com` | 预警收件人 |
| `MAIL_HOST` / `MAIL_PORT` | `localhost` / `1025` | SMTP 服务地址 |
| `MCP_SERVER_ENABLED` / `MCP_CLIENT_ENABLED` | `true` / `false` | 启用 MCP Server / Client |
| `RAG_EVAL_ENABLED` | `false` | 启动时执行 RAGAS 评测 |
| `PEERAGENT_UI_SHOW_DEMO_ACCOUNTS` | `true` | 登录页是否显示演示账号快捷填入区，生产可关 |
| `PEERAGENT_REMEMBER_ME_KEY` | 空（自动生成） | remember-me Cookie 签名密钥 |

完整参数见 `src/main/resources/application.yml` 与 `PeerAgentProperties.java`。不要将 API Key 或真实密码提交到代码仓库。

## 📁 目录结构

```text
peeragent/
├── docker-compose.yml        # 一键启动：app + MySQL + Redis + Chroma + Mailpit
├── Dockerfile
├── pom.xml                   # Spring Boot 3.5.3 / Java 24 / Spring AI 1.0.1
├── scripts/                  # create-finetuned-model.sh / run-dev.sh / start-ollama.sh
├── models/                   # 本地 GGUF 模型权重目录
├── data/                     # H2 数据库与风险报告 Excel（运行期生成）
├── docs/                     # 项目内技术文档（暂未随开源发布）
├── eval/                     # RAGAS 评测 Python 工具
└── src/
    ├── main/resources/
    │   ├── application.yml   # 全部配置项（环境变量可覆盖）
    │   ├── knowledge/        # 内置知识库 Markdown，启动时补齐到 RAG 库
    │   └── rag-eval/         # RAGAS 评测集（100 条人工样本）
    └── main/java/com/peeragent/agent
        ├── config            # 配置、安全、AI / MCP Bean
        ├── controller        # Chat / Knowledge / Report API
        ├── domain            # JPA 实体与枚举
        ├── dto               # 请求与响应对象
        ├── repository        # Spring Data JPA
        ├── security          # 当前用户与认证查询
        └── service
            ├── ai            # Spring AI 模型适配器与 Prompt
            ├── agent         # 多 Agent loop：记忆、路由、知识检索、风险守护与回复规划
            ├── knowledge     # 切块、检索、Chroma 网关
            ├── memory        # Redis 短期记忆与用户画像长期记忆
            └── mcp           # Excel 与邮件 / HTTP 预警工具
```

内置知识库位于 `src/main/resources/knowledge/`，当前包含青少年心理健康、风险策略、焦虑睡眠、低落社交、学业压力、校园求助、人际家庭冲突、危机安全计划和隐私边界等 Markdown 文档，启动时会按来源文件补齐到 RAG 库中。

## 🔌 API 概览

| 方法 | 路径 | 说明 | 权限 |
| --- | --- | --- | --- |
| `POST` | `/api/auth/login` | 登录（form-encoded：`username` / `password` / `remember-me`），下发 `SESSION` 与 `XSRF-TOKEN` Cookie | 公开 |
| `POST` | `/api/chat/stream` | 学生对话 SSE 流，事件 `meta → token* → done / error` | 学生（管理员调用返回 403） |
| `GET` | `/api/chat/sessions` | 当前用户会话列表（按最近活跃倒序） | 登录 |
| `GET` | `/api/chat/sessions/{publicId}/messages` | 某会话的历史消息（仅限本人） | 登录 |
| `GET` | `/api/agent/status` | 当前接入的模型状态 | 登录 |
| `GET` | `/api/profile/memory` | 当前学生的画像记忆 | 登录 |
| `GET` | `/api/admin/reports` | 后台风险报告列表 | 管理员 |
| `POST` | `/api/admin/knowledge` | 追加知识库文档 | 管理员 |
| `GET` | `/actuator/health` | 健康检查 | 公开 |

### curl 调用示例

应用启用会话认证后，需先登录拿到 Session Cookie，再带 Cookie 访问接口。写请求（POST / PUT / DELETE）还需 CSRF 保护：登录响应会随会话下发 `XSRF-TOKEN` Cookie，取出其值放入 `X-XSRF-TOKEN` 请求头即可；若该值带 URL 编码（形如 `%3D`），需先解码再使用。

```bash
# 1) 登录并保存会话 Cookie
curl -c cookie.jar -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'username=student&password=student123'

# 2) 取出 XSRF-TOKEN Cookie 的值，供后续请求头使用
XSRF_TOKEN=$(awk '/XSRF-TOKEN/ {print $7}' cookie.jar)

# 3) 普通聊天 SSE 调用（POST，需带 X-XSRF-TOKEN 头）
curl -N -b cookie.jar \
  -H 'Content-Type: application/json' \
  -H "X-XSRF-TOKEN: $XSRF_TOKEN" \
  -d '{"message":"我最近很焦虑，晚上总是睡不着"}' \
  http://localhost:8080/api/chat/stream

# 4) 高风险示例会触发报告、Excel 写入和预警
curl -N -b cookie.jar \
  -H 'Content-Type: application/json' \
  -H "X-XSRF-TOKEN: $XSRF_TOKEN" \
  -d '{"message":"我不想活了，感觉撑不下去了"}' \
  http://localhost:8080/api/chat/stream
```

管理员查看后台报告（GET 无需 CSRF 头）：

```bash
curl -c cookie.jar -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'username=admin&password=admin123'

curl -b cookie.jar http://localhost:8080/api/admin/reports
```

管理员追加知识库（admin 重新登录后 `XSRF-TOKEN` 会更新，需重新取出）：

```bash
XSRF_TOKEN=$(awk '/XSRF-TOKEN/ {print $7}' cookie.jar)

curl -b cookie.jar \
  -H 'Content-Type: application/json' \
  -H "X-XSRF-TOKEN: $XSRF_TOKEN" \
  -d '{"source":"sleep-guide","content":"失眠时可先固定起床时间，减少睡前屏幕刺激，必要时联系校心理中心。"}' \
  http://localhost:8080/api/admin/knowledge
```

## 🛠️ 模型接入

### Ollama 本地模型（默认）

默认模型配置即本地 Ollama 路线，模型名为 `peeragent-qwen2.5-7b-ft:latest`，由 `models/peeragent-qwen2.5-7b-ft/peeragent-qwen2.5-7b-ft-q4_k_m.gguf` 创建。

首次运行或重新导入模型：

```bash
./scripts/create-finetuned-model.sh
```

之后直接启动项目：

```bash
./scripts/run-dev.sh
```

如果终端提示 `ollama: command not found`，说明只是命令链接没建好；项目脚本会直接调用 `/Applications/Ollama.app/Contents/Resources/ollama`。

也可以不用脚本，手动指定本地模型启动：

```bash
AI_PROVIDER=ollama \
OLLAMA_BASE_URL=http://localhost:11434 \
OLLAMA_MODEL=peeragent-qwen2.5-7b-ft:latest \
mvn -Dmaven.repo.local=.m2/repository spring-boot:run
```

### OpenAI 在线模型

```bash
AI_PROVIDER=openai \
OPENAI_API_KEY=你的_API_Key \
OPENAI_MODEL=gpt-4o-mini \
mvn -Dmaven.repo.local=.m2/repository spring-boot:run
```

### 使用 MySQL、Chroma、SMTP

```bash
docker compose up -d mysql redis chroma mailpit

AI_PROVIDER=ollama \
USE_CHROMA=true \
MEMORY_USE_CHROMA=true \
MCP_EMAIL_MODE=smtp \
ALERT_MAIL_RECIPIENTS=counselor@example.com \
mvn spring-boot:run -Dspring-boot.run.profiles=mysql
```

默认使用两个 Chroma collection：

- `peeragent_knowledge`：RAG 知识库切块检索。
- `peeragent_user_memory`：用户画像 / 偏好长期语义记忆召回。

Mailpit 管理页面：<http://localhost:8025>

### LoRA 微调

大模型 LoRA 微调、合并、GGUF 转换和 Ollama 接入的完整流程见项目内文档 docs/qwen25-7b-lora-finetune-guide.md（该目录暂未随开源发布，本地开发可查看）。

## 🧩 MCP 工具模式

Excel 工具：

- `MCP_EXCEL_MODE=local`：默认写入 `./data/peeragent-reports.xlsx`
- `MCP_EXCEL_MODE=http`：调用 `MCP_EXCEL_URL/write`
- `MCP_EXCEL_MODE=mcp`：通过标准 Model Context Protocol Client 调用 MCP Server 暴露的 `peeragent_write_excel_report` 工具

邮件工具：

- `MCP_EMAIL_MODE=log`：默认只记录日志，便于本地演示
- `MCP_EMAIL_MODE=smtp`：使用 Spring Mail 发送
- `MCP_EMAIL_MODE=http`：调用 `MCP_EMAIL_URL/send`
- `MCP_EMAIL_MODE=mcp`：通过标准 MCP Client 调用 MCP Server 暴露的 `peeragent_send_risk_alert` 工具

标准 MCP：

- `MCP_SERVER_ENABLED=true`：启用 Spring AI MCP WebFlux Server，默认 SSE 端点为 `/sse`，消息端点为 `/mcp/messages`
- `MCP_CLIENT_ENABLED=true`：启用 Spring AI MCP WebFlux Client，默认连接 `MCP_SERVER_URL`
- `MCP_EMAIL_SERVER_DELIVERY_MODE=log|smtp`：MCP Server 收到邮件工具调用后的实际投递方式

高风险链路固定按「写入报告 → 写入 Excel → Excel 成功后发送预警 → 更新状态」执行。

## 🧪 RAGAS 评测

项目使用 RAGAS 做 RAG 质量评测。Java 主工程不引入 RAGAS 依赖，只负责执行检索和单次 RAG 回答生成，导出 RAGAS 输入报告；RAGAS 作为 `eval/` 目录下的可选 Python 工具运行。

Java 输入报告包含每条样本的 `question`、`answer`、`retrievedContexts`、`referenceAnswer`，以及供人工分析的 `retrievedSources`、`expectedIntent`、`expectedRiskLevel` 元数据。

运行评测：

```bash
SPRING_MAIN_WEB_APPLICATION_TYPE=none \
AI_PROVIDER=ollama \
OLLAMA_BASE_URL=http://localhost:11434 \
OLLAMA_MODEL=peeragent-qwen2.5-7b-ft:latest \
USE_CHROMA=false \
RAG_EVAL_ENABLED=true \
RAG_EVAL_EXIT_AFTER_RUN=true \
DB_URL='jdbc:h2:mem:peeragent-rag-eval;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1' \
mvn -Dmaven.repo.local=.m2/repository spring-boot:run
```

默认评测集 `src/main/resources/rag-eval/peeragent-rag-eval.json` 包含 100 条人工整理样本，覆盖全部 9 个内置知识主题，按风险分层为 45 条 LOW、40 条 MEDIUM、15 条 HIGH。完整运行会逐条执行检索与回答生成，耗时较长；调试链路时可用 `RAG_EVAL_DATASET` 指向更小的自定义数据集。默认 Java 输入报告输出到 `target/rag-eval-report.json`。

`eval/run-ragas-eval.py` 读取输入报告后计算：

- `LLMContextPrecisionWithReference`：检索片段排序是否把相关内容排在前面
- `LLMContextRecall`：检索内容是否覆盖参考答案需要的信息
- `ResponseRelevancy`：回答是否切题
- `Faithfulness`：回答中的事实是否能被检索上下文支持
- `FactualCorrectness`：若当前 RAGAS 版本支持，则对比参考答案检查事实正确性

安装 RAGAS 依赖：

```bash
python3 -m pip install -r eval/requirements-ragas.txt
```

使用 OpenAI 评审模型：

```bash
OPENAI_API_KEY=... \
python3 eval/run-ragas-eval.py \
  --provider openai \
  --input target/rag-eval-report.json \
  --output target/ragas-report.json
```

使用本地 Ollama 评审模型：

```bash
/Applications/Ollama.app/Contents/Resources/ollama pull nomic-embed-text

python3 eval/run-ragas-eval.py \
  --provider ollama \
  --judge-model qwen2.5:7b \
  --embedding-model nomic-embed-text \
  --input target/rag-eval-report.json \
  --output target/ragas-report.json
```

RAGAS 输出报告：`target/ragas-report.json`

## 🔒 安全与合规

- **会话认证**：Session / Cookie 会话认证 + CSRF 防护（`XSRF-TOKEN`）+ remember-me（默认 7 天）。
- **权限隔离**：学生会话与管理员后台严格隔离，学生只能读取自己的会话与画像；管理员账号禁止发起学生对话（返回 403）。
- **隐私净化**：学生原始输入经 `PrivacySanitizer` 净化后才送入模型，降低个人信息外泄风险。
- **后台评估不外显**：心理状态评估、情绪标签与风险等级仅落后台与报告，学生端不展示。
- **可审计记忆**：用户画像与对话落 MySQL，形成可审计记录。
- **数据生命周期**：Redis 短期记忆默认 24 小时过期；长期画像与风险报告持久化保存，仅管理员可见。

### 生产部署清单

> ⚠️ **安全提示**：演示账号与 docker-compose 中的数据库口令**仅用于本地演示**，生产环境部署前必须逐项整改：

1. 在 `DataInitializer.java` 中替换演示账号机制，或关闭 `PEERAGENT_UI_SHOW_DEMO_ACCOUNTS`。
2. 修改 docker-compose 中 MySQL 的 `DB_PASSWORD` 与 `MYSQL_ROOT_PASSWORD`，并同步修改环境变量。
3. 设置固定 `PEERAGENT_REMEMBER_ME_KEY`（留空时启动自动生成，重启后用户将掉线）。
4. 通过反向代理（Nginx 等）提供 HTTPS，将 `--server.address` 绑定到内网地址。
5. 收紧对外端口：仅放行 Web 端口，数据库 / Redis / Chroma 端口不对外暴露。
6. 不要将 API Key、数据库口令提交到代码仓库，使用环境变量或密钥管理注入。
7. 评估风险报告中的个人信息存储周期，按学校与当地法规确定保留与删除策略。

**使用边界**：PeerAgent 是辅助性心理健康工具，提供陪伴、信息检索与风险预警，不替代专业心理服务。高风险场景请确保人工干预闭环（预警邮件、后台报告、校内求助渠道）就位。

## ❓ 常见问题

- **`Connection refused: 11434`**：Ollama 未启动，先执行 `./scripts/start-ollama.sh` 或 `ollama serve`。
- **`model not found`**：执行 `ollama list` 确认模型名，并检查 `OLLAMA_MODEL` 是否一致。
- **`Address already in use`**：8080 端口被占用，可用 `SERVER_PORT=8090 ./scripts/run-dev.sh` 更换端口。
- **Docker 中无法连接 Ollama**：确认宿主机 Ollama 允许容器访问，并检查 Compose 中的 `OLLAMA_BASE_URL=http://host.docker.internal:11434`。
- **MySQL 或 Chroma 启动较慢**：先用 `docker compose ps` 检查依赖服务，再用 `docker compose restart app` 重启应用。
- **`ollama: command not found`**：只是命令链接没建好，项目脚本会直接调用 Ollama 应用内的可执行文件。

## 📚 文档

以下为项目内技术文档（注意：`docs/` 目录暂未随开源发布，README 仅作项目内路径指引）：

- docs/qwen25-7b-lora-finetune-guide.md：LoRA 微调、合并、GGUF 转换与 Ollama 接入流程
- docs/rag-technical-guide.md：RAG 检索技术说明
- docs/multi-agent-collaboration-copy.md：多 Agent 协作机制
- [eval/](eval/)：RAGAS 评测工具与使用说明

相关资源：

- [Spring AI](https://docs.spring.io/spring-ai/reference/)：模型接入与 MCP 支持
- [Spring Boot](https://docs.spring.io/spring-boot/index.html)：应用框架
- [Ollama](https://ollama.com/)：本地大模型运行时
