# MCP 图片类请求被误路由去「生成图片」+ 图片结果只显示链接

## 1. 错误现象

用户提问「找几张赛博朋克风格的城市图片」时，观测到两个问题：

1. **误调用出图模型（产生费用）**：请求被路由到 `imageAgent`，真的调用了 `generateImage`
   出图工具（按张计费），模型甚至回复「工具单次只能生成 1 张图片，无法一次性生成多张」。
2. **图片只显示成一串链接**：接入 `search` MCP 后，搜索返回的图片结果被模型输出为
   「图片链接：https://…」纯文本，前端 Markdown 渲染不生效，用户看不到图。

## 2. 原因分析

### 2.1 误路由（两个提示词入口都要改）

平台有两条路由链路，只改一条不生效：

| 链路 | 位置 | 问题 |
|---|---|---|
| 规划链路（主） | `AiConversationService.buildChatAgentPlanPrompt` | 原第 4 条只写「需要生成图片、改图 → imageAgent」，没有区分「搜索图片」 |
| 兜底链路 | `IntentRouter.SYSTEM_PROMPT_TEMPLATE` | 原第 9 条只写「专业领域（金融/绘图/写作/系统）→ 对应专业 Agent」 |
| Agent 清单 | `application.yml` / `application-dev.yml` 的 `llmai.agents.imageAgent.desc` | desc 里有「回答图片里有什么」，语义过宽，把图片问答/找图也吸过来 |

实测验证：改完第一条链路后，规划提示词的 `chatAgent(plan)` 输出仍是
`{"targetAgent":"imageAgent","toolHint":"generateImage"}`，确认必须同时改规划提示词。

### 2.2 图片只显示链接

`searchAgent` 的 system-prompt 原文写的是「图片、视频结果必须给可点击的原始链接」，
模型据此输出 `图片链接：https://…`。Markdown 图片语法需要 `![alt](url)`，
纯文本链接前端只会渲染成一段文字/超链接，不会显示图片。

## 3. 解决方案

1. **规划提示词**（`AiConversationService`）新增规则：
   - 第 4 条收窄为「**从零画图/生成图片/改图**（明确说 画一张、生成图片、绘制、出图、改这张图、换风格）→ imageAgent」
   - 新增第 5 条「**联网搜索**（找图片、找素材、搜视频、搜新闻、查网页、查百科）→ searchAgent」，
     并给出判据：创作（画/生成/绘制/改）→ imageAgent；检索（找/搜/查/有什么）→ searchAgent
2. **IntentRouter 兜底提示词**新增「出图 vs 搜图必须分清」规则，同样给出上述判据。
3. **imageAgent.desc 收窄**（`application.yml` + `application-dev.yml` 两份都要改，dev 的会覆盖公共配置）：
   明确只做「生成/改图」，写明「不负责搜图片/找图片/找配图素材」。
4. **searchAgent 输出格式**改为硬要求：图片必须 `![标题](直链)`、视频/新闻用 `[标题](链接)`，
   并给出正例，禁止「图片链接：https://…」。

## 4. 预防措施

1. 涉及「路由分流」的需求，必须同时检查**规划链路**与**IntentRouter 兜底链路**两个提示词入口，
   以及**各 profile 的 Agent desc**（profile 覆盖公共配置，只改一处等于没改）。
2. 新增的 MCP server 若不绑定到任何 Agent（`tools` 里没有对应 `serverName__*`），
   工具虽然连上但模型永远看不到 —— 新增后要在 Agent 的 `tools` 里显式绑定并实测一次提问。
3. 交付前用真实提问验证两类相邻意图（生成 vs 搜索）各走对 Agent，避免只看日志「连接成功」就认为可用。
4. 出图工具按张计费，任何可能把搜索类请求送进出图 Agent 的改动都必须实测确认不会误调用。

## 5. 验证记录（2026-12-11，容器 llmai-test-app）

