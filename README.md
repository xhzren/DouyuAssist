# DouyuAssist · 斗鱼直播助手

把斗鱼网页版直播间装进一个**可远程控制的网页控制台**（或安卓 App）：扫码登录后，可以预览直播间页面、按书本/固定文本自动发送弹幕、多个直播间同时发送。

> ⚠️ 非官方工具，与斗鱼官方无关；仅供学习交流。自动发弹幕可能违反平台用户协议，请低频、少量使用，账号风险自担。

## 功能

- **扫码登录**：二维码显示在网页里，用斗鱼 App 扫码，登录成功自动关闭；Cookie 存在服务器上，重启不用重新扫。
- **预览**：定时截取直播间页面；画面开关（关掉后不加载直播视频流，省流量 / 省内存）。
- **任务**：三种类型
  - 固定文本：每轮发送同一句（可多个直播间）；
  - 自定义 JS：在直播间页面执行一段 JS；
  - 小说：按导入的书、按进度逐句发送。
- **小说**：导入 TXT（自动识别 UTF-8 / UTF-16 / GB18030，去 BOM、合并空白）、可调切句规则（最少/最多字数、断句标点、保留标点、跳过章节标题）、章节识别、进度条、试发、跳到第 N 句、重切尽量保留进度。
- **多直播间同时发送**：一个任务可填多个直播间号（逗号或空格分隔），每轮把同一句同时发到所有直播间，共用任务进度与统计。每个直播间独立确认、重试、冷却、断线重连；连续失败 3 轮自动停用该直播间，其余继续；全部失败时任务受阻，点「继续」恢复重试。
- **发送确认**：发送后检查弹幕列表里是否真的出现这句话（确认时间 = 发送间隔），可关闭（不确认则按间隔直接发下一句，避免重复）。
- **稳定性处理**：
  - 页面聊天模块水合（React 事件就绪）前等待，不急着点；
  - 按钮灰色时读取页面状态，区分冷却、禁言、未登录、断线、粉丝限定等原因；
  - 冷却状态卡在 1 秒时自动复位；
  - 页面出现「点击重新连接弹幕」时自动点击并重试；
  - 新打开的直播间先预热 25 秒再发第一句（刚加载时弹幕连接未就绪，立即发送容易被吞）；
  - 页面无响应 15 秒超时后自动重载该直播间（最多 2 次），超时不再卡在「发送中」。
- **通用**：间隔 / 抖动 % / 每小时上限 / 结束条件（全书完成、发 N 句、一直轮）/ 起始位置（当前进度或从头）/ 确认发送开关；日志、备份导出与导入。
- **安卓 App（旧版）**：同样的功能在安卓本地跑（WebView + 前台服务保活），见 [android/README.md](android/README.md)。

## 目录结构

```
.
├── server/                 服务器网页版（Node.js + Playwright 无头 Chromium）
│   ├── src/
│   │   ├── server.js       HTTP API + 静态文件（默认端口 8899）
│   │   ├── engine.js       Playwright 无头 Chromium：登录、预览、发送、确认
│   │   ├── session.js      任务状态机：节奏、抖动、上限、重试、多直播间轮次
│   │   ├── chunker.js      小说切句（与安卓版结果一致）
│   │   ├── store.js        tasks.json / novels.json / 小说文本与切句索引
│   │   └── helpers.js      注入到斗鱼页面的 JS 助手（发送 / 状态 / 匹配）
│   ├── public/             网页控制台（index.html + app.js，无构建依赖）
│   └── deploy/douyuassist.service   systemd 单元示例
└── android/                安卓 App v3.4（Java + WebView，旧版）
```

## 快速开始（服务器网页版）

### 环境

- Node.js ≥ 18（验证环境：20.18）
- Chromium（无头运行，需要 `--no-sandbox`），如 Debian/Ubuntu：`apt-get install -y chromium`；CentOS 系可用 `chromium-browser`
- 中文字体（截图 / 页面渲染需要），如 `google-noto-sans-cjk-ttc-fonts`
- 依赖：`cd server && npm install`（只有 `playwright-core`）

