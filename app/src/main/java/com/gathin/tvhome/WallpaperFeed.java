package com.gathin.tvhome;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Platform-independent reconciliation. Only a complete listing can retire a removed key. */
final class WallpaperFeed {
    static final long MAX_BYTES = 10L * 1024 * 1024;
    static final long MAX_TOTAL = 6L * 1024 * 1024 * 1024;
    static final long MAX_VIDEO = 512L * 1024 * 1024;
    static final int MAX_FILES = 500;

    static final class Failure extends IOException {
        Failure(String message) { super(message); }
    }

    interface Source {
        List<Item> list() throws Exception;
        void download(Item item, OutputStream out) throws Exception;
    }
    interface Validator { boolean valid(File file, Item item) throws Exception; }

    static final class Item {
        final String key, etag;
        final boolean imported;
        final String sourceScope;
        private volatile String work, fileName;
        final long size;
        long stamp;
        String original = "", title = "", variantLabel = "", kit = "";
        WallpaperDesign design;
        boolean audio, preferred;
        boolean subscribed = true;
        String preferenceRevision = "", collection = "";
        int sortIndex = Integer.MAX_VALUE;
        String preferenceKey() {
            return "variant:" + workId() + (preferenceRevision.isEmpty() ? "" : ":" + preferenceRevision);
        }
        int width, height, fps;

        boolean video() { return key.toLowerCase(Locale.ROOT).endsWith(".mp4"); }

        File local(File directory) throws Exception {
            if (original.isEmpty()) return new File(directory, name());
            if (original.startsWith(".") || !new File(original).getName().equals(original) || original.indexOf('\\') >= 0)
                throw new IOException("Invalid local file");
            return new File(new File(directory.getParentFile(), video() ? "video-wallpapers" : "wallpapers"), original);
        }

        void reuse(Item old) {
            original = old.original;
            width = old.width; height = old.height; fps = old.fps; audio = old.audio;
        }

        boolean https() { return sourceScope.startsWith("https:"); }

        String source() { return imported ? "local" : https() ? "https" : "oss"; }

        String workId() {
            if (imported) return "local/" + (sourceScope.isEmpty()?"":sourceScope+"/") + catalogId();
            if (https()) return "https/" + sourceScope.substring(6) + "/" + catalogId();
            return sourceScope.isEmpty() ? catalogId() : "oss/" + sourceScope + "/" + catalogId();
        }

        String catalogId() {
            if (work != null) return work;
            String[] parts = key.substring(OssWallpaperSource.PREFIX.length()).split("/");
            return work = parts.length == 3 && parts[0].equals("works") && parts[1].matches("[a-z0-9][a-z0-9_-]{0,79}")
                    ? parts[1] : "flat/" + key.substring(OssWallpaperSource.PREFIX.length());
        }

        String variantId() {
            return key.substring(key.lastIndexOf('/') + 1, key.lastIndexOf('.'));
        }

        String specification() {
            return (variantLabel.isEmpty() ? variantId() : variantLabel) + "   " + width + " × " + height
                    + (video() ? (fps > 0 ? "   " + fps + " fps" : "") + (audio ? "   带音轨" : "   无音轨") : "");
        }

        Item(String key, String etag, long size) {
            this(key,etag,size,false);
        }

        Item(String key, String etag, long size, boolean imported) {
            this(key, etag, size, imported, "");
        }

        Item(String key, String etag, long size, boolean imported, String sourceScope) {
            this.key = key;
            this.etag = etag;
            this.size = size;
            this.imported = imported;
            this.sourceScope = sourceScope;
        }

        String label() {
            if (!title.isEmpty()) return title;
            return catalogId().startsWith("flat/") ? variantId() : catalogId();
        }

