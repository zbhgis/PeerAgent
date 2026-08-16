/**
 * 【前端 SPA 实现】
 * 功能定位：PeerAgent 青少年陪伴助手的零依赖原生单页应用（无框架 / 无 CDN），负责登录、SSE 流式聊天、会话历史、用户画像与管理后台展示。
 * 实现细节：
 * 1. 认证流程：boot() 调 GET /api/auth/me 校验会话 → 按 isAdminProfile(profile) 路由到后台或学生工作区；写请求统一由 api() 注入 X-XSRF-TOKEN 头（值取自 XSRF-TOKEN Cookie）。
 * 2. 聊天：sendMessage() 调 POST /api/chat/stream → 用 ReadableStream 读取 text/event-stream → parseSse() 解析分片 → 按事件类型做打字机渲染。
 * 3. 会话历史：loadSessionHistory() 调 GET /api/chat/sessions 渲染左栏列表；openSession(publicId) 切换 state.sessionId 并提示「继续会话」。
 * 4. 后台面板：loadAdminData() 用 Promise.all 并行拉取 reports/excel/alerts/run-traces → renderAdminDashboard() 统一渲染；左栏导航菜单按面板切换显隐。
 * 5. 状态机：state.{sessionId,sending,isAdmin} 记录会话与发送态，配合各容器的 hidden 属性控制视图显隐。
 * 6. 401 拦截 / 登出 / 会话过期：api() 捕获 401 统一触发 handleSessionExpired()；logout() 调 /api/auth/logout 后清空工作区并回到登录视图。
 * 7. 折叠侧边栏：toggleSidebar() 切换 body.sidebar-collapsed 类控制侧栏宽度，折叠态写入 localStorage("peeragent.sidebarCollapsed")，刷新后保持。
 * 8. 模型切换：输入框下方下拉本地(ollama)/在线(openai)，loadModelPreference() 登录后从 GET /api/agent/status 的 currentProvider 恢复选中项，switchModel() 调 PUT /api/agent/model，失败回滚。
 */

// 全局运行状态：sessionId 为后端下发的会话 id，sending 标记是否正在发送，modelName 为当前模型名，isAdmin 标记是否管理员视角。
const state = {
  sessionId: null,
  sending: false,
  modelName: "peeragent-qwen2.5-7b-ft:latest",
  provider: "ollama",
  switchingModel: false,
  isAdmin: false
};

// 页面元素缓存：启动时一次性 querySelector 全部 DOM 节点，后续渲染直接引用，避免重复查找。
const els = {
  mainPanel: document.querySelector("#mainPanel"),
  shell: document.querySelector(".shell"),
  loginView: document.querySelector("#loginView"),
  serviceState: document.querySelector("#serviceState"),
  modelState: document.querySelector("#modelState"),
  sidebarToggle: document.querySelector("#sidebarToggle"),
  sidebarExpand: document.querySelector("#sidebarExpand"),
  modelSelect: document.querySelector("#modelSelect"),
  loginForm: document.querySelector("#loginForm"),
  username: document.querySelector("#username"),
  password: document.querySelector("#password"),
  rememberMe: document.querySelector("#rememberMe"),
  loginError: document.querySelector("#loginError"),
  demoAccounts: document.querySelector("#demoAccounts"),
  activeAccount: document.querySelector("#activeAccount"),
  activeRole: document.querySelector("#activeRole"),
  switchAccount: document.querySelector("#switchAccount"),
  studentTopActions: document.querySelector("#studentTopActions"),
  sessionBadge: document.querySelector("#sessionBadge"),
  memoryButton: document.querySelector("#memoryButton"),
  memoryDrawer: document.querySelector("#memoryDrawer"),
  closeMemory: document.querySelector("#closeMemory"),
  userMemoryState: document.querySelector("#userMemoryState"),
  userMemoryList: document.querySelector("#userMemoryList"),
  refreshMemory: document.querySelector("#refreshMemory"),
  studentSidebar: document.querySelector("#studentSidebar"),
  adminSidebar: document.querySelector("#adminSidebar"),
  adminNav: document.querySelector("#adminNav"),
  sessionList: document.querySelector("#sessionList"),
  newSessionButton: document.querySelector("#newSessionButton"),
  sideHighRisk: document.querySelector("#sideHighRisk"),
  sideMailFailed: document.querySelector("#sideMailFailed"),
  sideReports: document.querySelector("#sideReports"),
  profileText: document.querySelector("#profileText"),
  messages: document.querySelector("#messages"),
  chatForm: document.querySelector("#chatForm"),
  messageInput: document.querySelector("#messageInput"),
  sendButton: document.querySelector("#sendButton"),
  adminDashboard: document.querySelector("#adminDashboard"),
  adminStats: document.querySelector("#adminStats"),
  adminCharts: document.querySelector("#adminCharts"),
  adminReportRows: document.querySelector("#adminReportRows"),
  excelRows: document.querySelector("#excelRows"),
  emailRows: document.querySelector("#emailRows"),
  traceRows: document.querySelector("#traceRows"),
  adminRefresh: document.querySelector("#adminRefresh"),
  knowledgeUploadForm: document.querySelector("#knowledgeUploadForm"),
  knowledgeFile: document.querySelector("#knowledgeFile"),
  knowledgeUploadState: document.querySelector("#knowledgeUploadState"),
  conversationOverlay: document.querySelector("#conversationOverlay"),
  conversationKicker: document.querySelector("#conversationKicker"),
  conversationTitle: document.querySelector("#conversationTitle"),
  conversationMeta: document.querySelector("#conversationMeta"),
  conversationMessages: document.querySelector("#conversationMessages"),
  closeConversation: document.querySelector("#closeConversation")
};

// 读取指定 Cookie 值，用于取出 XSRF-TOKEN（CSRF 防护令牌）。
function getCookie(name) {
  const match = document.cookie.match(new RegExp("(?:^|;\\s*)" + name + "=([^;]*)"));
  return match ? match[1] : null;
}

// 构造携带 HTTP 状态码的 Error，供调用方区分「登录失败(401)」与「网络错误」。
function httpError(status, message) {
  const error = new Error(message);
  error.status = status;
  return error;
}

// 切换元素的语义色调 class（ok/warn/danger），用于状态徽标、状态文本等。
function setTone(element, tone) {
  element.classList.remove("ok", "warn", "danger");
  if (tone) {
    element.classList.add(tone);
  }
}

/**
 * 统一 HTTP 请求封装：所有后端调用都经由此函数发出。
 * 1. 写请求（POST/PUT/DELETE）自动注入 X-XSRF-TOKEN 头（值取自 XSRF-TOKEN Cookie，可能被 URL 编码，需先 decode）。
 * 2. 遇到 401 且未跳过重定向时，统一触发 handleSessionExpired() 回到登录视图（/me 与 /login 自身的 401 由调用方自行处理）。
 * 3. 非 2xx 响应抛出 httpError，携带状态码与响应文本。
 */
async function api(path, options = {}) {
  const { skip401Redirect, ...init } = options;
  const headers = { ...(init.headers || {}) };
  const method = (init.method || "GET").toUpperCase();
  // 写请求（POST/PUT/DELETE）携带 CSRF 头，值取自 XSRF-TOKEN Cookie（可能被 URL 编码）。
  if (method !== "GET" && method !== "HEAD") {
    const token = getCookie("XSRF-TOKEN");
    if (token) {
      let value = token;
      try {
        value = decodeURIComponent(token);
      } catch (error) {
        // 保持原始值
      }
      headers["X-XSRF-TOKEN"] = value;
    }
  }
  let response;
  try {
    response = await fetch(path, { ...init, headers });
  } catch (error) {
    throw new Error(error.message || "网络连接失败");
  }
  // 会话过期：统一切回登录视图；/me 与 /login 自身的 401 由调用方处理，不触发跳转。
  if (response.status === 401 && !skip401Redirect) {
    handleSessionExpired();
    throw httpError(401, "登录已过期，请重新登录");
  }
  if (!response.ok) {
    const text = await response.text();
    throw httpError(response.status, text || `${response.status} ${response.statusText}`);
  }
  return response;
}

// 更新顶部服务健康状态（来自 /actuator/health），ok 决定绿/红语义色。
function setService(text, ok = true) {
  els.serviceState.textContent = text;
  setTone(els.serviceState, ok ? "ok" : "danger");
}

