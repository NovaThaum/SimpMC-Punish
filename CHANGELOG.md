# 更新日志

本项目的版本更新遵循 [SimpMC-Punish 变更与版本规范](CONTRIBUTING.md)。

## [3.5.0-legacy.2] - 2026-12-20

### 修复

- 将占位符替换抽取为 `MessageUtil.substitute(...)` 并补回归测试：一次性替换模板中的全部占位符，替换值先做净化且不会被二次解析（与高版本分支 3.4.1 的修复保持一致）。
- `/banlist` 在没有生效封禁时只输出一行简洁提示，不再打印空表头、筛选行与翻页提示；带筛选但没有结果时提示“没有符合当前筛选条件的封禁”。

### 变更

- 移除启动横幅中的作者信息行。

## [3.5.0-legacy.1] - 2026-12-20

### 1.8 兼容分支

- 新增面向 **Spigot 1.8.8（PandaSpigot）** 的分支构建：编译目标从 Paper 1.21.1 切换为 Spigot 1.8.8，运行环境 Java 21+（已在 Java 25 上验证）。Paper/Folia 主线的 `3.4.0` 不受影响。
- 移除 Adventure/MiniMessage、Paper/Folia API 与 FoliaLib 依赖；所有消息、GUI、断连提示改为 legacy `§` 颜色字符串，`messages.yml` 继续使用 `&` 格式。
- 断开提示改用可配置的 `punishments.<类型>.screen`（1.8 无法通过 `String` 发送原版可翻译组件），保留 `{player}`、`{staff}`、`{reason}`、`{expires}` 占位符；`/kick` 使用 `punishments.kick.screen`。
- 命令框架从 `acf-paper` 切换到 `acf-bukkit 0.5.1`；1.8 没有 `Bukkit.getCommandMap()`，自定义处罚命令改为通过反射获取 `CraftServer#getCommandMap()` 注册，失败时降级并记录日志。
- 调度器改用 `BukkitScheduler`；1.8 没有 Folia 区域调度，`runForEntity*` 等接口退化为主线程调度，插件 API 与调用方保持不变。
- 聊天监听改用 `AsyncPlayerChatEvent`，登录拒绝/踢出改为 `String`，玩家头颅改用 `SkullMeta#setOwner`（无法解析皮肤时显示默认头颅）。
- 菜单材质支持现代名称到 1.8 `(Material, data)` 的映射（玻璃板、羊毛、陶瓦、染料、头颅、时钟、书与笔等），也接受 1.8 原名、`minecraft:` 命名空间与 `NAME:data` 写法。
- 新增 `LegacyMaterial` 与 5 个映射单元测试；登录检查、缓存、审计、诊断、数据库与业务逻辑保持不变。
- 版本号 `3.5.0-legacy.1`；Velocity 组件保持 `3.4.0` 不变（代理端与后端版本无关）。
- 已知限制：1.8 CraftBukkit 会忽略 `PlayerKickEvent#setLeaveMessage`，退出提示抑制为尽力而为；ACF 内置通用提示在缺少中文语言包时可能显示英文；未在真实 PandaSpigot 服务端做启动冒烟测试（编译与 1.8 API 静态扫描通过）。

## [3.4.0] - 2026-12-20

### 安全

- Velocity 管理面板新增 `web.auth-token` 鉴权（常量时间比较）；绑定非回环地址但未配置令牌时拒绝启动面板，处罚执行不受影响。
- 管理面板新增安全响应头、按 IP 令牌桶限流、查询长度限制与 LIKE 转义；静态文件改为白名单式读取，杜绝路径穿越。
- 修复处罚原因可注入 MiniMessage/颜色码的问题：模板先解析，玩家与服务端提供的占位符一律按纯文本插入。
- 处罚广播只发送给拥有 `notifications.permission`（默认 `simpmc-punish.staff`）的玩家，不再向普通玩家泄露被处罚玩家的 IP。
- GUI 历史页补齐 `simpmc-punish.history` 权限校验；`bypass` 权限在 GUI、时长菜单与自定义处罚命令路径同样生效。
- Velocity 连接池默认启用 TLS，并移除 `root`/`password` 默认凭据；用户名或密码为空时拒绝连接并给出明确提示。

