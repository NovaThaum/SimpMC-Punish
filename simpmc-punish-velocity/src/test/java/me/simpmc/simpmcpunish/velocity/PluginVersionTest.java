package me.simpmc.simpmcpunish.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velocitypowered.api.plugin.Plugin;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PluginVersionTest {
    @Test
    void pluginAnnotationVersionMatchesPomVersion() throws Exception {
        Path pom = Path.of(System.getProperty("basedir", ".")).resolve("pom.xml");
        assertTrue(Files.exists(pom), "找不到模块 pom.xml: " + pom.toAbsolutePath());

        String pomContent = Files.readString(pom, StandardCharsets.UTF_8);
        Matcher matcher = Pattern.compile(
                        "<artifactId>simpmc-punish-velocity</artifactId>\\s*<version>([^<]+)</version>")
                .matcher(pomContent);
        assertTrue(matcher.find(), "pom.xml 中缺少 simpmc-punish-velocity 的 version");
        String pomVersion = matcher.group(1).trim();

        Plugin plugin = SimpMCPunishVelocity.class.getAnnotation(Plugin.class);
        assertEquals(pomVersion, plugin.version());
        assertEquals("3.4.0", plugin.version());
    }
}