# SimpMC-Punish

SimpMC-Punish 是面向 Minecraft 服务器的处罚管理插件，作者为 GPT5.5、Minecraft0122、SimpMC。

> **当前分支：`feature/1.8-compat`（版本 `3.5.0-legacy.1`）**
>
> 本分支把后端插件移植到 **Spigot 1.8.8（PandaSpigot）**，运行环境为 Java 21+（已在 Java 25 验证）。
> 与 `main` 的 Paper/Folia 版本相比：不再支持 Paper/Folia 调度与 Adventure 富文本，所有消息使用 legacy `§` 颜色字符串；断连提示改用 `messages.yml` 中的文本模板。
> Velocity 组件不受影响，仍与 `main` 的 `3.4.0` 共用同一套共享 MySQL 表结构。

本仓库包含两个运行组件：

- Spigot 1.8.8（PandaSpigot）插件：负责处罚写入、管理命令、历史记录、菜单界面和数据库。
- Velocity 插件：只读共享 MySQL，负责全网封禁同步、后端 kick 处理和内嵌管理网页。

## 查看封禁列表

拥有 `simpmc-punish.banlist` 权限的管理员可以查看当前仍在生效的玩家及 IP 封禁：

```text
/banlist [页码] [type:BAN,TEMPBAN,BANIP,TEMPBANIP] [order:newest|oldest]
```

每页显示 10 条记录，包括封禁类型、执行者、原因、封禁时间和剩余时间。`type:` 与 `order:` 过滤参数可省略、可换序；非法值会直接提示参数错误，不会执行查询。

## 部署组件

每个 Spigot 1.8.8（PandaSpigot）后端服务器都需要安装 `SimpMC-Punish-<版本号>.jar`。后端插件的配置、消息文件和默认 SQLite 数据文件保存在：

```text
plugins/SimpMC-Punish/
```

数据库文件名固定为 `data`（无扩展名），不提供 SQLite 文件名配置，也**不再自动迁移旧版本数据库**。如果插件目录里检测到旧的 `punishments.db`，控制台会提示但不会导入其中的数据；需要保留旧记录时请先手动迁移到新结构（列与索引定义见 `database/Schema`、`database/SqlDialect`），或在确认无需保留后删除旧文件。数据库结构与插件版本不匹配时，插件会带着明确错误停用，而不是使用不可靠的数据。

新配置默认使用 SQLite；已有配置显式选择 `mysql` 时保持不变，也不会自动将 MySQL 数据导入 SQLite。`data-wal` 和 `data-shm` 是 SQLite 运行期间可能生成的辅助文件，请勿手动删除。

启用 Velocity 全网同步时，必须让所有 1.8 后端和 Velocity 组件连接同一个 MySQL 数据库；Velocity 组件只读该数据库，不会写入处罚记录。Velocity 只安装一份：

```text
plugins/SimpMC-Punish-Velocity-<版本号>.jar
```

放入 Velocity 的 `plugins/` 目录即可。网页、网页接口和数据库查询都由这份 Velocity JAR 提供，不再存在单独的 Web JAR 或 Web 进程。

新安装默认使用 Minecraft 原版可翻译封禁组件，与 Essentials/Bukkit 原生封禁一致。Velocity 插件同时会输出带颜色标签的 Essentials 风格处罚审计日志，例如：

```text
[SimpMC-Punish] [拒绝登录] 玩家: Steve | 类型: 临时封禁 | 执行者: Admin | 原因: spam | 剩余: 59分钟
```

这是插件生成的可读控制台审计日志，与玩家断开页面分开处理；玩家客户端仍会按自身语言显示实际的封禁原因和到期时间。永久玩家封禁和踢出只包含 `multiplayer.disconnect.banned.reason`，踢出不会追加到期翻译键。

封禁和踢出始终使用 Minecraft 原版可翻译组件，不再提供切换到自定义断开页面的配置项。旧配置中的 `behavior.vanilla-ban-components` 和自定义封禁页字段会被忽略。

处罚执行广播只发送给拥有 `notifications.permission`（默认 `simpmc-punish.staff`）的在线玩家和控制台，避免向普通玩家泄露处罚原因、IP 与执行者。被禁言的玩家尝试发言时，会收到发言被禁止的提示，并看到禁言原因和剩余时间。

插件支持 `/warn <玩家> [原因]`、`/tempwarn <玩家> <时长> [原因]` 和 `/warnings <玩家>` 管理警告记录。警告会进入处罚历史，并按上述通知权限广播给管理团队。

