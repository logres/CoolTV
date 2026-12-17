package com.gathin.tvhome;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

/** A public static directory. No request ever uses an OSS client, headers or credentials. */
final class HttpsWallpaperSource implements WallpaperFeed.Source {
    interface Transport { void read(URI url, OutputStream target, long limit) throws Exception; }
    interface Publish { void commit(List<WallpaperFeed.Item> complete) throws Exception; }

    static URI address(String input) throws WallpaperFeed.Failure { return address(input,false); }

    static URI address(String input,boolean icons) throws WallpaperFeed.Failure {
        try {
            URI supplied = new URI(input.trim());
            String host = supplied.getHost();
            String path = supplied.getRawPath();
            int port = supplied.getPort();
            if (!"https".equalsIgnoreCase(supplied.getScheme()) || host == null || host.isEmpty()
                    || supplied.getRawUserInfo() != null || supplied.getRawQuery() != null
                    || supplied.getRawFragment() != null || supplied.getRawAuthority().endsWith(":")
                    || port == 0 || port > 65535 || !path.matches("[a-zA-Z0-9./_~-]*") || path.contains("//"))
                throw new IllegalArgumentException();
            for (String part : path.split("/")) if ("..".equals(part) || ".".equals(part))
                throw new IllegalArgumentException();
            if (icons && !path.endsWith(".coolicons") && !path.endsWith(".json"))
                throw new WallpaperFeed.Failure("请输入 .coolicons 或 .json 的 HTTPS 链接");
            if (!icons && !path.endsWith(".json")) path += (path.endsWith("/") ? "" : "/") + "index.json";
            URI value = new URI("https", null, host.toLowerCase(Locale.ROOT), port == 443 ? -1 : port, path, null, null);
            if (value.toString().length() > 600) throw new IllegalArgumentException();
            return value;
        } catch (WallpaperFeed.Failure issue) { throw issue; }
        catch (Exception invalid) {
            throw new WallpaperFeed.Failure("请输入不含账号、参数和片段的 HTTPS 地址");
        }
    }

    private final URI manifest;
    private final String scope;
    private final Transport transport;
    private final Map<String,PublishedCatalog.Media> entries = new HashMap<>();
    private PublishedCatalog catalog;

    HttpsWallpaperSource(URI address) throws Exception { this(address,HttpsWallpaperSource::fetch); }

    HttpsWallpaperSource(URI address,Transport transport) throws Exception {
        this.manifest = address(address.toASCIIString());
        this.scope = "https:" + OssWallpaperSource.digest(manifest.toASCIIString());
        this.transport = transport;
    }

    private static void fetch(URI url, OutputStream target, long limit) throws Exception {
        read(url,target,limit,null);
    }

    /** A conditional request is sent only when the corresponding verified body is available. */
    static String read(URI url,OutputStream target,long limit,String previous) throws Exception {
        HttpsURLConnection connection = (HttpsURLConnection) url.toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept-Encoding","identity");
            if (previous!=null) connection.setRequestProperty("If-None-Match",previous);
            int code = connection.getResponseCode();
            if (previous!=null && code==304) return null;
            if (code != 200) throw new WallpaperFeed.Failure(code >= 300 && code < 400
                    ? "请使用重定向后的 HTTPS 地址" : "订阅站点返回 " + code);
            if (connection.getContentLengthLong() > limit)
                throw new WallpaperFeed.Failure("响应超过文件上限");
            try (InputStream input = connection.getInputStream()) {
                WallpaperFeed.copy(input, target, limit);
            }
            String tag=connection.getHeaderField("ETag");
            return tag==null?"":tag;
        } finally { connection.disconnect(); }
    }

    @Override public List<WallpaperFeed.Item> list() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        transport.read(manifest, buffer, PublishedCatalog.LIMIT);
        catalog = PublishedCatalog.parse(buffer.toByteArray());
        entries.clear();
        List<WallpaperFeed.Item> result = new ArrayList<>();
        for (PublishedCatalog.Media media : catalog.media) {
            String key = OssWallpaperSource.PREFIX + media.file;
            entries.put(key, media);
            // The file name and cache identity include the SHA-256, not an HTTP server's weak ETag.
            result.add(new WallpaperFeed.Item(key, "\"" + media.sha256 + "\"", media.bytes, false, scope));
        }
        return result;
    }

    @Override public void download(WallpaperFeed.Item item,OutputStream target) throws Exception {
        PublishedCatalog.Media media = entries.get(item.key);
        if (media == null || !scope.equals(item.sourceScope)) throw new IOException();
        MessageDigest sha = MessageDigest.getInstance("SHA-256"), md5 = MessageDigest.getInstance("MD5");
        // Only validated works/<id>/<variant>.<ext> names can pass the shared manifest reader.
        transport.read(manifest.resolve(media.file),new DigestOutputStream(new DigestOutputStream(target,sha),md5),media.bytes);
        if (!media.sha256.equals(OssWallpaperSource.hex(sha.digest())) || !media.etag.equals(OssWallpaperSource.hex(md5.digest())))
            throw new WallpaperFeed.Failure("文件与清单不一致");
    }

    WallpaperFeed.Result refresh(File folder, List<WallpaperFeed.Item> before,
                                 WallpaperFeed.Validator validate, Publish publish) throws Exception {
        if (folder == null) throw new WallpaperFeed.Failure("存储不可用");
        List<File> fresh = new ArrayList<>();
        try {
            // Only files created during this refresh are eligible for rollback.
            WallpaperFeed.Source batch = new WallpaperFeed.Source() {
                public List<WallpaperFeed.Item> list() throws Exception { return HttpsWallpaperSource.this.list(); }
                public void download(WallpaperFeed.Item item, OutputStream target) throws Exception {
                    File dest = item.local(folder);
                    if (!dest.exists()) fresh.add(dest);
                    HttpsWallpaperSource.this.download(item,target);
                }
            };
            WallpaperFeed.Result result = WallpaperFeed.refresh(batch,folder,WallpaperIndex.cloud(before,scope),
                    Collections.emptySet(), validate);
            if (result.failed != 0 || result.emptyGuard || result.items.size() != entries.size())
                throw new WallpaperFeed.Failure("未收到完整订阅");
            for (WallpaperFeed.Item item : result.items) {
                WallpaperIndex.annotate(item,catalog.works.getJSONObject(item.catalogId()));
                item.design = entries.get(item.key).design;
            }
            publish.commit(WallpaperIndex.mergeCloud(before,result.items,scope));
            fresh.clear();
            return result;
        } finally {
            for (File file:fresh) try { Files.deleteIfExists(file.toPath()); } catch (IOException ignored) {}
        }
    }
}