| 提问 | 实际路由 | 结果 |
|---|---|---|
| 找两张小猫的图片 | searchAgent | ✅ 输出 `![雪地上的猫咪](https://…)` 等 Markdown 图片 |
| 搜索三张赛博朋克城市图片 | searchAgent | ✅ 3 张图均为图片语法，未调用出图模型 |
| 画一张小猫的图片 | imageAgent / generateImage | ✅ 正常出图，返回 `/api/ai/images/xxx.jpg` |
| 搜一下最近的科技新闻 | toolsAgent / dayNews | ✅ 既有行为不变 |

遗留（非本次改动引入）：`search` MCP 的 `search_videos` 返回的是网页文档而非视频播放链接，
视频类结果质量取决于第三方服务，平台侧只做转发与渲染。

---

# 追加：模型编造图片文件名导致 404 破图（blogAgent 写博客配图）

## 1. 错误现象

`app.log` / 容器日志出现：

```
WARN c.y.app.controller.AiImageController - 🚫 拒绝非法图片文件名: kitten_adult.png
WARN c.y.app.controller.AiImageController - 🚫 拒绝非法图片文件名: kitten_playful.png
WARN c.y.app.controller.AiImageController - 🚫 拒绝非法图片文件名: kitten_newborn.png
INFO ACCESS - [404] GET /api/ai/images/kitten_adult.png
```

前端表现为三张配图全是破图，用户反馈「图片好像也没有生成」。

## 2. 原因分析

**不是 `AiImageController` 的白名单写错了，白名单是对的**：

| 项 | 值 |
|---|---|
| 工具生成规则 | `img_` + `yyyyMMdd_HHmmssSSS` + `_` + `1~4位hex` + `.png/jpg/jpeg/webp` |
| 真实样例 | `img_20261211_155447735_1a26.jpg` |
| Controller 白名单 | `^img_[0-9]{8}_[0-9]{9}_[0-9a-f]{1,4}\.(png\|jpg\|jpeg\|webp)$`（与上述规则完全一致） |

真实根因是**模型没调用出图工具，自己编了语义化文件名**：

```
16:36:41  POST /api/auth/login                     ← 用户登录
16:36:49  GET  /api/chat/sessions/9f168fba/messages ← 打开历史会话
16:36:50  GET  /api/ai/images/kitten_*.png  → 404  ← 前端渲染历史消息里的图片
```

该时间段**没有任何 `generateImage` 工具调用、没有 `/api/ai/chat` 请求、没有「出图成功」日志**，
说明这三个文件名来自**历史消息里模型编造的 Markdown 图片链接**。

数据库 `ai_chat_message` 里那条博客正文（blogAgent 写的小猫成长日记）确实写着：
`![...](/api/ai/images/kitten_newborn.png)` 等三个自造地址。

`blogAgent` 的 system-prompt 只说了「用 generateImage 生成配图」「生成成功后原样带回链接」，
但**没有禁止「不调工具却写图片链接」**，模型就在写长文时顺手补了看起来合理的配图位置。

## 3. 解决方案

1. `blogAgent` system-prompt 增加硬约束（`application-dev.yml`）：
   - 图片链接只能逐字来自工具返回值，**禁止自造文件名**；
   - 没调工具就没有图，正文里一张图都不要放；
   - 没打算真出图时，不要写「配图如下」「示意图」这类占位。
2. 顺手补齐 blogAgent 的配图能力分工（同时接入 search MCP）：
   - 真实照片/实景/产品图 → `search__search_images` 搜现成图片；
   - 原创插画/概念示意图 → `generateImage` 生成。

## 4. 预防措施

1. **看到「拒绝非法文件名」先查是不是模型编造**，不要直接放宽白名单——
   白名单是防路径穿越的安全闸（`../etc/passwd`），放宽等于开洞。
2. 排查这类问题按顺序看三处日志：
   - 有没有工具调用（`工具调用开始: agent=... tool=generateImage`）
   - 有没有「出图成功」（`🖼️ 出图成功: 张数=... 文件=[...]`）
   - `file_records` 表有没有对应 `object_key`
   三者都没有，就是模型编的，与存储、权限、白名单无关。
3. 长文写作类 Agent 的提示词里，凡是「工具返回链接」的场景，都要显式禁止「不调工具却给链接」，
   否则模型会用编造填充排版需要。

