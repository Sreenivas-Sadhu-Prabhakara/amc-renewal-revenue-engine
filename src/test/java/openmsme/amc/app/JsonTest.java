package openmsme.amc.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void roundTripsNestedValues() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("s", "line\nwith \"quotes\" and \\ and é");
        m.put("n", 42);
        m.put("b", true);
        m.put("z", null);
        m.put("l", List.of("a", 1, false));
        String text = Json.write(m);
        Map<String, Object> back = Json.parseObject(text);
        assertEquals(m.get("s"), back.get("s"));
        assertEquals(new BigDecimal(42), back.get("n"));
        assertEquals(Boolean.TRUE, back.get("b"));
        assertTrue(back.containsKey("z"));
        assertEquals(List.of("a", new BigDecimal(1), false), back.get("l"));
        assertEquals(back, Json.parseObject(Json.pretty(m)));
    }

    @Test
    void escapesAngleBracketsAndControlCharacters() {
        String text = Json.write(Map.of("x", "</script>\u0001"));
        assertTrue(text.contains("\\u003c/script\\u003e"));
        assertTrue(text.contains("\\u0001"));
        assertEquals("</script>\u0001", Json.parseObject(text).get("x"));
    }

    @Test
    void readsUnicodeEscapesAndWhitespace() {
        assertEquals("é", Json.parseObject(" { \"a\" : \"\\u00e9\" } ").get("a"));
        assertEquals(List.of(), Json.parse("[ ]"));
        assertEquals(new BigDecimal("-1.5e2"), Json.parse("-1.5e2"));
    }

    @Test
    void rejectsMalformedInput() {
        for (String bad : new String[] {"", "{", "{\"a\" 1}", "[1,]", "tru", "{\"a\":1} x", "\"unterminated",
                "\"bad \\q\"", "[1 2]", "{a:1}"}) {
            assertThrows(IllegalArgumentException.class, () -> Json.parse(bad), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> Json.parseObject("[1]"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[".repeat(100)));
    }
}
