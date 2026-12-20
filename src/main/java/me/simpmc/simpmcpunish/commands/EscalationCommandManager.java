package me.simpmc.simpmcpunish.commands;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.regex.Pattern;
import me.simpmc.simpmcpunish.SimpMCPunish;
import me.simpmc.simpmcpunish.model.PunishmentType;
import me.simpmc.simpmcpunish.service.PlayerOfflineException;
import me.simpmc.simpmcpunish.service.PunishResult;
import me.simpmc.simpmcpunish.util.MessagesManager;
import me.simpmc.simpmcpunish.util.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;

/**
 * Registers the configurable "escalation" commands (for example {@code /punish1})
 * that punish a player more severely the more often that command was used on
 * them.
 *
 * <p>Configuration is validated on reload: command names, blank/disabled
 * entries, occupied command names and step syntax are all checked there, and the
 * dynamically created {@link Permission} objects are tracked so a reload (or a
 * plugin disable) removes them again instead of leaking permission nodes.</p>
 */
public final class EscalationCommandManager {
    private static final Pattern COMMAND_NAME = Pattern.compile("[a-z0-9_:-]+");
    private static final String DEFAULT_PERMISSION_PREFIX = "simpmc-punish.escalation.";

    private final SimpMCPunish plugin;
    private final Map<String, EscalationCommand> commands = new LinkedHashMap<>();
    private final List<Permission> registeredPermissions = new ArrayList<>();
    private boolean warnedCommandMapFailure;

    public EscalationCommandManager(SimpMCPunish plugin) {
        this.plugin = plugin;
    }

    private MessagesManager msg() {
        return this.plugin.getMessagesManager();
    }

    /** Re-registers every configured escalation command. */
    public void reload() {
        this.unregisterAll();
        ConfigurationSection section = this.plugin.getConfig().getConfigurationSection("escalation.commands");
        if (section == null) {
            return;
        }
        CommandMap commandMap = CommandMaps.commandMap();
        if (commandMap == null) {
            if (!this.warnedCommandMapFailure) {
                this.warnedCommandMapFailure = true;
                this.plugin.getLogger().warning("无法通过反射获取服务器命令映射表，已跳过自定义处罚命令注册: "
                        + CommandMaps.failureReason());
            }
            return;
        }
        for (String configuredName : section.getKeys(false)) {
            String commandName = configuredName.toLowerCase(Locale.ROOT);
            ConfigurationSection commandSection = section.getConfigurationSection(configuredName);
            if (commandSection == null || !commandSection.getBoolean("enabled", true)) {
                continue;
            }
            if (!COMMAND_NAME.matcher(commandName).matches()) {
                this.plugin.getLogger().warning("忽略无效的自定义处罚命令名: " + configuredName);
                continue;
            }
            NavigableMap<Integer, EscalationActionParser.Parsed> steps = this.readSteps(commandName, commandSection);
            if (steps.isEmpty()) {
                this.plugin.getLogger().warning("自定义处罚命令 /" + commandName + " 没有配置有效的 steps");
                continue;
            }
            if (commandMap.getCommand(commandName) != null) {
                this.plugin.getLogger().warning("自定义处罚命令 /" + commandName + " 已被其他命令占用");
                continue;
            }
            String permission = this.resolvePermission(commandSection, commandName);
            this.registerPermission(permission);
            EscalationCommand command = new EscalationCommand(
                    commandName,
                    commandSection.getString("description", "按次数递进处罚"),
                    commandSection.getString("usage", "/" + commandName + " <玩家> [原因]"),
                    commandSection.getStringList("aliases"),
                    permission,
                    steps
            );
            if (commandMap.register(this.plugin.getName().toLowerCase(Locale.ROOT), command)) {
                this.commands.put(commandName, command);
                this.plugin.getLogger().info("已注册自定义处罚命令: /" + commandName);
            } else {
                this.plugin.getLogger().warning("注册自定义处罚命令失败: /" + commandName);
            }
        }
    }

    /** Unregisters every escalation command and removes the permissions it created. */
    public void unregisterAll() {
        CommandMap commandMap = CommandMaps.commandMap();
        try {
            if (commandMap != null) {
                for (EscalationCommand command : this.commands.values()) {
                    command.unregister(commandMap);
                }
            }
        } finally {
            this.commands.clear();
        }
        if (this.registeredPermissions.isEmpty()) {
            return;
        }
        PluginManager pluginManager = Bukkit.getPluginManager();
        for (Permission permission : this.registeredPermissions) {
            try {
                pluginManager.removePermission(permission);
            } catch (RuntimeException exception) {
                this.plugin.getLogger().log(Level.FINE, "移除自定义处罚权限失败: " + permission.getName(), exception);
            }
        }
        this.registeredPermissions.clear();
    }

