> **状态说明（2026-12-13）**：本桥的 MQTT 客户端已被 `aggregator/status_aggregator.py` 内置吸收——
> 生产链路现在只跑 aggregator 一个容器（同时服务手机 APP 与桌面拓竹卡）。
> 本目录保留为**独立可选交付物**：只想要"拓竹→HTTP"单一功能、不需要聚合服务时仍可单独部署本桥；
> aggregator 则通过 `BAMBU_BRIDGE_URL` 兼容拉取本桥。

# Bambu Lab 打印机状态桥

拓竹（Bambu Lab）打印机本地**只有 MQTT**（8883/TLS，自签证书，密码=访问码），
没有任何 HTTP 状态接口，浏览器/桌面小组件无法直连。本桥用纯 Python 标准库
（零第三方依赖）常驻连接打印机的 MQTT，把状态快照通过 HTTP 暴露
给 [decktop](../README.md) 的拓竹卡片轮询：

```
打印机 --MQTT 8883--> 本桥（NAS Docker） --HTTP 8899--> Windows 桌面卡片
```

## 端点（只读，无任何控制端点，访问码不出现在响应中）

| 路径 | 说明 |
|---|---|
| `GET /status` | 最新状态 JSON：`state`(IDLE/PREPARE/RUNNING/PAUSE/FINISH/FAILED)、`job`、`progress`、`layer/layers`、`remaining_min`、`nozzle_temp`、`bed_temp`、`hms`、`online` 等 |
| `GET /healthz` | `{"ok":true,"mqtt":true}` 探活（mqtt=false 表示打印机/网络失联） |

## 环境变量

| 变量 | 必填 | 说明 |
|---|---|---|
| `BAMBU_HOST` | 是 | 打印机局域网 IP |
| `BAMBU_SN` | 是 | 打印机序列号（打印屏 设置→设备信息） |
| `BAMBU_ACCESS_CODE` | 是 | 访问码（打印屏 设置→局域网模式 开启后可查） |
| `LISTEN_PORT` | 否 | HTTP 监听端口，默认 8899 |
| `BAMBU_TOKEN` | 否 | 设置后请求需带 `Authorization: Bearer <token>` |
| `BAMBU_USER` | 否 | 覆盖 MQTT 用户名（默认自动轮换 `bblp`/`bblb`） |
| `BAMBU_DEBUG` | 否 | `=1` 时打印每条 report 的结构（排障用） |

## 部署（飞牛 NAS / 任意 Docker 主机）

```bash
cd bridge
cp .env.example .env
vi .env            # 填 BAMBU_HOST / BAMBU_SN / BAMBU_ACCESS_CODE
docker compose up -d
curl http://127.0.0.1:8899/healthz   # 应返回 {"ok": true, "mqtt": true}
```

不做镜像构建（无 Dockerfile、无 pip）：直接用官方 `python:3.12-alpine` 镜像
挂载 `bambu_bridge.py` 运行，只需拉基础镜像。

## 已知限制与坑（实测）

- **A1 的 MQTT 用户名是 `bblp`**（不是 P1/X1 系列文档写的 `bblb`）；桥被拒（rc=5）
  时会自动轮换候选用户名，无需配置。
- **A1 report 字段直接挂在 `print` 下**（如 `print.nozzle_temper`、`print.gcode_state`），
  **没有**云端 API 那层 `print.print_status` 嵌套；本桥已按实测结构取值。
- **A1 仅容忍 1 条 MQTT 局域网连接**：Bambu Studio/Handy 局域网直连时会与本桥
  互踢，桥自动重连（指数退避），Studio 关闭后即恢复。**不要同时跑两个桥**。
- **手写 MQTT 的字节流纪律**：收包循环必须把每条报文的 body 消费掉（包括
  SUBACK/PINGRESP），否则流错位；半包读超时（读到一半）必须重连同步，不能当
  空闲处理。Python 的 SSL socket 读超时抛 `SSLError("The read operation timed
  out")` 而非 `socket.timeout`，要单独识别。
- **打印机断电判定**：桥以 MQTT 连接保活（PINGREQ）判定在线；打印机断电后
  最多 90s（心跳超时）标记离线，来电后自动重连。
- 打印机固件需开启**局域网模式**（设置→局域网模式）才能本地连接。
- 旧固件曾用 1883 明文端口，桥在 8883/TLS 连不上时会自动轮换尝试。
- **飞牛 NAS 部署注意**：compose 加了 `name: bambu-bridge` 隔离项目——若沿用
  `/vol2/docker/<app>/app` 的默认项目名 `app`，会与其他应用互相误删容器。

## 远程查看

桥监听 `0.0.0.0`，NAS 若已接入 Tailscale，外出时可在小组件设置中把桥地址
改为 Tailscale IP（如 `100.74.162.9:8899`）继续查看打印状态。