### 修复

- 修复 Velocity 端永久封禁到期时间读取错误（`wasNull` 取错列）导致封禁页显示 1970 年到期的问题。
- 修复 Velocity 端只按代理 UUID 匹配封禁、导致 Geyser/Floodgate 或离线模式玩家绕过封禁的问题：UUID/IP 未命中时按玩家名（不区分大小写）回退匹配。
- 修复 `/unmute` 不会解除 `/muteip`、`/tempmuteip` 写入的配对 IP 禁言、导致“已解除但仍在禁言”的问题；解封/解禁操作现在与同一玩家的处罚创建按顺序串行执行。
- 修复踢出记录永远不会被历史归档清理、且在 `/punishinfo` 中显示为“已移除”的问题；踢出记录现在带有执行者与移除时间。
- 修复过期清理失败时历史归档被永久跳过，以及每轮清理都会清空整个缓存的问题。
- 修复并发下玩家处罚队列可能卡死（导致该玩家后续处罚永久挂起）的问题。
- 修复重新打开处罚输入框时旧会话可能吞掉同一条聊天消息的问题；会话现在按玩家唯一并校验归属。
- 修复数据库故障时日志刷屏：登录/聊天/DAO 错误改为 30 秒窗口内的聚合日志。
- 修复登录检查在权限插件授予 `bypass` 时仍会拦截的问题；加入按玩家的 bypass 结果缓存并在登入/退出时刷新。
- 修复 IP 归一化不一致导致 `/unbanip` 可能匹配不到刚列出的记录的问题。
- 修复重复处罚返回已生效记录时仍提示“已处罚成功”的误导：现在会提示对方当前处于生效状态及真实到期时间，不再重复广播。
- 自动补全失败（踢出时玩家已离线）现在抛出专用异常，不再把任意数据库错误误判为“玩家不在线”。
- 修复 `messages.yml` 重载失败时可能留下空配置、导致后续消息 NPE 的问题。
- 数据库不可用或查询超时时不再静默放行：新增 `behavior.deny-login-on-database-error` 与 `behavior.block-chat-on-database-error`，默认拒绝。
- `/unbanip`、`/unmuteip` 不再连带解除普通封禁/禁言；`/unban` 会同时解除 `/banip` 写入的配对 IP 封禁。
- 缓存“未命中”结果的时长从 10 分钟缩短到 5 秒，并加入写版本号，避免并发读回填旧值导致误封或误放。
- 关服与重载时正确取消定时任务、等待数据库任务结束，再关闭连接池，避免最后一条处罚丢失。
- 所有 JDBC 改到独立的有界线程池；Bukkit API 调用统一回到实体/主线程，满足 `folia-supported` 声明。
- 时长解析不再抛异常、不再接受 `1hgarbage`、不再溢出，并把上限限制为 100 年。
- `/kick` 不再向玩家显示“你已被封禁”的原版翻译键。
- 处罚输入会话按玩家去重：重复打开菜单不会让同一条聊天消息同时处罚两个玩家。
- `/simpunish reload` 现在会真正重载消息、菜单图标、自定义处罚命令与聊天设置。

### 改进