插件支持配置按处罚次数递进的自定义命令。例如在 `config.yml` 中启用下面的配置后，第一次执行 `/punish1 Steve 原因` 会踢出玩家，第二次会临时封禁 1 小时，第三次及以后会永久封禁：

```yaml
escalation:
  commands:
    punish1:
      enabled: true
      permission: "simpmc-punish.escalation.punish1"
      steps:
        1: "kick"
        2: "tempban 1h"
        3: "ban"
```

`steps` 前面的数字就是执行该自定义命令的次数，从 `1` 开始；超过最后一档后继续使用最后一档。步骤内容只需写要替换的指令前缀，玩家和原因会自动继承，例如第 2 次会将 `/punish1 Steve 原因` 转换为 `tempban 1h Steve 原因`。也可以使用 `kick {player} {reason}` 或 `kick <player> <reason>` 这种完整写法。每个自定义命令的次数单独保存在处罚数据库中，不依赖内存。支持 `kick`、`ban`、`tempban`、`mute`、`tempmute`、`warn` 和 `tempwarn`。修改配置后执行 `/simpunish 重载` 即可重新注册命令。

启用多个 1.8 后端时，禁言缓存默认每 5 秒重新同步一次共享数据库，因此在一个后端解除禁言后，其他后端通常会在 5 秒内同步解除状态。缓存未命中时，聊天监听器也会回查共享数据库。可通过 `cache.mute-expiry-seconds` 和 `cache.mute-check-timeout-ms` 调整同步周期与查询等待时间。

如果数据库连接失败，后端插件会记录初始化原因并自动停用，不会继续注册封禁登录检查，也不会为每次玩家登录重复打印“数据库尚未初始化”。修正数据库地址、端口、库名、账号或密码后重启服务器即可。

运行期如果数据库暂时不可用或查询超时，默认 **拒绝登录并拦截发言**，避免数据库故障等同于“全网解封”。可以通过 `behavior.deny-login-on-database-error` 和 `behavior.block-chat-on-database-error` 改回放行（不推荐）。

## 权限与通知

- `simpmc-punish.bypass`：拥有该权限（或 OP）的玩家不会被新的封禁、禁言或踢出生效，登录与聊天检查也会跳过。
- `simpmc-punish.staff`：接收处罚执行广播（默认 `notifications.permission`）。
- 各处罚类型仍使用独立权限节点（如 `simpmc-punish.ban`、`simpmc-punish.banip`），历史记录使用 `simpmc-punish.history`，管理命令使用 `simpmc-punish.admin`。

菜单中的材质与时长预设现在都读取配置：`messages.yml` 的 `gui.*.items.*.material` 与 `config.yml` 的 `durations.presets`。

**封禁记录会永久保留**：临时封禁到达时长后只会被标记为失效（`active=0`），记录本身不会删除，随时可以在 `/history`、`/punishinfo` 和管理面板中查看。`history.retention-days` 只清理“管理员手动解除”超过指定天数的记录；自动过期的记录不受该设置影响。历史与详情中会显示“已过期 / 系统自动过期”，与管理员的“已移除”区分。

## 管理诊断与审计

- `/simpunish status`（`simpmc-punish.admin`）输出数据库连接池（活跃/空闲/等待连接/队列深度）、各类缓存大小与命中率、并发处罚队列、输入会话数、生效的缓存/超时/保留策略等，便于排查“为什么封禁没生效”。
- `/simpunish audit [数量]`（默认 20，最大 100）查看最近的审计记录。
- 审计日志写入 `plugins/SimpMC-Punish/audit.log`，格式为 `时间 | 执行者 | 动作 | 目标 | 详情`，覆盖处罚创建、解除封禁/禁言、清空警告、自定义处罚执行与配置重载；异步写入、队列满时丢弃并限频告警，文件超过 10MB 自动轮转为 `audit.log.1`。
- 启动时会对比内置 `config.yml` / `messages.yml`，对未知键打印警告并给出相近键建议；历史页会明确标注“最多 50 条”的记录上限。

`/simpunish reload` 会重载配置、消息、菜单图标、自定义处罚命令与聊天设置；数据库连接池大小、缓存容量与 TTL 需要完整重启才能生效（状态命令会显示当前实际值）。

## 1.8 运行说明

