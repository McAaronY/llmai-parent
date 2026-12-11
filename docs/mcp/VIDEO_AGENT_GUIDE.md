# 用 videoAgent 让 shotcut-mcp 剪辑视频（使用指南）

> 适用对象：想在对话里直接用自然语言剪辑/导出视频的用户与前端开发。
>
> 前置：本机已安装 uvx（`/usr/local/bin/uvx`）与 Shotcut（`/Applications/Shotcut.app`），
> 且应用以 dev profile 启动（`application-dev.yml` 里已配好 `shotcut` server 与 `videoAgent`）。

---

## 一、30 秒上手

调用既有对话入口，通过 `agent=videoAgent` 跳过意图识别、直连视频剪辑 Agent：

```bash
curl -X POST http://localhost:8080/api/ai/chat \
  -F "agent=videoAgent" \
  -F "sessionId=vid-001" \
  -F "description=把 /Users/me/Videos/a.mp4 从 2 秒剪到 8 秒，导出到 /tmp/out/a-cut.mp4"
```

响应为统一三段式 `{code, message, data}`，`data.answer` 是模型最终回答。

也可以不传 `agent`，让意图识别自动路由（`route-example` 已登记"剪视频/导出 mp4"类话术）。

### 常用话术示例

| 需求 | description 示例 |
|------|------------------|
| 单片段截取 | 把 `/Users/me/Videos/a.mp4` 从 2 秒剪到 8 秒，导出到 `/tmp/out/a-cut.mp4` |
| 两段拼接 + 转场 | 把 `/tmp/vid/a.mp4` 和 `/tmp/vid/b.mp4` 拼成一条，中间加 0.5 秒溶解转场，导出到 `/tmp/out/ab.mp4` |
| 加片头字幕 | 给项目 `intro` 的 0.2 秒到 1.6 秒加字幕「2026 年度回顾」 |
| 分割 / 移动 | 把项目 `demo` 里 3 秒处切一刀，再把第二段挪到最前面 |
| 裁剪片段 | 把项目 `demo` 里 producer_xxx 的源出点改到 1 秒 |
| 查看工程 | 看看项目 `demo` 现在的时间线（几个片段、各段区间、总时长） |
| 导出 | 把项目 `demo` 渲染成 mp4，输出到 `/tmp/out/demo.mp4` |

**关键约定（用户必须知道）：**

1. **素材必须是绝对路径**，例如 `/Users/me/Videos/a.mp4`。不传路径，Agent 会反问，不会猜。
2. **渲染输出也必须是绝对路径且父目录存在**（如 `/tmp/out/`，不存在会报 `output_dir_not_found`）。
3. 工程名（项目名）只允许 `字母/数字/点/下划线/中划线`，最长 64 字符（PyPI 包 1.30.0 的 schema 限制）。
4. `.mlt` 工程默认保存在 `~/shotcut-mcp-projects/`，可用 `SHOTCUT_MCP_WORKDIR` 环境变量改。

---

## 二、videoAgent 能力清单（shotcut-mcp PyPI 1.30.0，共 14 个工具）

| 工具（`shotcut__` 前缀） | 作用 | 必填参数 | 可选参数 |
|------|------|----------|----------|
| `create_project` | 新建空工程 | `name` | `width`(默认1920)、`height`(默认1080)、`fps`(默认30) |
| `list_projects` | 列出工作目录下所有 `.mlt` | — | — |
| `project_info` | 工程摘要（尺寸/fps/时长/片段数） | `project_name` | — |
| `add_clip` | 追加源片段到时间线末尾 | `project_name`、`clip_path` | `in_s`、`out_s`（**源文件**秒数，裁头尾） |
| `trim_clip` | 改已上时间线片段的源入/出点 | `project_name`、`producer_id` | `in_s`、`out_s` |
| `split_clip` | 在片段自身 in 点后 `at_s` 秒处切开 | `project_name`、`producer_id`、`at_s` | — |
| `move_clip` | 把片段移到时间线第 N 位（1 起） | `project_name`、`producer_id`、`to_position` | — |
| `remove_clip` | 波纹删除一个片段 | `project_name`、`producer_id` | — |
| `remove_segment` | 波纹删除时间线区间 `[start_s, end_s)` | `project_name`、`start_s`、`end_s` | — |
| `set_transition` | 相邻两片段加溶解（视频+音频），总时长减少 `duration_s` | `project_name`、`from_producer_id`、`to_producer_id`、`duration_s` | `style` |
| `append_text_overlay` | 烧录字幕，`start_s`/`end_s` 是**时间轴**秒数 | `project_name`、`text`、`start_s`、`end_s` | `font_size`、`color`、`bg_color`、`halign`、`valign` |
| `apply_filter` | 给片段加滤镜：`brightness`/`crop`/`fadeInAudio`/`fadeInBrightness`/`fadeOutAudio`/`fadeOutBrightness`/`volume` | `project_name`、`producer_id`、`filter_name` | `params` |
| `get_timeline` | 返回完整时间线（全部片段+区间+滤镜+转场+字幕） | `project_name` | — |
| `render` | 用 melt 渲染导出（同步等待，最长 1 小时） | `project_name`、`output_path` | `preset`：`mp4-project`(默认，保持工程尺寸)/`mp4-1080p`/`mp4-720p`/`audio-only` |

