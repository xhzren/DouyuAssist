# 斗鱼助手 · 服务器网页版

在服务器上用无头 Chromium 跑斗鱼网页版：登录、预览、任务、小说全部在网页里控制，不再依赖手机 App。

> 完整说明、使用方法和 API 见仓库根目录的 [README.md](../README.md)。

## 快速开始

```bash
# 依赖：Node.js ≥ 18、Chromium（无头，需 --no-sandbox）、中文字体
npm install
PORT=8899 DATA_DIR=./data APP_PASSWORD=你的访问密码 npm start
```

- 访问 `http://<服务器IP>:8899`，输入访问密码（`APP_PASSWORD` 或首次启动自动生成、打印在日志里的那个）。
- 首次使用点「扫码登录」，用斗鱼 App 扫码，成功后自动关闭。

## 环境变量

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `PORT` | `8899` | 监听端口（0.0.0.0） |
| `DATA_DIR` | `./data` | 数据目录 |
| `APP_PASSWORD` | 自动生成 | 网页访问密码 |
| `CHROME_PATH` | 自动查找 | 也可以指定 Chromium 可执行文件 |

## 粉丝弹幕颜色

第一次发送或试发前，程序通过输入框所在的「粉丝弹幕」图标尝试选择蓝色。蓝色锁定、入口不可用或选择未生效时，保留页面当前颜色并继续。日志会记录选色结果。每个房间单独检查，页面重载后重新判断。

## 小说切句

在小说详情点击「保存并重新切句」即可更新旧书，即使规则未修改也会重建索引。超长时，优先在字数上限内的最后一个断句标点处切开，允许短于最少字数。关闭「保留标点」后，先按原文切句，再把标点替换为空格并合并相邻空格。重切后请核对下一句。

## 目录

- `src/server.js` — HTTP API + 静态文件（默认端口 8899）
- `src/engine.js` — Playwright 无头 Chromium（登录、预览、发送、确认）
- `src/monitor.js` — 登录轮询、浏览器故障检测与退避恢复
- `src/session.js` — 任务状态机（节奏、抖动、上限、重试、多直播间轮次）
- `src/chunker.js` — 小说切句（从安卓版 Java 移植，结果一致）
- `src/store.js` — tasks.json / novels.json / novels/<id>.txt / <id>.idx 存储
- `src/helpers.js` — 注入页面的 JS 助手
- `public/index.html`、`public/app.js` — 网页控制台
- `deploy/douyuassist.service` — systemd 单元示例

## 从网页重启

在「我的 → 服务管理」点「重启服务」。确认后当前任务和试发会停止，网页自动重新连接。已保存的进度和登录文件保留，内存日志会清空。重启后请核对下一句，手动启动需要的任务。

使用原有的 `npm start`、`node src/server.js` 或示例 systemd 单元即可。入口进程只负责管理网页子进程。重启时等原子进程退出再启动新进程，无需授予网页系统管理权限。现有安装首次升级仍需按原部署方式重新启动。网页服务已无法连接时请使用下方的 systemd 命令。

## systemd 部署

```bash
cp deploy/douyuassist.service /etc/systemd/system/douyuassist.service
# 按需改 WorkingDirectory / ExecStart / Environment
systemctl daemon-reload && systemctl enable --now douyuassist
journalctl -u douyuassist -f
```

常用命令：`systemctl status douyuassist`、`systemctl restart douyuassist`。

## 注意

- 非官方辅助工具，与斗鱼官方无关，仅供学习交流。
- 登录 Cookie 只保存在服务器 `data/storage.json`，重启不用重新扫码；请勿泄露 `data/`。
- 页面打开后先预热 25 秒。点击前检查页面响应，超时可重载。
- 开启确认后，先检查列表回显。等完整个间隔仍无匹配时，若本次填入文字的原输入框已清空且连接正常、没有发言限制或待处理提示，标记为未确认并继续。未确认会计入进度和上限，无法保证送达。
- 各房间均未匹配且不满足继续条件时，点击结果未知会暂停任务并保留进度。请先核对当前句，避免重复。
- 特别大的直播间（如超热门房间）页面很重，小内存服务器上可能卡死而被判失败，建议使用普通房间。