    /** Number of currently registered escalation commands (diagnostics). */
    public int count() {
        return this.commands.size();
    }

    private String resolvePermission(ConfigurationSection commandSection, String commandName) {
        String configured = commandSection.getString("permission", "");
        if (configured == null || configured.isBlank()) {
            return DEFAULT_PERMISSION_PREFIX + commandName;
        }
        return configured.trim();
    }

    private NavigableMap<Integer, EscalationActionParser.Parsed> readSteps(String commandName,
                                                                           ConfigurationSection commandSection) {
        NavigableMap<Integer, EscalationActionParser.Parsed> result = new TreeMap<>();
        List<String> steps = commandSection.getStringList("steps");
        if (!steps.isEmpty()) {
            int index = 1;
            for (String step : steps) {
                if (step != null && !step.isBlank()) {
                    this.storeStep(commandName, result, index, step);
                }
                index++;
            }
            return result;
        }
        ConfigurationSection numberedSteps = commandSection.getConfigurationSection("steps");
        if (numberedSteps == null) {
            return result;
        }
        for (String key : numberedSteps.getKeys(false)) {
            try {
                int index = Integer.parseInt(key);
                String step = numberedSteps.getString(key);
                if (index > 0 && step != null && !step.isBlank()) {
                    this.storeStep(commandName, result, index, step);
                }
            } catch (NumberFormatException ignored) {
                // Non numeric keys are not valid step indices.
            }
        }
        return result;
    }

    private void storeStep(String commandName, NavigableMap<Integer, EscalationActionParser.Parsed> steps,
                           int index, String rawStep) {
        EscalationActionParser.Parsed parsed = EscalationActionParser.parse(rawStep);
        if (!parsed.valid()) {
            this.plugin.getLogger().warning("自定义处罚命令 /" + commandName + " 的第 " + index
                    + " 步配置无效（" + parsed.error() + "），执行到该步时会提示管理员。");
        }
        steps.put(index, parsed);
    }

    private void registerPermission(String permissionName) {
        if (permissionName == null || permissionName.isBlank()) {
            return;
        }
        PluginManager pluginManager = Bukkit.getPluginManager();
        if (pluginManager.getPermission(permissionName) != null) {
            return;
        }
        try {
            Permission permission = new Permission(permissionName, PermissionDefault.OP);
            pluginManager.addPermission(permission);
            this.registeredPermissions.add(permission);
        } catch (IllegalArgumentException invalidPermission) {
            this.plugin.getLogger().warning("自定义处罚命令权限无效: " + permissionName);
        }
    }

    /**
     * One registered escalation command. It is a plain {@link Command} because the
     * command name comes from configuration and cannot be annotated.
     */
    private final class EscalationCommand extends Command {
        private final String commandName;
        private final String permission;
        private final NavigableMap<Integer, EscalationActionParser.Parsed> steps;

        private EscalationCommand(String commandName, String description, String usage, List<String> aliases,
                                  String permission, NavigableMap<Integer, EscalationActionParser.Parsed> steps) {
            super(commandName, description, usage, aliases != null ? aliases : List.of());
            this.commandName = commandName;
            this.permission = permission;
            this.steps = Collections.unmodifiableNavigableMap(new TreeMap<>(steps));
            this.setPermission(permission);
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] args) {
            if (!sender.hasPermission(this.permission)) {
                sender.sendMessage(EscalationCommandManager.this.msg().message("errors.no-permission"));
                return true;
            }
            if (args.length == 0) {
                sender.sendMessage(EscalationCommandManager.this.msg().message("errors.usage",
                        Placeholder.of("{usage}", this.getUsage())));
                return true;
            }
            String targetName = args[0];
            PunishmentGuards.TargetCheck target =
                    PunishmentGuards.checkTarget(EscalationCommandManager.this.plugin, targetName);
            if (!target.ok()) {
                sender.sendMessage(EscalationCommandManager.this.msg().message(target.errorKey()));
                return true;
            }
            String reason = PunishmentGuards.trimReason(joinReason(args));
            UUID staffUuid = sender instanceof Player player ? player.getUniqueId() : null;
            String staffName = sender instanceof Player player ? player.getName()
                    : EscalationCommandManager.this.msg().raw("common.console", "控制台");
            this.executeEscalation(sender, target, staffUuid, staffName, reason);
            return true;
        }

