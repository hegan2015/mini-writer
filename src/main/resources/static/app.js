const $ = (s) => document.querySelector(s);
const messagesEl = $('#messages');
const inputEl = $('#input');
const sendBtn = $('#sendBtn');
let busy = false;

// ---------- 轻量 Markdown 渲染（先转义，杜绝 XSS） ----------
function escapeHtml(s) {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}
function renderMarkdown(src) {
  const lines = escapeHtml(src).split('\n');
  let html = '', inCode = false, inList = false, para = [];
  const flushPara = () => { if (para.length) { html += '<p>' + inline(para.join(' ')) + '</p>'; para = []; } };
  const flushList = () => { if (inList) { html += '</ul>'; inList = false; } };
  const inline = (s) => s
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
    .replace(/`([^`]+)`/g, '<code>$1</code>');
  for (const line of lines) {
    if (line.startsWith('```')) {
      flushPara(); flushList();
      html += inCode ? '</code></pre>' : '<pre><code>';
      inCode = !inCode; continue;
    }
    if (inCode) { html += line + '\n'; continue; }
    const h = line.match(/^(#{1,4})\s+(.*)/);
    if (h) { flushPara(); flushList(); html += `<h${h[1].length}>${inline(h[2])}</h${h[1].length}>`; continue; }
    if (/^\s*[-*]\s+/.test(line)) {
      flushPara();
      if (!inList) { html += '<ul>'; inList = true; }
      html += '<li>' + inline(line.replace(/^\s*[-*]\s+/, '')) + '</li>'; continue;
    }
    if (/^\s*\d+\.\s+/.test(line)) {
      flushPara();
      if (!inList) { html += '<ul>'; inList = true; }
      html += '<li>' + inline(line.replace(/^\s*\d+\.\s+/, '')) + '</li>'; continue;
    }
    if (/^&gt;\s?/.test(line)) { flushPara(); flushList(); html += '<blockquote>' + inline(line.replace(/^&gt;\s?/, '')) + '</blockquote>'; continue; }
    if (/^(-{3,}|\*{3,})\s*$/.test(line)) { flushPara(); flushList(); html += '<hr>'; continue; }
    if (line.trim() === '') { flushPara(); flushList(); continue; }
    para.push(line);
  }
  flushPara(); flushList();
  if (inCode) html += '</code></pre>';
  return html;
}

// ---------- 聊天区 ----------
function scrollBottom() { messagesEl.scrollTop = messagesEl.scrollHeight; }
function addUser(text) {
  const d = document.createElement('div');
  d.className = 'msg user';
  d.innerHTML = '<div class="bubble"></div>';
  d.firstChild.textContent = text;
  messagesEl.appendChild(d); scrollBottom();
}
function newAssistantBubble() {
  const d = document.createElement('div');
  d.className = 'msg assistant';
  d.innerHTML = '<div class="bubble"></div>';
  messagesEl.appendChild(d); scrollBottom();
  return d.firstChild;
}
function addToolCard(round, tool, args) {
  const d = document.createElement('div');
  d.className = 'tool-card';
  d.innerHTML = `<div class="t-head">🔧 第${round}轮 · ${escapeHtml(tool)}</div><div class="t-args"></div><div class="t-result">执行中…</div>`;
  d.querySelector('.t-args').textContent = args;
  messagesEl.appendChild(d); scrollBottom();
  return d;
}
function addNote(text, cls) {
  const d = document.createElement('div');
  d.className = cls;
  d.textContent = text;
  messagesEl.appendChild(d); scrollBottom();
}

// ---------- 阶段进度 ----------
const PHASES = ['REQUIREMENT', 'OUTLINE', 'DRAFT', 'FINAL'];
function setPhase(phase) {
  const idx = PHASES.indexOf(phase);
  document.querySelectorAll('.phase').forEach((el, i) => {
    el.classList.toggle('current', i === idx);
    el.classList.toggle('done', i < idx);
  });
}

// ---------- SSE（fetch 流式解析） ----------
async function send() {
  const text = inputEl.value.trim();
  if (!text || busy) return;
  inputEl.value = '';
  addUser(text);
  setBusy(true);

  let bubble = null, raw = '';
  const ensureBubble = () => { if (!bubble) { bubble = newAssistantBubble(); raw = ''; } };
  let lastCard = null;

  try {
    const resp = await fetch('/api/chat', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ message: text })
    });
    if (!resp.ok) {
      const err = await resp.json().catch(() => ({}));
      addNote(err.error || ('请求失败 HTTP ' + resp.status), 'err-note');
      setBusy(false); return;
    }
    const reader = resp.body.getReader();
    const decoder = new TextDecoder();
    let buf = '';
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buf += decoder.decode(value, { stream: true });
      let sep;
      while ((sep = buf.indexOf('\n\n')) >= 0) {
        const chunk = buf.slice(0, sep); buf = buf.slice(sep + 2);
        let event = 'message', data = '';
        for (const line of chunk.split('\n')) {
          if (line.startsWith('event:')) event = line.slice(6).trim();
          else if (line.startsWith('data:')) data += line.slice(5).trim();
        }
        if (!data) continue;
        let d; try { d = JSON.parse(data); } catch { continue; }
        handleEvent(event, d);
      }
    }
  } catch (e) {
    addNote('连接中断：' + e.message, 'err-note');
  } finally {
    if (bubble) { bubble.classList.add('md'); bubble.innerHTML = renderMarkdown(raw); }
    setBusy(false);
    refreshFiles(); refreshTrace(); refreshState();
  }

  function handleEvent(event, d) {
    switch (event) {
      case 'token':
        ensureBubble();
        raw += d.text;
        bubble.textContent = raw;
        scrollBottom();
        break;
      case 'tool_call':
        if (bubble) { bubble.classList.add('md'); bubble.innerHTML = renderMarkdown(raw); bubble = null; }
        lastCard = addToolCard(d.round, d.tool, d.args);
        break;
      case 'tool_result': {
        const card = lastCard;
        if (card) {
          card.classList.add(d.ok ? 'ok' : 'fail');
          const r = card.querySelector('.t-result');
          r.textContent = (d.ok ? '✓ ' : '✗ ') + d.text + `（${d.ms}ms）`;
          if (!d.ok) r.classList.add('fail');
        }
        refreshTrace();
        break;
      }
      case 'phase': setPhase(d.phase); break;
      case 'compressed': addNote(`上下文已压缩：约 ${d.before} → ${d.after} token`, 'sys-note'); break;
      case 'retry': addNote('API 重试：' + d.reason, 'sys-note'); break;
      case 'error': addNote(d.message, 'err-note'); break;
      case 'done':
        $('#tokenInfo').textContent = `本次 ${d.tokens.prompt + d.tokens.completion} tokens · ${d.rounds} 轮`;
        refreshFiles();
        break;
    }
  }
}

