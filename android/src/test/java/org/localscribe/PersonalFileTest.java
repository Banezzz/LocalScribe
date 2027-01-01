package org.localscribe;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.json.JSONObject;
import org.junit.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class PersonalFileTest {
    private static PersonalFile read(String input) throws IOException {
        return PersonalFile.read(new ByteArrayInputStream(input.getBytes(UTF_8)));
    }

    @Test public void roundTripsOnlyDictionaryAndWritingStyle() throws Exception {
        String words = "Coin Glass=>CoinGlass\n::问候=>你好！\\n明天见\n{\"owner\":\"A/B\"} #[]'☀️";
        PersonalFile source = new PersonalFile(words, "保持 API 和 URL 的大小写");
        String output = new String(source.encode(), UTF_8);
        JSONObject parsed = new JSONObject(output);
        assertEquals(3, parsed.length());
        assertEquals("LocalScribe.dictionary.v1", parsed.getString("format"));
        assertEquals(source.terms, parsed.getString("terms"));
        assertEquals(source.style, parsed.getString("style"));
        PersonalFile imported = read(output);
        assertEquals(words, imported.terms);
        assertEquals(source.style, imported.style);
    }

    @Test public void rejectsUnexpectedFieldsTypesAndTrailingObjects() throws Exception {
        String valid = new String(new PersonalFile("工作", "").encode(), UTF_8);
        for (String bad : new String[] {
                valid + "{}", valid + "\u0000\n", valid.substring(0, valid.length() - 1),
                new JSONObject(valid).put("terms", 12).toString(),
                new JSONObject(valid).put("style", JSONObject.NULL).toString(),
                new JSONObject(valid).put("style", new JSONObject()).toString(),
                new JSONObject(valid).put("format", "other").toString(),
                new JSONObject(valid).put("enableLearning", true).toString()
        }) assertThrows(IOException.class, () -> read(bad));
    }

    @Test public void boundsFileAndUtf8FieldsBeforeStaging() throws Exception {
        String terms = "中".repeat(10922) + "AB";
        String style = "x".repeat(512);
        assertEquals(terms, read(new String(new PersonalFile(terms, style).encode(), UTF_8)).terms);
        assertThrows(IOException.class, () -> new PersonalFile(terms + "!", style));
        assertThrows(IOException.class, () -> new PersonalFile("", style + "！"));
        assertThrows(IOException.class, () -> new PersonalFile("term\u0000", ""));
        assertThrows(IOException.class, () -> new PersonalFile("term\ud800", ""));
        assertThrows(IOException.class, () -> read(" ".repeat(220000)));
        assertThrows(IOException.class, () -> PersonalFile.read(new ByteArrayInputStream(
                new byte[]{(byte) 0xff, (byte) 0xfe})));
    }
}
