#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
decktop 手机状态聚合接口（纯标准库，单文件）

把 Windows 桌面卡片用的三个数据源聚合成一个 JSON，供手机端（KWGT /
Home Assistant / 小爱技能 / 巴法云推送器）复用：

  GLM Code Plan  -> open.bigmodel.cn
  飞牛 NAS       -> FNOS-API :9932
  拓竹打印机     -> 已有 bridge/bambu_bridge.py 的 /status :8899

    GET /status   结构化 JSON（glm / nas / bambu 三组）
    GET /kwgt     扁平 JSON（kwgt_* 字段，给 Kustom 的 wg() 用）
    GET /healthz  探活
    GET /         端点说明

凭证只留在服务端环境变量里；手机端只拿一个带 token 的只读接口。
"""
import copy
import json
import os
import threading
import time
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse
from urllib.request import Request, urlopen

# ---------- 配置 ----------
GLM_QUOTA_URL = 'https://open.bigmodel.cn/api/monitor/usage/quota/limit'
GLM_ACCOUNT_URL = 'https://open.bigmodel.cn/api/biz/account/query-customer-account-report'

GLM_KEY = os.environ.get('GLM_KEY', '').strip()
FNOS_BASE = os.environ.get('FNOS_BASE', '').strip().rstrip('/')
FNOS_TOKEN = os.environ.get('FNOS_TOKEN', '').strip()
WATCH_CONTAINERS = [s.strip().lower() for s in
                    os.environ.get('WATCH_CONTAINERS', '').split(',') if s.strip()]
BAMBU_URL = os.environ.get('BAMBU_BRIDGE_URL', 'http://127.0.0.1:8899').strip().rstrip('/')
BAMBU_TOKEN = os.environ.get('BAMBU_TOKEN', '').strip()

API_TOKEN = os.environ.get('API_TOKEN', '').strip()
PORT = int(os.environ.get('LISTEN_PORT', '8900') or 8900)
GLM_SEC = int(os.environ.get('GLM_REFRESH_SEC', '300') or 300)
NAS_SEC = int(os.environ.get('NAS_REFRESH_SEC', '30') or 30)
BAMBU_SEC = int(os.environ.get('BAMBU_REFRESH_SEC', '15') or 15)
STALE_SEC = int(os.environ.get('STALE_AFTER_SEC', '300') or 300)

# 额度池单位：1=天 3=小时 5=月 6=周（与桌面 glm-balance 卡片一致）
UNIT_MS = {1: 86400e3, 3: 3600e3, 5: 30 * 86400e3, 6: 7 * 86400e3}
UNIT_LABEL = {1: '天', 3: '小时', 5: '月', 6: '周'}
STATE_TEXT = {
    'IDLE': '空闲', 'PREPARE': '准备中', 'SLICING': '切片中',
    'RUNNING': '打印中', 'PAUSE': '已暂停', 'FINISH': '打印完成',
    'FAILED': '打印失败',
}

# ---------- 工具 ----------
def log(msg):
    print('[%s] %s' % (time.strftime('%H:%M:%S'), msg), flush=True)


def num(v):
    if isinstance(v, bool):
        return None
    try:
        return float(v)
    except (TypeError, ValueError):
        return None


def pct(v):
    n = num(v)
    return round(n, 1) if n is not None else None


def pct_text(v):
    n = pct(v)
    return None if n is None else ('%g%%' % n)


def fmt_bytes(v):
    n = num(v)
    if n is None or n < 0:
        return None
    units = ['B', 'KB', 'MB', 'GB', 'TB']
    i = 0
    while n >= 1024 and i < len(units) - 1:
        n /= 1024
        i += 1
    return '%s %s' % ((('%d' if n >= 100 or i == 0 else '%.1f') % n), units[i])


def http_json(url, bearer=None, timeout=12):
    req = Request(url, headers={'Accept': 'application/json'})
    if bearer:
        req.add_header('Authorization', 'Bearer ' + bearer)
    with urlopen(req, timeout=timeout) as resp:
        raw = resp.read()
    obj = json.loads(raw.decode('utf-8', 'replace'))
    if isinstance(obj, dict) and obj.get('success') is False:
        raise RuntimeError(str(obj.get('msg') or obj.get('error') or '接口返回失败'))
    return obj


def joinbits(parts):
    return ' · '.join([p for p in parts if p]) or None


# ---------- 空快照（保证字段永远存在） ----------
def empty_glm():
    return {
        'used_pct': None, 'used_text': None, 'remaining': None, 'usage': None,
        'reset_at': None, 'reset_in_min': None, 'reset_text': None,
        'window_label': None, 'balance': None, 'balance_text': None,
        'display': None,
    }


def empty_nas():
    d = {
        'online': False, 'cpu': None, 'cpu_text': None,
        'mem': None, 'mem_text': None,
        'mem_used_bytes': None, 'mem_total_bytes': None,
        'containers_running': 0, 'containers_total': 0,
        'storage': [], 'containers': [], 'display': None,
    }
    for i in range(3):
        d['storage_%d_name' % i] = None
        d['storage_%d_used_pct' % i] = None
        d['storage_%d_used_text' % i] = None
        d['storage_%d_total_text' % i] = None
    return d


def empty_bambu():
    return {
        'online': False, 'state': None, 'state_text': None, 'job': None,
        'progress': None, 'progress_text': None,
        'layer': None, 'layers': None, 'remaining_min': None,
        'nozzle_temp': None, 'nozzle_target': None,
        'bed_temp': None, 'bed_target': None,
        'hms_count': 0, 'display': None,
    }


# ---------- 三个数据源 ----------
def fetch_glm():
    if not GLM_KEY:
        raise RuntimeError('未配置 GLM_KEY')

    quota = http_json(GLM_QUOTA_URL, GLM_KEY, 15)
    limits = ((quota.get('data') or {}).get('limits')) or []
    pool = None
    for item in limits:
        if item.get('type') == 'TOKENS_LIMIT':
            pool = item
            break
    if pool is None:
        for item in limits:
            if item.get('type') == 'TIME_LIMIT':
                pool = item
                break
    if not pool:
        raise RuntimeError('额度接口未返回 TOKENS_LIMIT/TIME_LIMIT')

    used_pct = pct(pool.get('percentage'))
    remaining = pool.get('remaining')
    usage = pool.get('usage')
    number = num(pool.get('number'))
    unit = pool.get('unit')
    window_ms = (UNIT_MS.get(unit) * number) if (number and unit in UNIT_MS) else None

    next_reset = num(pool.get('nextResetTime'))
    if next_reset and next_reset > 1e12:
        reset_at = int(next_reset)
        reset_in_min = int(max(0, round((next_reset - time.time() * 1000) / 60000)))
        reset_text = datetime.fromtimestamp(next_reset / 1000).strftime('%H:%M')
    else:
        reset_at = reset_in_min = reset_text = None

    window_label = None
    if number is not None:
        window_label = '%g%s窗口' % (number, UNIT_LABEL.get(unit, ''))

    balance = None
    try:
        account = http_json(GLM_ACCOUNT_URL, GLM_KEY, 15)
        ad = account.get('data') or {}
        if isinstance(ad, dict):
            balance = num(ad.get('availableBalance', ad.get('balance')))
    except Exception:
        pass  # 余额接口失败不影响用量

    return {
        'used_pct': used_pct,
        'used_text': pct_text(used_pct),
        'remaining': int(remaining) if num(remaining) is not None else None,
        'usage': int(usage) if num(usage) is not None else None,
        'reset_at': reset_at,
        'reset_in_min': reset_in_min,
        'reset_text': reset_text,
        'window_label': window_label,
        'balance': balance,
        'balance_text': ('¥%.2f' % balance) if balance is not None else None,
        'display': joinbits([
            ('已用' + pct_text(used_pct)) if used_pct is not None else None,
            ('剩%d分' % reset_in_min) if reset_in_min is not None else None,
            ('¥%.2f' % balance) if balance is not None else None,
        ]),
    }


def container_name(c):
    names = c.get('Names') or []
    value = names[0] if names else (c.get('Id') or '?')
    return str(value).lstrip('/')


def fetch_nas():
    if not FNOS_BASE:
        raise RuntimeError('未配置 FNOS_BASE')
    if not FNOS_TOKEN:
        raise RuntimeError('未配置 FNOS_TOKEN')

    cpu_obj = http_json(FNOS_BASE + '/api/monitor/cpu', FNOS_TOKEN, 8)
    cpu_busy = ((cpu_obj.get('data') or {}).get('cpu') or {}).get('busy') or {}
    cpu = pct(cpu_busy.get('all'))

    mem_obj = http_json(FNOS_BASE + '/api/monitor/memory', FNOS_TOKEN, 8)
    mem_raw = (mem_obj.get('data') or {}).get('mem') or {}
    total = num(mem_raw.get('total'))
    used = num(mem_raw.get('used'))
    mem = round(used / total * 100, 1) if (total and used is not None) else None

    overview = http_json(FNOS_BASE + '/api/storage/overview', FNOS_TOKEN, 10)
    vols = ((overview.get('data') or {}).get('array')) or []
    storage = []
    for v in vols[:3]:
        vTotal = num(v.get('fssize')) or 0
        vFree = num(v.get('frsize')) or 0
        vUsed = max(0.0, vTotal - vFree)
        vPct = round(vUsed / vTotal * 100, 1) if vTotal > 0 else 0
        storage.append({
            'name': v.get('mountpoint') or '卷',
            'used_pct': vPct,
            'used_text': fmt_bytes(vUsed),
            'total_text': fmt_bytes(vTotal),
        })

    lst = http_json(FNOS_BASE + '/api/docker/container/ls', FNOS_TOKEN, 10)
    clist = lst.get('data') if isinstance(lst, dict) else lst
    if not isinstance(clist, list):
        clist = []
    if WATCH_CONTAINERS:
        clist = [c for c in clist
                 if any(w in container_name(c).lower() for w in WATCH_CONTAINERS)]
    containers = [{
        'name': container_name(c),
        'running': c.get('State') == 'running',
    } for c in clist[:12]]

    data = {
        'online': True,
        'cpu': cpu, 'cpu_text': pct_text(cpu),
        'mem': mem, 'mem_text': pct_text(mem),
        'mem_used_bytes': int(used) if used is not None else None,
        'mem_total_bytes': int(total) if total is not None else None,
        'containers_running': sum(1 for c in containers if c['running']),
        'containers_total': len(containers),
        'storage': storage,
        'containers': containers,
        'display': joinbits([
            'NAS 在线',
            ('CPU' + pct_text(cpu)) if cpu is not None else None,
            ('内存' + pct_text(mem)) if mem is not None else None,
        ]),
    }
    for i, s in enumerate(storage):
        data['storage_%d_name' % i] = s['name']
        data['storage_%d_used_pct' % i] = s['used_pct']
        data['storage_%d_used_text' % i] = s['used_text']
        data['storage_%d_total_text' % i] = s['total_text']
    return data


def fetch_bambu():
    d = http_json(BAMBU_URL + '/status', BAMBU_TOKEN, 8)
    if d.get('ok') is False:
        raise RuntimeError(str(d.get('error') or '桥返回失败'))

    state = d.get('state')
    state_text = STATE_TEXT.get(state, state or '未知')
    progress = pct(d.get('progress'))
    remaining = d.get('remaining_min')
    remaining = remaining if (isinstance(remaining, int) and remaining > 0) else None

    return {
        'online': bool(d.get('online')),
        'state': state,
        'state_text': state_text,
        'job': d.get('job'),
        'progress': progress,
        'progress_text': pct_text(progress),
        'layer': d.get('layer'),
        'layers': d.get('layers'),
        'remaining_min': remaining,
        'nozzle_temp': pct(d.get('nozzle_temp')),
        'nozzle_target': pct(d.get('nozzle_target')),
        'bed_temp': pct(d.get('bed_temp')),
        'bed_target': pct(d.get('bed_target')),
        'hms_count': len(d.get('hms') or []),
        'display': joinbits([
            state_text,
            pct_text(progress),
            ('剩%d分' % remaining) if remaining else None,
        ]),
    }


# ---------- 后台轮询与快照 ----------
lock = threading.Lock()
cache = {
    'glm': {'data': empty_glm(), 'ok': False, 'error': None, 'last_ok': 0, 'ts': 0},
    'nas': {'data': empty_nas(), 'ok': False, 'error': None, 'last_ok': 0, 'ts': 0},
    'bambu': {'data': empty_bambu(), 'ok': False, 'error': None, 'last_ok': 0, 'ts': 0},
}


def start_worker(name, interval, fn):
    def run():
        while True:
            data, err = None, None
            try:
                data = fn()
            except Exception as e:
                err = '%s: %s' % (type(e).__name__, str(e)[:160])
            with lock:
                entry = cache[name]
                if data is not None:
                    entry['data'] = data
                    entry['ok'] = True
                    entry['error'] = None
                    entry['last_ok'] = time.time()
                else:
                    entry['ok'] = False
                    entry['error'] = err
                entry['ts'] = time.time()
            time.sleep(interval)
    threading.Thread(target=run, daemon=True, name='poll-' + name).start()


def group(name):
    with lock:
        e = cache[name]
        data = copy.deepcopy(e['data'])
        ok, err, last_ok, ts = e['ok'], e['error'], e['last_ok'], e['ts']
    now = time.time()
    stale = (not last_ok) or (now - last_ok > STALE_SEC)
    out = dict(data)
    out['ok'] = bool(ok and not stale)
    out['stale'] = bool(stale)
    out['error'] = err
    out['updated_at'] = int(last_ok) if last_ok else None
    out['polled_at'] = int(ts) if ts else None
    return out


def snapshot():
    groups = {'glm': group('glm'), 'nas': group('nas'), 'bambu': group('bambu')}
    updated = [g['updated_at'] for g in groups.values() if g['updated_at']]
    out = {
        'ok': any(g['ok'] for g in groups.values()),
        'ts': int(time.time()),
        'time': datetime.now().strftime('%Y-%m-%d %H:%M:%S'),
        'updated_at': max(updated) if updated else None,
    }
    out.update(groups)
    return out


FIELDS = [
    ('glm', 'used_pct', 'glm_used_pct'),
    ('glm', 'used_text', 'glm_used_text'),
    ('glm', 'remaining', 'glm_remaining'),
    ('glm', 'usage', 'glm_usage'),
    ('glm', 'reset_at', 'glm_reset_at'),
    ('glm', 'reset_in_min', 'glm_reset_in_min'),
    ('glm', 'reset_text', 'glm_reset_text'),
    ('glm', 'window_label', 'glm_window_label'),
    ('glm', 'balance', 'glm_balance'),
    ('glm', 'balance_text', 'glm_balance_text'),
    ('glm', 'display', 'glm_display'),
    ('nas', 'online', 'nas_online'),
    ('nas', 'cpu', 'nas_cpu'),
    ('nas', 'cpu_text', 'nas_cpu_text'),
    ('nas', 'mem', 'nas_mem'),
    ('nas', 'mem_text', 'nas_mem_text'),
    ('nas', 'containers_running', 'nas_containers_running'),
    ('nas', 'containers_total', 'nas_containers_total'),
    ('nas', 'storage_0_name', 'nas_disk_0_name'),
    ('nas', 'storage_0_used_pct', 'nas_disk_0_used_pct'),
    ('nas', 'storage_0_used_text', 'nas_disk_0_used_text'),
    ('nas', 'storage_0_total_text', 'nas_disk_0_total_text'),
    ('nas', 'storage_1_name', 'nas_disk_1_name'),
    ('nas', 'storage_1_used_pct', 'nas_disk_1_used_pct'),
    ('nas', 'storage_1_used_text', 'nas_disk_1_used_text'),
    ('nas', 'storage_1_total_text', 'nas_disk_1_total_text'),
    ('nas', 'storage_2_name', 'nas_disk_2_name'),
    ('nas', 'storage_2_used_pct', 'nas_disk_2_used_pct'),
    ('nas', 'storage_2_used_text', 'nas_disk_2_used_text'),
    ('nas', 'storage_2_total_text', 'nas_disk_2_total_text'),
    ('nas', 'display', 'nas_display'),
    ('bambu', 'online', 'bambu_online'),
    ('bambu', 'state', 'bambu_state'),
    ('bambu', 'state_text', 'bambu_state_text'),
    ('bambu', 'job', 'bambu_job'),
    ('bambu', 'progress', 'bambu_progress'),
    ('bambu', 'progress_text', 'bambu_progress_text'),
    ('bambu', 'layer', 'bambu_layer'),
    ('bambu', 'layers', 'bambu_layers'),
    ('bambu', 'remaining_min', 'bambu_remaining_min'),
    ('bambu', 'nozzle_temp', 'bambu_nozzle_temp'),
    ('bambu', 'nozzle_target', 'bambu_nozzle_target'),
    ('bambu', 'bed_temp', 'bambu_bed_temp'),
    ('bambu', 'bed_target', 'bambu_bed_target'),
    ('bambu', 'hms_count', 'bambu_hms_count'),
    ('bambu', 'display', 'bambu_display'),
]
for _g in ('glm', 'nas', 'bambu'):
    for _k in ('ok', 'stale', 'error', 'updated_at'):
        FIELDS.append((_g, _k, _g + '_' + _k))


def flatten(snap):
    out = {'ts': snap['ts'], 'time': snap['time'], 'updated_at': snap['updated_at']}
    for group_name, key, flat_key in FIELDS:
        out[flat_key] = snap.get(group_name, {}).get(key)
    return out


# ---------- HTTP ----------
class Handler(BaseHTTPRequestHandler):
    server_version = 'decktop-aggregator'
    protocol_version = 'HTTP/1.1'

    def _json(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode('utf-8')
        self.send_response(code)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Access-Control-Allow-Origin', '*')
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self):
        if not API_TOKEN:
            return True
        if self.headers.get('Authorization') == 'Bearer ' + API_TOKEN:
            return True
        qs = parse_qs(urlparse(self.path).query)
        return (qs.get('token') or [None])[0] == API_TOKEN

    def do_GET(self):
        path = urlparse(self.path).path
        if path == '/healthz':
            return self._json(200, {'ok': True, 'service': 'decktop-aggregator'})
        if not self._authorized():
            return self._json(401, {'ok': False, 'error': 'unauthorized'})
        if path == '/status':
            return self._json(200, snapshot())
        if path == '/kwgt':
            return self._json(200, flatten(snapshot()))
        if path in ('/', '/index'):
            return self._json(200, {
                'service': 'decktop-aggregator',
                'endpoints': ['/healthz', '/status', '/kwgt'],
                'auth': 'Bearer header or ?token= when API_TOKEN is set',
            })
        return self._json(404, {'ok': False, 'error': 'not found'})

    def log_message(self, fmt, *args):
        pass  # 手机端轮询频繁，不打访问日志


def main():
    log('聚合服务启动')
    log('配置: GLM=%s FNOS=%s BAMBU=%s API_TOKEN=%s' % (
        bool(GLM_KEY), bool(FNOS_BASE and FNOS_TOKEN), bool(BAMBU_URL),
        bool(API_TOKEN)))
    start_worker('glm', GLM_SEC, fetch_glm)
    start_worker('nas', NAS_SEC, fetch_nas)
    start_worker('bambu', BAMBU_SEC, fetch_bambu)
    server = ThreadingHTTPServer(('0.0.0.0', PORT), Handler)
    server.daemon_threads = True
    log('监听 0.0.0.0:%d  /status  /kwgt  /healthz' % PORT)
    server.serve_forever()


if __name__ == '__main__':
    main()