// provider → 中文标签：openai=在线模型，其余（ollama/未知）一律本地模型。
function providerLabel(provider) {
  return provider === "openai" ? "在线模型" : "本地模型";
}

// 把 provider 同步到输入框下方下拉选中项（openai 之外统一归为 ollama），供 setModel / loadModelPreference / switchModel 复用。
function syncModelSelect(provider) {
  if (!els.modelSelect) return;
  const value = provider === "openai" ? "openai" : "ollama";
  if (els.modelSelect.value !== value) {
    els.modelSelect.value = value;
  }
}

// 【模型切换实现】根据 provider 更新顶部模型徽标文案：只显示「本地模型 / 在线模型」，不暴露具体模型名；enabled=false 显示「模型配置异常」。
function renderModelState(provider, enabled) {
  const label = enabled ? providerLabel(provider) : "模型配置异常";
  els.modelState.textContent = label;
  setTone(els.modelState, enabled ? "ok" : "warn");
}

// 更新模型状态徽标：优先使用后端 /api/agent/status 返回的模型名，realModelEnabled=false 时标记为「模型配置异常」；
// 同时把 currentProvider 同步到输入框下方下拉选中项（openai=在线模型，其余默认本地）。
function setModel(status) {
  state.modelName = status.model || state.modelName;
  state.provider = status.currentProvider || status.provider || "ollama";
  syncModelSelect(state.provider);
  renderModelState(state.provider, !!status.realModelEnabled);
}

/**
 * 【模型切换实现】- 登录后恢复
 * 功能定位：GET /api/agent/status 取 currentProvider，恢复输入框下方下拉选中项并刷新徽标；默认本地（ollama）。
 * 实现细节：后端未就绪（无 currentProvider 或请求失败）时降级为默认本地模型，不打断登录主流程。
 */
async function loadModelPreference() {
  try {
    const response = await api("/api/agent/status");
    const status = await response.json();
    setModel(status);
  } catch (error) {
    // 降级：后端尚未就绪时默认本地模型（ollama）。
    state.provider = "ollama";
    syncModelSelect("ollama");
    renderModelState("ollama", true);
  }
}

/**
 * 【模型切换实现】- 切换
 * 功能定位：输入框下方下拉切换本地（ollama）/在线（openai）模型，默认本地；只显示本地/在线，不暴露具体模型名。
 * 实现细节：
 * 1. change 事件 → PUT /api/agent/model {provider} → 成功后用后端返回的新 provider 更新下拉与徽标。
 * 2. 切换失败（如 openai 未配置 API Key）→ 提示并回滚下拉到切换前值。
 * 3. state.switchingModel 防重复提交，切换期间禁用下拉。
 */
async function switchModel(provider) {
  const normalized = provider === "openai" ? "openai" : "ollama";
  if (state.switchingModel) return;
  const previous = els.modelSelect.value;
  state.switchingModel = true;
  els.modelSelect.disabled = true;
  try {
    const response = await api("/api/agent/model", {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ provider: normalized })
    });
    const result = await response.json();
    const newProvider = result.provider || normalized;
    if (result.model) state.modelName = result.model;
    state.provider = newProvider;
    syncModelSelect(newProvider);
    renderModelState(newProvider, true);
  } catch (error) {
    // 切换失败：回滚下拉到切换前值，并提示原因（如在线模型未配置 Key）。
    els.modelSelect.value = previous;
    state.provider = previous;
    alert("模型切换失败：" + (error.message || "请稍后重试"));
  } finally {
    state.switchingModel = false;
    els.modelSelect.disabled = false;
  }
}

/**
 * 【侧边栏折叠实现】
 * 功能定位：折叠/展开左侧边栏，折叠后主区占满，状态存 localStorage 下次保持。
 * 实现细节：body 加 .sidebar-collapsed 类控制宽度；切换后写入 localStorage("peeragent.sidebarCollapsed")。
 */
function toggleSidebar() {
  const collapsed = document.body.classList.toggle("sidebar-collapsed");
  localStorage.setItem("peeragent.sidebarCollapsed", collapsed ? "1" : "0");
}

// 初始化：进入时读取 localStorage 恢复折叠状态（脚本在 body 末尾执行，DOM 已就绪）。
if (localStorage.getItem("peeragent.sidebarCollapsed") === "1") {
  document.body.classList.add("sidebar-collapsed");
}

// 显示/隐藏登录表单错误提示。
function setLoginError(message) {
  els.loginError.textContent = message || "";
  els.loginError.hidden = !message;
}

// 切回登录视图：隐藏工作区、清除后台态与管理员样式、关闭对话浮层与记忆抽屉，并显示可选的错误提示。
function showLoginView(message) {
  state.isAdmin = false;
  document.body.classList.remove("admin-view");
  els.mainPanel.classList.remove("admin-mode");
  els.shell.hidden = true;
  els.loginView.hidden = false;
  closeConversation();
  closeMemoryDrawer();
  setLoginError(message || "");
}

// 清空工作区全部状态与面板内容：会话 id、发送态、消息列表、输入框、会话历史、画像/后台各表格以及登录表单字段。
// 在登出与会话过期时调用，确保切回登录态后不残留上一个账号的数据。
function clearWorkspace() {
  state.sessionId = null;
  state.isAdmin = false;
  state.sending = false;
  els.messages.innerHTML = "";
  els.messageInput.value = "";
  els.userMemoryList.innerHTML = "";
  els.sessionList.innerHTML = "";
  els.adminStats.innerHTML = "";
  els.adminCharts.innerHTML = "";
  els.adminReportRows.innerHTML = "";
  els.excelRows.innerHTML = "";
  els.emailRows.innerHTML = "";
  els.traceRows.innerHTML = "";
  els.username.value = "";
  els.password.value = "";
  els.rememberMe.checked = false;
}

// 会话过期统一处理入口：清空工作区并回到登录视图，附带「登录已过期」提示。
function handleSessionExpired() {
  clearWorkspace();
  showLoginView("登录已过期，请重新登录");
}

// 判断用户 profile 是否含 ROLE_ADMIN 角色，用于决定进入后台还是学生工作区。
function isAdminProfile(profile) {
  return profile.roles?.some((role) => role.authority === "ROLE_ADMIN");
}

// 账号显示名：管理员用 displayName，学生用 username。
function accountName(profile) {
  return isAdminProfile(profile) ? profile.displayName : profile.username;
}

// 在侧栏底部显示当前账号信息（账号名 + 角色标签）。
function showAccountPanel(profile) {
  const isAdmin = isAdminProfile(profile);
  els.activeAccount.textContent = accountName(profile);
  els.activeRole.textContent = isAdmin ? "管理员" : "学生";
}

// 消息区为空时渲染欢迎空态（品牌图形 + 引导文案 + 四个建议话题 chip）。
function showEmpty() {
  if (!els.messages.children.length) {
    const empty = document.createElement("section");
    empty.className = "empty";
    empty.innerHTML = `
      <div class="empty-mark">PA</div>
      <div class="empty-copy">
        <h3>把今天的想法放在这里</h3>
        <p>可以聊学习计划、概念理解、日常生活，也可以把一团乱的心情慢慢拆开。</p>
      </div>
      <div class="empty-prompts">
        <button type="button" class="prompt-chip" data-prompt="我最近学习效率不高，可以帮我做一个今晚的复习计划吗？">学习规划</button>
        <button type="button" class="prompt-chip" data-prompt="我最近有点焦虑，晚上睡不着，可以陪我梳理一下吗？">情绪梳理</button>
        <button type="button" class="prompt-chip" data-prompt="我想练习一次和老师沟通项目进度的表达，你能帮我模拟一下吗？">沟通演练</button>
        <button type="button" class="prompt-chip" data-prompt="帮我把今天的任务拆成一个可执行计划">任务拆解</button>
      </div>
      <p class="care-note">高风险表达会进入后台预警流程，普通聊天不会展示评估标签。</p>
    `;
    els.messages.append(empty);
  }
}

// 学生视图：显示学生侧栏与聊天区，隐藏管理员侧栏与后台大屏。
function showStudentChat(profile) {
  state.isAdmin = false;
  document.body.classList.remove("admin-view");
  els.mainPanel.classList.remove("admin-mode");
  els.adminSidebar.hidden = true;
  els.studentSidebar.hidden = false;
  els.adminDashboard.hidden = true;
  els.studentTopActions.hidden = false;
  els.messages.hidden = false;
  els.chatForm.hidden = false;
  els.profileText.textContent = `你好，${accountName(profile)}`;
  showEmpty();
}

