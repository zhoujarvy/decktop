#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
拓竹打印机 MQTT→HTTP 桥（decktop 拓竹卡片数据源）

拓竹打印机本地只有 MQTT（8883/TLS 自签证书，密码=访问码），浏览器/
小组件无法直连。本桥常驻连接打印机的 MQTT，把最新状态快照通过 HTTP
暴露给桌面小组件轮询：

    GET /status   最新状态 JSON（扁平化、只读，绝不包含访问码）
    GET /healthz  {"ok":true,"mqtt":true} 探活/排障

零第三方依赖（纯 Python 标准库，手写 MQTT 3.1.1 QoS 0 子集），
适配最小镜像直接运行（无需 build/pip）：

    docker run -e BAMBU_HOST=192.168.0.50 -e BAMBU_SN=01S... \
        -e BAMBU_ACCESS_CODE=xxxxxxxx -p 8899:8899 \
        -v ./bambu_bridge.py:/app/bambu_bridge.py:ro \
        python:3.12-alpine python /app/bambu_bridge.py

环境变量：
    BAMBU_HOST         打印机局域网 IP（必填）
    BAMBU_SN           打印机序列号（必填，打印屏 设置→设备信息 可查）
    BAMBU_ACCESS_CODE  访问码（必填，打印屏 设置→局域网模式 可查）
    LISTEN_PORT        HTTP 监听端口（默认 8899）
    BAMBU_TOKEN        可选：设置后请求需带 Authorization: Bearer <token>