        String name() throws Exception {
            if (fileName != null) return fileName;
            String identity = sourceScope.isEmpty() ? key : sourceScope + "\n" + key;
            String revision = OssWallpaperSource.digest(identity + "\n" + etag + "\n" + size);
            return fileName = (imported ? "local-" : "oss-") + revision + key.substring(key.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        }

        boolean same(Item other) {
            return other != null && imported == other.imported && sourceScope.equals(other.sourceScope)
                    && other.size == size && other.etag.equals(etag) && other.key.equals(key);
        }

        boolean matchesLocal(File file) {
            return file != null && stamp > 0 && !Files.isSymbolicLink(file.toPath()) && file.isFile() && file.length() == size && file.lastModified() == stamp;
        }

        boolean supported() {
            return validKey(key) && size > 0 && size <= (video() ? MAX_VIDEO : MAX_BYTES) && etag != null
                    && etag.matches("\"[0-9A-Za-z_-]{1,128}\"");
        }
    }

    static boolean validKey(String key) {
        if (key == null || !key.startsWith(OssWallpaperSource.PREFIX) || key.indexOf('\\') >= 0
                || key.length() > 600 || key.matches("(?s).*\\p{Cntrl}.*")) return false;
        String relative = key.substring(OssWallpaperSource.PREFIX.length());
        for (String part : relative.split("/", -1)) {
            if (part.isEmpty() || part.startsWith(".")) return false;
        }
        return relative.matches("(?i).+\\.(jpe?g|png|webp|mp4)");
    }

    static boolean managed(String name) {
        return name != null && name.matches("(?:oss|local)-[0-9a-f]{64}\\.(jpe?g|png|webp|mp4)");
    }