- 新增 `target_name_lower` 列与 `(target_uuid, created_at)` 等索引，按名称解封与历史查询不再全表扫描。
- 新增 `(created_at, id)` 索引；面板“最近处罚”改为按主键倒序，避免无法命中索引的 filesort。
- 新增 `history.retention-days`，可定期归档清理过期历史记录。
- 到达封禁时长的记录现在**永久保留**：过期只把记录标记为失效，不再作为历史归档的删除对象；只有管理员手动解除且超过 `history.retention-days` 的记录才会被清理。历史/详情中自动过期的记录显示为“已过期（系统自动过期）”，管理面板的 `status=expired` / `status=removed` 也按此语义区分。
- 菜单材质、时长预设改为读取配置；历史页文本、菜单文本与时长/日期文本移入 `messages.yml`，可按需本地化。
- Velocity 模块移除 Javalin/Jetty/Kotlin 依赖，改用 JDK `HttpServer`，JAR 体积从约 10.8MB 降到约 5.3MB。
- 全网同步默认间隔调整为 2 秒，并使用变更令牌避免每 500ms 全量拉取生效封禁。
- 管理面板不再接受 URL 查询参数中的令牌；绑定非回环地址时令牌至少 16 个字符，并对 401/429 做限频审计日志。
- 数据库连接增加 `socketTimeout`/`connectTimeout`/`tcpKeepAlive`，连接池获取超时默认下调到 3 秒，避免网络黑洞拖死登录检查。
- 聊天禁言检查改为 UUID/IP 并发查询、共用一个超时预算，并对重复的禁言提示做 5 秒冷却。
- 新增 `/warn` 对被警告玩家的提示；新增 `cache.mute-negative-expiry-seconds` 降低聊天路径查询频率。
- 清理大量死代码、反编译残留、未使用配置项与未使用公开方法。
- 移除旧数据兼容层：不再自动迁移旧 SQLite 文件、不再自动补齐旧表缺少的列、删除已废弃的工具 API；旧库会被明确拒绝并提示人工迁移。
- 新增 `.gitattributes` 统一行尾，避免 Windows 下混合 CRLF 造成无意义 diff。
- 新增单元测试覆盖时长解析、消息净化、ResultSet 映射、面板鉴权、限流与配置解析。
- 新增 `/simpunish status`（数据库连接池、缓存命中率、并发队列、输入会话、生效配置）与 `/simpunish audit [数量]`。
- 新增 `plugins/SimpMC-Punish/audit.log` 审计日志：处罚创建/解除、清空警告、自定义处罚、配置重载，异步写入并支持 10MB 轮转。
- `/banlist` 支持 `type:BAN,TEMPBAN` 与 `order:newest|oldest` 过滤与排序。
- 启动时校验 `config.yml` / `messages.yml` 的未知键并给出相近键建议；历史页现在明确标注“最多 50 条”的上限。
- Velocity 新增 `/simpmc-punish-velocity reload`（热重载配置、消息、审计与面板；仅 `web.*` 变化时重建面板）。
- Velocity 新增 `/api/metrics`（Prometheus 文本）、`/api/export`（CSV 导出）与面板分页/状态/类型过滤；静态资源支持 ETag/304。
- Velocity 变更令牌改为内容哈希（`CRC32`），`expires_at` 等原地修改也能触发全网同步刷新。
- Velocity 编译目标固定为正式版 `velocity-api 4.4.1`；审计颜色默认改为 `auto`（非终端环境自动关闭）。
- 重构内部结构：`Punishment` 改为不可变 record，新增 `PunishmentService` / `PlayerLockRegistry` / `MaintenanceService` / `PunishmentNotifier`，数据库层拆出 `ConnectionSource` / `SqlDialect` / `Schema`；新增内存 SQLite 集成测试（处罚创建/读取/分页/归档/解封语义）。

### 升级说明

- Velocity 组件必须在 `plugins/simpmc-punish-velocity/config.yml` 中填写 `database.username` 与 `database.password`；如需远程访问管理面板，请设置 `web.auth-token`。
- 新增配置项见两个 `config.yml` 的注释；本版本**不再自动迁移旧数据库结构**，升级前请先备份并按需人工迁移数据。

## [3.3.3] - 2026-09-19

### 变更

- Paper/Folia 插件默认使用固定名称为 `data` 的 SQLite 数据库文件，并移除 SQLite 文件名配置。
- 升级旧版本时，如果存在旧 SQLite 文件且尚不存在 `data`，插件会在首次启动时创建一致性快照迁移；旧版本配置中的自定义 SQLite 文件名也会兼容读取。
- 修复代理连接的玩家使用 `/unban` 时因 Bukkit 离线 UUID 不一致而无法解除封禁的问题。
- 需要 Velocity 全网同步时仍可将 `database.type` 显式设置为 `mysql`。