### 启动

```bash
cd server
npm install
PORT=8899 DATA_DIR=./data APP_PASSWORD=换成你的密码 npm start
```

- 第一次启动如果没有给 `APP_PASSWORD`、`data/config.json` 里也没有 password，会自动生成一个随机密码，打印在日志里并写入 `data/config.json`。
- 浏览器打开 `http://<服务器IP>:8899` → 输入访问密码 → 点「扫码登录」→ 用斗鱼 App 扫码 → 登录成功后自动关闭。
- 登录 Cookie 保存在 `data/storage.json`，重启服务无需重新登录；点「退出登录」会清除服务器上的 Cookie。

### 环境变量

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `PORT` | `8899` | 监听端口（`0.0.0.0`） |
| `DATA_DIR` | `./data` | 数据目录 |
| `APP_PASSWORD` | 自动生成 | 网页访问密码 |
| `CHROME_PATH` | `/usr/bin/chromium-browser` | Chromium 可执行文件 |

### 用 systemd 常驻

```bash
# 假设代码放在 /opt/douyuassist
cp server/deploy/douyuassist.service /etc/systemd/system/douyuassist.service
# 按需修改 WorkingDirectory / ExecStart / Environment
systemctl daemon-reload && systemctl enable --now douyuassist
journalctl -u douyuassist -f
```

`deploy/douyuassist.service` 里默认 `WorkingDirectory=/root/douyuassist`、`PORT=8899`，`Restart=always`、`TimeoutStopSec=15`。

## 使用说明

| 页签 | 内容 |
| --- | --- |
| 首页 | 登录状态、扫码登录 / 退出登录、打开直播间、任务概览、最近日志 |
| 预览 | 直播间页面截图；画面开/关 |
| 任务 | 任务列表（启动 / 暂停 / 继续 / 停止 / 编辑 / 删除）、新建任务 |
| 小说 | 导入、切句规则、绑定房间、发送设置、试发、跳转、进度 |
| 我的 | 日志、备份导出 / 导入、说明 |

### 任务参数

| 字段 | 说明 |
| --- | --- |
| `type` | `text` 固定文本 / `js` 自定义 JS / `novel` 按小说 |
| `payload` | 固定文本内容或 JS 代码 |
| `novelIds` | 小说任务要发的书（按顺序） |
| `rooms` | 多个直播间号（逗号或空格分隔，如 `2561707, 9999`）；小说留空时用各自绑定的房间 |
| `intervalSec` | 发送间隔秒（最小 5） |
| `jitterPct` | 间隔随机抖动 ±%（0–90） |
| `hourlyCap` | 每小时上限（0 = 不限） |
| `endCondition` | `book` 全书完成 / `count` 发 N 句 / `loop` 一直轮 |
| `count` | `count` 条件的句数 |
| `startMode` | `progress` 当前进度 / `start` 从头开始 |
| `confirmSend` | 是否确认弹幕列表出现该句（确认时间 = 发送间隔） |

### 多直播间规则

- 每轮把同一句同时发到所有可用直播间；**至少 1 个直播间成功**这一轮就算成功、进度 +1。
- 某个直播间单独重试、确认、冷却、断线重连；连续失败 3 轮 → 该直播间停用，其余继续；全部失败 → 任务受阻，点「继续」恢复。
- 任务概览里每个直播间都有自己的状态、已发 / 失败数。
- 建议别放特别大的直播间（如 9999 这种超热门房间）：页面很重，在 2G 内存的小服务器上容易卡死（会自动重载 2 次后判失败）。

### 发送机制（为什么能「确认发送」）