// 管理员视图：显示管理员侧栏与后台大屏，隐藏学生聊天区；并重置各后台表格为空，等待 loadAdminData() 填充。
function showAdminDashboard(profile) {
  state.isAdmin = true;
  document.body.classList.add("admin-view");
  els.mainPanel.classList.add("admin-mode");
  els.studentSidebar.hidden = true;
  els.adminSidebar.hidden = false;
  els.studentTopActions.hidden = true;
  els.messages.hidden = true;
  els.chatForm.hidden = true;
  els.adminDashboard.hidden = false;
  els.profileText.textContent = `${accountName(profile)} · 管理后台`;
  els.adminStats.innerHTML = "";
  els.adminCharts.innerHTML = "";
  els.adminReportRows.innerHTML = "";
  els.excelRows.innerHTML = "";
  els.emailRows.innerHTML = "";
  els.traceRows.innerHTML = "";
  switchAdminPanel("overview");
}

// 管理员导航切换：隐藏所有面板，仅显示目标面板，并高亮对应导航项。
function switchAdminPanel(name) {
  els.adminDashboard.querySelectorAll(".admin-panel").forEach((panel) => {
    panel.hidden = panel.dataset.panel !== name;
  });
  els.adminNav.querySelectorAll("[data-admin-panel]").forEach((item) => {
    item.classList.toggle("active", item.dataset.adminPanel === name);
  });
}

// 移除消息区的欢迎空态（首次发消息/新会话时调用）。
function clearEmpty() {
  const empty = els.messages.querySelector(".empty");
  if (empty) empty.remove();
}

// 将快捷提问 chip 的预设文案填入输入框并聚焦；管理员视图下忽略。
function usePrompt(prompt) {
  if (!prompt || state.isAdmin) return;
  els.messageInput.value = prompt;
  autoResizeInput();
  els.messageInput.focus();
}

// 输入框自动增高（最高 180px）：单行起步，随内容增长，营造聊天输入体验。
function autoResizeInput() {
  els.messageInput.style.height = "auto";
  els.messageInput.style.height = `${Math.min(els.messageInput.scrollHeight, 180)}px`;
}

// 向消息区追加一条气泡：user 直接显示文本，assistant 把原文存到 dataset.raw 交由 renderAssistantContent 渲染。
// 助手气泡额外附带「复制 / 继续展开 / 整理要点」操作按钮。
function addMessage(role, content = "") {
  clearEmpty();
  const bubble = document.createElement("div");
  bubble.className = `bubble ${role}`;

  const avatar = document.createElement("div");
  avatar.className = "bubble-avatar";
  avatar.textContent = role === "user" ? "你" : "AI";

  const body = document.createElement("div");
  body.className = "bubble-content";
  bubble.append(avatar, body);

  if (role === "assistant") {
    bubble.dataset.raw = content;
    renderAssistantContent(bubble);
  } else {
    body.textContent = content;
  }

  if (role === "assistant") {
    const actions = document.createElement("div");
    actions.className = "message-actions";
    actions.innerHTML = `
      <button type="button" data-copy-message>复制</button>
      <button type="button" data-follow-up="请继续展开刚才的回答，并给一个具体例子。">继续展开</button>
      <button type="button" data-follow-up="请把刚才的回答整理成更清晰的要点。">整理要点</button>
    `;
    bubble.append(actions);
  }

  els.messages.append(bubble);
  els.messages.scrollTop = els.messages.scrollHeight;
  return bubble;
}