注意：拓竹 A1 仅容忍一条 MQTT 局域网连接，Bambu Studio 直连时会与
本桥互踢；桥自动重连（Studio 关闭后即恢复）。
"""
import json
import os
import socket
import ssl
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOST = os.environ.get('BAMBU_HOST', '').strip()
SN = os.environ.get('BAMBU_SN', '').strip()
ACCESS_CODE = os.environ.get('BAMBU_ACCESS_CODE', '').strip()
LISTEN_PORT = int(os.environ.get('LISTEN_PORT', '8899'))
TOKEN = os.environ.get('BAMBU_TOKEN', '').strip()
# 调试开关：BAMBU_DEBUG=1 时打印每条 report 的结构（第一条打印完整内容）
DEBUG = bool(os.environ.get('BAMBU_DEBUG', '').strip())

# A1 新固件只开 8883/TLS，旧固件曾用 1883 明文；连接失败自动轮换
PORT_MODES = [(8883, True), (1883, False)]

# 实测坑：A1 的 MQTT 用户名是 bblp，P1/X1 才是 bblb；被拒(rc=5)时自动轮换
USER_CANDIDATES = [u for u in (
    os.environ.get('BAMBU_USER', '').strip(), 'bblp', 'bblb') if u]

if not (HOST and SN and ACCESS_CODE):
    sys.exit('缺少环境变量：需要 BAMBU_HOST / BAMBU_SN / BAMBU_ACCESS_CODE（见 .env.example）')

lock = threading.Lock()
state = {
    'connected': False,   # MQTT 是否保持连接（打印机断电即断）
    'port_idx': 0,        # 下次尝试的连接方式
    'snapshot': {},      # report 增量 deep-merge 后的完整状态
    'last_update': 0.0,   # 最近一条 report 的时间戳
    'seq': 0,             # pushall sequence_id 计数
}


def log(msg):
    print('[%s] %s' % (time.strftime('%H:%M:%S'), msg), flush=True)


def deep_merge(dst, src):
    """report 是部分字段 diff：dict 递归合并，list/标量整体替换。"""
    for k, v in src.items():
        if isinstance(v, dict) and isinstance(dst.get(k), dict):
            deep_merge(dst[k], v)
        else:
            dst[k] = v


# ---------- MQTT 3.1.1 报文（仅 QoS 0 子集） ----------

def _str(s):
    b = s.encode('utf-8')
    return len(b).to_bytes(2, 'big') + b


def _remaining(n):
    """MQTT remaining length 变长编码。"""
    out = b''
    while True:
        byte = n % 128
        n //= 128
        out += bytes([byte | (0x80 if n else 0)])
        if not n:
            return out


def _pkt(first, body):
    return bytes([first]) + _remaining(len(body)) + body


def connect_pkt(client_id, user, pwd):
    vh = _str('MQTT') + bytes([4, 0xC2]) + (60).to_bytes(2, 'big')  # 3.1.1 | 账号+密码+clean
    payload = _str(client_id) + _str(user) + _str(pwd)
    return _pkt(0x10, vh + payload)


def subscribe_pkt(pkt_id, topic):
    return _pkt(0x82, pkt_id.to_bytes(2, 'big') + _str(topic) + b'\x00')


def publish_pkt(topic, obj):
    return _pkt(0x30, _str(topic) + json.dumps(obj, separators=(',', ':')).encode())


class BambuMqtt(threading.Thread):
    """常驻连接线程：断线指数退避重连，重连成功后重新 pushall。"""

    def __init__(self):
        super().__init__(daemon=True)
        self.sock = None
        self.buf = b''
        self.partial = 0       # 当前报文已消费字节数（半包超时判定用）
        self.user = None       # 记住认证成功的用户名，重连优先用
        self.last_ping = 0.0
        self.last_in = 0.0
        self.backoff = 5

    def _user_order(self):
        seen, out = [], []
        for u in ([self.user] if self.user else []) + USER_CANDIDATES:
            if u not in seen:
                seen.append(u)
                out.append(u)
        return out

    # -- 带缓冲的读：缓冲不足才阻塞，超时只发生在需要字节时 --
    def _need(self, n):
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise ConnectionError('打印机关闭了连接')
            self.buf += chunk
        out, self.buf = self.buf[:n], self.buf[n:]
        self.partial += n
        return out

    def _header(self):
        b1 = self._need(1)[0]
        n, mult = 0, 1
        for _ in range(4):
            byte = self._need(1)[0]
            n += (byte & 0x7F) * mult
            mult *= 128
            if not byte & 0x80:
                break
        return b1, n

    def _close(self):
        try:
            self.sock.close()
        except Exception:
            pass
        self.sock = None

    def run(self):
        while True:
            try:
                self._session()
            except Exception as e:
                with lock:
                    state['connected'] = False
                log('MQTT 断开：%s（%ds 后重连）' % (e, self.backoff))
                self._close()
                time.sleep(self.backoff)
                self.backoff = min(self.backoff * 2, 60)

    def _session(self):
        with lock:
            idx = state['port_idx']
        port, use_tls = PORT_MODES[idx]
        log('连接 %s:%d（%s）…' % (HOST, port, 'TLS' if use_tls else '明文'))

        last_rc = '?'
        for user in self._user_order():
            try:
                raw = socket.create_connection((HOST, port), timeout=10)
                if use_tls:
                    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
                    ctx.check_hostname = False   # 打印机自签证书
                    ctx.verify_mode = ssl.CERT_NONE
                    raw = ctx.wrap_socket(raw)
            except OSError:
                with lock:  # 传输层失败：下次换另一种端口/TLS 组合
                    state['port_idx'] = idx ^ 1
                raise
            raw.settimeout(5)
            self.sock = raw
            self.buf = b''
            self.partial = 0
            self.last_ping = self.last_in = time.time()

            self.sock.sendall(connect_pkt('decktop-bridge-%d' % os.getpid(), user, ACCESS_CODE))
            b1, n = self._header()
            ack = self._need(n)
            if b1 >> 4 == 2 and len(ack) >= 2 and ack[1] == 0:
                self.user = user
                log('MQTT 认证通过（用户名 %s）' % user)
                break
            last_rc = ack[1] if len(ack) > 1 else '?'
            self._close()
            log('CONNACK 拒绝（rc=%s，用户名 %s）' % (last_rc, user))
        else:
            raise ConnectionError('CONNACK 全部被拒（rc=%s）：'
                                  '检查访问码与打印机局域网模式是否开启' % last_rc)

        report_topic = 'device/%s/report' % SN
        self.sock.sendall(subscribe_pkt(1, report_topic))
        self._pushall()

        with lock:
            state['connected'] = True
            self.backoff = 5
        log('MQTT 已连接，订阅 %s' % report_topic)

        # 收包循环：空闲时打印机可能几小时不推消息，靠 PINGREQ 保活。
        # 坑1：所有报文的 body 必须消费掉（含 SUBACK/PINGRESP），否则字节流
        #      失步，之后把 JSON 里的数字字符当报文头解析。
        # 坑2：SSL socket 读超时抛 SSLError("The read operation timed out")
        #      而非 socket.timeout，须单独识别。
        # 坑3：半包超时（partial>0 或 buf 有残留）绝不能当空闲处理，
        #      已消费的字节回不去，继续循环必然失步 -> 重连重新同步。
        while True:
            b1 = None
            timed_out = False
            try:
                b1, n = self._header()
                body = self._need(n)   # 所有报文体一律读完
            except (socket.timeout, TimeoutError):
                timed_out = True
            except ssl.SSLError as e:
                if 'timed out' not in str(e):
                    raise
                timed_out = True
            if timed_out:
                if self.partial or self.buf:
                    raise ConnectionError('报文流中断（半包超时）')
                now = time.time()
                if now - self.last_ping >= 30:
                    try:
                        self.sock.sendall(b'\xc0\x00')  # PINGREQ
                    except OSError:
                        raise ConnectionError('心跳发送失败')
                    self.last_ping = now
                if now - self.last_in > 90:
                    raise ConnectionError('心跳超时（打印机可能断电）')
                continue
            self.partial = 0
            self.last_in = time.time()
            if b1 >> 4 == 3:  # PUBLISH
                self._process(b1, body)
            # SUBACK / PINGRESP / PUBACK 忽略（body 已消费）

    def _pushall(self):
        with lock:
            state['seq'] += 1
            seq = str(state['seq'])
        self.sock.sendall(publish_pkt(
            'device/%s/request' % SN,
            {'pushing': {'sequence_id': seq, 'command': 'pushall'}}))

    def _process(self, b1, body):
        """处理 PUBLISH 报文（body 已由收包循环读出）。"""
        tlen = int.from_bytes(body[:2], 'big')
        if body[2:2 + tlen].decode('utf-8', 'ignore') != 'device/%s/report' % SN:
            return
        payload = body[2 + tlen + 2:] if (b1 >> 1) & 3 else body[2 + tlen:]
        try:
            msg = json.loads(payload)
        except ValueError:
            return
        if not isinstance(msg, dict):
            return
        if DEBUG:
            if not getattr(self, '_dbg_first', False):
                self._dbg_first = True
                log('report dump: %s' % json.dumps(msg, ensure_ascii=False)[:4000])
            else:
                log('report keys: %s' % ','.join(msg.keys()))
        with lock:
            deep_merge(state['snapshot'], msg)
            state['last_update'] = time.time()


# ---------- HTTP 端点 ----------

def status_payload():
    with lock:
        connected = state['connected']
        snap = state['snapshot']
        age = time.time() - state['last_update'] if state['last_update'] else None
    # A1 实测：report 字段直接挂在 print 下（print.nozzle_temper 等），
    # 没有云端 API 那层 print_status 嵌套
    p = snap.get('print') or {}

    def temp(v):
        return round(float(v), 1) if isinstance(v, (int, float)) else None

    hms = p.get('hms') or []
    remaining = p.get('mc_remaining_time')
    return {
        'ok': True,
        'online': connected,
        'state': p.get('gcode_state'),
        'job': p.get('subtask_name'),
        'progress': temp(p.get('mc_percent')),
        'layer': p.get('layer_num'),
        'layers': p.get('total_layer_num'),
        'remaining_min': remaining if isinstance(remaining, int) and remaining > 0 else None,
        'nozzle_temp': temp(p.get('nozzle_temper')),
        'nozzle_target': temp(p.get('nozzle_target_temper')),
        'bed_temp': temp(p.get('bed_temper')),
        'bed_target': temp(p.get('bed_target_temper')),
        'hms': hms if isinstance(hms, list) else [],
        'last_update_age': int(age) if age is not None else None,
    }


class Handler(BaseHTTPRequestHandler):
    server_version = 'bambu-bridge'
    protocol_version = 'HTTP/1.1'

    def _json(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = self.path.split('?', 1)[0]
        if TOKEN and self.headers.get('Authorization') != 'Bearer ' + TOKEN:
            return self._json(401, {'ok': False, 'error': 'auth'})
        if path == '/status':
            return self._json(200, status_payload())
        if path == '/healthz':
            with lock:
                mqtt = state['connected']
            return self._json(200, {'ok': True, 'mqtt': mqtt})
        return self._json(404, {'ok': False, 'error': 'not found'})

    def log_message(self, fmt, *args):
        pass  # 小组件每 10s 轮询，不打访问日志


def main():
    log('桥启动：打印机 %s（SN %s），监听 0.0.0.0:%d，鉴权 %s'
        % (HOST, SN, LISTEN_PORT, '开' if TOKEN else '关'))
    BambuMqtt().start()
    httpd = ThreadingHTTPServer(('0.0.0.0', LISTEN_PORT), Handler)
    httpd.daemon_threads = True
    httpd.serve_forever()


if __name__ == '__main__':
    try:
        main()
    except KeyboardInterrupt:
        pass