- **核心要求**：Spigot 1.8.8（PandaSpigot）服务端 + Java 21 或更高版本（已在 Java 25 验证）。插件字节码目标为 Java 21，不要求 Java 8。
- **文本格式**：1.8 客户端不支持 Adventure/MiniMessage 与 RGB 颜色。`messages.yml` 继续使用 `&` 颜色码；`&#rrggbb` 会被近似为最接近的 16 色之一；玩家输入的文本会被净化，不能注入颜色或格式。
- **断连提示**：1.8 无法通过 `String` 发送原版可翻译组件，封禁/禁言/踢出的断开页改为 `messages.yml` 的 `punishments.<类型>.screen`（含 `{player}`、`{staff}`、`{reason}`、`{expires}`）。旧配置缺失这些键时会自动使用内置默认值。
- **菜单材质**：`messages.yml` 可继续写 1.13+ 名称（如 `GRAY_STAINED_GLASS_PANE`、`PLAYER_HEAD`、`LIME_DYE`、`RED_WOOL`），插件会自动映射到 1.8 的 `(Material, data)`；也可直接写 1.8 原名或 `NAME:data`（如 `WOOL:14`）。无效材质会回退到内置图标并在控制台提示一次。
- **头颅显示**：使用 1.8 的 `SkullMeta#setOwner`，只有能解析到的玩家名才会显示对应皮肤，否则显示默认头颅。
- **命令框架**：使用 `acf-bukkit`；ACF 自身生成的通用提示（如参数错误）在没有中文语言包时可能显示英文，业务提示仍全部来自 `messages.yml`。
- **已知限制**：1.8 CraftBukkit 会忽略 `PlayerKickEvent#setLeaveMessage`，因此“抑制退出提示”为尽力而为；不支持 Folia；不支持 Paper 的 `api-version`（`plugin.yml` 已移除该字段）。
- **构建**：与 main 相同，`mvn package`。首次构建需要联网拉取 `spigot-api 1.8.8` 与 `acf-bukkit 0.5.1-SNAPSHOT`，之后可离线构建。

## 开发与版本

所有准备合并的变更都必须更新受影响产物的版本号和更新日志。详细规则见 [变更与版本规范](CONTRIBUTING.md)，历史记录见 [更新日志](CHANGELOG.md)。

## 构建插件

```bash
mvn package
```

插件 JAR 输出位置：

```text
target/SimpMC-Punish-<版本号>.jar
```

## 构建 Velocity 组件

```bash
mvn -f simpmc-punish-velocity/pom.xml package
```

Velocity JAR 输出位置：

```text
simpmc-punish-velocity/target/SimpMC-Punish-Velocity-<版本号>.jar
```

Velocity 配置和网页

把 `SimpMC-Punish-Velocity-<版本号>.jar` 放入 Velocity 的 `plugins/` 目录。Velocity 首次启动后会生成：

```text
plugins/simpmc-punish-velocity/config.yml
plugins/simpmc-punish-velocity/messages.yml
```

Velocity 组件必须连接 1.8 后端使用的同一个 MySQL 数据库，不能读取后端的 SQLite 文件。请在 `plugins/simpmc-punish-velocity/config.yml` 中填写 `database.username` 与 `database.password`（建议使用只有 `SELECT` 权限的专用账号），留空会导致插件拒绝连接并以 fail-open 方式运行。早期版本内置的 `root`/`password` 默认值已移除。

管理网页默认只监听 `127.0.0.1:8080`，访问 `/` 即可。若需要从其他机器访问，必须同时设置 `web.auth-token`（至少 16 个字符）：面板会在启动时拒绝“非回环地址 + 空/过短令牌”的组合，并对非回环绑定打印明文 HTTP 警告。令牌只通过 `Authorization: Bearer <token>` 或 `X-SimpMC-Token` 请求头传递，**不再接受 URL 查询参数**（避免进入反向代理日志）。浏览器页面顶部的“访问令牌”输入框会把令牌保存在 `sessionStorage`。面板还提供安全响应头、按 IP 令牌桶限流（默认 20 次/秒、突发 40）、查询长度限制，并会对 401/429 做限频审计日志；`/api/health` 会真实检查数据库并在异常时返回 503。

Velocity 端支持的关键配置项：