// HTML 转义，防止模型输出中的尖括号等被当作标签解析（先转义再做 Markdown 轻量替换）。
function escapeHtml(value) {
  return value
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

// 渲染助手消息正文：先 HTML 转义，再替换 **加粗** 与换行，实现轻量 Markdown 显示。
function renderAssistantContent(bubble) {
  const body = bubble.querySelector(".bubble-content");
  const raw = bubble.dataset.raw || "";
  body.innerHTML = escapeHtml(raw)
    .replace(/\*\*(.+?)\*\*/g, "<strong>$1</strong>")
    .replace(/\n/g, "<br>");
}

// 时间戳格式化（ISO 字符串 → 本地可读日期时间）。
function formatDate(value) {
  return value ? new Date(value).toLocaleString() : "";
}

// 计算起止时间差，毫秒级显示 ms、其余显示秒，用于运行轨迹耗时。
function durationLabel(start, end) {
  if (!start || !end) return "--";
  const ms = Math.max(0, new Date(end).getTime() - new Date(start).getTime());
  if (ms < 1000) return `${ms}ms`;
  return `${(ms / 1000).toFixed(1)}s`;
}

// 截取 id 前 8 位做短标识，用于轨迹/会话编号展示。
function shortId(value) {
  return value ? value.slice(0, 8) : "--";
}

// 将后端 Agent 枚举名映射为英文展示名（Memory/Supervisor/...），未知值回退原值。
function agentLabel(agent) {
  return {
    MEMORY_AGENT: "Memory",
    SUPERVISOR_AGENT: "Supervisor",
    KNOWLEDGE_AGENT: "Knowledge",
    RISK_GUARDIAN_AGENT: "Risk Guardian",
    COMPANION_AGENT: "Companion",
    COUNSELOR_AGENT: "Counselor"
  }[agent] || agent || "Agent";
}

// 将后端 Agent 动作枚举映射为中文展示名（读取记忆/意图路由/...）。
function actionLabel(action) {
  return {
    READ_MEMORY: "读取记忆",
    ROUTE_INTENT: "意图路由",
    RETRIEVE_KNOWLEDGE: "知识检索",
    ASSESS_RISK: "风险评估",
    PLAN_RESPONSE: "回复规划"
  }[action] || action || "执行";
}

// 模型名展示映射：识别到 peeragent-qwen2.5-7b-ft 时显示「微调后的 Qwen2.5-7B」。
function displayModelName(model) {
  if ((model || "").toLowerCase().includes("peeragent-qwen2.5-7b-ft")) {
    return "微调后的 Qwen2.5-7B";
  }
  return model || "Qwen2.5-7B";
}

// 当前助手展示名（基于 state.modelName 映射）。
function assistantName() {
  return displayModelName(state.modelName);
}

// 更新会话状态徽标（READY/THINKING），tone 控制 high/medium 配色。
function setSessionBadge(text, tone) {
  els.sessionBadge.textContent = text;
  els.sessionBadge.classList.toggle("high", tone === "high");
  els.sessionBadge.classList.toggle("medium", tone === "medium");
}

// 时间戳 → 相对时间文案（刚刚/分钟/小时/天），用于会话列表展示。
function relativeTime(value) {
  if (!value) return "";
  const diff = Date.now() - new Date(value).getTime();
  if (diff < 0) return "刚刚";
  const minutes = Math.floor(diff / 60000);
  if (minutes < 1) return "刚刚";
  if (minutes < 60) return `${minutes} 分钟前`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} 小时前`;
  const days = Math.floor(hours / 24);
  if (days < 30) return `${days} 天前`;
  return formatDate(value);
}

// 渲染会话历史列表：每项展示 title + 相对时间，点击切换会话；空列表给出占位提示。
function renderSessionList(items) {
  els.sessionList.innerHTML = "";
  if (!items || !items.length) {
    const empty = document.createElement("p");
    empty.className = "session-empty";
    empty.textContent = "暂无历史会话";
    els.sessionList.append(empty);
    return;
  }
  items.forEach((item) => {
    const row = document.createElement("button");
    row.type = "button";
    row.className = "session-item";
    row.dataset.sessionId = item.publicId;
    if (item.publicId === state.sessionId) row.classList.add("active");

    const title = document.createElement("span");
    title.className = "session-item-title";
    title.textContent = item.title || "未命名对话";

    const time = document.createElement("span");
    time.className = "session-item-time";
    time.textContent = relativeTime(item.updatedAt);

    row.append(title, time);
    row.addEventListener("click", () => openSession(item.publicId, item.title));
    els.sessionList.append(row);
  });
}

/**
 * 加载会话历史：GET /api/chat/sessions → [{publicId,title,updatedAt}]（按 updatedAt 倒序）。
 * 学生登录后与新对话后调用；接口暂不可用时静默降级（列表为空不报错），不打断聊天主流程。
 */
async function loadSessionHistory() {
  if (state.isAdmin) return;
  try {
    const response = await api("/api/chat/sessions");
    const sessions = await response.json();
    renderSessionList(Array.isArray(sessions) ? sessions : []);
  } catch (error) {
    renderSessionList([]);
  }
}

/**
 * 【会话历史消息回显实现】
 * 切换历史会话：把 state.sessionId 设为该 publicId、清空消息区、高亮当前项并聚焦输入框，
 * 随后异步加载该会话的历史消息回显（loadSessionMessages），加载完成后在消息区末尾追加「继续会话」横幅。
 * 后续新消息会自动发往该会话（sendMessage 已携带 state.sessionId）。
 */
async function openSession(publicId, title) {
  if (!publicId) return;
  state.sessionId = publicId;
  els.messages.innerHTML = "";
  setSessionBadge("READY");
  els.sessionList.querySelectorAll(".session-item").forEach((row) => {
    row.classList.toggle("active", row.dataset.sessionId === publicId);
  });
  els.messageInput.focus();
  // 异步加载历史消息；加载完成后追加「继续会话」横幅（历史消息之后、输入框之前）。
  await loadSessionMessages(publicId);
  // 竞态保护：加载期间用户可能已切走，此时不再追加横幅，避免残留到错误会话。
  if (state.sessionId !== publicId) return;
  showResumeBanner(title || "历史会话");
}

/**
 * 加载指定会话的历史消息并回显到消息区。
 * GET /api/chat/sessions/{publicId}/messages → [{id, role, content, createdAt}]（时间正序）。
 * 学生只读自己的会话（后端校验）；USER/ASSISTANT 逐条渲染，SYSTEM 跳过；加载失败时给出提示但不阻塞继续对话。
 */
async function loadSessionMessages(publicId) {
  try {
    const response = await api(`/api/chat/sessions/${encodeURIComponent(publicId)}/messages`);
    const messages = await response.json();
    // 竞态保护：加载期间用户可能已切换到其他会话，丢弃过期结果。
    if (state.sessionId !== publicId) return;
    if (Array.isArray(messages)) {
      messages.forEach((message) => {
        const role = (message.role || "").toLowerCase();
        if (role === "user") {
          addMessage("user", message.content);
        } else if (role === "assistant") {
          addMessage("assistant", message.content);
        }
        // SYSTEM 消息跳过（不展示）
      });
    }
  } catch (error) {
    // 历史加载失败不打断继续对话：横幅仍显示，用户在输入框可继续发消息。
    if (state.sessionId !== publicId) return;
    const notice = document.createElement("p");
    notice.className = "session-load-failed";
    notice.textContent = "无法加载历史消息，可继续发送新消息。";
    els.messages.append(notice);
  }
}

// 渲染「继续会话」提示横幅：说明已切换到目标会话、新消息会继续发往该会话。
function showResumeBanner(title) {
  const banner = document.createElement("div");
  banner.className = "resume-banner";
  banner.innerHTML = `
    <p class="eyebrow">已切换会话</p>
    <strong>继续「${escapeHtml(title)}」</strong>
    <p>新消息将发送到这个会话。</p>
  `;
  els.messages.append(banner);
}

// 画像类型枚举映射为中文标签。
function memoryTypeLabel(type) {
  return {
    PREFERENCE: "偏好",
    COMMUNICATION_STYLE: "沟通方式",
    SUPPORT_NEED: "支持需求",
    PERSONAL_CONTEXT: "个人背景",
    WELLBEING_PATTERN: "状态模式"
  }[type] || type || "画像";
}

// 渲染学生「记忆画像」列表：最多展示前 8 条画像，含类型徽标、摘要、置信度与删除按钮。
function renderUserMemories(items) {
  els.userMemoryList.innerHTML = "";
  if (!items.length) {
    els.userMemoryState.textContent = "尚未形成画像";
    const empty = document.createElement("p");
    empty.className = "empty-detail";
    empty.textContent = "暂无可复用偏好";
    els.userMemoryList.append(empty);
    return;
  }

  els.userMemoryState.textContent = `${items.length} 条已保存`;
  items.slice(0, 8).forEach((item) => {
    const memory = document.createElement("article");
    memory.className = "memory-item";

    const top = document.createElement("div");
    top.className = "memory-item-top";

    const badge = document.createElement("span");
    badge.className = "memory-type";
    badge.textContent = memoryTypeLabel(item.type);

    const action = document.createElement("button");
    action.type = "button";
    action.className = "memory-delete";
    action.dataset.memoryDelete = item.id;
    action.textContent = "删除";

    const summary = document.createElement("p");
    summary.className = "memory-summary";
    summary.textContent = item.summary;

    const meta = document.createElement("p");
    meta.className = "memory-meta";
    meta.textContent = `${Math.round((item.confidence || 0) * 100)}% · ${formatDate(item.lastSeenAt)}`;

    top.append(badge, action);
    memory.append(top, summary, meta);
    if (item.evidence) {
      const evidence = document.createElement("p");
      evidence.className = "memory-evidence";
      evidence.textContent = item.evidence;
      memory.append(evidence);
    }
    els.userMemoryList.append(memory);
  });
}

// 状态值 → 语义色调：SUCCESS/LOW=ok、FAILED/HIGH=danger、PENDING/MEDIUM=warn。
function statusTone(status) {
  if (status === "SUCCESS" || status === "LOW") return "ok";
  if (status === "FAILED" || status === "HIGH") return "danger";
  if (status === "PENDING" || status === "MEDIUM") return "warn";
  return "";
}

// 状态展示兜底：空值统一显示 SKIPPED。
function statusLabel(status) {
  return status || "SKIPPED";
}

// 构造顶部指标卡（大数字 + 标签）。
function metricCard(label, value, tone) {
  const card = document.createElement("article");
  card.className = `metric-card ${tone || ""}`;
  const number = document.createElement("strong");
  number.textContent = value;
  const text = document.createElement("span");
  text.textContent = label;
  card.append(number, text);
  return card;
}

// 按字段聚合计数，返回 {值: 数量}，用于后台图表分布统计。
function countBy(items, key) {
  return items.reduce((acc, item) => {
    const value = item[key] || "UNKNOWN";
    acc[value] = (acc[value] || 0) + 1;
    return acc;
  }, {});
}

// 构造横向条形图卡片：按占比计算每行填充宽度。
function chartCard(title, rows) {
  const total = rows.reduce((sum, row) => sum + row.value, 0);
  const card = document.createElement("article");
  card.className = "chart-card";
  const heading = document.createElement("h3");
  heading.textContent = title;
  card.append(heading);

  rows.forEach((row) => {
    const percent = total ? Math.round((row.value / total) * 100) : 0;
    const line = document.createElement("div");
    line.className = "chart-row";

    const label = document.createElement("span");
    label.textContent = row.label;

    const track = document.createElement("div");
    track.className = "chart-track";
    const fill = document.createElement("div");
    fill.className = `chart-fill ${row.tone || ""}`;
    fill.style.width = `${percent}%`;
    track.append(fill);

    const value = document.createElement("strong");
    value.textContent = `${row.value}`;

    line.append(label, track, value);
    card.append(line);
  });
  return card;
}

// 表格空态占位节点。
function emptyTable(text) {
  const empty = document.createElement("p");
  empty.className = "empty-detail";
  empty.textContent = text;
  return empty;
}

// 构造后台可点击记录行（按钮语义），点击触发 onClick 打开详情浮层。
function adminActionRow(title, status, statusClass, meta, summary, onClick) {
  const row = document.createElement("button");
  row.type = "button";
  row.className = "admin-row report-row-action";
  row.addEventListener("click", onClick);

  const main = document.createElement("div");
  main.className = "admin-row-main";

  const titleNode = document.createElement("strong");
  titleNode.className = "admin-row-title";
  titleNode.textContent = title;

  const badge = document.createElement("span");
  badge.className = `admin-status ${statusClass || ""}`;
  badge.textContent = status;

  const metaNode = document.createElement("div");
  metaNode.className = "admin-row-meta";
  metaNode.textContent = meta;

  const summaryNode = document.createElement("div");
  summaryNode.className = "admin-row-summary";
  summaryNode.textContent = summary ?? "点击查看详情";

  main.append(titleNode, badge);
  row.append(main, metaNode, summaryNode);
  return row;
}

// 渲染后台顶部指标卡：报告数、高风险数、Excel 写入数、邮件成功数与运行轨迹数，并同步侧栏巡检数字。
function renderAdminStats(reports, excelRecords, alerts, traces) {
  // 顶部指标卡用于快速判断报告量、风险量和工具链运行情况。
  els.adminStats.innerHTML = "";
  const highCount = reports.filter((item) => item.riskLevel === "HIGH").length;
  const successEmails = alerts.filter((item) => item.status === "SUCCESS").length;
  const failedEmails = alerts.filter((item) => item.status === "FAILED").length;
  els.sideHighRisk.textContent = highCount;
  els.sideMailFailed.textContent = failedEmails;
  els.sideReports.textContent = reports.length;
  els.adminStats.append(
    metricCard("风险/咨询报告", reports.length, ""),
    metricCard("高风险记录", highCount, "danger"),
    metricCard("Excel 写入", excelRecords.length, "ok"),
    metricCard("邮件成功", successEmails, "ok"),
    metricCard("运行轨迹", traces.length, "")
  );
}

// 渲染后台图表区：风险/情绪/意图/工具状态四张分布图，数据全部来自后台接口，前端仅做聚合计数。
function renderAdminCharts(reports, excelRecords, alerts) {
  // 图表大屏完全由后台接口数据计算，不在前端重新做风险判断。
  els.adminCharts.innerHTML = "";
  const risk = countBy(reports, "riskLevel");
  const emotion = countBy(reports, "emotion");
  const intent = countBy(reports, "intent");
  const mail = countBy(alerts, "status");

  els.adminCharts.append(
    chartCard("风险等级", [
      { label: "LOW", value: risk.LOW || 0, tone: "ok" },
      { label: "MEDIUM", value: risk.MEDIUM || 0, tone: "warn" },
      { label: "HIGH", value: risk.HIGH || 0, tone: "danger" }
    ]),
    chartCard("情绪分布", [
      { label: "NORMAL", value: emotion.NORMAL || 0, tone: "ok" },
      { label: "ANXIETY", value: emotion.ANXIETY || 0, tone: "warn" },
      { label: "DEPRESSED", value: emotion.DEPRESSED || 0, tone: "warn" },
      { label: "HIGH_RISK", value: emotion.HIGH_RISK || 0, tone: "danger" }
    ]),
    chartCard("意图类型", [
      { label: "CHAT", value: intent.CHAT || 0, tone: "ok" },
      { label: "CONSULT", value: intent.CONSULT || 0, tone: "warn" },
      { label: "RISK", value: intent.RISK || 0, tone: "danger" }
    ]),
    chartCard("工具状态", [
      { label: "Excel", value: excelRecords.length, tone: "ok" },
      { label: "邮件成功", value: mail.SUCCESS || 0, tone: "ok" },
      { label: "邮件失败", value: mail.FAILED || 0, tone: "danger" }
    ])
  );
}

// 渲染「对话记录」表格：最多 20 条，点击打开完整对话。
function renderAdminReportRows(reports) {
  els.adminReportRows.innerHTML = "";
  if (!reports.length) {
    els.adminReportRows.append(emptyTable("暂无对话记录"));
    return;
  }

  reports.slice(0, 20).forEach((item) => {
    const row = adminActionRow(
      item.username,
      item.riskLevel,
      statusTone(item.riskLevel),
      `${item.emotion} / ${item.intent} · ${formatDate(item.createdAt)}`,
      item.summary || "点击查看完整对话",
      () => openConversation(item)
    );
    els.adminReportRows.append(row);
  });
}

// 渲染「Excel 写入数据」表格：最多 20 条，点击打开写入字段详情。
function renderExcelRows(records) {
  els.excelRows.innerHTML = "";
  if (!records.length) {
    els.excelRows.append(emptyTable("暂无 Excel 写入数据"));
    return;
  }

  records.slice(0, 20).forEach((item) => {
    const row = adminActionRow(
      `#${item.reportId} · ${item.username}`,
      statusLabel(item.excelStatus),
      statusTone(item.excelStatus),
      `${item.emotion} / ${item.riskLevel} · ${formatDate(item.createdAt)}`,
      item.summary || item.content || "点击查看 Excel 写入详情",
      () => openExcelRecord(item)
    );
    els.excelRows.append(row);
  });
}