## [3.3.2] - 2026-09-18

### 改进

- 增加 Essentials 风格的 Velocity 控制台处罚审计日志，使用颜色标签区分处罚类型、玩家、执行者、原因和剩余时间。
- 统一记录拒绝登录、切服拦截、后端 kick 后的全网断开以及跨服同步封禁，避免只看到原版翻译键而难以辨认。
- 增加 `logging.punishment-actions` 和 `logging.colored-audit` 配置项，玩家断开消息仍始终使用 Minecraft 原版可翻译组件。

## [3.3.1] - 2026-09-13

### 移除

- 移除 Discord Webhook 转发、后台批量发送任务及相关配置。
- 移除 `behavior.vanilla-ban-components` 开关，Paper 与 Velocity 始终使用 Minecraft 原版可翻译封禁组件。

## [3.3.0] - 2026-09-13

### 新增

- 增加可配置的按次数递进处罚命令，例如 `/punish1 <玩家> [原因]`。
- 自定义命令的处罚次数持久化到数据库，支持 `kick`、`ban`、`tempban`、`mute`、`tempmute`、`warn` 和 `tempwarn`。
- 支持执行 `/simpunish 重载` 后重新注册自定义处罚命令。
- `steps` 支持按 `1:`、`2:` 编写递进次数，步骤默认自动继承原命令的玩家和原因参数。

## [3.2.1] - 2026-09-13

### 修复

- 修复数据库表异步初始化导致服务器重启后禁言查询或写入失败的问题。
- 插件现在会在处罚表和玩家 IP 表初始化完成后再注册命令与监听器。

## [3.2.0] - 2026-09-12

### 新增

- 增加 `/warn`、`/tempwarn` 和 `/warnings`，支持永久警告、临时警告、原因、到期时间和当前生效警告查询。
- 警告记录复用现有处罚历史、数据库和广播体系，并显示在 Velocity 管理面板的记录与统计中。
- 增加 `/clearwarnings` 清除当前生效警告，以及 `/punishinfo <编号>` 查看完整处罚详情。
- IP 封禁和 IP 禁言的 UUID 记录与 IP 记录改为在同一个数据库事务中写入，避免部分写入导致处罚状态不一致。

## [3.1.4] - 2026-09-12

### 修复

- 缩短 UUID 和 IP 禁言缓存的默认有效期至 5 秒，修复跨服执行解除禁言后其他后端可能继续使用旧禁言状态数分钟的问题。

## [3.1.3] - 2026-09-12

### 修复

- 修复永久封禁玩家被踢下线后，因 `OfflinePlayer.hasPlayedBefore()` 判断失败而无法使用 `/unban` 解除的问题；现在直接按目标 UUID 处理解除请求。

## [3.1.2] - 2026-09-12

### 优化

- `kick`、`ban`、`mute` 及处罚菜单的处罚广播现在发送给所有在线玩家，不再要求 `simpmc-punish.staff` 权限。
- 玩家被禁言后尝试发言时，改为立即提示“你的发言已被禁止”，并显示禁言原因和剩余时间，行为与 Essentials 一致。

## [3.1.1] - 2026-09-06

### 优化

- Paper/Folia 开启 `behavior.vanilla-ban-components` 后，踢出玩家的断开消息同样改用 Minecraft 原版可翻译组件 `multiplayer.disconnect.banned.reason`，玩家客户端会按自身语言显示踢出原因；踢出没有到期时间，因此不会追加 `multiplayer.disconnect.banned.expiration`。
- 关闭该开关时，踢出仍使用 `messages.yml` 中的 `punishments.kick.screen` 模板。

## [3.1.0] - 2026-09-05

### 新增

- Paper/Folia 与 Velocity 新增 `behavior.vanilla-ban-components` 开关；新安装默认开启，旧配置缺少该项时继续使用原有自定义封禁页。

### 优化

