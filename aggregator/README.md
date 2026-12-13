# 手机状态聚合接口

把桌面卡片用的三路数据聚合成一个只读 JSON，给手机端与桌面拓竹卡复用。
**拓竹 MQTT 客户端已内置**（吸收自 bridge/bambu_bridge.py），无需再部署桥容器：

```
GLM Code Plan ── HTTPS ──┐
飞牛 NAS FNOS-API :9932 ─┼─> aggregator :8900 ─> /status（结构化 + 顶层拓竹扁平字段）
拓竹 A1 :8883 ── MQTT ───┘                     └> /kwgt（扁平，给 KWGT）
                                               └> /healthz
```

设计原则：

- **凭证只留服务端**：GLM Key / FNOS Token / 桥 Token 只在 `.env`，手机拿不到。
- **后台轮询 + 快照**：手机多次读不会把上游 API 打爆；三组各自独立刷新、独立标记 `stale`。
- **纯标准库**：与 `bridge/bambu_bridge.py` 同风格，`python:3.12-alpine` 直接挂载运行。

## 部署（飞牛 NAS）

```bash
cd aggregator
cp .env.example .env
vi .env                 # 填 GLM_KEY / FNOS_BASE / FNOS_TOKEN / BAMBU_HOST+SN+ACCESS_CODE / API_TOKEN
docker compose up -d
curl http://127.0.0.1:8900/healthz
curl -H "Authorization: Bearer <API_TOKEN>" http://127.0.0.1:8900/status | python -m json.tool
```

拓竹两种接入方式（二选一）：

- **内置 MQTT（推荐）**：`.env` 填 `BAMBU_HOST` + `BAMBU_SN` + `BAMBU_ACCESS_CODE`，aggregator 自己常驻连接打印机（A1 仅容忍 1 条 MQTT 连接，启用后请停掉旧 bridge 容器，Bambu Studio 直连会互踢但会自动恢复）
- **旧桥兼容**：填 `BAMBU_BRIDGE_URL`（如 `http://192.168.1.50:8899`）改为 HTTP 拉取；配置了 `BAMBU_HOST` 时此项被忽略

> 修改 `LISTEN_PORT` 时，`docker-compose.yml` 的 `ports` 映射也要一起改。

### 本次 NAS 部署记录（2026-12-13）

- SSH：`jarvy@100.74.162.9`
- 部署目录：`/vol2/docker/aggregator/app`
- 容器：`decktop-aggregator`（`python:3.12-alpine`，端口 `8900`）
- 拓竹接入：内置 MQTT 直连 192.168.0.16:8883（bblp 认证通过）；旧 `bambu-bridge` 容器已停止（代码保留在 bridge/ 作独立可选交付物）
- 桌面拓竹卡同样已切换到本服务：`BAMBU_HOST=192.168.0.100:8900` + `BAMBU_TOKEN=<API_TOKEN>`（/status 顶层有拓竹扁平字段，卡片协议兼容）
- API Token 只写在 NAS 的 `.env`，不入仓库
- Tailscale 节点：`nas.tailfcbe04.ts.net`（在线）
- NAS 的 443 被 fnOS 自签面板占用，改用 **Tailscale Serve 的 `8443`** 暴露（已完成并实测 HTTPS 200、证书可信）：
  `docker exec tailscale tailscale serve --bg --https=8443 http://127.0.0.1:8900`
- 手机端最终地址：
  `https://nas.tailfcbe04.ts.net:8443/kwgt?token=<API_TOKEN>`
- API Token 在 NAS 的 `/vol2/docker/aggregator/app/.env`，查看：`grep '^API_TOKEN=' /vol2/docker/aggregator/app/.env | cut -d= -f2-`
- 关闭 Serve：`docker exec tailscale tailscale serve --https=8443 off`

## 端点

| 路径 | 说明 |
|---|---|
| `GET /healthz` | 探活，返回 `{"ok":true,"service":"decktop-aggregator"}`（无需鉴权） |
| `GET /status` | 结构化快照：`glm` / `nas` / `bambu` 三组 |
| `GET /kwgt` | 扁平快照：全部字段以 `glm_` / `nas_` / `bambu_` 开头，Kustom 直接按路径取 |
| `GET /` | 端点说明 |

鉴权：设置 `API_TOKEN` 后，二选一：

```
Authorization: Bearer <API_TOKEN>
?token=<API_TOKEN>
```

Kustom 的 `wg()` 只能传 URL、不能加自定义 Header，所以 **KWGT 用 `?token=` 形式**。

## 给 KWGT 的字段

`/kwgt` 里常用字段：