// 渲染「邮件发送记录」表格：最多 20 条，点击打开发送详情。
function renderEmailRows(records) {
  els.emailRows.innerHTML = "";
  if (!records.length) {
    els.emailRows.append(emptyTable("暂无邮件发送记录"));
    return;
  }

  records.slice(0, 20).forEach((item) => {
    const row = adminActionRow(
      `报告 #${item.reportId} · ${item.username}`,
      statusLabel(item.status),
      statusTone(item.status),
      `${item.recipient} · ${item.attempts} 次 · ${formatDate(item.updatedAt)}`,
      item.errorMessage || item.summary || "点击查看邮件发送详情",
      () => openEmailRecord(item)
    );
    els.emailRows.append(row);
  });
}

// 渲染「运行轨迹」表格：最多 20 条，展示步骤数、意图/风险与耗时，点击打开轨迹详情。
function renderAdminTraceRows(traces) {
  els.traceRows.innerHTML = "";
  if (!traces.length) {
    els.traceRows.append(emptyTable("暂无运行轨迹"));
    return;
  }

  traces.slice(0, 20).forEach((item) => {
    const row = adminActionRow(
      item.username,
      `${item.stepCount} 步`,
      statusTone(item.riskLevel),
      `${item.intent || "UNKNOWN"} / ${item.riskLevel} · ${durationLabel(item.startedAt, item.completedAt)}`,
      item.input || `Trace #${shortId(item.traceId)}`,
      () => openRunTrace(item)
    );
    els.traceRows.append(row);
  });
}

// 后台大屏总渲染入口：依次渲染指标卡、图表、四张记录表格。
function renderAdminDashboard(reports, excelRecords, alerts, traces) {
  renderAdminStats(reports, excelRecords, alerts, traces);
  renderAdminCharts(reports, excelRecords, alerts);
  renderAdminReportRows(reports);
  renderExcelRows(excelRecords);
  renderEmailRows(alerts);
  renderAdminTraceRows(traces);
}

// 开启新对话：清空会话 id 与消息区，复位会话徽标与会话高亮，并聚焦输入框。
function startNewSession() {
  state.sessionId = null;
  els.messages.innerHTML = "";
  setSessionBadge("READY");
  showEmpty();
  els.sessionList.querySelectorAll(".session-item").forEach((row) => {
    row.classList.remove("active");
  });
  els.messageInput.focus();
}

// 对话角色 → 展示名：USER=学生、ASSISTANT=助手名、其余=系统。
function roleLabel(role) {
  if (role === "USER") return "学生";
  if (role === "ASSISTANT") return assistantName();
  return "系统";
}

// 构造详情浮层中的键值行（标签 + 值，可带语义色 class）。
function detailItem(label, value, className) {
  const item = document.createElement("div");
  item.className = `record-detail-item ${className || ""}`;

  const key = document.createElement("span");
  key.textContent = label;

  const val = document.createElement("strong");
  val.textContent = value ?? "无";

  item.append(key, val);
  return item;
}

// 通用详情浮层渲染：标题区 + 键值项列表 + 摘要 + 可选的「查看完整对话」按钮。
function renderRecordDetail({ kicker, title, meta, items, summary, conversationRecord }) {
  els.conversationOverlay.hidden = false;
  els.conversationKicker.textContent = kicker;
  els.conversationTitle.textContent = title;
  els.conversationMeta.textContent = meta;
  els.conversationMessages.innerHTML = "";

  const detail = document.createElement("section");
  detail.className = "record-detail";
  items.forEach((item) => {
    detail.append(detailItem(item.label, item.value, item.className));
  });

  if (summary) {
    const summaryBlock = document.createElement("article");
    summaryBlock.className = "record-detail-summary";
    const label = document.createElement("span");
    label.textContent = "内容摘要";
    const content = document.createElement("p");
    content.textContent = summary;
    summaryBlock.append(label, content);
    detail.append(summaryBlock);
  }

  if (conversationRecord?.sessionId) {
    const action = document.createElement("button");
    action.type = "button";
    action.className = "ghost detail-action";
    action.textContent = "查看完整对话";
    action.addEventListener("click", () => openConversation(conversationRecord));
    detail.append(action);
  }

  els.conversationMessages.append(detail);
}

