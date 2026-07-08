<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>${assistantName!"support-copilot"} — 智能客服</title>
  <link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Montserrat:wght@800;900&family=Inter:wght@400;500;600&family=Fraunces:ital,wght@1,400;1,500&family=IBM+Plex+Mono:wght@500&display=swap">
  <style>
    :root {
      --bg: #FFFFFF;
      --surface: #F7F8FA;
      --ink: #111827;
      --ink-soft: #4B5563;
      --ink-faint: #9CA3AF;
      --accent: #059669;
      --accent-soft: #ECFDF5;
      --accent-hover: #047857;
      --line: #E5E7EB;
      --line-soft: #F3F4F6;
      --ease: cubic-bezier(.22, 1, .36, 1);
    }

    * { box-sizing: border-box; margin: 0; padding: 0; }
    html, body { height: 100%; }
    body {
      background: var(--bg);
      color: var(--ink);
      font-family: 'Inter', -apple-system, BlinkMacSystemFont, sans-serif;
      font-size: 16px;
      line-height: 1.6;
      -webkit-font-smoothing: antialiased;
    }

    .app {
      display: flex;
      flex-direction: column;
      height: 100vh;
    }

    /* ============ 顶栏 ============ */
    .topbar {
      display: flex;
      align-items: center;
      justify-content: space-between;
      padding: 0.85rem 1.5rem;
      border-bottom: 1px solid var(--line-soft);
      flex-shrink: 0;
      background: var(--bg);
    }
    .brand {
      display: flex;
      align-items: center;
      gap: 0.6rem;
    }
    .brand-mark {
      width: 22px; height: 22px;
      border-radius: 50%;
      background: var(--accent);
      position: relative;
      flex-shrink: 0;
    }
    .brand-mark::after {
      content: '';
      position: absolute;
      inset: 5px;
      border-radius: 50%;
      background: var(--bg);
    }
    .brand-mark::before {
      content: '';
      position: absolute;
      inset: 9px;
      border-radius: 50%;
      background: var(--accent);
    }
    .brand-name {
      font-family: 'Montserrat', sans-serif;
      font-weight: 900;
      font-size: 0.95rem;
      letter-spacing: -0.02em;
      color: var(--ink);
    }

    .session-id {
      font-family: 'IBM Plex Mono', monospace;
      font-size: 0.7rem;
      color: var(--ink-faint);
      letter-spacing: 0.05em;
      margin-right: 0.8rem;
      max-width: 200px;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .new-chat-btn {
      background: transparent;
      border: none;
      color: var(--ink-soft);
      cursor: pointer;
      padding: 0.35rem;
      display: flex;
      align-items: center;
      justify-content: center;
      transition: color 0.3s var(--ease);
      line-height: 0;
      border-radius: 6px;
    }
    .new-chat-btn:hover {
      color: var(--accent);
    }
    .new-chat-btn svg {
      width: 20px;
      height: 20px;
    }

    /* ============ 主区域 ============ */
    .main {
      flex: 1;
      display: flex;
      flex-direction: column;
      min-height: 0;
      overflow: hidden;
    }

    .conversation {
      flex: 1 1 0;
      overflow-y: auto;
      padding: 2.5rem 2rem 2rem;
    }
    .conversation::-webkit-scrollbar { width: 6px; }
    .conversation::-webkit-scrollbar-track { background: transparent; }
    .conversation::-webkit-scrollbar-thumb { background: var(--line); border-radius: 3px; }
    .conversation::-webkit-scrollbar-thumb:hover { background: var(--ink-faint); }

    .conversation-inner {
      max-width: 760px;
      margin: 0 auto;
    }

    .app.is-empty .main {
      justify-content: center;
    }
    .app.is-empty .conversation {
      flex-grow: 0;
      overflow: visible;
      padding-top: 0;
      padding-bottom: 1.5rem;
    }

    /* ============ 空状态 ============ */
    .empty-state {
      opacity: 0;
      transform: translateY(20px);
      animation: emptyIn 0.8s var(--ease) 0.1s forwards;
    }
    @keyframes emptyIn {
      to { opacity: 1; transform: translateY(0); }
    }

    .empty-label {
      font-family: 'IBM Plex Mono', monospace;
      font-size: 0.72rem;
      color: var(--ink-faint);
      letter-spacing: 0.18em;
      text-transform: uppercase;
      margin-bottom: 1.4rem;
      display: flex;
      align-items: center;
      gap: 0.6rem;
    }
    .empty-label::before {
      content: '';
      width: 24px;
      height: 1px;
      background: var(--ink-faint);
    }

    .empty-title {
      font-family: 'Montserrat', sans-serif;
      font-weight: 900;
      font-size: clamp(2.4rem, 5vw, 3.4rem);
      line-height: 0.98;
      letter-spacing: -0.03em;
      margin-bottom: 1.4rem;
      color: var(--ink);
    }
    .empty-title em {
      font-family: 'Fraunces', serif;
      font-style: italic;
      font-weight: 400;
      color: var(--accent);
      padding: 0 0.05em;
    }

    .empty-sub {
      font-size: 1rem;
      color: var(--ink-soft);
      max-width: 460px;
      line-height: 1.6;
    }

    /* ============ 消息样式 ============ */
    .message {
      margin-bottom: 2.2rem;
      opacity: 0;
      transform: translateY(16px);
      animation: msgIn 0.6s var(--ease) forwards;
    }
    @keyframes msgIn {
      to { opacity: 1; transform: translateY(0); }
    }

    .message-user {
      display: flex;
      justify-content: flex-end;
    }
    .message-user .bubble {
      max-width: 78%;
      padding: 0.85rem 1.15rem;
      background: #E5E7EB;
      color: #000000;
      border-radius: 18px 18px 4px 18px;
      font-size: 0.95rem;
      line-height: 1.55;
      word-break: break-word;
      font-weight: 500;
    }

    .message-ai .ai-text {
      font-size: 0.96rem;
      line-height: 1.75;
      color: var(--ink);
    }
    .ai-text p { margin-bottom: 0.7rem; }
    .ai-text p:last-child { margin-bottom: 0; }
    .ai-text strong { font-weight: 700; color: var(--ink); }
    .ai-text em { font-style: italic; }
    .ai-text ul.md-list,
    .ai-text ol.md-list {
      margin: 0.4rem 0 0.8rem;
      padding-left: 1.4rem;
    }
    .ai-text ul.md-list li,
    .ai-text ol.md-list li {
      margin-bottom: 0.25rem;
      line-height: 1.7;
    }
    .ai-text ul.md-list li:last-child,
    .ai-text ol.md-list li:last-child { margin-bottom: 0; }
    .ai-text ul.md-list li::marker { color: var(--ink-faint); }

    .ai-text pre.code-block {
      background: var(--surface);
      border: 1px solid var(--line);
      border-radius: 10px;
      padding: 0.9rem 1.1rem;
      margin: 0.7rem 0;
      overflow-x: auto;
      font-family: 'IBM Plex Mono', monospace;
      font-size: 0.85rem;
      line-height: 1.6;
      color: var(--ink);
    }
    .ai-text pre.code-block code {
      background: transparent;
      padding: 0;
      font-family: inherit;
      font-size: inherit;
      color: inherit;
      white-space: pre;
    }
    .ai-text code.inline-code {
      background: var(--surface);
      border: 1px solid var(--line);
      border-radius: 4px;
      padding: 0.1em 0.4em;
      font-family: 'IBM Plex Mono', monospace;
      font-size: 0.88em;
      color: var(--ink);
    }

    .stage {
      font-family: 'IBM Plex Mono', monospace;
      font-size: 0.72rem;
      color: var(--ink-faint);
      letter-spacing: 0.06em;
      margin-top: 0.4rem;
      min-height: 1rem;
    }

    .thinking {
      display: inline-flex;
      gap: 5px;
      align-items: center;
      height: 1.2rem;
    }
    .thinking span {
      width: 6px; height: 6px;
      border-radius: 50%;
      background: var(--ink-faint);
      animation: dotPulse 1.4s infinite ease-in-out;
    }
    .thinking span:nth-child(2) { animation-delay: 0.2s; }
    .thinking span:nth-child(3) { animation-delay: 0.4s; }
    @keyframes dotPulse {
      0%, 80%, 100% { opacity: 0.3; transform: scale(0.7); }
      40% { opacity: 1; transform: scale(1); }
    }

    .error-text { color: #B91C1C; }

    /* ============ 输入区域 ============ */
    .composer {
      padding: 1rem 2rem 1.4rem;
      background: var(--bg);
      flex-shrink: 0;
      position: relative;
      z-index: 5;
      will-change: transform;
    }
    .composer-inner {
      max-width: 760px;
      margin: 0 auto;
    }
    .composer-box {
      background: var(--surface);
      border: 1px solid var(--line);
      border-radius: 22px;
      padding: 0.45rem 0.45rem 0.45rem 1.2rem;
      display: flex;
      align-items: flex-end;
      gap: 0.6rem;
      transition: border-color 0.3s var(--ease), box-shadow 0.3s var(--ease), background 0.3s var(--ease);
    }
    .composer-box:focus-within {
      background: var(--bg);
      border-color: var(--accent);
      box-shadow: 0 0 0 4px rgba(5, 150, 105, 0.08);
    }
    .composer-input {
      flex: 1;
      border: none;
      background: transparent;
      resize: none;
      font-family: 'Inter', sans-serif;
      font-size: 0.95rem;
      line-height: 1.5;
      color: var(--ink);
      padding: 0.55rem 0;
      max-height: 180px;
      outline: none;
    }
    .composer-input::placeholder {
      color: var(--ink-faint);
    }
    .composer-send {
      width: 38px; height: 38px;
      border-radius: 50%;
      border: none;
      background: var(--accent);
      color: white;
      cursor: pointer;
      display: flex;
      align-items: center;
      justify-content: center;
      transition: transform 0.3s var(--ease), background 0.3s var(--ease);
      flex-shrink: 0;
    }
    .composer-send:hover:not(:disabled) {
      transform: scale(1.06);
      background: var(--accent-hover);
    }
    .composer-send:active:not(:disabled) {
      transform: scale(0.96);
    }
    .composer-send:disabled {
      background: var(--line);
      color: var(--ink-faint);
      cursor: not-allowed;
    }
    /* 停止按钮态:发送按钮在响应中变成红色停止按钮 */
    .composer-send.is-stop {
      background: #DC2626;
    }
    .composer-send.is-stop:hover {
      background: #B91C1C;
    }
    .composer-send.is-stop svg {
      width: 14px;
      height: 14px;
      transform: none;
    }
    .composer-send svg {
      width: 17px;
      height: 17px;
      transform: translateX(-1px);
    }

    /* ============ 消息淡出 ============ */
    .fade-out {
      animation: fadeOut 0.4s var(--ease) forwards;
    }
    @keyframes fadeOut {
      to { opacity: 0; transform: translateY(-8px); }
    }

    /* ============ AI 消息操作区(重新生成) ============ */
    .ai-actions {
      display: flex;
      gap: 0.5rem;
      margin-top: 0.6rem;
      flex-wrap: wrap;
    }
    .regenerate-btn {
      background: transparent;
      border: 1px solid var(--line);
      color: var(--ink-soft);
      font-family: 'Inter', sans-serif;
      font-size: 0.76rem;
      padding: 0.28rem 0.7rem;
      border-radius: 14px;
      cursor: pointer;
      display: inline-flex;
      align-items: center;
      gap: 0.32rem;
      transition: border-color 0.2s var(--ease), color 0.2s var(--ease),
                  background 0.2s var(--ease);
    }
    .regenerate-btn:hover {
      border-color: var(--accent);
      color: var(--accent);
      background: var(--accent-soft);
    }
    .regenerate-btn svg {
      width: 12px;
      height: 12px;
    }

    /* ============ 响应式 ============ */
    @media (max-width: 640px) {
      .topbar { padding: 0.7rem 1rem; }
      .session-id { display: none; }
      .conversation { padding: 1.5rem 1.2rem 1.5rem; }
      .composer { padding: 0.8rem 1.2rem 1.2rem; }
      .empty-title { font-size: 2.2rem; }
      .message-user .bubble { max-width: 88%; }
    }

    @media (prefers-reduced-motion: reduce) {
      *, *::before, *::after {
        animation-duration: 0.01ms !important;
        transition-duration: 0.01ms !important;
      }
    }
  </style>
</head>
<body>
<div class="app is-empty" id="app">
  <header class="topbar">
    <div class="brand">
      <div class="brand-mark"></div>
      <div class="brand-name">${assistantName!"support-copilot"}</div>
    </div>
    <div style="display:flex; align-items:center;">
      <div class="session-id" id="sessionId" title="当前会话 ID"></div>
      <button class="new-chat-btn" id="newChat" aria-label="开启新对话">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <path d="M12 5v14M5 12h14"/>
        </svg>
      </button>
    </div>
  </header>

  <main class="main">
    <div class="conversation" id="conversation">
      <div class="conversation-inner" id="conversationInner">
        <div class="empty-state" id="emptyState">
          <div class="empty-label">智能客服 · 即时响应</div>
          <h1 class="empty-title">有什么<em>可以</em>帮您？</h1>
          <p class="empty-sub">我是 ${assistantName!"support-copilot"} 智能客服,支持售后、技术、产品咨询。直接在下方输入您的问题。</p>
        </div>
      </div>
    </div>
    <footer class="composer" id="composer">
      <div class="composer-inner">
        <div class="composer-box">
          <textarea class="composer-input" id="input" placeholder="描述您的问题…" rows="1"></textarea>
          <button class="composer-send" id="send" disabled aria-label="发送">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M22 2L11 13"/>
              <path d="M22 2l-7 20-4-9-9-4 20-7z"/>
            </svg>
          </button>
        </div>
      </div>
    </footer>
  </main>
</div>

<script>
  // ============ 配置 ============
  const ASSISTANT_NAME = "${assistantName!'support-copilot'}";
  const CHAT_ENDPOINT = '/api/chat';

  // ============ DOM ============
  const app = document.getElementById('app');
  const conversation = document.getElementById('conversation');
  const conversationInner = document.getElementById('conversationInner');
  const composer = document.getElementById('composer');
  const input = document.getElementById('input');
  const send = document.getElementById('send');
  const newChatBtn = document.getElementById('newChat');
  const sessionIdEl = document.getElementById('sessionId');

  // ============ 状态 ============
  let isResponding = false;
  let sessionId = generateSessionId();
  let currentController = null;   // 当前 SSE 请求的 AbortController,用于暂停
  let lastUserQuery = '';         // 上一条用户消息,用于"重新生成"
  sessionIdEl.textContent = sessionId;
  const emptyStateHTML = document.getElementById('emptyState').outerHTML;

  // 发送按钮的两套 SVG 图标(发送箭头 / 停止方块)
  // 父 svg 已有 fill="none" stroke="currentColor" stroke-width="2"
  const SEND_ICON = '<path d="M22 2L11 13"></path>'
                  + '<path d="M22 2l-7 20-4-9-9-4 20-7z"></path>';
  const STOP_ICON = '<rect x="7" y="7" width="10" height="10" rx="2" fill="currentColor" stroke="none"></rect>';

  // ============ 工具函数 ============
  function generateSessionId() {
    if (window.crypto && crypto.randomUUID) {
      return crypto.randomUUID();
    }
    return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, function(c) {
      const r = Math.random() * 16 | 0;
      const v = c === 'x' ? r : (r & 0x3 | 0x8);
      return v.toString(16);
    });
  }

  function escapeHTML(s) {
    return String(s).replace(/[&<>"']/g, function(c) {
      return ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'})[c];
    });
  }

  function scrollToBottom() {
    requestAnimationFrame(function() {
      conversation.scrollTop = conversation.scrollHeight;
    });
  }

  // ============ FLIP 动画工具 ============
  function flipComposer(layoutChange) {
    const oldRect = composer.getBoundingClientRect();
    layoutChange();
    const newRect = composer.getBoundingClientRect();
    const delta = oldRect.top - newRect.top;

    if (Math.abs(delta) < 1) return;

    composer.style.transform = 'translateY(' + delta + 'px)';
    composer.style.transition = 'none';

    requestAnimationFrame(function() {
      requestAnimationFrame(function() {
        composer.style.transition = 'transform 0.5s cubic-bezier(.22, 1, .36, 1)';
        composer.style.transform = '';
      });
    });

    setTimeout(function() {
      composer.style.transition = '';
    }, 600);
  }

  // ============ 输入处理 ============
  input.addEventListener('input', function() {
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight, 180) + 'px';
    // 响应中按钮锁定为停止态,不随输入变化
    if (!isResponding) {
      updateSendButtonState();
    }
  });

  input.addEventListener('keydown', function(e) {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      // 响应中按 Enter 触发暂停(与点停止按钮等价)
      if (isResponding) {
        stopResponse();
      } else if (!send.disabled) {
        sendMessage();
      }
    }
  });

  // 发送按钮点击:响应中 = 暂停,空闲 = 发送
  send.addEventListener('click', function() {
    if (isResponding) {
      stopResponse();
    } else {
      sendMessage();
    }
  });

  // ============ 发送消息 ============
  // forceQuery: 由"重新生成"调用时传入,跳过读取输入框,且不追加用户消息气泡
  function sendMessage(forceQuery) {
    const isRegen = typeof forceQuery === 'string' && forceQuery.trim().length > 0;
    const text = isRegen ? forceQuery.trim() : input.value.trim();
    if (!text || isResponding) return;
    isResponding = true;
    lastUserQuery = text;
    setSendButtonState('stop');

    const emptyState = document.getElementById('emptyState');
    const hasEmpty = !!emptyState && !isRegen;

    if (hasEmpty) {
      emptyState.style.transition = 'opacity 0.25s var(--ease)';
      emptyState.style.opacity = '0';
    }

    setTimeout(function() {
      flipComposer(function() {
        if (emptyState) emptyState.remove();
        app.classList.remove('is-empty');
        if (!isRegen) {
          appendUserMessage(text);
        }
      });

      if (!isRegen) {
        input.value = '';
        input.style.height = 'auto';
      }

      const aiEls = appendAIMessage();
      showThinking(aiEls.text);

      streamChat(sessionId, text, {
        onEvent: function(name, data) {
          handleSSEEvent(name, data, aiEls);
        },
        onError: function(err) {
          hideThinking(aiEls.text);
          renderError(aiEls.text, '连接失败: ' + (err && err.message ? err.message : err));
          finishResponding(aiEls);
        },
        onClose: function() {
          // 如果还没渲染 final,补一个 fallback
          if (!aiEls.text.dataset.rendered) {
            hideThinking(aiEls.text);
            renderError(aiEls.text, '连接已断开,未收到完整回复');
          }
          finishResponding(aiEls);
        }
      });
    }, hasEmpty ? 200 : 0);
  }

  function finishResponding(aiEls) {
    isResponding = false;
    currentController = null;
    setSendButtonState('send');
    // 回复完成后,给最新的 AI 消息加"重新生成"按钮
    if (aiEls) {
      addRegenerateButton(aiEls);
    }
  }

  // ============ 暂停本轮回复 ============
  function stopResponse() {
    if (!isResponding || !currentController) return;
    currentController.abort();
    currentController = null;
    // SSE abort 会触发 fetch catch 的 AbortError 分支,不会调 onClose/onError
    // 所以这里手动收尾:清 thinking 态、恢复按钮、加重新生成按钮
    const aiMessages = conversationInner.querySelectorAll('.message-ai');
    if (aiMessages.length > 0) {
      const lastAi = aiMessages[aiMessages.length - 1];
      const textEl = lastAi.querySelector('.ai-text');
      const stageEl = lastAi.querySelector('.stage');
      if (textEl) hideThinking(textEl);
      if (stageEl) stageEl.textContent = '';
      // 如果回复还没开始渲染,补一个"已暂停"占位
      if (textEl && !textEl.dataset.rendered) {
        textEl.innerHTML = '<p style="color: var(--ink-faint); font-style: italic;">[已暂停]</p>';
      }
      finishResponding({ text: textEl, stage: stageEl });
    } else {
      finishResponding();
    }
  }

  // ============ 重新生成最新回复 ============
  function regenerateResponse() {
    if (isResponding || !lastUserQuery) return;
    // 删除最后一条 AI 消息(即将被新生成的替换)
    const aiMessages = conversationInner.querySelectorAll('.message-ai');
    if (aiMessages.length > 0) {
      aiMessages[aiMessages.length - 1].remove();
    }
    // 用同样的 query 重新走 sendMessage(不追加用户气泡,因为已经存在)
    sendMessage(lastUserQuery);
  }

  // ============ 发送按钮态切换 ============
  function setSendButtonState(state) {
    const svg = send.querySelector('svg');
    if (state === 'stop') {
      send.classList.add('is-stop');
      send.disabled = false;
      svg.innerHTML = STOP_ICON;
    } else {
      send.classList.remove('is-stop');
      svg.innerHTML = SEND_ICON;
      send.disabled = input.value.trim().length === 0;
    }
  }

  function updateSendButtonState() {
    if (isResponding) return; // 响应中不更新
    send.disabled = input.value.trim().length === 0;
  }

  // ============ 给最新 AI 消息加"重新生成"按钮 ============
  function addRegenerateButton(aiEls) {
    // 先清除所有已存在的重新生成按钮(只有最新一条 AI 消息保留)
    conversationInner.querySelectorAll('.ai-actions').forEach(function(el) { el.remove(); });

    const aiContent = aiEls.text.closest('.ai-content');
    if (!aiContent) return;

    // 出错时不显示重新生成按钮(用户可以改输入重试)
    if (aiEls.text.querySelector('.error-text')) return;

    const actions = document.createElement('div');
    actions.className = 'ai-actions';
    actions.innerHTML =
      '<button class="regenerate-btn" type="button" aria-label="重新生成">' +
        '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' +
          '<path d="M3 12a9 9 0 1 0 3-6.7L3 8"></path>' +
          '<path d="M3 3v5h5"></path>' +
        '</svg>' +
        '重新生成' +
      '</button>';
    actions.querySelector('.regenerate-btn').addEventListener('click', regenerateResponse);
    aiContent.appendChild(actions);
  }

  // ============ 新对话 ============
  newChatBtn.addEventListener('click', function() {
    if (isResponding) return;
    const msgs = conversationInner.querySelectorAll('.message');
    if (msgs.length === 0) return;

    msgs.forEach(function(m) { m.classList.add('fade-out'); });

    setTimeout(function() {
      flipComposer(function() {
        conversationInner.innerHTML = emptyStateHTML;
        conversation.scrollTop = 0;
        app.classList.add('is-empty');
        // 重置 sessionId 和 lastUserQuery,新对话新 ID
        sessionId = generateSessionId();
        sessionIdEl.textContent = sessionId;
        lastUserQuery = '';
      });
      input.focus();
    }, 400);
  });

  // ============ 消息渲染 ============
  function appendUserMessage(text) {
    const div = document.createElement('div');
    div.className = 'message message-user';
    div.innerHTML = '<div class="bubble">' + escapeHTML(text) + '</div>';
    conversationInner.appendChild(div);
    scrollToBottom();
  }

  function appendAIMessage() {
    const div = document.createElement('div');
    div.className = 'message message-ai';
    div.innerHTML =
      '<div class="ai-content">' +
        '<div class="ai-text"></div>' +
        '<div class="stage"></div>' +
      '</div>';
    conversationInner.appendChild(div);
    scrollToBottom();
    return {
      text: div.querySelector('.ai-text'),
      stage: div.querySelector('.stage')
    };
  }

  function showThinking(aiTextEl) {
    aiTextEl.innerHTML = '<div class="thinking"><span></span><span></span><span></span></div>';
  }

  function hideThinking(aiTextEl) {
    if (aiTextEl.querySelector('.thinking')) {
      aiTextEl.innerHTML = '';
    }
  }

  function setStage(stageEl, text) {
    if (stageEl) stageEl.textContent = text || '';
  }

  // ============ SSE 事件处理 ============
  function handleSSEEvent(name, data, aiEls) {
    switch (name) {
      case 'intent':
        if (data && data.intentId) {
          setStage(aiEls.stage, '识别意图:' + (data.intentId.replace('intent_', '')));
        }
        break;
      case 'rag':
        if (data && typeof data.count === 'number') {
          setStage(aiEls.stage, '检索知识库 · 召回 ' + data.count + ' 条');
        }
        break;
      case 'web':
        if (data && typeof data.count === 'number') {
          setStage(aiEls.stage, '检索网络 · 召回 ' + data.count + ' 条');
        }
        break;
      case 'draft':
        setStage(aiEls.stage, '生成回复中…');
        break;
      case 'reflect':
        setStage(aiEls.stage, '审校回复质量…');
        break;
      case 'final':
        hideThinking(aiEls.text);
        setStage(aiEls.stage, '');
        const answer = (data && data.finalAnswer) ? data.finalAnswer : '(无内容)';
        typeResponse(aiEls.text, answer);
        aiEls.text.dataset.rendered = '1';
        break;
      case 'error':
        hideThinking(aiEls.text);
        setStage(aiEls.stage, '');
        renderError(aiEls.text, (data && data.msg) ? data.msg : '未知错误');
        aiEls.text.dataset.rendered = '1';
        break;
      default:
        // 未知事件忽略
        break;
    }
  }

  function renderError(aiTextEl, msg) {
    aiTextEl.innerHTML = '<p class="error-text">[出错了] ' + escapeHTML(msg) + '</p>';
  }

  // ============ 流式调用 SSE ============
  // /api/chat 是 POST + text/event-stream,EventSource 不支持 POST,
  // 用 fetch + ReadableStream 手动解析 SSE 帧。
  function streamChat(sid, query, callbacks) {
    const controller = new AbortController();
    currentController = controller;  // 暴露给 stopResponse 用

    fetch(CHAT_ENDPOINT, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Accept': 'text/event-stream'
      },
      body: JSON.stringify({ sessionId: sid, query: query }),
      signal: controller.signal
    }).then(function(resp) {
      if (!resp.ok) {
        throw new Error('HTTP ' + resp.status);
      }
      const reader = resp.body.getReader();
      const decoder = new TextDecoder('utf-8');
      let buffer = '';

      function pump() {
        reader.read().then(function(chunk) {
          if (chunk.done) {
            // 处理 buffer 里残余的事件
            if (buffer.trim()) {
              const evt = parseSSEFrame(buffer);
              if (evt) callbacks.onEvent(evt.name, evt.data);
            }
            callbacks.onClose();
            return;
          }
          buffer += decoder.decode(chunk.value, { stream: true });

          // SSE 帧以空行(\n\n)分隔
          let sepIdx;
          while ((sepIdx = buffer.indexOf('\n\n')) >= 0) {
            const rawFrame = buffer.slice(0, sepIdx);
            buffer = buffer.slice(sepIdx + 2);
            const evt = parseSSEFrame(rawFrame);
            if (evt) callbacks.onEvent(evt.name, evt.data);
          }

          pump();
        }).catch(function(err) {
          if (err.name === 'AbortError') return;
          callbacks.onError(err);
        });
      }

      pump();
    }).catch(function(err) {
      if (err.name === 'AbortError') return;
      callbacks.onError(err);
    });

    return controller;
  }

  function parseSSEFrame(rawFrame) {
    const lines = rawFrame.split('\n');
    let name = 'message';
    let dataStr = '';
    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      if (line.indexOf('event:') === 0) {
        name = line.slice(6).trim();
      } else if (line.indexOf('data:') === 0) {
        dataStr += line.slice(5).trim();
      }
    }
    if (!dataStr) return { name: name, data: null };
    try {
      return { name: name, data: JSON.parse(dataStr) };
    } catch (e) {
      return { name: name, data: { _raw: dataStr } };
    }
  }

  // ============ 打字机渲染 ============
  // 把回复按 ```...``` 围栏代码块切分成段:普通文本走打字机,代码块整段渲染成 <pre><code>。
  function typeResponse(aiTextEl, text) {
    if (!text) return;

    const segments = [];
    const codeFence = /```(\w*)\n?([\s\S]*?)```/g;
    let lastIndex = 0;
    let match;
    while ((match = codeFence.exec(text)) !== null) {
      if (match.index > lastIndex) {
        const before = text.slice(lastIndex, match.index);
        if (before.trim()) segments.push({ type: 'text', content: before });
      }
      segments.push({ type: 'code', lang: match[1] || '', content: match[2].replace(/\n$/, '') });
      lastIndex = codeFence.lastIndex;
    }
    if (lastIndex < text.length) {
      const after = text.slice(lastIndex);
      if (after.trim()) segments.push({ type: 'text', content: after });
    }
    // 没有代码块时退化为原始打字机逻辑
    if (segments.length === 0) {
      typewriterText(aiTextEl, text, function() {});
      return;
    }

    let segIdx = 0;
    function renderNext() {
      if (segIdx >= segments.length) return;
      const seg = segments[segIdx];
      if (seg.type === 'code') {
        aiTextEl.appendChild(buildCodeBlock(seg.lang, seg.content));
        scrollToBottom();
        segIdx++;
        setTimeout(renderNext, 120);
      } else {
        typewriterText(aiTextEl, seg.content, function() {
          segIdx++;
          renderNext();
        });
      }
    }
    renderNext();
  }

  function buildCodeBlock(lang, code) {
    const pre = document.createElement('pre');
    pre.className = 'code-block';
    const codeEl = document.createElement('code');
    if (lang) codeEl.className = 'lang-' + lang;
    codeEl.textContent = code;
    pre.appendChild(codeEl);
    return pre;
  }

  // 行内 markdown:**加粗** 与 `code`。*斜体* 故意不做——LLM 输出里很少用,
  // 而星号在中文/数学场景(5*3=15)很容易误判。
  function renderInlineMarkdown(text) {
    const tokens = [];
    const re = /(`[^`\n]+`)|(\*\*[^*\n]+?\*\*)/g;
    let last = 0;
    let m;
    while ((m = re.exec(text)) !== null) {
      if (m.index > last) tokens.push({ t: 'text', v: text.slice(last, m.index) });
      if (m[1]) tokens.push({ t: 'code', v: m[1].slice(1, -1) });
      else if (m[2]) tokens.push({ t: 'bold', v: m[2].slice(2, -2) });
      last = re.lastIndex;
    }
    if (last < text.length) tokens.push({ t: 'text', v: text.slice(last) });
    return tokens.map(function(tok) {
      const inner = escapeHTML(tok.v);
      if (tok.t === 'code') return '<code class="inline-code">' + inner + '</code>';
      if (tok.t === 'bold') return '<strong>' + inner + '</strong>';
      return inner;
    }).join('');
  }

  // 把段落文本切成 blocks:连续的列表行(-/* 或 数字.)合并成 list 块,其余非空行各成 paragraph。
  // list 块一次性渲染(逐字 typewriter 列表会很跳),paragraph 保留打字机效果。
  function splitBlocks(text) {
    const lines = text.split('\n');
    const blocks = [];
    let i = 0;
    while (i < lines.length) {
      const line = lines[i];
      const ul = line.match(/^\s*[-*]\s+(.*)$/);
      const ol = line.match(/^\s*\d+\.\s+(.*)$/);
      if (ul || ol) {
        const ordered = !!ol;
        const items = [];
        while (i < lines.length) {
          const m = ordered
            ? lines[i].match(/^\s*\d+\.\s+(.*)$/)
            : lines[i].match(/^\s*[-*]\s+(.*)$/);
          if (!m) break;
          items.push(m[1]);
          i++;
        }
        blocks.push({ type: 'list', ordered: ordered, items: items });
      } else if (line.trim() === '') {
        i++;
      } else {
        const buf = [line.trim()];
        i++;
        while (i < lines.length && lines[i].trim() !== ''
                && !/^\s*[-*]\s+/.test(lines[i]) && !/^\s*\d+\.\s+/.test(lines[i])) {
          buf.push(lines[i].trim());
          i++;
        }
        blocks.push({ type: 'paragraph', text: buf.join(' ') });
      }
    }
    return blocks;
  }

  function buildList(ordered, items) {
    const list = document.createElement(ordered ? 'ol' : 'ul');
    list.className = 'md-list';
    items.forEach(function(it) {
      const li = document.createElement('li');
      li.innerHTML = renderInlineMarkdown(it);
      list.appendChild(li);
    });
    return list;
  }

  function typewriterText(container, text, onDone) {
    const blocks = splitBlocks(text);
    if (blocks.length === 0) { onDone(); return; }
    let bIdx = 0;

    function nextBlock() {
      if (bIdx >= blocks.length) { onDone(); return; }
      const b = blocks[bIdx];
      if (b.type === 'list') {
        container.appendChild(buildList(b.ordered, b.items));
        scrollToBottom();
        bIdx++;
        setTimeout(nextBlock, 200);
        return;
      }
      typewriterParagraph(container, b.text, function() {
        bIdx++;
        setTimeout(nextBlock, 200);
      });
    }
    nextBlock();
  }

  function typewriterParagraph(container, text, onDone) {
    const p = document.createElement('p');
    container.appendChild(p);
    let cIdx = 0;
    function nextChunk() {
      const step = 3;
      p.innerHTML = renderInlineMarkdown(text.slice(0, cIdx + step));
      cIdx += step;
      if (cIdx >= text.length) {
        onDone();
        return;
      }
      scrollToBottom();
      setTimeout(nextChunk, 20);
    }
    nextChunk();
  }

  setTimeout(function() { input.focus(); }, 600);
</script>
</body>
</html>
