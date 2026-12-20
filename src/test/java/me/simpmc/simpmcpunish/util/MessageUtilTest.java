package me.simpmc.simpmcpunish.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MessageUtilTest {

    @Test
    void rendersLegacyTemplateWithSectionCodes() {
        String template = "&cBanned\n\n&7Reason: test\n&7Expires: never";

        assertEquals("§cBanned\n\n§7Reason: test\n§7Expires: never", MessageUtil.parseTemplate(template));
    }

    @Test
    void uppercaseCodesAreLowercasedAndSurvive() {
        assertEquals("§a§lhello", MessageUtil.parseTemplate("&A&Lhello"));
    }

    @Test
    void trustedTemplatesKeepAngleBracketText() {
        // 1.8 has no MiniMessage: angle brackets in messages.yml (e.g. <玩家>) must
        // stay literal instead of being interpreted or stripped.
        assertEquals("<red>hello §a<玩家>", MessageUtil.parseTemplate("<red>hello &a<玩家>"));
    }

    @Test
    void hexColoursAreApproximatedByTheNearestLegacyColour() {
        // #12ab34 is closest to legacy dark green (&2) because 1.8 has no RGB colours.
        String rendered = MessageUtil.parseTemplate("&#12ab34hello");

        assertEquals("§2hello", rendered);
        assertFalse(rendered.contains("&#"), "hex sequences must not leak into the rendered text");
        assertTrue(rendered.endsWith("hello"));
    }

    @Test
    void sanitizeValueStripsColourCodesAndMarkup() {
        assertEquals("hello there !", MessageUtil.sanitizeValue("§chello <red>there &c&l!"));
        assertEquals("", MessageUtil.sanitizeValue("§x§f§f§0§0§0§0<bold>"));
    }

    @Test
    void sanitizeValueKeepsLiteralPlaceholderText() {
        // A player reason is substituted after the template is rendered, so braces
        // must survive as literal text (they are never expanded twice).
        assertEquals("{player} ", MessageUtil.sanitizeValue("{player} &c"));
    }

    @Test
    void colorizeHandlesNullAndEmpty() {
        assertEquals(null, MessageUtil.colorize(null));
        assertEquals("", MessageUtil.colorize(""));
    }
}