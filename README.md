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
- **粉丝弹幕默认选蓝色**，网页和安卓在房间的首次发送或试发前检查一次。入口缺失、颜色锁定或无法确认时沿用当前颜色，不选择其他颜色，不开通权益。可在日志中查看「粉丝弹幕」记录。
- **发送确认**：检查列表回显和页面状态。没有回显时，若原输入框已清空且聊天状态正常，标为未确认并继续。
- **稳定性处理**：
  - 页面聊天模块水合（React 事件就绪）前等待，不急着点；
  - 按钮灰色时读取页面状态，区分冷却、禁言、未登录、断线、粉丝限定等原因；
  - 冷却期间等待页面恢复，不改写页面的冷却计时；
  - 页面出现「点击重新连接弹幕」时自动点击并重试；
  - 新打开的直播间先预热 25 秒再发第一句（刚加载时弹幕连接未就绪，立即发送容易被吞）；
  - 点击前检查页面响应，超时可重建房间页。点击后结果未知则保留进度，等待人工核对。
- **通用**：间隔 / 抖动 % / 每小时上限 / 结束条件（全书完成、发 N 句、一直轮）/ 起始位置（当前进度或从头）/ 确认发送开关；日志、备份导出与导入。
- **安卓 App（本机版）**：同样的功能在安卓本地跑（WebView + 前台服务保活），见 [android/README.md](android/README.md)。

## 目录结构

