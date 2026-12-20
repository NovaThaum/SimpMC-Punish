package me.simpmc.simpmcpunish.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import net.kyori.adventure.text.Component;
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

    @Test
    void replacesEveryPlaceholderInTheSameTextNode() {
        Component template = MessageUtil.parseTemplate(
                "&7第 {page}/{pages} 页，共 {total} 条 &8| &7筛选: {types} &8| &7排序: {order}");

        Component rendered = MessageUtil.substitute(template, Map.of(
                "{page}", "1",
                "{pages}", "1",
                "{total}", "0",
                "{types}", "全部封禁类型",
                "{order}", "最新优先"));

        assertEquals("第 1/1 页，共 0 条 | 筛选: 全部封禁类型 | 排序: 最新优先", PLAIN.serialize(rendered));
    }

    @Test
    void prefixTokensAreReplacedIndependently() {
        Component template = MessageUtil.parseTemplate("{page}/{pages}/{total}");

        Component rendered = MessageUtil.substitute(template,
                Map.of("{page}", "2", "{pages}", "5", "{total}", "42"));

        assertEquals("2/5/42", PLAIN.serialize(rendered));
    }

    @Test
    void substitutedValuesAreNeverScannedAgain() {
        Component template = MessageUtil.parseTemplate("{player} / {reason}");

        Component rendered = MessageUtil.substitute(template,
                Map.of("{player}", "Steve", "{reason}", "{player}"));

        assertEquals("Steve / {player}", PLAIN.serialize(rendered));
    }

    @Test
    void emptySubstitutionMapLeavesTemplateUntouched() {
        Component template = MessageUtil.parseTemplate("hello {player}");

        assertEquals("hello {player}", PLAIN.serialize(MessageUtil.substitute(template, Map.of())));
    }
}