### 秒数语义（最容易踩的坑）

- `add_clip` / `trim_clip` 的 `in_s`、`out_s`：**源文件**秒数（素材第几秒）。
- `append_text_overlay` / `remove_segment` 的 `start_s`、`end_s`：**时间线**秒数（成片第几秒）。
- `set_transition` 会让总时长**变短** `duration_s`（两段重叠）。

---

## 三、行为与失败处理

### 3.1 工具失败的两种形态（模型侧已能正确识别）

| 形态 | 触发 | 模型收到的内容 |
|------|------|----------------|
| **软失败**（`isError=false`） | 业务错误：素材不存在、工程不存在、渲染失败等 | JSON 文本 `{"error": "...", "code": "..."}`，如 `clip_not_found` / `project_not_found` / `render_failed` / `output_dir_not_found` |
| **硬失败**（`isError=true`） | 参数校验失败（如工程名含非法字符） | JSON-RPC 层错误，SDK 直接抛异常，框架转成"工具执行失败"并**不重试** |

videoAgent 的 system-prompt 已要求：拿到 `error + code` 时原样转述并给修正建议，**禁止谎称渲染成功**。

### 3.2 常见错误对照表

| 错误 | 原因 | 处理 |
|------|------|------|
| `{"error": "Clip file not found: ...", "code": "clip_not_found"}` | 素材路径不存在或无读权限 | 换绝对路径，`ls -l` 确认文件存在 |
| `{"error": "Project not found: ...", "code": "project_not_found"}` | 工程名拼错 / 还没 create | 先 `list_projects` 看真实名字 |
| `{"error": "melt binary not found: melt", "code": "render_failed"}` | 没配 `MELT_BIN`（或配了不存在的路径） | 检查数据库 `mcp_servers` 表中 `shotcut` 的 `env_json` 里 `MELT_BIN`（由迁移脚本 014 种子写入） |
| `{"error": "output_dir_not_found", "code": "render_failed"}` | 输出目录不存在 | 先 `mkdir -p` 父目录 |
| `render` 长时间无响应 | melt 渲染中（同步等待，素材越长越久） | 正常现象；上限 3600s 后报超时 |
| 启动日志 `❌ MCP [shotcut] 连接失败` | uvx 缺失 / 缓存未就绪 / Python 版本不满足 | 见第六节排查 |
| 启动日志 `⚠ MCP server [shotcut] ... 跳过启动` | yml 缺 `command` 或 `enabled: false` | 补配置；缺配置只跳过该 server，不影响应用 |

### 3.3 安全边界

- shotcut-mcp 只读写**本机文件**，工具参数由模型生成 —— 素材/输出路径务必自己把关（不要让别人诱导 Agent 渲染到敏感目录）。
- 渲染会占用 CPU 与磁盘；长素材建议先 `get_timeline` 确认时长再 `render`。
- `allowed-agents` 已收窄为 `[videoAgent]`，其他 Agent（chat/finance/image 等）**看不到**这 14 个工具。

---

## 四、文件位置速查

| 内容 | 默认位置 | 修改方式 |
|------|----------|----------|
| `.mlt` 工程文件 | `~/shotcut-mcp-projects/<name>.mlt` | yml 中 `env.SHOTCUT_MCP_WORKDIR`（**绝对路径**） |
| 渲染输出 | 由 `render` 的 `output_path` 指定 | 无需修改，父目录需存在 |
| uvx 环境缓存 | `~/.cache/uv` | 固定 |
| MCP server 进程 | uvx 子进程，随应用启停 | `POST /api/admin/mcp/servers/shotcut/disconnect` 可单独断开 |

---

## 五、前端 / 调用方接口文档

视频剪辑**没有新增任何接口**，全部复用既有对话接口：

### `POST /api/ai/chat`（multipart/form-data）

| 字段 | 必填 | 说明 |
|------|------|------|
| `description` | 是（与 query 二选一） | 自然语言剪辑指令，**必须包含素材/输出绝对路径** |
| `agent` | 否 | 传 `videoAgent` 直连；不传走意图识别 |
| `sessionId` | 否 | 多轮对话延续（如"再给刚才那个工程加个字幕"） |