// 打开 Excel 写入记录详情浮层，逐字段展示写入状态/意图/情绪/风险/原始输入等。
function openExcelRecord(record) {
  renderRecordDetail({
    kicker: `Excel 写入 · 报告 #${record.reportId}`,
    title: `${record.username} 的 Excel 写入数据`,
    meta: "管理员视图",
    conversationRecord: record,
    summary: record.summary || record.content,
    items: [
      { label: "学生账号", value: record.username },
      { label: "报告编号", value: `#${record.reportId}` },
      { label: "写入状态", value: statusLabel(record.excelStatus), className: statusTone(record.excelStatus) },
      { label: "意图类型", value: record.intent },
      { label: "情绪识别", value: record.emotion },
      { label: "风险等级", value: record.riskLevel, className: statusTone(record.riskLevel) },
      { label: "置信度", value: record.confidence },
      { label: "原始输入", value: record.content },
      { label: "写入时间", value: formatDate(record.createdAt) }
    ]
  });
}

// 打开邮件发送记录详情浮层，展示收件人/状态/尝试次数/错误信息等。
function openEmailRecord(record) {
  renderRecordDetail({
    kicker: `邮件发送 · 报告 #${record.reportId}`,
    title: `${record.username} 的邮件发送记录`,
    meta: "管理员视图",
    conversationRecord: record,
    summary: record.errorMessage || record.summary,
    items: [
      { label: "学生账号", value: record.username },
      { label: "报告编号", value: `#${record.reportId}` },
      { label: "收件人", value: record.recipient },
      { label: "发送状态", value: statusLabel(record.status), className: statusTone(record.status) },
      { label: "尝试次数", value: `${record.attempts} 次` },
      { label: "风险等级", value: record.riskLevel, className: statusTone(record.riskLevel) },
      { label: "创建时间", value: formatDate(record.createdAt) },
      { label: "更新时间", value: formatDate(record.updatedAt) }
    ]
  });
}

// 构造轨迹卡片头部的元信息徽标（意图/风险/步骤/回复 Agent）。
function traceMetaItem(label, value, tone) {
  const item = document.createElement("div");
  item.className = `trace-meta-item ${tone || ""}`;
  const key = document.createElement("span");
  key.textContent = label;
  const content = document.createElement("strong");
  content.textContent = value ?? "无";
  item.append(key, content);
  return item;
}

// 构造轨迹上下文块（记忆摘要/知识查询/回复计划）。
function traceContextBlock(label, value) {
  const block = document.createElement("article");
  block.className = "trace-context-block";
  const title = document.createElement("span");
  title.textContent = label;
  const content = document.createElement("p");
  content.textContent = value || "无";
  block.append(title, content);
  return block;
}

// 渲染单条运行轨迹卡片：头部徽标 + 上下文块（非紧凑模式）+ Agent 步骤明细列表。
function renderTraceCard(trace, compact = false) {
  const card = document.createElement("article");
  card.className = `trace-card ${compact ? "compact" : ""}`;

  const head = document.createElement("div");
  head.className = "trace-card-head";

  const title = document.createElement("div");
  title.className = "trace-title-block";
  const kicker = document.createElement("p");
  kicker.className = "eyebrow";
  kicker.textContent = `Run Trace #${shortId(trace.traceId)}`;
  const heading = document.createElement("h3");
  heading.textContent = trace.input || "运行轨迹";
  const meta = document.createElement("p");
  meta.className = "state";
  meta.textContent = `${formatDate(trace.startedAt)} · ${durationLabel(trace.startedAt, trace.completedAt)}`;
  title.append(kicker, heading, meta);

  const badges = document.createElement("div");
  badges.className = "trace-badges";
  badges.append(
    traceMetaItem("意图", trace.intent || "UNKNOWN"),
    traceMetaItem("风险", trace.riskLevel, statusTone(trace.riskLevel)),
    traceMetaItem("步骤", `${trace.stepCount} 步`),
    traceMetaItem("回复 Agent", agentLabel(trace.responseAgent))
  );

  head.append(title, badges);
  card.append(head);

  if (!compact) {
    const context = document.createElement("div");
    context.className = "trace-context-grid";
    context.append(
      traceContextBlock("记忆摘要", trace.memoryBrief),
      traceContextBlock("知识查询", trace.knowledgeQuery),
      traceContextBlock("回复计划", trace.responsePlan)
    );
    card.append(context);
  }

  const steps = document.createElement("div");
  steps.className = "trace-steps";
  if (!trace.steps?.length) {
    steps.append(emptyTable("暂无步骤记录"));
  } else {
    trace.steps.forEach((step) => {
      const row = document.createElement("article");
      row.className = "trace-step";

      const index = document.createElement("div");
      index.className = "trace-step-index";
      index.textContent = step.step;

      const body = document.createElement("div");
      body.className = "trace-step-body";

      const top = document.createElement("div");
      top.className = "trace-step-top";
      const agent = document.createElement("strong");
      agent.textContent = agentLabel(step.agent);
      const action = document.createElement("span");
      action.textContent = actionLabel(step.action);
      const time = document.createElement("span");
      time.textContent = formatDate(step.createdAt);
      top.append(agent, action, time);

      const observation = document.createElement("p");
      observation.textContent = step.observation || "无 observation";

      body.append(top, observation);
      row.append(index, body);
      steps.append(row);
    });
  }
  card.append(steps);
  return card;
}

// 渲染完整对话浮层底部的运行轨迹区（每条以紧凑卡片展示）。
function renderConversationTraces(traces) {
  const section = document.createElement("section");
  section.className = "conversation-traces";

  const head = document.createElement("div");
  head.className = "conversation-traces-head";
  const title = document.createElement("h3");
  title.textContent = "运行轨迹";
  const count = document.createElement("p");
  count.className = "state";
  count.textContent = traces.length ? `${traces.length} 轮 Agent loop` : "暂无运行轨迹";
  head.append(title, count);
  section.append(head);

  if (!traces.length) {
    section.append(emptyTable("暂无运行轨迹"));
    return section;
  }

  traces.forEach((trace) => {
    section.append(renderTraceCard(trace, true));
  });
  return section;
}

// 渲染单条运行轨迹详情浮层：完整轨迹卡片 + 「查看完整对话」按钮。
function renderRunTraceDetail(trace) {
  els.conversationOverlay.hidden = false;
  els.conversationKicker.textContent = `${trace.username} · ${trace.sessionId}`;
  els.conversationTitle.textContent = `运行轨迹 #${shortId(trace.traceId)}`;
  els.conversationMeta.textContent = `${trace.displayName} · ${formatDate(trace.startedAt)}`;
  els.conversationMessages.innerHTML = "";

  const detail = renderTraceCard(trace);
  const action = document.createElement("button");
  action.type = "button";
  action.className = "ghost detail-action";
  action.textContent = "查看完整对话";
  action.addEventListener("click", () => openConversation(trace));
  detail.append(action);
  els.conversationMessages.append(detail);
}

// 渲染完整对话浮层：逐条展示用户/助手消息，末尾追加运行轨迹区。
function renderConversation(conversation) {
  els.conversationKicker.textContent = `${conversation.username} · ${conversation.sessionId}`;
  els.conversationTitle.textContent = conversation.title || "对话记录";
  els.conversationMeta.textContent = `${conversation.displayName} 与 ${assistantName()} 的完整对话`;
  els.conversationMessages.innerHTML = "";

  if (!conversation.messages.length) {
    const empty = document.createElement("p");
    empty.className = "empty-detail";
    empty.textContent = "这次会话还没有消息。";
    els.conversationMessages.append(empty);
  } else {
    conversation.messages.forEach((message) => {
      const item = document.createElement("article");
      item.className = `conversation-message ${message.role.toLowerCase()}`;

      const top = document.createElement("div");
      top.className = "conversation-message-top";

      const role = document.createElement("strong");
      role.textContent = roleLabel(message.role);

      const time = document.createElement("span");
      time.textContent = formatDate(message.createdAt);

      const content = document.createElement("div");
      content.className = "conversation-message-content";
      content.textContent = message.content;

      top.append(role, time);
      item.append(top, content);
      els.conversationMessages.append(item);
    });
  }

  els.conversationMessages.append(renderConversationTraces(conversation.runTraces || []));
}