- 启用新开关后，Paper/Folia 与 Velocity 的封禁断开消息改用 Minecraft 原版可翻译组件，与 Essentials/Bukkit 原生封禁行为一致。
- 临时玩家封禁在 Velocity 控制台中会显示 `multiplayer.disconnect.banned.reasonmultiplayer.disconnect.banned.expiration`，玩家客户端仍会按自身语言显示封禁原因和到期时间。
- 永久玩家封禁只使用 `multiplayer.disconnect.banned.reason`，不会追加到期翻译键。
- 修正部署说明，不再要求关闭会输出上述翻译键的 Velocity 原生连接日志。

## [3.0.1] - 2026-08-23

### 修复

- 修复数据库初始化失败后仍注册封禁登录监听器的问题。
- 数据库不可用时不再为每次玩家登录打印完整异常堆栈；插件会记录一次初始化错误并自动停用，避免控制台刷屏。
- 登录封禁检查增加数据库连接状态保护，防止数据库连接池关闭或初始化失败时重复查询。

## [3.0.0] - 2026-08-19

### 不兼容变更

- 新增可独立部署的 `SimpMC-Punish-Velocity` 组件；Paper 端写入处罚，Velocity 端只读共享 MySQL 并执行全网封禁同步。
- 管理网页已合并到 Velocity JAR，移除独立 `simpmc-punish-web` 服务和单独启动方式。
- Velocity 负责登录、切服阶段的封禁拦截，以及后端 kick 的统一断开处理；数据库故障默认 fail-open，可配置为拒绝登录。
- Paper 与 Velocity 组件版本统一为 `3.0.0`，部署时必须使用同一 MySQL 数据库。
- 为彻底消除 Velocity 原生多行 kick 日志，部署时需将 `velocity.toml` 的 `log-player-connections` 设为 `false`；Velocity 组件会保留单条压平审计日志。
- 玩家端 kick/ban 断开页面恢复为可配置多行内容；2.0.1 的精确默认单行模板会自动迁移，自定义模板保持不变。

## [2.0.1] - 2026-08-18

### 修复

- 管理命令统一为 `/simpunish`，移除错误的 `/simpmc-punish` 和 `/smp` 注册及帮助文本。
- 插件构建和发布文件名统一为 `SimpMC-Punish-<版本号>.jar`。
- kick 和 ban 的玩家断开提示改为 EssentialsX 风格的单行理由；已有 `messages.yml` 中的多行模板也会在运行时压成单行，避免代理或服务端控制台逐行刷屏。
- 处罚广播已覆盖控制台或工作人员执行者时，不再重复发送一条成功消息；异步处罚结果会切回服务器调度器后再通知。
- 已有 `messages.yml` 中残留的 `SimpBan` 名称会在加载时自动迁移为 `SimpMC-Punish`。

## [2.0.0] - 2026-08-17

### 不兼容变更

- 插件及网页服务统一更名为 SimpMC-Punish；包名、Maven 坐标、构建产物、权限节点、管理命令和网页模块目录已同步更新。
- 插件数据目录变更为 `plugins/SimpMC-Punish`，升级时需要迁移现有 SQLite 数据库；管理权限需从 `simpban.*` 更新为 `simpmc-punish.*`。

### 优化

- 封禁登录检查采用 EssentialsX 风格：仅生成玩家拒绝连接提示，不再为每次已封禁的连接尝试记录信息日志。
- 本插件执行的踢出和封禁会抑制默认离服广播，仅保留一次可配置的工作人员处罚通知。

## [1.1.0] - 2026-07-31

### 新增

- 新增 `/banlist [页码]` 指令，用于查看当前生效中的玩家与 IP 封禁。
- 新增 `simpmc-punish.banlist` 权限及可配置的封禁列表消息。

### 优化

- 封禁列表使用一致快照分页查询，避免总数与列表内容不一致。
- 增加稳定排序和分页专用索引，改善大量处罚记录下的查询性能。
- 插件描述文件改为从 Maven 项目版本自动生成版本号。