| 配置项 | 说明 |
| --- | --- |
| `database.engine` | 仅用于面板展示；当前只支持 MySQL。 |
| `database.query-timeout-seconds` | 单条查询超时，避免慢查询拖住登录检查。 |
| `database.pool-size` | 处罚执行连接数；管理面板另有独立的 2 连接只读池。 |
| `web.auth-token` | 面板访问令牌；非回环地址必填。 |
| `web.rate-limit.requests-per-second` / `burst` | 面板限流；`requests-per-second <= 0` 关闭限流。 |
| `sync.interval-ms` | 全网封禁变更检测间隔，默认 2000ms，最小 500ms。 |
| `behavior.deny-login-on-database-error` | 数据库异常时是否拒绝登录，默认 `false`（建议生产环境评估后改为 `true`）。 |

如果还需要查看 Velocity 自身的连接日志，可以在 `velocity.toml` 中保持：

```toml
log-player-connections = true
```

修改后需要完整重启 Velocity。若设为 `false`，Velocity 会关闭自身的连接和断开日志，但不会影响插件的结构化处罚审计日志。`plugins/simpmc-punish-velocity/config.yml` 中的 `logging.punishment-actions` 控制处罚审计，`logging.denied-login-attempts` 单独控制拒绝登录日志，`logging.colored-audit` 控制 ANSI 颜色。

### 热重载与可观测接口

- `/simpmc-punish-velocity reload`（权限 `simpmc-punish-velocity.reload`）会重载配置、消息与审计设置，并在 `web.*` 变化时重建管理面板；`database.*` 与同步间隔仍需重启代理。
- 管理面板新增只读接口（均受 `web.auth-token` 与限流保护）：
  - `GET /api/punishments/recent?limit=&beforeId=`：按主键倒序的 keyset 分页；
  - `GET /api/punishments/search?query=&ip=&status=active|expired|removed&type=BAN,TEMPBAN&limit=&beforeId=`：过滤查询；
  - `GET /api/export?format=csv&status=&type=&query=&ip=`：CSV 导出（最多 5000 行，UTF-8 BOM 便于 Excel 打开）；
  - `GET /api/metrics`：Prometheus 文本指标（登录检查/拒绝、数据库错误、封禁快照大小与刷新耗时、面板请求计数）。
- 面板网页支持上一页/下一页、状态与类型过滤、CSV 导出；`app.js` / `styles.css` 使用 ETag 与 304 缓存，`index.html` 仍不缓存。
- Velocity 组件编译目标固定为正式版 `velocity-api 4.4.1`；审计颜色 `logging.colored-audit` 支持 `auto|true|false`，默认 `auto`（非终端/`NO_COLOR`/`TERM=dumb` 时自动关闭 ANSI）。
- 面板对外网暴露时请置于 TLS 反向代理之后，并按需设置 JVM 参数 `-Djdk.httpserver.maxConnections=256 -Dsun.net.httpserver.maxReqTime=10`。

## Geyser / Floodgate 玩家解封

`/unban <玩家名>` 在 Bukkit 离线 UUID 没有匹配封禁时，会按数据库中完整名称（不区分大小写）查找仍生效的玩家封禁，使用真实 UUID 解除并刷新缓存。若同名对应多个 UUID，插件拒绝批量解封，请核对记录后使用 `/unban <UUID>`。

`/unban` 会同时解除该玩家的 UUID 封禁和 `/banip` 写入的配对 IP 封禁；`/unbanip` 只解除 IP 记录，若 UUID 封禁仍生效，需要再执行 `/unban <玩家>`。`/unmuteip` 同样只解除 IP 禁言，不会误解除普通禁言。

反向说明：`/unmute` 会同时解除该玩家的 UUID 禁言和 `/muteip` 写入的配对 IP 禁言（与 `/unban` 对称），而 `/unmuteip` 只解除 IP 记录。

Velocity 端的登录检查同样增加了按名称回退：当代理计算的 UUID 与后端写入的 UUID 不一致时，会按玩家名（不区分大小写）匹配仍生效的封禁，避免 Geyser/Floodgate 或离线模式玩家绕过封禁。该回退依赖 `target_name_lower` 列，本版本不会自动迁移旧表结构，升级前请确认数据库已由当前版本的后端插件创建或手动迁移。

## 升级到 3.0.0

此版本将网页管理能力合并到 Velocity 插件，并要求后端与 Velocity 共同使用 MySQL，属于不兼容升级。停止旧的独立网页 JAR，删除 `simpmc-punish-web` 配置；将后端插件的 `database.type` 改为 `mysql`，然后在 Velocity 配置中填写同一组数据库连接信息。管理命令仍为 `/simpunish`，不提供 `/smp` 别名。