// 完整对话浮层的加载占位态。
function showConversationLoading(report) {
  els.conversationOverlay.hidden = false;
  els.conversationKicker.textContent = `${report.username} · ${report.sessionId}`;
  els.conversationTitle.textContent = "正在读取完整对话";
  els.conversationMeta.textContent = "管理员视图";
  els.conversationMessages.innerHTML = "";
  const loading = document.createElement("p");
  loading.className = "empty-detail";
  loading.textContent = "加载中...";
  els.conversationMessages.append(loading);
}

// 打开完整对话：请求 GET /api/admin/conversations/{sessionId}，成功后渲染，失败给出提示。
async function openConversation(report) {
  if (!report.sessionId) return;
  showConversationLoading(report);
  try {
    const response = await api(`/api/admin/conversations/${encodeURIComponent(report.sessionId)}`);
    const conversation = await response.json();
    renderConversation(conversation);
  } catch (error) {
    els.conversationTitle.textContent = "读取失败";
    els.conversationMeta.textContent = "";
    els.conversationMessages.innerHTML = "";
    const failed = document.createElement("p");
    failed.className = "empty-detail";
    failed.textContent = "无法读取这次对话，请确认管理员账号仍然有效。";
    els.conversationMessages.append(failed);
  }
}

// 运行轨迹浮层的加载占位态。
function showRunTraceLoading(record) {
  els.conversationOverlay.hidden = false;
  els.conversationKicker.textContent = `${record.username || "Run Trace"} · ${record.sessionId || ""}`;
  els.conversationTitle.textContent = "正在读取运行轨迹";
  els.conversationMeta.textContent = "管理员视图";
  els.conversationMessages.innerHTML = "";
  const loading = document.createElement("p");
  loading.className = "empty-detail";
  loading.textContent = "加载中...";
  els.conversationMessages.append(loading);
}

// 打开运行轨迹详情：请求 GET /api/admin/run-traces/{traceId}，成功后渲染，失败给出提示。
async function openRunTrace(record) {
  const traceId = typeof record === "string" ? record : record.traceId;
  if (!traceId) return;
  showRunTraceLoading(typeof record === "string" ? { traceId } : record);
  try {
    const response = await api(`/api/admin/run-traces/${encodeURIComponent(traceId)}`);
    const trace = await response.json();
    renderRunTraceDetail(trace);
  } catch (error) {
    els.conversationTitle.textContent = "读取失败";
    els.conversationMeta.textContent = "";
    els.conversationMessages.innerHTML = "";
    const failed = document.createElement("p");
    failed.className = "empty-detail";
    failed.textContent = "无法读取这条运行轨迹，请确认管理员账号仍然有效。";
    els.conversationMessages.append(failed);
  }
}

// 关闭详情浮层。
function closeConversation() {
  els.conversationOverlay.hidden = true;
}

// 打开记忆画像弹层，并主动刷新一次画像数据。
function openMemoryDrawer() {
  els.memoryDrawer.hidden = false;
  loadUserMemories();
}

// 关闭记忆画像弹层。
function closeMemoryDrawer() {
  els.memoryDrawer.hidden = true;
}

/**
 * 登录成功/启动校验通过后的统一入口：根据角色渲染对应视图。
 * 管理员 → showAdminDashboard + loadAgentStatus + loadAdminData；
 * 学生 → showStudentChat + loadAgentStatus + loadUserMemories + loadSessionHistory。
 * 模型状态与后台数据读取失败均不阻塞主流程（静默降级）。
 */
async function enterAuthenticated(profile) {
  showAccountPanel(profile);
  els.loginView.hidden = true;
  els.shell.hidden = false;
  const isAdmin = isAdminProfile(profile);
  if (isAdmin) {
    showAdminDashboard(profile);
  } else {
    showStudentChat(profile);
  }
  try {
    await loadAgentStatus();
  } catch (error) {
    // 模型状态读取失败不阻塞主流程
  }
  if (isAdmin) {
    try {
      await loadAdminData();
    } catch (error) {
      // 后台数据读取失败时各渲染函数已兜底，这里静默处理
    }
  } else {
    await loadUserMemories();
    await loadSessionHistory();
  }
}

// 拉取认证配置（GET /api/auth/config），按 showDemoAccounts 控制登录页演示账号区显隐；失败时隐藏。
async function loadAuthConfig() {
  try {
    const response = await api("/api/auth/config", { skip401Redirect: true });
    const config = await response.json();
    els.demoAccounts.hidden = !config.showDemoAccounts;
  } catch (error) {
    els.demoAccounts.hidden = true;
  }
}

// 拉取学生画像记忆（GET /api/profile/memory）并渲染；管理员时跳过。
async function loadUserMemories() {
  if (state.isAdmin) return;
  try {
    const response = await api("/api/profile/memory");
    const memories = await response.json();
    renderUserMemories(memories);
  } catch (error) {
    els.userMemoryState.textContent = "画像读取失败";
    els.userMemoryList.innerHTML = "";
  }
}

// 删除单条画像记忆（DELETE /api/profile/memory/{id}），成功后重新加载列表。
async function deleteUserMemory(memoryId) {
  try {
    await api(`/api/profile/memory/${encodeURIComponent(memoryId)}`, {
      method: "DELETE"
    });
    await loadUserMemories();
  } catch (error) {
    els.userMemoryState.textContent = "删除失败";
  }
}

// 拉取模型接入状态（GET /api/agent/status）并更新模型徽标与下拉选中项；统一委托 loadModelPreference（含降级处理）。
async function loadAgentStatus() {
  await loadModelPreference();
}

// 拉取后台报告列表（GET /api/admin/reports），返回原始数据供大屏复用。
async function loadReports() {
  const response = await api("/api/admin/reports");
  return response.json();
}

// 拉取 Excel 写入记录（GET /api/admin/excel-records）。
async function loadExcelRecords() {
  const response = await api("/api/admin/excel-records");
  return response.json();
}

// 拉取邮件预警记录（GET /api/admin/alerts）。
async function loadAlertRecords() {
  const response = await api("/api/admin/alerts");
  return response.json();
}

// 拉取运行轨迹记录（GET /api/admin/run-traces）。
async function loadRunTraces() {
  const response = await api("/api/admin/run-traces");
  return response.json();
}

// 后台数据总加载入口：四类数据用 Promise.all 并行拉取，完成后统一渲染大屏。
async function loadAdminData() {
  // 后台数据并行加载，避免刷新大屏时互相阻塞。
  const [reports, excelRecords, alerts, traces] = await Promise.all([
    loadReports(),
    loadExcelRecords(),
    loadAlertRecords(),
    loadRunTraces()
  ]);
  renderAdminDashboard(reports, excelRecords, alerts, traces);
}

// 知识库文件上传：构造 FormData 后 POST /api/admin/knowledge/file，成功后提示入库片段数并清空文件选择。
async function uploadKnowledgeFile(event) {
  event.preventDefault();
  const file = els.knowledgeFile.files?.[0];
  if (!file) {
    els.knowledgeUploadState.textContent = "请先选择文件";
    setTone(els.knowledgeUploadState, "warn");
    return;
  }
  // 使用 multipart/form-data 上传原文件，由后端统一解析和写入知识库。
  const body = new FormData();
  body.append("file", file);
  els.knowledgeUploadState.textContent = "正在上传并切分入库...";
  setTone(els.knowledgeUploadState, "warn");
  try {
    const response = await api("/api/admin/knowledge/file", {
      method: "POST",
      body
    });
    const result = await response.json();
    els.knowledgeUploadState.textContent = `${result.source} 已入库 ${result.chunks} 个片段`;
    setTone(els.knowledgeUploadState, "ok");
    els.knowledgeFile.value = "";
  } catch (error) {
    els.knowledgeUploadState.textContent = "上传失败：" + error.message;
    setTone(els.knowledgeUploadState, "danger");
  }
}

// 启动时探测后端健康状态（GET /actuator/health），更新服务状态徽标。
async function checkHealth() {
  try {
    const response = await fetch("/actuator/health");
    const body = await response.json();
    setService(body.status === "UP" ? "服务正常" : `服务${body.status}`, body.status === "UP");
  } catch (error) {
    setService("服务不可用", false);
  }
}