        @Override
        public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
            if (args.length != 1) {
                return List.of();
            }
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted()
                    .toList();
        }

        private void executeEscalation(CommandSender sender, PunishmentGuards.TargetCheck target,
                                       UUID staffUuid, String staffName, String reason) {
            SimpMCPunish plugin = EscalationCommandManager.this.plugin;
            CompletableFuture<Integer> countFuture =
                    plugin.getPunishmentManager().countBySourceCommand(target.uuid(), this.commandName);
            countFuture.whenComplete((previousCount, error) -> {
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING,
                            "统计自定义处罚命令 /" + this.commandName + " 使用次数失败", error);
                    this.sendError(sender, "escalation.error", target.name());
                    return;
                }
                int attempt = (previousCount == null ? 0 : previousCount) + 1;
                Map.Entry<Integer, EscalationActionParser.Parsed> entry = this.steps.floorEntry(attempt);
                if (entry == null) {
                    entry = this.steps.firstEntry();
                }
                if (entry == null) {
                    this.sendError(sender, "escalation.error", target.name());
                    return;
                }
                EscalationActionParser.Parsed step = entry.getValue();
                if (!step.valid()) {
                    plugin.getLogger().warning("自定义处罚命令 /" + this.commandName + " 的第 " + entry.getKey()
                            + " 步配置无效: " + step.error());
                    this.sendError(sender, "escalation.invalid-step", target.name(),
                            Placeholder.of("{step}", step.template() == null ? "" : step.template()),
                            Placeholder.of("{error}", step.error() == null ? "" : step.error()));
                    return;
                }
                plugin.getPunishmentManager().executeConfiguredPunishment(target.uuid(), target.name(), staffUuid,
                        staffName, step.type(), step.durationMillis(), reason, this.commandName, attempt)
                        .whenComplete((result, failure) -> {
                            if (failure != null) {
                                Throwable cause = unwrap(failure);
                                plugin.getLogger().log(Level.WARNING,
                                        "执行自定义处罚命令 /" + this.commandName + " 失败", cause);
                                boolean targetWentOffline = cause instanceof PlayerOfflineException;
                                this.sendError(sender, targetWentOffline
                                        ? "errors.player-not-online" : "escalation.error", target.name());
                                return;
                            }
                            this.sendApplied(sender, target.name(), attempt, result);
                        });
            });
        }

        private void sendApplied(CommandSender sender, String playerName, int count, PunishResult result) {
            SimpMCPunish plugin = EscalationCommandManager.this.plugin;
            this.runForSender(sender, () -> {
                MessagesManager messages = plugin.getMessagesManager();
                String message = messages.message("escalation.applied",
                        Placeholder.of("{staff}", sender instanceof Player player ? player.getName()
                                : messages.raw("common.console", "控制台")),
                        Placeholder.of("{command}", this.commandName),
                        Placeholder.of("{player}", playerName),
                        Placeholder.of("{count}", count),
                        Placeholder.of("{punishment}", messages.typeName(result.punishment().type())));
                if (!PunishmentBroadcaster.toStaff(plugin, sender, message)) {
                    sender.sendMessage(message);
                }
            });
        }

        private void sendError(CommandSender sender, String path, String playerName, Placeholder... extra) {
            SimpMCPunish plugin = EscalationCommandManager.this.plugin;
            this.runForSender(sender, () -> {
                List<Placeholder> values = new ArrayList<>(extra.length + 1);
                values.add(Placeholder.of("{player}", playerName));
                Collections.addAll(values, extra);
                sender.sendMessage(plugin.getMessagesManager().message(path, values.toArray(new Placeholder[0])));
            });
        }

        private void runForSender(CommandSender sender, Runnable action) {
            if (sender instanceof Player player) {
                EscalationCommandManager.this.plugin.getSchedulerManager().runForEntity(player, action);
            } else {
                EscalationCommandManager.this.plugin.getSchedulerManager().runSync(action);
            }
        }

        private String joinReason(String[] args) {
            if (args.length <= 1) {
                return null;
            }
            StringBuilder builder = new StringBuilder();
            for (int i = 1; i < args.length; i++) {
                if (i > 1) {
                    builder.append(' ');
                }
                builder.append(args[i]);
            }
            return builder.toString();
        }

        private Throwable unwrap(Throwable failure) {
            Throwable cause = failure;
            while (cause.getCause() != null && cause.getCause() != cause) {
                cause = cause.getCause();
            }
            return cause;
        }
    }
}