```
.
├── server/                 服务器网页版（Node.js + Playwright 无头 Chromium）
│   ├── src/
│   │   ├── server.js       HTTP API + 静态文件（默认端口 8899）
│   │   ├── engine.js       Playwright 无头 Chromium：登录、预览、发送、确认
│   │   ├── monitor.js     浏览器状态、登录轮询与断开恢复
│   │   ├── session.js      任务状态机：节奏、抖动、上限、重试、多直播间轮次
│   │   ├── chunker.js      小说切句（与安卓版结果一致）
│   │   ├── store.js        tasks.json / novels.json / 小说文本与切句索引
│   │   └── helpers.js      注入到斗鱼页面的 JS 助手（发送 / 状态 / 匹配）
│   ├── public/             网页控制台（index.html + app.js，无构建依赖）
│   └── deploy/douyuassist.service   systemd 单元示例
└── android/                安卓 App v3.5（Java + WebView，本机版）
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
| `CHROME_PATH` | 自动查找 | 优先使用系统 chromium-browser、chromium，再使用 Playwright 默认路径 |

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
| 我的 | 重启服务、日志、备份导出 / 导入、说明 |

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
| `confirmSend` | 是否检查列表回显和页面状态，检查时长为本轮发送间隔，至少 5 秒 |

### 小说切句

- 每段以原文字符数为准，标点也占一字。超过上限时，优先在上限内最后一个「断句标点」后切开。紧随其后的右引号等能放下时保留在本段。最少字数是合并短行的参考值，不会为了凑字数拆开下一句。
- 最多字数只限制上限。上一段短于最少字数，且能放下下一整行和一个空格时，才会跨普通换行合并。想在 40 字内尽量合并完整短行，可以把最少、最多都设为 40。章节边界或放不下下一整行时，仍会出现短段。
- 「断句标点」只决定哪里可以断句，留空则按长度和换行切。关闭「保留标点」后，先按原文切分，再将 Unicode 标点和自定义断句符替换为空格，合并连续空格，去掉首尾空格，跳过空段。原文不变。
- 旧书需要在停止任务后打开小说详情，网页点「保存并重新切句」，安卓点「保存并重切」。规则不变也可重切。进度按原文位置映射到新段，已完成的书保持完成。分段变化可能让下一段包含少量已处理的文字，请先核对预览。

### 多直播间规则

- 每轮把同一句同时发到所有可用直播间。至少有一个房间匹配列表或满足下方的继续条件，进度就前进一句。
- 某个直播间单独重试、确认、冷却、断线重连；连续失败 3 轮 → 该直播间停用，其余继续；全部失败 → 任务受阻，点「继续」恢复。
- 任务概览里每个直播间都有自己的状态、已处理、未确认和失败数。
- 建议别放特别大的直播间（如 9999 这种超热门房间）：页面很重，在 2G 内存的小服务器上容易卡死（会自动重载 2 次后判失败）。

### 从网页重启服务

在「我的 → 服务管理」点「重启服务」并确认。斗鱼助手会停止当前任务和试发，关闭 Chromium，重新启动网页服务和浏览器。控制台会自动重连。已保存的任务、小说、进度和登录文件会保留，内存日志会清空。重启后不会自动发送，请核对进度后再启动任务。整个网页服务都无法连接时，仍需在服务器上重启。

### 长时间运行与故障恢复

- 网页控制台独立于 Chromium 启动。浏览器暂不可用时，首页显示恢复状态，任务、日志和进度仍可查看。浏览器断开后会退避重启，最长等待 60 秒。被中断的任务需核对后手动继续。
- 新打开的房间页预热 25 秒，点击前先检查页面是否响应。页面检查超过 8 秒可重新打开，单轮最多 2 次。加载和预热时间不占用下一次发送的间隔。
- 开启确认时，在确认窗口内观察新增弹幕和匹配数量的变化。弹幕列表会滚动，其他人也可能发送同样的文字，所以列表匹配只能作为页面上的信号，无法证明平台最终投递。
- 如果等完整个间隔仍无匹配，只有本次填入文字的原输入框已清空、聊天连接正常且没有发言限制或待处理提示时，才按「未确认」继续。未确认会推进进度并计入上限，平台可能并未投递。轮次只在没有任何房间匹配时计为未确认，各房间单独统计。
- 如果所有房间都没有继续的依据且有结果未知，任务暂停，不自动重发或跳过。先检查直播间和当前进度，必要时在小说详情中跳转到下一句，再点「继续」。关闭确认后仅以页面点击为准。
- 编辑任务保留原 ID，新设置下次启动生效。任务使用中的小说需先停止任务再重切、删除、重置或导入备份。进度和索引按文件原子替换，读写异常会阻止下一轮。
- 服务器版适合长时间运行。安卓端仍支持本机执行，后台网络和 WebView 受设备电源管理影响。不要在两端同时启动同一任务。

### 验证

在仓库根目录运行以下命令。模拟测试不连接斗鱼，也不需要登录信息。

```bash
(cd server && npm test)
python3 android/test/session_test.py
python3 android/test/chunker_test.py
# 安装 Playwright 依赖和 Chromium 后，可选执行本地页面集成测试
(cd server && node test/browser-smoke.js)
```

排查卡顿时记录两次成功间隔、受阻时的房间状态、首页页面数和故障前后约 20 行日志。安卓端同时记录是否锁屏、前台服务通知是否存在和恢复前台后的状态。请先删除日志中的个人信息，勿提供密码、Cookie 或登录状态文件。

## HTTP API（服务器网页版）

除 `/api/login`、`/api/auth` 之外都需要登录 cookie：`POST /api/login`，body `{"password":"..."}`，成功返回 `Set-Cookie: auth=...`。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/login` | 登录控制台（设置 cookie） |
| GET/POST | `/api/auth` | 查询是否已登录 / 用密码换 cookie |
| GET | `/api/overview` | 登录状态、URL、画面、会话、端口、`instanceId`、`canRestart`、`trialActive` |
| POST | `/api/service/restart` | 以 `X-DouyuAssist-Restart` 传入当前 `instanceId`。有活动任务或试发时，确认停止后再传 `X-Stop-Active: yes`。返回 202 表示已受理，实例 ID 变化后才算重新连接。 |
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

## 安卓 App（本机版）

`android/` 里是 v3.5 的安卓客户端（Java + WebView + 前台服务保活），功能和服务器版基本对齐，但只在本机运行。构建方式和详细说明见 [android/README.md](android/README.md)。

## 免责声明

- 本项目为非官方辅助工具，与斗鱼官方无关，仅供技术学习与个人研究使用。
- 使用本工具自动发送弹幕可能违反斗鱼平台规则，可能导致账号受限等后果，风险由使用者自行承担。
- 请低频、少量使用；不要用于刷屏、广告或任何违规内容。