## 5. 验证记录（2026-12-11，容器 llmai-test-app）

| 提问 | 实际调用 | 结果 |
|---|---|---|
| 写一篇小猫成长日记的博客，配三张图（刚出生/玩耍/成年） | `generateImage` × 3 | ✅ 三张均为合法名 `img_20261211_165233291_1868.jpg` 等，可正常访问 |
| 写一篇介绍杭州西湖的博客，配几张西湖的实景照片 | `search__search_images` | ✅ 返回 4 张真实照片直链，Markdown 图片语法 |

---

# 追加：`mvn -q package` 静默失败导致"改动不生效"的排查陷阱

## 1. 错误现象

改完代码 → `mvn -q -DskipTests package` 看似成功 → 部署容器 → **新功能完全不生效**。
表现极具迷惑性：

- 给 record 字段加的 `@JsonIgnore` "不起作用"，响应里字段照样出现
- 怀疑 Jackson 配置冲突、序列化器被覆盖、classpath 有旧 jar……
  方向全是错的，连续改了三轮才发现问题根本不在代码

## 2. 原因分析

项目 `pom.xml` 配了 **fmt-maven-plugin**（Google Java Format，绑定在 `process-sources` 阶段，早于编译）：

```xml
<plugin>
  <groupId>com.spotify.fmt</groupId>
  <artifactId>fmt-maven-plugin</artifactId>
  <version>2.23</version>
  <executions><execution><goals><goal>format</goal></goals></execution></executions>
</plugin>
```

它会在编译前**语法解析并格式化所有 Java 源文件**。当某处有语法错误（本次是少一个右括号），
它抛 `FormatterException` 直接中断构建，**根本走不到 compile 与 package**。

叠加 `-q`（quiet）后：

```
mvn -q package
  → fmt 抛异常，构建失败
  → -q 抑制了大量输出，ERROR 行又被 grep 管道过滤
  → 命令返回，shell 里的 echo "package ok" 照样执行
  → 操作者看到 "package ok"，以为成功
  → 实际 app/target/*.jar 还是上一次成功构建的产物（时间戳是旧的）
  → docker 部署旧 jar，新代码从未生效
```

**关键判据**：`-q` 模式下 Maven 失败时**不会打印 BUILD FAILURE**，
所以「没看到 BUILD FAILURE」不等于「构建成功」。

## 3. 解决方案

1. **不要用 `mvn -q package` 做部署前的构建**。改用：
   ```bash
   mvn -o -DskipTests -pl app -am package 2>&1 | tail -5
   ```
   必须看到 `[INFO] BUILD SUCCESS` 才算成功。
2. **部署前核对 jar 时间戳**，这是最可靠的一招：
   ```bash
   stat -f '%Sm' app/target/llmai-app-1.0-SNAPSHOT.jar   # macOS
   date '+%Y-%m-%d %H:%M:%S'
   ```
   jar 时间早于你的改动时间 → 构建根本没成功，别往下走。
3. 构建失败时**去掉 `-q` 重跑**，看完整错误：
   ```bash
   mvn -o -DskipTests -pl app -am package 2>&1 | grep -E '错误: |ERROR'
   ```
4. fmt 插件报语法错误的典型输出（用它定位文件与行号）：
   ```
   [error] Failed to format file '.../ChatTaskService.java'.
   com.google.googlejavaformat.java.FormatterException: 161:107: error: 需要')'或','
   ```

## 4. 预防措施

1. 「新代码不生效」类问题，**先验证产物时间戳，再怀疑代码逻辑**。
   本次绕远路的根源就是跳过了这一步，直接在 Jackson 配置上找原因。
2. fmt 插件用的是 `format` 而非 `check`，它会**静默重写源文件**：
   - 手写代码可能被重排（参数换行、import 顺序），导致后续基于文本的精确替换匹配失败；
   - 用 `read` 看到的行号与内容，在跑过一次构建后可能已经变了，改之前要重新读。
3. 提交前跑一次 `mvn -o -DskipTests package`（不带 `-q`）确认 BUILD SUCCESS，
   比事后排查便宜得多。