响应（统一三段式，业务错误 HTTP 仍为 200）：

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "answer": "已把 a.mp4 的 2-8 秒剪出，导出到 /tmp/out/a-cut.mp4（38 KB，5.0 秒）",
    "model": "YYL 模型",
    "memorySessionId": "...",
    "tokenUsage": { "input": 1234, "output": 234, "cache": 0 }
  }
}
```

失败时 `code=4xx/5xx`、`data=null`，`message` 为可读中文原因。

### 管理接口（ADMIN 角色，调试用）

| 接口 | 作用 |
|------|------|
| `GET /api/admin/mcp/servers` | 看 `shotcut` 的 `connected`/`transportType`/`toolCount` |
| `POST /api/admin/mcp/servers/shotcut/reload` | 热重启 stdio 子进程（改 yml 后不用重启应用） |
| `POST /api/admin/mcp/servers/shotcut/disconnect` | 断开并终止 uvx 子进程 |

---

## 六、启动与排查

### 6.1 启动自检清单

1. `lsof -i :8080` 确认应用起来了；
2. 启动日志出现 `✅ MCP [shotcut] 连接成功（stdio 传输，14 个工具已注册，耗时 xxx ms）`；
3. 没看到 → 日志里找 `MCP [shotcut]`：
   - `connection failed / uvx` 开头 → uvx 不存在或缓存未就绪：先手动跑一次 `uvx --with "cryptography<50" shotcut-mcp` 预热；
   - `command` 相关 WARN → 检查 `command` 是否为绝对路径（GUI 启动的应用 PATH 不全）；
4. 工具注册确认：`GET /api/admin/mcp/servers` 中 `shotcut.toolCount == 14`。

### 6.2 本机依赖速查（2026-11-24 实测值）

| 依赖 | 路径 | 说明 |
|------|------|------|
| uvx | `/usr/local/bin/uvx` | Homebrew 0.8.17 |
| Shotcut | `/Applications/Shotcut.app`（25.08） | 提供 melt / ffmpeg / ffprobe |
| melt | `Shotcut.app/Contents/MacOS/melt` | 经 `MELT_BIN` 注入 |
| ffprobe | `Shotcut.app/Contents/MacOS/ffprobe` | 经 `FFPROBE_BIN` 注入 |

### 6.3 容器 / 服务器不可用（已知限制）

生产镜像（`eclipse-temurin:21-jre-alpine`）无 uvx/Python/Shotcut，且 Shotcut Linux 包依赖 glibc+图形库；
FunctionGraph 1024MB/60s 也撑不住渲染。因此 **shotcut 只配在 dev，生产 yml 没有该配置**，服务器上该能力自然不可用。

---

## 七、验证记录（2026-11-24 实测）

| 项目 | 结果 |
|------|------|
| stdio 握手（uvx 拉 shotcut-mcp 1.30.0） | ✅ 成功，14 个工具全部注册 |
| 全链路编辑 | ✅ create_project → add_clip×2 → set_transition(0.5s) → append_text_overlay → get_timeline 全部成功 |
| 真实渲染（直接 stdio 链路） | ✅ 3.5s 时间线 → 51043 B mp4（h264 640×360 30fps + aac），渲染 5.58s，抽帧确认字幕与转场可见 |
| 真实渲染（Java ToolFactory 链路，`McpStdioShotcutE2ETest`） | ✅ 2s 时间线 → 21851 B mp4，渲染 2.19s，`rendered_duration_s=2.005` |
| 软失败形态 | ✅ `clip_not_found` / `project_not_found` / `render_failed` 均为 `isError=false` + `{"error","code"}` JSON |
| 硬失败形态 | ✅ 工程名非法字符 → `isError=true`（参数校验） |
| 对话全链路（`POST /api/ai/chat` 实测） | ⚠️ 未实测：本机 MySQL/Redis 未运行，dev 应用无法启动；videoAgent 配置已按 yml 风格对齐并通过 YAML 解析验证 |

复跑端到端测试：

```bash
SHOTCUT_MCP_E2E=1 \
SHOTCUT_MCP_COMMAND=/usr/local/bin/uvx \
SHOTCUT_MELT_BIN=/Applications/Shotcut.app/Contents/MacOS/melt \
SHOTCUT_FFPROBE_BIN=/Applications/Shotcut.app/Contents/MacOS/ffprobe \
SHOTCUT_MCP_WORKDIR=/tmp/shotcut-e2e/projects \
SHOTCUT_E2E_CLIP=/path/to/a.mp4 \
SHOTCUT_E2E_OUT=/tmp/shotcut-e2e/out/java-e2e.mp4 \
mvn -o -pl llmai-agent test -Dtest=McpStdioShotcutE2ETest
```