function setBusy(b) {
  busy = b;
  sendBtn.disabled = b;
  sendBtn.textContent = b ? '写作中…' : '发送';
}

// ---------- 侧栏 ----------
document.querySelectorAll('.tab').forEach(t => t.addEventListener('click', () => {
  document.querySelectorAll('.tab').forEach(x => x.classList.remove('active'));
  document.querySelectorAll('.tab-body').forEach(x => x.classList.remove('active'));
  t.classList.add('active');
  $('#tab-' + t.dataset.tab).classList.add('active');
  if (t.dataset.tab === 'files') refreshFiles();
  if (t.dataset.tab === 'trace') refreshTrace();
  if (t.dataset.tab === 'memory') refreshMemory();
}));

async function refreshTrace() {
  const list = await fetch('/api/trace?limit=100').then(r => r.json()).catch(() => []);
  const el = $('#tab-trace');
  if (!list.length) { el.innerHTML = '<div class="empty">工具调用轨迹会实时显示在这里</div>'; return; }
  el.innerHTML = list.slice().reverse().map(t => `
    <div class="trace-item">
      <div class="tr-head">
        <span class="tr-round">R${t.round}</span>
        <span class="tr-tool">${escapeHtml(t.tool)}</span>
        <span class="${t.ok ? 'tr-ok' : 'tr-fail'}">${t.ok ? '✓' : '✗'}</span>
        <span class="tr-ms">${t.ms}ms</span>
      </div>
      <div class="tr-detail">${escapeHtml(JSON.stringify(t.args))}</div>
      <div class="tr-result">${escapeHtml(t.result || '')}</div>
    </div>`).join('');
}

async function refreshFiles() {
  const list = await fetch('/api/files').then(r => r.json()).catch(() => []);
  const el = $('#fileList');
  $('#fileView').classList.add('hidden');
  el.classList.remove('hidden');
  if (!list.length) { el.innerHTML = '<div class="empty">还没有产物文件</div>'; return; }
  el.innerHTML = '';
  for (const f of list) {
    const d = document.createElement('div');
    d.className = 'file-item';
    d.innerHTML = `<span class="f-name">📄 ${escapeHtml(f.name)}</span><span class="f-meta">${(f.size / 1024).toFixed(1)}KB</span>`;
    d.addEventListener('click', () => openFile(f.name));
    el.appendChild(d);
  }
}

async function openFile(name) {
  const text = await fetch('/api/files/' + encodeURIComponent(name)).then(r => r.text());
  $('#fileList').classList.add('hidden');
  $('#fileView').classList.remove('hidden');
  $('#fileName').textContent = name;
  $('#downloadLink').href = '/api/files/' + encodeURIComponent(name) + '/download';
  $('#fileContent').innerHTML = renderMarkdown(text);
}
$('#backBtn').addEventListener('click', refreshFiles);

async function refreshMemory() {
  const text = await fetch('/api/files/memory.md').then(r => r.ok ? r.text() : '').catch(() => '');
  $('#memoryContent').innerHTML = text ? renderMarkdown(text) : '<div class="empty">暂无长期记忆</div>';
}

async function refreshState() {
  const s = await fetch('/api/state').then(r => r.json()).catch(() => null);
  if (s) setPhase(s.phase);
}

// ---------- 事件绑定 ----------
sendBtn.addEventListener('click', send);
inputEl.addEventListener('keydown', (e) => {
  if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send(); }
});
$('#newTaskBtn').addEventListener('click', async () => {
  if (busy) { alert('任务进行中，请等它完成'); return; }
  if (!confirm('开始新任务？将清空对话上下文与阶段（产物文件和长期记忆保留）')) return;
  const r = await fetch('/api/reset', { method: 'POST' }).then(r => r.json()).catch(() => ({}));
  if (r.ok) {
    messagesEl.innerHTML = '';
    addNote('已开始新任务', 'sys-note');
    setPhase('REQUIREMENT');
    $('#tokenInfo').textContent = '';
    refreshTrace();
  } else {
    alert(r.error || '重置失败');
  }
});

refreshState(); refreshFiles(); refreshTrace();