1. 页面加载后注入 `helpers.js`：`__dshSend(text)` 找到 `.ChatSend-txt`（输入框）和 `.ChatSend-button`（发送按钮），先检查 React 事件处理器是否就绪（未就绪返回 `notready` 稍后重试）；按钮灰色时读取页面状态（冷却 / 禁言 / 未登录 / 断线 / 粉丝限定等），必要时点 `a.js-danmu-reconnect` 重连或复位卡住的冷却；然后写内容并点击。
2. 点击后用 `__dshMatch(text)` 统计弹幕列表（`.Barrage-list li`）中该文本的出现次数，与点击前的基线比较；出现即确认成功。
3. 确认窗口内没出现 → 记为「未确认」，默认按成功计（不会重复发）；关闭确认则点击后立刻进入下一轮。
4. 新加载 / 重载的直播间页面先预热 25 秒再发第一句。

## HTTP API（服务器网页版）

除 `/api/login`、`/api/auth` 之外都需要登录 cookie：`POST /api/login`，body `{"password":"..."}`，成功返回 `Set-Cookie: auth=...`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/login` | 登录控制台（设置 cookie） |
| GET/POST | `/api/auth` | 查询是否已登录 / 用密码换 cookie |
| GET | `/api/overview` | 登录状态、当前 URL、画面开关、会话快照、端口 |
| POST | `/api/qr` | 取得登录二维码（返回 dataURL） |
| POST | `/api/qr/refresh` | 刷新二维码 |
| GET | `/api/preview.jpg?room=房间号` | 直播间页面截图（jpeg） |
| POST | `/api/media` | `{"enabled":true/false}` 开关直播视频流加载 |
| POST | `/api/room` | `{"room":"2561707"}` 在主页面打开直播间 |
| POST | `/api/js` | `{"code":"..."}` 在主页面执行 JS |
| GET/POST | `/api/tasks` | 任务列表 / 新建任务 |
| PUT/DELETE | `/api/tasks/:id` | 修改 / 删除任务 |
| POST | `/api/tasks/:id/start` | 启动任务 |
| GET | `/api/session` | 当前会话快照（含各直播间状态） |
| POST | `/api/session/pause` / `resume` / `stop` | 暂停 / 继续 / 停止 |
| POST | `/api/logout` | 退出斗鱼登录（清除 Cookie） |
| GET | `/api/novels` | 小说列表 |
| POST | `/api/novels/import` | 导入 TXT（body 为原文，`X-Filename` 头为文件名） |
| GET/PUT/DELETE | `/api/novels/:id` | 详情 / 修改（切句规则、绑定房间、发送设置）/ 删除 |
| POST | `/api/novels/:id/progress` / `reset` / `start` / `try` | 跳转 / 重置 / 开始发送 / 试发 |
| GET | `/api/novels/:id/preview?from=&n=` | 切句预览 |
| GET/POST | `/api/logs` / `/api/logs/clear` | 日志（`?since=` 增量）/ 清空日志 |
| GET/POST | `/api/backup` / `/api/restore` | 备份导出 / 导入 |

## 数据目录

```
data/
├── config.json     访问密码
├── storage.json    斗鱼登录 Cookie（Playwright storageState，含 acf_auth 等，勿泄露）
├── tasks.json      任务
├── novels.json     小说元数据
└── novels/         小说原文 + 切句索引（<id>.txt / <id>.idx）
```

## 安全建议

- 仓库不包含任何 Cookie、密码、密钥；首次启动会自动生成访问密码。
- 服务默认监听 `0.0.0.0:8899`、只有密码保护。建议用云安全组 / 防火墙限制来源 IP，或放到 HTTPS 反向代理后面。
- `data/`（特别是 `storage.json`）包含登录态，请不要提交到任何仓库或分享。

## 安卓 App（旧版）

`android/` 里是 v3.4 的安卓客户端（Java + WebView + 前台服务保活），功能和服务器版基本对齐，但只在本机运行。构建方式和详细说明见 [android/README.md](android/README.md)。

## 免责声明

- 本项目为非官方辅助工具，与斗鱼官方无关，仅供技术学习与个人研究使用。
- 使用本工具自动发送弹幕可能违反斗鱼平台规则，可能导致账号受限等后果，风险由使用者自行承担。
- 请低频、少量使用；不要用于刷屏、广告或任何违规内容。