/**
 * 登录处理：form-encoded POST /api/auth/login（username/password/remember-me）。
 * 登录接口豁免 CSRF（skip401Redirect=true，由本函数自行处理 401 显示「账号或密码错误」）。
 * 成功后以返回的 profile 调用 enterAuthenticated 进入工作区/后台。
 */
async function login(event) {
  event?.preventDefault();
  const username = els.username.value.trim();
  const password = els.password.value;
  if (!username || !password) {
    setLoginError("请输入账号和密码");
    return;
  }
  const params = new URLSearchParams();
  params.append("username", username);
  params.append("password", password);
  if (els.rememberMe.checked) {
    params.append("remember-me", "on");
  }
  try {
    const response = await api("/api/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: params.toString(),
      skip401Redirect: true
    });
    const profile = await response.json();
    await enterAuthenticated(profile);
  } catch (error) {
    if (error.status === 401) {
      setLoginError("账号或密码错误");
    } else {
      setLoginError("无法连接服务器，请稍后重试");
    }
  }
}

// 登出：POST /api/auth/logout（豁免 CSRF 重定向），无论成败都清空工作区并回到登录视图。
async function logout() {
  try {
    await api("/api/auth/logout", { method: "POST", skip401Redirect: true });
  } catch (error) {
    // 服务端退出失败时仍继续本地清理
  }
  clearWorkspace();
  showLoginView("");
  els.username.focus();
}

/**
 * 应用启动入口：GET /api/auth/me 校验会话。
 * 200 → 按 profile 角色进入工作区/后台；401 → 显示登录视图；网络错误 → 显示连接失败提示。
 * 无论结果如何，最后都会加载认证配置控制演示账号区。
 */
async function boot() {
  try {
    const response = await api("/api/auth/me", { skip401Redirect: true });
    const profile = await response.json();
    await enterAuthenticated(profile);
  } catch (error) {
    showLoginView(error.status === 401 ? "" : "无法连接服务器，请稍后重试");
  }
  loadAuthConfig();
}

/**
 * SSE 事件解析器：/api/chat/stream 返回 text/event-stream，每个事件以空行分隔、内容在 data: 行。
 * 由于网络分片，事件可能被截断，因此按 "\n\n" 切块后把最后一个不完整块返回，待下次读取继续拼接。
 * 对每个完整块取出 data: 行并 JSON.parse，回调给 onEvent 处理。
 */
function parseSse(buffer, onEvent) {
  // SSE 可能分片到达，未完成的事件块保留到下一次读取。
  const blocks = buffer.split("\n\n");
  const rest = blocks.pop() || "";
  blocks.forEach((block) => {
    const dataLine = block.split("\n").find((line) => line.startsWith("data:"));
    if (!dataLine) return;
    onEvent(JSON.parse(dataLine.slice(5)));
  });
  return rest;
}

/**
 * 发送消息并流式渲染回复：
 * 1. 校验非管理员、非空消息、非发送中；置 sending=true 并禁用按钮，先渲染用户气泡与空的助手气泡。
 * 2. POST /api/chat/stream（body 带 sessionId 与 message），用 response.body.getReader() 逐块读取。
 * 3. 每块交给 parseSse 解析：meta 事件回填 sessionId；token 事件累积到助手气泡原文并实时渲染（打字机效果）；error 事件渲染错误文案。
 * 4. 结束后若无任何内容则给出兜底提示；刷新画像记忆与会话历史（新会话写入后列表及时更新）。
 */
async function sendMessage(event) {
  event.preventDefault();
  // 管理员界面没有聊天职责，即使表单事件被触发也直接忽略。
  if (state.isAdmin) return;
  const message = els.messageInput.value.trim();
  if (!message || state.sending) return;

  state.sending = true;
  els.sendButton.disabled = true;
  setSessionBadge("THINKING", "medium");
  els.messageInput.value = "";
  addMessage("user", message);
  const assistant = addMessage("assistant", "");

  try {
    const response = await api("/api/chat/stream", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ sessionId: state.sessionId, message })
    });

    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";

    // 逐块读取 SSE 流：解码后交给 parseSse 切分事件，按类型驱动 sessionId 回填与打字机渲染。
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      buffer = parseSse(buffer, (eventData) => {
        if (eventData.type === "meta") {
          state.sessionId = eventData.sessionId;
        }
        if (eventData.type === "token") {
          assistant.dataset.raw = `${assistant.dataset.raw || ""}${eventData.content}`;
          renderAssistantContent(assistant);
          els.messages.scrollTop = els.messages.scrollHeight;
        }
        if (eventData.type === "error") {
          assistant.dataset.raw = eventData.content || "模型暂时没有返回内容，请稍后重试。";
          renderAssistantContent(assistant);
          els.messages.scrollTop = els.messages.scrollHeight;
        }
      });
    }

    if (!assistant.dataset.raw) {
      assistant.dataset.raw = "模型暂时没有返回内容，请稍后重试。";
      renderAssistantContent(assistant);
    }

    await loadUserMemories();
    await loadSessionHistory();
  } catch (error) {
    assistant.dataset.raw = "请求失败，请确认后端已启动并且账号正确。";
    renderAssistantContent(assistant);
  } finally {
    state.sending = false;
    els.sendButton.disabled = false;
    setSessionBadge("READY");
    autoResizeInput();
    els.messageInput.focus();
  }
}

// —— 事件绑定区：登录/登出、演示账号填充、聊天提交，以及全局点击/键盘委托。 ——
els.loginForm.addEventListener("submit", login);
els.switchAccount.addEventListener("click", logout);
els.sidebarToggle.addEventListener("click", toggleSidebar);
els.sidebarExpand.addEventListener("click", toggleSidebar);
els.modelSelect.addEventListener("change", (event) => switchModel(event.target.value));
els.demoAccounts.querySelectorAll("[data-username]").forEach((button) => {
  button.addEventListener("click", () => {
    els.username.value = button.dataset.username;
    els.password.value = button.dataset.password;
    els.username.focus();
  });
});
els.chatForm.addEventListener("submit", sendMessage);
els.messageInput.addEventListener("input", autoResizeInput);
els.newSessionButton.addEventListener("click", startNewSession);
els.adminRefresh.addEventListener("click", loadAdminData);
els.refreshMemory.addEventListener("click", loadUserMemories);
els.memoryButton.addEventListener("click", openMemoryDrawer);
els.closeMemory.addEventListener("click", closeMemoryDrawer);
els.knowledgeUploadForm.addEventListener("submit", uploadKnowledgeFile);
els.closeConversation.addEventListener("click", closeConversation);
els.conversationOverlay.addEventListener("click", (event) => {
  if (event.target === els.conversationOverlay) {
    closeConversation();
  }
});
els.memoryDrawer.addEventListener("click", (event) => {
  if (event.target.closest("[data-close-memory]")) {
    closeMemoryDrawer();
  }
});

// 全局点击委托：统一处理复制消息、快捷提问、记忆删除、管理员导航切换与提示 chip。
document.addEventListener("click", (event) => {
  const copyButton = event.target.closest("[data-copy-message]");
  if (copyButton) {
    const bubble = copyButton.closest(".bubble");
    navigator.clipboard?.writeText(bubble?.dataset.raw || "");
    copyButton.textContent = "已复制";
    setTimeout(() => {
      copyButton.textContent = "复制";
    }, 1200);
    return;
  }
  const followUp = event.target.closest("[data-follow-up]");
  if (followUp) {
    usePrompt(followUp.dataset.followUp);
    return;
  }
  const memoryDelete = event.target.closest("[data-memory-delete]");
  if (memoryDelete) {
    deleteUserMemory(memoryDelete.dataset.memoryDelete);
    return;
  }
  const navItem = event.target.closest("[data-admin-panel]");
  if (navItem) {
    switchAdminPanel(navItem.dataset.adminPanel);
    return;
  }
  const chip = event.target.closest(".prompt-chip");
  if (!chip) return;
  usePrompt(chip.dataset.prompt || chip.textContent.trim());
});

document.addEventListener("keydown", (event) => {
  if (event.key !== "Escape") return;
  if (!els.conversationOverlay.hidden) closeConversation();
  if (!els.memoryDrawer.hidden) closeMemoryDrawer();
});

// 启动：先探测后端健康，再执行会话校验与视图路由。
checkHealth();
boot();
