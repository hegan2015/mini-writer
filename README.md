# MiniWriter

Java 网页版写作 Agent（mini-agent v3 风格）：工具 + Skill 三层渐进式披露 + memory.md 长期记忆 + 双层循环 + 阶段闸门 + 全量轨迹。

- 版本定位：**v1 = 单 Agent**；v2 规划多 Agent（主从式审校子 Agent）
- 设计文档：[docs/01-功能说明.md](docs/01-功能说明.md) · [docs/02-架构设计.md](docs/02-架构设计.md) · [docs/03-详细设计.md](docs/03-详细设计.md)

## 运行

要求：JDK 17+（无需安装 Maven，自带 Wrapper）。端口 **8081**（避开 payment-pro 的 8080）。

```bash
# Key 放 .apikey（chmod 600，已 gitignore）或环境变量 DEEPSEEK_API_KEY
./run.sh          # 编译 + 启动（ops-pro 纳管入口）
./stop.sh         # 优雅停止，产物与记忆保留在 workspace/
```

打开 http://localhost:8081

## 运维（ops-pro 纳管）

已注册进 [ops-pro](../ops-pro/README.md) 运维控制台（http://127.0.0.1:8098），作为第 7 个被管应用「写作 Agent」：
应用管理页可一键启停、日志中心实时 tail `logs/`、操作写审计。启停经 `run.sh`/`stop.sh`，端口探测判活，不侵入应用代码。

## 目录

```
skills/      写作规范（公众号/小红书/长文），新增文体=加文件夹
workspace/   运行时生成：产物 .md、memory.md、session.jsonl、trace.jsonl
docs/        功能/架构/详细设计文档
```

## 安全

- API Key 只存后端环境变量
- 文件工具路径锁死 workspace/skills，无命令执行能力
- 仅本机单用户使用，无鉴权，勿暴露公网