    static void copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buffer = new byte[32768];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if ((limit -= n) < 0) throw new Failure("文件大小超出预期");
            out.write(buffer, 0, n);
        }
    }

    static final class Result {
        final List<Item> items = new ArrayList<>();
        int added, failed, removed, kept, adopted, excluded;
        long downloaded;
        boolean emptyGuard;
        String issue = "";
    }

    /** Reuse a pre-subscription local file only when the full single-part OSS MD5 matches. */
    static final class Existing {
        private final Map<Long,List<File>> candidates = new HashMap<>();
        private final Map<File,String> hashes = new HashMap<>();

        Existing(File directory, Set<String> reservedOriginals) {
            for (String relative : new String[]{"wallpapers", "video-wallpapers"}) {
                File root = new File(directory.getParentFile(), relative);
                File[] files = root.listFiles();
                if (files == null) continue;
                for (File f : files) if (f.isFile() && !reservedOriginals.contains(f.getName()) && !f.getName().startsWith(".")
                        && validKey(OssWallpaperSource.PREFIX + f.getName()))
                    candidates.computeIfAbsent(f.length(), ignored -> new ArrayList<>()).add(f);
            }
        }

        File match(Item item) {
            List<File> possible = candidates.get(item.size);
            if (possible == null || !item.etag.matches("\"[0-9a-fA-F]{32}\"")) return null;
            for (File f : possible) try {
                if (!f.getParentFile().getName().equals(item.video() ? "video-wallpapers" : "wallpapers")
                        || !f.getCanonicalFile().equals(f.getAbsoluteFile())
                        || item.video() != f.getName().toLowerCase(Locale.ROOT).endsWith(".mp4")) continue;
                if (!hashes.containsKey(f)) {
                    MessageDigest md = MessageDigest.getInstance("MD5");
                    long before = f.lastModified();
                    try (FileInputStream in = new FileInputStream(f)) {
                        byte[] buffer = new byte[131072];
                        int n;
                        while ((n = in.read(buffer)) != -1) md.update(buffer, 0, n);
                    }
                    if (before != f.lastModified() || item.size != f.length()) continue;
                    hashes.put(f, OssWallpaperSource.hex(md.digest()));
                }
                if (hashes.get(f).equalsIgnoreCase(item.etag.substring(1, 33))) return f;
            } catch (Exception ignored) { /* Network download remains available. */ }
            return null;
        }
    }

    static Result refresh(Source source, File directory, List<Item> previous, Validator validator) throws Exception {
        return refresh(source, directory, previous, Collections.emptySet(), validator);
    }

    static Result refresh(Source source, File directory, List<Item> previous,
                          Set<String> reservedOriginals, Validator validator) throws Exception {
        List<Item> remote = source.list(); // failure leaves previous index unchanged
        if (!directory.isDirectory() && !directory.mkdirs()) throw new Failure("缓存目录不可用");
        Map<String,Item> old = new LinkedHashMap<>();
        for (Item item : previous) old.put(item.key, item);
        Set<String> seen = new HashSet<>();
        long total = 0, pictures = 0;
        for (Item item : remote) {
            if (!validKey(item.key)) continue;
            if (!seen.add(item.key)) throw new Failure("清单有重复文件，请重试");
            if (seen.size() > MAX_FILES) throw new Failure("最多 500 个文件");
            if (!item.subscribed) continue;
            if (item.supported()) total += item.size;
            if (item.supported() && !item.video()) pictures += item.size;
            if (total > MAX_TOTAL || pictures > MAX_TOTAL / 6)
                throw new Failure("超出 500 个文件、图片 1 GiB 或总计 6 GiB 上限");
        }
        Result r = new Result();
        Existing originals = new Existing(directory, reservedOriginals);
        for (Item item : remote) {
            if (!validKey(item.key)) continue;
            Item prior = old.remove(item.key);
            // An opt-out is a visibility decision. Keep the last cached revision, including
            // any pinned path, and never fetch new bytes until the work is re-enabled.
            if (!item.subscribed) {
                r.excluded++;
                if (prior != null) {
                    prior.subscribed = false;
                    r.items.add(prior);
                }
                continue;
            }
            try {
                if (!item.supported()) throw new Failure("图片限 10 MiB，MP4 限 512 MiB");
                File dest = item.same(prior) ? prior.local(directory) : null;
                boolean cached = dest != null && prior.matchesLocal(dest) && prior.width > 0;
                if (cached) {
                    item.reuse(prior);
                    r.kept++;
                } else if ((dest = originals.match(item)) != null) {
                    if (!validator.valid(dest, item)) throw new Failure("本地同版文件无法解码");
                    item.original = dest.getName();
                    r.adopted++;
                } else {
                    item.original = "";
                    dest = new File(directory, item.name());
                    if (directory.getUsableSpace() < item.size + 256L * 1024 * 1024)
                        throw new Failure("电视可用空间不足");
                    File temp = new File(directory, item.name() + ".part");
                    try {
                        try (FileOutputStream out = new FileOutputStream(temp)) {
                            source.download(item, out);
                            out.getFD().sync();
                        }
                        if (temp.length() != item.size || !validator.valid(temp, item))
                            throw new Failure("文件不完整或图片无法解码");
                        Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                        r.added++;
                        r.downloaded += item.size;
                    } finally {
                        if (temp.isFile()) temp.delete();
                    }
                }
                item.stamp = dest.lastModified();
                r.items.add(item);
            } catch (Exception error) {
                if (item.https()) throw error; // Static releases are committed as complete editions.
                if (r.failed++ == 0) r.issue = error instanceof Failure ? error.getMessage() : "网络或存储暂时不可用";
                if (prior != null && prior.local(directory).length() == prior.size) {
                    prior.subscribed = true;
                    r.items.add(prior);
                }
                // Avoid repeating timeouts hundreds of times on a disconnected TV.
                if (error instanceof java.net.SocketException || error instanceof java.net.SocketTimeoutException
                        || error instanceof java.net.UnknownHostException) throw error;
            }
        }
        if (r.items.isEmpty() && !previous.isEmpty() && r.excluded == 0) {
            r.emptyGuard = true;
            r.items.addAll(previous);
        } else {
            r.removed = old.size();
        }
        return r;
    }
}