| 字段 | 含义 |
|---|---|
| `glm_used_pct` / `glm_used_text` | GLM 本窗口已用百分比（数字 / 文本） |
| `glm_remaining` / `glm_usage` | 剩余额度 / 总额度 |
| `glm_reset_in_min` / `glm_reset_text` | 距重置分钟数 / 重置时刻 `HH:MM` |
| `glm_window_label` | 如 `5小时窗口` |
| `glm_balance` / `glm_balance_text` | 余额数字 / `¥x.xx` |
| `glm_display` | 拼好的一行文本：`已用62% · 剩143分 · ¥12.34` |
| `nas_online` | NAS 是否在线 |
| `nas_cpu` / `nas_cpu_text` | CPU 使用率 |
| `nas_mem` / `nas_mem_text` | 内存使用率 |
| `nas_containers_running` / `nas_containers_total` | 关注的容器存活数 / 总数 |
| `nas_disk_0_name` / `nas_disk_0_used_pct` / `nas_disk_0_used_text` / `nas_disk_0_total_text` | 第一块卷（0/1/2 共三块） |
| `nas_display` | 拼好的一行文本 |
| `bambu_online` | 桥与打印机是否在线 |
| `bambu_state` / `bambu_state_text` | 原始状态 / 中文状态 |
| `bambu_job` | 当前任务名 |
| `bambu_progress` / `bambu_progress_text` | 进度数字 / 文本 |
| `bambu_layer` / `bambu_layers` | 当前层 / 总层数 |
| `bambu_remaining_min` | 剩余分钟 |
| `bambu_nozzle_temp` / `bambu_bed_temp` | 喷头 / 热床温度 |
| `bambu_nozzle_target` / `bambu_bed_target` | 喷头 / 热床目标温度（预热中一眼可见，如 `78/80`） |
| `bambu_hms_count` | HMS 报错条数 |
| `bambu_display` | 拼好的一行文本：`打印中 63% · 剩45分` |
| `*_ok` / `*_stale` / `*_error` / `*_updated_at` | 每组数据的健康状态 |

`/status` 结构相同，只是分组嵌套，另外多留了 `nas.storage[]` 与 `nas.containers[]` 完整数组，方便 HA / 巴法云推送器复用。

## KWGT 公式示例

本次部署的现成地址（把 `<API_TOKEN>` 换成 NAS `.env` 里的那一串）：

```
$wg("https://nas.tailfcbe04.ts.net:8443/kwgt?token=<API_TOKEN>", json, .glm_display)$
$wg("https://nas.tailfcbe04.ts.net:8443/kwgt?token=<API_TOKEN>", json, .nas_cpu_text)$
$wg("https://nas.tailfcbe04.ts.net:8443/kwgt?token=<API_TOKEN>", json, .bambu_display)$
```

`wg()` 结果会被缓存。需要更勤刷新时给 URL 加时间参数（拼接写法按你的 KWGT 版本微调）：

```
$wg("https://nas.tailfcbe04.ts.net:8443/kwgt?token=<API_TOKEN>&t=" + df(yyyyMMddHHmm), json, .bambu_progress_text)$
```

## 必须走 HTTPS

Android 9（API 28）起默认禁止 App 明文 HTTP。KWGT 自身的网络配置改不了，因此 `http://192.168.x.x:8900` 很可能返回空。

推荐用现成的 Tailscale（本次已按此配置）：

1. Tailscale 管理后台启用 **MagicDNS**、**HTTPS certificates** 和 **Serve**（本次 Serve 开关已开启）；
2. NAS 的 443 被 fnOS 自签面板占用，所以用 `tailscale serve --bg --https=8443 http://127.0.0.1:8900` 走 8443；
3. KWGT 里用 `https://<机器名>.<tailnet名>.ts.net:8443/kwgt?token=...`。

Tailscale 证书是公开信任的，Android 直接认。**自签证书 Android 不信任**，别用。

HyperOS 里还要给 KWGT 开「自启动 + 省电策略无限制」，否则锁屏后不再重算公式。

## 排障

| 现象 | 检查 |
|---|---|
| `glm_ok=false` | `.env` 的 `GLM_KEY` 是否正确、容器能否访问 `open.bigmodel.cn` |
| `nas_ok=false` | `FNOS_BASE` / `FNOS_TOKEN`，以及 FNOS-API 是否在运行 |
| `bambu_ok=false` | `BAMBU_BRIDGE_URL` 是否可达、桥是否需要令牌 |
| 某组 `stale=true` | 上次成功拉取超过 `STALE_AFTER_SEC`，看该组 `error` |
| 401 | `API_TOKEN` 不匹配；注意 URL 里 token 需 URL 编码 |
| KWGT 空白 | 先浏览器打开同一 URL 确认 JSON；再确认是 HTTPS 而非 HTTP |

## 安全

- 不要把 GLM Key / FNOS Token / 桥 Token 写进 KWGT 公式或任何手机端配置。
- `API_TOKEN` 用长随机串，只在 HTTPS 下传输。
- 聚合服务只暴露只读 GET；没有控制端点，不会误操作打印机或 NAS。
