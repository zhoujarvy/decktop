// 拓竹打印机状态：zebar.shellExec 调 curl 轮询 NAS 上的 bambu-bridge（bridge/bambu_bridge.py）
//  GET /status -> { online, state, job, progress, layer, layers, remaining_min,
//                   nozzle_temp, nozzle_target, bed_temp, bed_target, hms[] }
// 桥负责 MQTT 长连接（A1 无本地 HTTP），卡片只管轮询展示；10s 一轮，离线时同速探活
const zebar = window.ZEBAR;

let cfg = window.DW ? window.DW.config() : (window.CONFIG || {});
const CURL = 'C:\\Windows\\System32\\curl.exe';

const $ = (id) => document.getElementById(id);

// 桥地址 -> 完整 base URL（无协议补 http://，无端口补默认 8899，与白名单正则形态对齐）
function base() {
  let h = (cfg.BAMBU_HOST || '').trim();
  if (!h) return '';
  if (!h.includes('://')) h = 'http://' + h;
  if (!/:\d+$/.test(h)) h += ':8899';
  return h;
}

const state = {
  online: false,
  everOnline: false,
  authError: false,
  data: null,            // 最近一次成功数据
  lastRefresh: null,
  offlineSince: null,
};

const STATES = {
  IDLE:    { text: '空闲',     dot: '' },
  PREPARE: { text: '准备中',   dot: 'warn' },
  SLICING: { text: '切片中',   dot: 'warn' },
  RUNNING: { text: '打印中',   dot: '' },
  PAUSE:   { text: '已暂停',   dot: 'warn' },
  FINISH:  { text: '打印完成', dot: '' },
  FAILED:  { text: '打印失败', dot: 'err' },
};

async function api(path, timeoutSec = 5) {
  const out = await zebar.shellExec(CURL, [
    '-s', '-m', String(timeoutSec),
    '-H', `Authorization: Bearer ${cfg.BAMBU_TOKEN || 'none'}`,
    `${base()}${path}`,
  ]);
  if (out.code !== 0) throw new Error(`curl exit ${out.code}`);
  let json;
  try {
    json = JSON.parse(out.stdout);
  } catch {
    throw new Error('响应不是 JSON');
  }
  if (json.ok === false) {
    const err = new Error(json.error || '接口返回失败');
    if (json.error === 'auth') err.authError = true;
    throw err;
  }
  return json;
}

function hhmmss() {
  const d = new Date();
  return [d.getHours(), d.getMinutes(), d.getSeconds()]
    .map((n) => String(n).padStart(2, '0')).join(':');
}

// ---------- 渲染 ----------
function setDot(cls) {
  $('dot').className = `dot ${cls}`.trim();
}

function showGuide(html) {
  $('body').style.display = 'none';
  $('guide').style.display = 'block';
  $('guide').innerHTML = html;
}

function fmtRemain(min) {
  if (!min) return '';
  const h = Math.floor(min / 60);
  const m = min % 60;
  return `剩余 ~${h ? `${h}h${String(m).padStart(2, '0')}m` : `${m}m`}`;
}

function fmtTemp(cur, target) {
  const c = cur == null ? '--' : cur;
  // 目标温度 0/null = 未在加热，不显示 /0
  return target ? `${c}/${target}°C` : `${c}°C`;
}

function render() {
  const card = $('card');
  const d = state.data;

  if (!base()) {
    showGuide('未配置：请先在 NAS 上部署拓竹桥（仓库 <b>bridge/README.md</b>），' +
      '然后在小组件设置面板填写「桥地址」。');
    setDot('off');
    $('status').textContent = '未配置';
    return;
  }

  $('guide').style.display = 'none';
  $('body').style.display = 'block';

  if (state.authError) {
    card.classList.add('degraded');
    setDot('warn');
    $('status').textContent = '鉴权失败';
    $('hms').style.display = 'none';
    return;
  }

  if (!state.online) {
    card.classList.add('degraded');
    setDot('off');
    $('status').textContent = '离线';
    $('timing').textContent = `自 ${state.offlineSince ?? '--'} 失联 · 10s 探活中`;
    return;
  }

  card.classList.remove('degraded');

  // 桥活着但还没收到打印机快照（刚启动 / 打印机断电重连中）
  if (!d || !d.state) {
    setDot('off');
    $('status').textContent = '连接中…';
    $('timing').textContent = '正在等待打印机上报状态';
    return;
  }

  const s = STATES[d.state] || { text: d.state, dot: 'warn' };
  setDot(s.dot);
  $('status').textContent = s.text;

  // 任务名
  if (d.job) {
    $('job').textContent = d.job;
    $('job').classList.remove('empty');
  } else {
    $('job').textContent = d.state === 'IDLE' ? '无打印任务' : '--';
    $('job').classList.add('empty');
  }

  // 进度条：完成强制 100%，失败红色，暂停琥珀
  const pct = d.state === 'FINISH' ? 100 : d.progress;
  $('prog-bar').style.width = `${Math.min(pct ?? 0, 100)}%`;
  $('prog-bar').className = d.state === 'FAILED' ? 'err' : d.state === 'PAUSE' ? 'warn' : '';
  $('prog-pct').textContent = pct != null ? `${Math.round(pct)}%` : '--';

  // 剩余时间 + 层数
  const bits = [];
  if (d.state === 'RUNNING' || d.state === 'PAUSE' || d.state === 'PREPARE') {
    if (d.remaining_min) bits.push(fmtRemain(d.remaining_min));
    if (d.layer != null) bits.push(`第 ${d.layer}${d.layers != null ? `/${d.layers}` : ''} 层`);
  }
  if (d.state === 'FINISH') bits.push('任务完成');
  $('timing').textContent = bits.join(' · ');

  // 温度
  const heating = (d.nozzle_target || d.bed_target) ? ' · 预热中' : '';
  $('temps').textContent = `喷头 ${fmtTemp(d.nozzle_temp, d.nozzle_target)} · ` +
    `热床 ${fmtTemp(d.bed_temp, d.bed_target)}${heating}`;

  // HMS 报错
  const hms = Array.isArray(d.hms) ? d.hms : [];
  $('hms').style.display = hms.length ? 'block' : 'none';
  if (hms.length) {
    $('hms').textContent = `打印机报错（HMS x${hms.length}），请在 Bambu App 查看详情`;
  }
}

// ---------- 轮询 ----------
let polling = false;

async function poll() {
  if (polling) return;
  polling = true;
  try {
    const d = await api('/status');
    state.data = d;
    state.online = !!d.online;
    state.everOnline = true;
    state.authError = false;
    state.offlineSince = null;
    state.lastRefresh = hhmmss();
  } catch (err) {
    if (err.authError) {
      state.online = true;
      state.authError = true;
    } else {
      state.online = false;
      state.offlineSince = state.offlineSince ?? hhmmss();
    }
  } finally {
    polling = false;
    render();
    fitHeight();
  }
}

// 内容高度自适应：渲染后量取自然高度并同步窗口（下方卡片自动重排）
function fitHeight() {
  if (!window.DW) return;
  var h = document.body.scrollHeight;
  if (h > 40) window.DW.setHeight(h);
}

setInterval(poll, 10 * 1000);
poll();

// 设置面板改桥地址/令牌后热更新
window.addEventListener('dw-config', (e) => {
  const changed =
    e.detail.BAMBU_HOST !== cfg.BAMBU_HOST ||
    e.detail.BAMBU_TOKEN !== cfg.BAMBU_TOKEN;
  cfg = e.detail;
  if (changed) {
    state.online = false;
    state.authError = false;
    state.offlineSince = null;
    poll();
  }
});
