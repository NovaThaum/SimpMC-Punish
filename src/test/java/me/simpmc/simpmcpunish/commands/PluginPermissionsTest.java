package me.simpmc.simpmcpunish.commands;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import me.simpmc.simpmcpunish.model.PunishmentType;
import org.junit.jupiter.api.Test;

/**
 * Guards the contract between the code and {@code plugin.yml}: every punishment
 * type permission used by the command classes must be declared, together with the
 * two cross-cutting permissions.
 */
class PluginPermissionsTest {
    private static final Path PLUGIN_YML = Path.of("src/main/resources/plugin.yml");

    @Test
    void everyPunishmentTypePermissionIsDeclared() throws IOException {
        String pluginYml = Files.readString(PLUGIN_YML, StandardCharsets.UTF_8);
        for (PunishmentType type : PunishmentType.values()) {
            String permission = type.getPermission();
            assertTrue(pluginYml.contains(permission + ":"), "plugin.yml 缺少权限声明: " + permission);
        }
    }

    @Test
    void crossCuttingPermissionsAreDeclared() throws IOException {
        String pluginYml = Files.readString(PLUGIN_YML, StandardCharsets.UTF_8);
        assertTrue(pluginYml.contains("simpmc-punish.bypass:"), "plugin.yml 缺少绕过权限");
        assertTrue(pluginYml.contains("simpmc-punish.staff:"), "plugin.yml 缺少工作人员权限组");
        assertTrue(pluginYml.contains("simpmc-punish.history:"), "plugin.yml 缺少历史权限");
        assertTrue(pluginYml.contains("simpmc-punish.admin:"), "plugin.yml 缺少管理权限");
    }
}