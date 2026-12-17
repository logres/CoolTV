package com.gathin.tvhome;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public final class CloudIconCatalogTest {
    private static final String PATH = path("M 0 0 L 24 24 Z");

    @Test public void acceptsAllCommandsAndPreservesPackageCase() {
        String drawn = "{\"d\":\"M 0 0 L -1.2500 2 Q 1 2 3 4 C 1 2 3 4 5 6 Z\","
                + "\"fill\":\"evenodd\",\"stroke\":0,\"cap\":\"butt\",\"join\":\"miter\"}";
        String outlined = "{\"d\":\"M 0 0 L 24 24\",\"fill\":\"none\",\"stroke\":1.75,"
                + "\"cap\":\"square\",\"join\":\"bevel\"}";
        CloudIconCatalog catalog = read(catalog(icon("com.example.App", "电视🎬", true, drawn, outlined),
                icon("com.example.app", "停用", false, PATH)));
        assertEquals("电视🎬",catalog.labels.get("com.example.App"));
        assertEquals(2, catalog.count);
        assertEquals(1, catalog.enabled.size());
        assertFalse(catalog.enabled.containsKey("com.example.app"));
        List<CloudIconCatalog.VectorPath> paths = catalog.enabled.get("com.example.App");
        assertEquals(2, paths.size());
        CloudIconCatalog.VectorPath first = paths.get(0);
        assertEquals(CloudIconCatalog.Fill.EVENODD, first.fill);
        assertEquals(CloudIconCatalog.Cap.BUTT, first.cap);
        assertEquals(CloudIconCatalog.Join.MITER, first.join);
        assertEquals(5, first.segments.size());
        assertEquals('Z', first.segments.get(4).command);
        assertArrayEquals(new float[]{-1.25f, 2}, first.segments.get(1).coordinates, 0f);
        assertArrayEquals(new float[]{1, 2, 3, 4}, first.segments.get(2).coordinates, 0f);
        assertArrayEquals(new float[]{1, 2, 3, 4, 5, 6}, first.segments.get(3).coordinates, 0f);
        assertEquals(1.75f, paths.get(1).stroke, 0f);
        assertEquals(CloudIconCatalog.Fill.NONE, paths.get(1).fill);
        assertEquals(CloudIconCatalog.Cap.SQUARE, paths.get(1).cap);
        assertEquals(CloudIconCatalog.Join.BEVEL, paths.get(1).join);
    }

    @Test public void bundledPreviewUsesTheSameValidatedCatalogAsTheDock() throws Exception {
        CloudIconCatalog pack=CloudIconCatalog.parse(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("src/main/assets/app-icons.v1.json")));
        assertEquals(pack.enabled.keySet(),pack.labels.keySet());
        assertEquals("天气",pack.labels.get("com.xiaomi.tweather"));
        assertEquals("相册",pack.labels.get("com.mitv.gallery"));
        assertEquals("Aerial Views",pack.labels.get("com.neilturner.aerialviews"));
    }

    @Test public void emptyAndDisabledCatalogsHaveNoOverrides() {
        assertTrue(read(catalog()).enabled.isEmpty());
        CloudIconCatalog disabled = read(catalog(icon("com.example.app", "示例", false, PATH)));
        assertEquals(1, disabled.count);
        assertTrue(disabled.enabled.isEmpty());
    }

    @Test public void rejectsInvalidJsonAndFieldTypes() {
        for (String input : new String[]{
                "{\"icons\":[]}", "{\"version\":1}", "{\"version\":\"1\",\"icons\":[]}",
                "{\"version\":2,\"icons\":[]}", "{\"version\":1,\"icons\":null}",
                "{\"version\":1,\"version\":1,\"icons\":[]}", "{\"version\":1,\"icons\":[],}",
                "{\"version\":1,\"icons\":[],\"extra\":false}", "{\"version\":1,\"icons\":[]}// trailing",
                "{'version':1,'icons':[]}", "{\"version\":1,\"icons\":[]}{\"version\":1,\"icons\":[]}",
                catalog(icon("com.example.app", "App", true, PATH).replace("\"enabled\":true", "\"enabled\":\"true\"")),
                catalog(icon("com.example.app", "App", true, PATH).replace("\"stroke\":0", "\"stroke\":\"0\"")),
                catalog(icon("com.example.app", "App", true, PATH).replace("\"stroke\":0", "\"stroke\":01")),
                catalog(icon("com.example.app", "App", true)),
                catalog(icon("com.example.app", "App", true, PATH.replace(",\"cap\":\"round\"", "")))
        }) invalid(input);
    }

    @Test public void rejectsDuplicatesAndInvalidLabelsOrPackagesWithinEntireCatalog() {
        String good = icon("com.example.app", "App", true, PATH);
        invalid(catalog(good, icon("com.example.app", "duplicate", false, PATH)));
        for (String name : new String[]{"example", "com..example", "1app.example", "com.1app",
                "com.ex-ample", "com.示例", "com." + "a".repeat(197)}) {
            invalid(catalog(good, icon(name, "Bad", false, PATH)));
        }
        assertEquals(1, read(catalog(icon("com.example_", "valid underscore", true, PATH))).count);
        assertEquals(1, read(catalog(icon("com." + "a".repeat(196), "🎬".repeat(60), true, PATH))).count);
        for (String label : new String[]{"", "a".repeat(61), "🎬".repeat(61), "bad\\n", "bad\\u007f",
                "bad\\u0080", "bad\\ud800"}) {
            invalid(catalog(good, icon("com.other.app", label, false, PATH)));
        }
    }

    @Test public void rejectsUnsupportedPathSyntaxAndInvisibleStroke() {
        for (String data : new String[]{"", "Z", "L 0 0", "m 0 0", "M0 0", "M  0 0", "M\\t0 0",
                " M 0 0", "M 0 0 ", "M 0,0", "M 0", "M 0 0 1 1", "M 0 0 Q 1 2 3", "M 0 0 A 1 2",
                "M 0 0 Z Z0", "M 1e2 0", "M 1.00001 0", "M -256.0001 0", "M 256.0001 0", "M NaN 0"}) {
            invalid(catalog(icon("com.example.app", "App", true, path(data))));
        }
        for (String style : new String[]{
                PATH.replace("nonzero", "none"),
                PATH.replace("nonzero", "NONZERO"),
                PATH.replace("\"cap\":\"round\"", "\"cap\":\"flat\""),
                PATH.replace("\"join\":\"round\"", "\"join\":\"arc\""),
                PATH.replace("\"stroke\":0", "\"stroke\":-1"),
                PATH.replace("\"stroke\":0", "\"stroke\":24.001"),
                PATH.replace("\"stroke\":0", "\"stroke\":1e9999")
        }) invalid(catalog(icon("com.example.app", "App", true, style)));
        assertEquals(1, read(catalog(icon("com.example.app", "App", true, path("M -256 256.0000 L 0 0")
                .replace("\"stroke\":0", "\"stroke\":24")))).enabled.size());
    }

    @Test public void enforcesTotalAndPerItemLimits() {
        List<String> icons = new ArrayList<>();
        for (int i = 0; i <= 256; i++) icons.add(icon("com.app" + i, "App", false, PATH));
        assertEquals(256, read(catalog(icons.subList(0, 256).toArray(new String[0]))).count);
        invalid(catalog(icons.toArray(new String[0])));
        assertEquals(48, read(catalog(icon("com.example.app", "App", true,
                Collections.nCopies(48, PATH).toArray(new String[0])))).enabled.get("com.example.app").size());
        invalid(catalog(icon("com.example.app", "App", true, Collections.nCopies(49, PATH).toArray(new String[0]))));
        assertEquals(1, read(catalog(icon("com.example.app", "App", true,
                path("M 0 0.0000" + " L 0 0".repeat(2729))))).count);
        invalid(catalog(icon("com.example.app", "App", true, path("M 0 0" + " L 0 0".repeat(2731)))));
        String longPath = path("M 0 0" + " L 0 0".repeat(2050));
        invalid(catalog(icon("com.example.app", "App", true, longPath, longPath)));
    }

    @Test public void boundsUtf8BytesAndDoesNotReplaceMalformedCharacters() {
        byte[] minimum = catalog().getBytes(StandardCharsets.UTF_8);
        byte[] limit = Arrays.copyOf(minimum, CloudIconCatalog.MAX_BYTES);
        Arrays.fill(limit, minimum.length, limit.length, (byte) ' ');
        assertEquals(0, CloudIconCatalog.parse(limit).count);
        assertThrows(IllegalArgumentException.class,
                () -> CloudIconCatalog.parse(Arrays.copyOf(limit, limit.length + 1)));

        byte[] malformed = catalog(icon("com.example.app", "LABEL", true, PATH)).getBytes(StandardCharsets.UTF_8);
        int offset = new String(malformed, StandardCharsets.UTF_8).indexOf("LABEL");
        malformed[offset] = (byte) 0xc3; // A leading byte followed by an ASCII character.
        assertThrows(IllegalArgumentException.class, () -> CloudIconCatalog.parse(malformed));
    }

    private static CloudIconCatalog read(String input) {
        return CloudIconCatalog.parse(input.getBytes(StandardCharsets.UTF_8));
    }

    private static void invalid(String input) {
        assertThrows(input, IllegalArgumentException.class, () -> read(input));
    }

    private static String catalog(String... icons) {
        return "{\"version\":1,\"icons\":[" + String.join(",", icons) + "]}";
    }

    private static String icon(String pkg, String label, boolean enabled, String... paths) {
        return "{\"packageName\":\"" + pkg + "\",\"label\":\"" + label + "\",\"enabled\":" + enabled
                + ",\"paths\":[" + String.join(",", paths) + "]}";
    }

    private static String path(String d) {
        return "{\"d\":\"" + d + "\",\"fill\":\"nonzero\",\"stroke\":0,\"cap\":\"round\",\"join\":\"round\"}";
    }
}
