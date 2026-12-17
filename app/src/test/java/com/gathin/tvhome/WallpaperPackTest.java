package com.gathin.tvhome;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class WallpaperPackTest {
    private static final String CATALOG = "tv/live/_catalog.v1.json";
    private static final String MEDIA = "tv/live/works/ridge/cover.jpg";
    private static final byte[] IMAGE = {1, 2, 3, 4};
    private static final byte[] OTHER = {4, 3, 2, 1};
    private static final String MD5 = "MD5";
    private static final String SHA256 = "SHA-256";

    @Rule public TemporaryFolder disk = new TemporaryFolder();

    @Test public void importsStoredAndDeflatedArchivesThroughThePublishedTree() throws Exception {
        File cache = disk.newFolder("pack-cache");
        for (int method : new int[]{ZipEntry.STORED, ZipEntry.DEFLATED}) {
            File library = disk.newFolder("library-" + method);
            byte[] archive = zip(method, files(IMAGE));
            try (WallpaperPack pack = WallpaperPack.open(source(archive), cache)) {
                assertEquals(1, cache.list().length);
                LocalImport.Result imported = pack.batch().apply(library, List.of(), (file, item) -> {
                    assertArrayEquals(IMAGE, Files.readAllBytes(file.toPath()));
                    item.width = 3840;
                    item.height = 2160;
                    return true;
                }, (file, item) -> null);
                assertEquals(1, imported.added);
                assertEquals(0, imported.skipped);
                WallpaperFeed.Item item = imported.entries.get(0);
                assertEquals("青岭", item.title);
                assertEquals("封面", item.variantLabel);
                assertEquals("local/ridge", item.workId());
                assertArrayEquals(IMAGE, Files.readAllBytes(item.local(library).toPath()));
            }
            assertEquals(0, cache.list().length);
        }
    }

    @Test public void verifiesBothHashesAndDeclaredBytesBeforeReturningAnImport() throws Exception {
        File cache = disk.newFolder("pack-cache");
        Map<String, byte[]> entries = files(IMAGE);
        entries.put(MEDIA, OTHER);
        reject(cache, zip(ZipEntry.STORED, entries)); // Both digests differ despite a valid ZIP CRC.
        entries.put(MEDIA, IMAGE);
        entries.put(CATALOG, catalog(IMAGE.length, hash(SHA256, IMAGE), hash(MD5, OTHER)));
        reject(cache, zip(ZipEntry.STORED, entries));
        entries.put(CATALOG, catalog(IMAGE.length + 1, hash(SHA256, IMAGE), hash(MD5, IMAGE)));
        reject(cache, zip(ZipEntry.STORED, entries));
    }

    @Test public void rejectsExtraFilesMissingMediaDirectoriesAndTraversal() throws Exception {
        File cache = disk.newFolder("pack-cache");
        for (String extra : List.of("tv/live/_icons.v1.json", "tv/live/works/ridge/extra.jpg",
                "tv/live/works/ridge/", "tv/live/works/ridge/../cover.jpg",
                "tv/live/works/ridge\\cover.jpg", "/tv/live/works/ridge/cover.jpg")) {
            Map<String, byte[]> entries = files(IMAGE);
            entries.put(extra, IMAGE);
            reject(cache, zip(ZipEntry.STORED, entries));
        }
        Map<String, byte[]> entries = files(IMAGE);
        entries.remove(MEDIA);
        entries.put("tv/live/works/ridge/../cover.jpg", IMAGE);
        reject(cache, zip(ZipEntry.STORED, entries));
    }

    @Test public void rejectsDuplicateNamesAndMismatchedLocalHeaders() throws Exception {
        File cache = disk.newFolder("pack-cache");
        Map<String, byte[]> entries = files(IMAGE);
        String alias = MEDIA.replace("cover", "other");
        entries.put(alias, IMAGE);
        byte[] duplicate = zip(ZipEntry.STORED, entries);
        byte[] aliasBytes = alias.getBytes(StandardCharsets.US_ASCII);
        byte[] mediaBytes = MEDIA.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i <= duplicate.length - aliasBytes.length; i++) {
            if (Arrays.equals(duplicate, i, i + aliasBytes.length, aliasBytes, 0, aliasBytes.length)) {
                System.arraycopy(mediaBytes, 0, duplicate, i, mediaBytes.length);
            }
        }
        reject(cache, duplicate);

        byte[] mismatch = zip(ZipEntry.STORED, files(IMAGE));
        mismatch[30] = 'x'; // Only the first local record's path changes.
        reject(cache, mismatch);
    }

    @Test public void boundsActualDeflateOutputAndDetectsCorruptedZipData() throws Exception {
        File cache = disk.newFolder("pack-cache");
        Map<String, byte[]> entries = files(IMAGE);
        entries.put(MEDIA, new byte[64 * 1024]);
        byte[] bomb = zip(ZipEntry.DEFLATED, entries);
        ByteBuffer bytes = littleEndian(bomb);
        int directory = bytes.getInt(bomb.length - 6);
        int descriptor = directory - 16;
        int secondEntry = directory + 46 + CATALOG.length();
        assertEquals(0x08074b50, bytes.getInt(descriptor));
        assertEquals(0x02014b50, bytes.getInt(secondEntry));
        bytes.putInt(descriptor + 12, IMAGE.length);
        bytes.putInt(secondEntry + 24, IMAGE.length);
        reject(cache, bomb);

        byte[] corrupted = zip(ZipEntry.STORED, files(IMAGE));
        ByteBuffer headers = littleEndian(corrupted);
        int mediaData = headers.getInt(corrupted.length - 6) - IMAGE.length;
        corrupted[mediaData] ^= 0x40;
        reject(cache, corrupted);
    }

    @Test public void boundsArchiveDirectoryBeforeOpeningAndRejectsTrailers() throws Exception {
        File cache = disk.newFolder("pack-cache");
        byte[] archive = zip(ZipEntry.STORED, files(IMAGE));
        reject(cache, Arrays.copyOf(archive, archive.length - 1));
        reject(cache, Arrays.copyOf(archive, archive.length + 1));
        byte[] hugeDirectory = archive.clone();
        littleEndian(hugeDirectory).putInt(archive.length - 10, 2 << 20);
        reject(cache, hugeDirectory);
    }

    @Test public void acceptsZip64DirectoryRecords() throws Exception {
        File cache = disk.newFolder("pack-cache");
        byte[] standard = zip(ZipEntry.STORED, files(IMAGE));
        int endAt = standard.length - 22;
        ByteBuffer end = littleEndian(standard);
        byte[] enlarged = Arrays.copyOf(standard, standard.length + 76);
        ByteBuffer bytes = littleEndian(enlarged);
        bytes.position(endAt);
        bytes.putInt(0x06064b50).putLong(44).putShort((short) 45).putShort((short) 45)
                .putInt(0).putInt(0).putLong(2).putLong(2)
                .putLong(end.getInt(standard.length - 10)).putLong(end.getInt(standard.length - 6));
        bytes.putInt(0x07064b50).putInt(0).putLong(endAt).putInt(1);
        bytes.putInt(0x06054b50).putInt(0).putInt(-1).putInt(-1).putInt(-1).putShort((short) 0);
        try (WallpaperPack pack = WallpaperPack.open(source(enlarged), cache)) {
            assertEquals(1, cache.list().length);
        }
        assertEquals(0, cache.list().length);
    }

    private static void reject(File cache, byte[] data) {
        assertThrows(IOException.class, () -> {
            try (WallpaperPack pack = WallpaperPack.open(source(data), cache)) {}
        });
        assertEquals(0, cache.list().length);
    }

    private static Map<String, byte[]> files(byte[] image) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(CATALOG, catalog(image.length, hash(SHA256, image), hash(MD5, image)));
        entries.put(MEDIA, image);
        return entries;
    }

    private static byte[] catalog(int length, String sha, String md5) throws Exception {
        JSONObject media = new JSONObject().put("file", "works/ridge/cover.jpg")
                .put("bytes", length).put("sha256", sha).put("etag", md5);
        JSONObject work = new JSONObject().put("title", "青岭")
                .put("variants", new JSONObject().put("cover", "封面"))
                .put("metadata", new JSONObject().put("cover", media));
        return new JSONObject().put("version", 1).put("works", new JSONObject().put("ridge", work))
                .toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String hash(String algorithm, byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(bytes));
    }

    private static byte[] zip(int method, Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(data)) {
            for (Map.Entry<String, byte[]> file : entries.entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                entry.setMethod(method);
                if (method == ZipEntry.STORED) {
                    CRC32 crc = new CRC32();
                    crc.update(file.getValue());
                    entry.setSize(file.getValue().length);
                    entry.setCrc(crc.getValue());
                }
                zip.putNextEntry(entry);
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return data.toByteArray();
    }

    private static ByteBuffer littleEndian(byte[] bytes) {
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static LocalImport.Node source(byte[] bytes) {
        return new LocalImport.Node() {
            public String name() { return "collection.cooltv"; }
            public boolean directory() { return false; }
            public List<LocalImport.Node> children() { return List.of(); }
            public InputStream open() { return new ByteArrayInputStream(bytes); }
            public long size() { return bytes.length; }
        };
    }
}
