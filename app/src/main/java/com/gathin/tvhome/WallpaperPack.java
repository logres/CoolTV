package com.gathin.tvhome;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** A fully verified private archive backing the published-tree importer. */
final class WallpaperPack implements AutoCloseable {
    private static final String PREFIX = OssWallpaperSource.PREFIX;
    private static final String CATALOG = "_catalog.v1.json";
    private static final long MAX_ARCHIVE = WallpaperFeed.MAX_TOTAL + (8L << 20);
    private static final long SPACE_RESERVE = 256L << 20;

    private final File file;
    private final ZipFile zip;
    private final LocalImport batch;

    private WallpaperPack(File file, ZipFile zip, LocalImport batch) {
        this.file = file;
        this.zip = zip;
        this.batch = batch;
    }

    static WallpaperPack open(LocalImport.Node input, File cacheDir) throws Exception {
        if (input == null || input.directory()) throw new IOException("请选择一个壁纸包文件");
        if (cacheDir == null || !cacheDir.isDirectory()) throw new IOException("壁纸包缓存不可用");
        long room = cacheDir.getUsableSpace() - SPACE_RESERVE;
        long size = input.size();
        if (size > MAX_ARCHIVE) throw new IOException("壁纸包过大");
        if (room <= 0 || size > room) throw new IOException("电视空间不足");

        File file = File.createTempFile("wallpaper-pack-", ".zip", cacheDir);
        ZipFile zip = null;
        try {
            try (InputStream in = input.open(); FileOutputStream out = new FileOutputStream(file)) {
                WallpaperFeed.copy(in, out, Math.min(MAX_ARCHIVE, room));
            }
            int count = WallpaperPackZip.check(file);
            zip = new ZipFile(file);
            return new WallpaperPack(file, zip, verifiedBatch(zip, count));
        } catch (Exception | Error problem) {
            try {
                release(file, zip);
            } catch (IOException cleanup) {
                problem.addSuppressed(cleanup);
            }
            throw problem;
        }
    }

    LocalImport batch() {
        return batch;
    }

    @Override public void close() throws IOException {
        release(file, zip);
    }

    private static void release(File file, ZipFile zip) throws IOException {
        try {
            if (zip != null) zip.close();
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static LocalImport verifiedBatch(ZipFile zip, int count) throws Exception {
        if (zip.size() != count) throw new IOException("壁纸包文件数量无效");
        Map<String, ZipEntry> entries = new HashMap<>();
        Enumeration<? extends ZipEntry> listing = zip.entries();
        while (listing.hasMoreElements()) {
            ZipEntry entry = listing.nextElement();
            if (entry.isDirectory() || entries.put(entry.getName(), entry) != null) {
                throw new IOException("壁纸包包含目录或重名文件");
            }
        }
        ZipEntry manifest = entries.remove(PREFIX + CATALOG);
        if (manifest == null || manifest.getSize() <= 0 || manifest.getSize() > PublishedCatalog.LIMIT) {
            throw new IOException("壁纸包清单缺失或过大");
        }

        byte[] buffer = new byte[64 * 1024];
        ByteArrayOutputStream json = new ByteArrayOutputStream((int) manifest.getSize());
        readEntry(zip, manifest, buffer, (bytes, length) -> json.write(bytes, 0, length));
        PublishedCatalog catalog = PublishedCatalog.parse(json.toByteArray());
        if (catalog.media.isEmpty() || entries.size() != catalog.media.size()) {
            throw new IOException("壁纸包文件与清单不一致");
        }

        Map<String, PackNode> works = new LinkedHashMap<>();
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        for (PublishedCatalog.Media media : catalog.media) {
            ZipEntry entry = entries.remove(PREFIX + media.file);
            if (entry == null || entry.getSize() != media.bytes) {
                throw new IOException("壁纸包文件缺失或大小不符");
            }
            readEntry(zip, entry, buffer, (bytes, length) -> {
                sha.update(bytes, 0, length);
                md5.update(bytes, 0, length);
            });
            if (!OssWallpaperSource.hex(sha.digest()).equals(media.sha256)
                    || !OssWallpaperSource.hex(md5.digest()).equals(media.etag)) {
                throw new IOException("壁纸包文件与清单校验值不符");
            }
            String[] path = media.file.split("/");
            PackNode work = works.computeIfAbsent(path[1], PackNode::new);
            work.children.add(new PackNode(path[2], zip, entry));
        }
        PackNode root = new PackNode("live");
        root.children.add(new PackNode(CATALOG, zip, manifest));
        PackNode workFolder = new PackNode("works");
        workFolder.children.addAll(works.values());
        root.children.add(workFolder);
        return LocalImport.tree(root, true);
    }

    private interface Chunk {
        void accept(byte[] bytes, int length);
    }

    private static void readEntry(ZipFile zip, ZipEntry entry, byte[] buffer, Chunk consume) throws IOException {
        CRC32 crc = new CRC32();
        long left = entry.getSize();
        try (InputStream in = zip.getInputStream(entry)) {
            // A corrupt deflate stream can expand beyond the central-directory size.
            // Stop after the declared length and a single byte used to check for EOF.
            while (left > 0) {
                int length = in.read(buffer, 0, (int) Math.min(left, buffer.length));
                if (length < 0) throw new IOException("壁纸包文件不完整");
                crc.update(buffer, 0, length);
                consume.accept(buffer, length);
                left -= length;
            }
            if (in.read() != -1 || crc.getValue() != entry.getCrc()) {
                throw new IOException("壁纸包文件校验失败");
            }
        }
    }

    private static final class PackNode implements LocalImport.Node {
        private final String name;
        private final ZipFile zip;
        private final ZipEntry entry;
        private final List<LocalImport.Node> children = new ArrayList<>();

        PackNode(String name) {
            this(name, null, null);
        }

        PackNode(String name, ZipFile zip, ZipEntry entry) {
            this.name = name;
            this.zip = zip;
            this.entry = entry;
        }

        public String name() { return name; }
        public boolean directory() { return entry == null; }
        public long size() { return directory() ? 0 : entry.getSize(); }
        public List<LocalImport.Node> children() { return children; }

        public InputStream open() throws IOException {
            if (directory()) throw new IOException("需要文件");
            return zip.getInputStream(entry);
        }
    }
}
