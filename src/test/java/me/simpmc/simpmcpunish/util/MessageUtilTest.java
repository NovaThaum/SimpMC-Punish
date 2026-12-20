package me.simpmc.simpmcpunish.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

class MessageUtilTest {
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    @Test
    void rendersLegacyTemplateWithoutValues() {
        String template = "&cBanned\n\n&7Reason: test\n&7Expires: never";

        assertEquals("Banned\n\nReason: test\nExpires: never", PLAIN.serialize(MessageUtil.parseTemplate(template)));
    }

    @Test
    void rendersMiniMessageTemplate() {
        assertEquals("hello world", PLAIN.serialize(MessageUtil.parseTemplate("<red>hello <bold>world")));
    }

    @Test
    void literalTextIsNeverParsed() {
        assertEquals("<red>hello &c", PLAIN.serialize(MessageUtil.text("<red>hello &c")));
    }

    @Test
    void hexColoursAreConverted() {
        net.kyori.adventure.text.Component component = MessageUtil.parseTemplate("&#12ab34hello");
        assertEquals("hello", PLAIN.serialize(component));
        assertEquals(net.kyori.adventure.text.format.TextColor.fromHexString("#12ab34"), component.color());
        assertTrue(MessageUtil.toLegacyString(component).endsWith("hello"));
    }
}
