package com.gathin.tvhome;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.Proxy;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;
import javax.xml.parsers.SAXParserFactory;

/** Read-only OSS V4 client. No arbitrary hosts, redirects, proxies, URLs or stateful credentials in the APK. */
final class OssWallpaperSource implements WallpaperFeed.Source {
    static final String PREFIX = "tv/live/";
    static final String ICONS_KEY = PREFIX + "_icons.v1.json";
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.US)
            .withZone(ZoneOffset.UTC);
    private static final String HEX = "0123456789ABCDEF";
    private static final String ALGO = "OSS4-HMAC-SHA256";
    private final String bucket, region, id, secret;
    OssWallpaperSource(String bucket, String region, String id, String secret) {
        if (!bucket.matches("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]") || !region.matches("[a-z][a-z0-9-]{2,34}")
                || !id.matches("[a-zA-Z0-9]{12,48}") || !secret.matches("[a-zA-Z0-9_+/=.-]{16,80}"))
            throw new IllegalArgumentException("配对参数无效");
        this.bucket = bucket;
        this.region = region;
        this.id = id;
        this.secret = secret;
    }

    static String encode(String value, boolean keepSlash) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 255;
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                    || "-_.~".indexOf(c) >= 0 || keepSlash && c == '/') out.append((char)c);
            else out.append('%').append(HEX.charAt(c >> 4)).append(HEX.charAt(c & 15));
        }
        return out.toString();
    }

    static String digest(String value) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    String host() { return bucket+".oss-"+region+".aliyuncs.com"; }

    String scope() throws Exception {
        return digest(region + "\n" + bucket);
    }

    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(HEX.charAt((b & 255) >> 4)).append(HEX.charAt(b & 15));
        return out.toString().toLowerCase(Locale.ROOT);
    }

    private static byte[] sign(byte[] key, String value) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
    }

    String authorization(String path, String query, String time) throws Exception {
        String day = time.substring(0, 8);
        String scope = day + "/" + region + "/oss/aliyun_v4_request";
        String canonical = "GET\n/" + bucket + "/" + path + "\n" + query
                + "\nx-oss-content-sha256:UNSIGNED-PAYLOAD\nx-oss-date:" + time + "\n\n\nUNSIGNED-PAYLOAD";
        String data = ALGO + "\n" + time + "\n" + scope + "\n" + digest(canonical);
        byte[] daily = sign(("aliyun_v4" + secret).getBytes(StandardCharsets.UTF_8), day);
        byte[] key = sign(sign(sign(daily, region), "oss"), "aliyun_v4_request");
        return ALGO + " Credential=" + id + "/" + scope + ",Signature=" + hex(sign(key, data));
    }

    private HttpsURLConnection open(String path, String query) throws Exception {
        String time = UTC.format(Instant.now());
        URL url = new URL("https://" + bucket + ".oss-" + region + ".aliyuncs.com/" + path
                + (query.isEmpty() ? "" : "?" + query));
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection(Proxy.NO_PROXY);
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("Accept-Encoding", "identity");
        conn.setRequestProperty("x-oss-content-sha256", "UNSIGNED-PAYLOAD");
        conn.setRequestProperty("x-oss-date", time);
        conn.setRequestProperty("Authorization", authorization(path, query, time));
        return conn;
    }

    private static void check(HttpsURLConnection conn) throws IOException {
        int code = conn.getResponseCode();
        if (code != 200) throw new WallpaperFeed.Failure(code == 403 ? "没有读取权限或电视时间不准"
                : code == 412 ? "OSS 仓库正在更新" : "OSS 请求失败 " + code);
    }

    static String query(String continuation) {
        return (continuation.isEmpty() ? "" : "continuation-token=" + encode(continuation, false) + "&")
                + "encoding-type=url&list-type=2&max-keys=200&prefix=" + encode(PREFIX, false);
    }

    @Override public List<WallpaperFeed.Item> list() throws Exception {
        List<WallpaperFeed.Item> result = new ArrayList<>();
        String token = "";
        Set<String> seen = new HashSet<>();
        do {
            if (seen.size() >= 10 || !seen.add(token)) throw new WallpaperFeed.Failure("目录分页异常或过大");
            HttpsURLConnection conn = open("", query(token));
            try {
                check(conn);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = conn.getInputStream()) { WallpaperFeed.copy(in, out, 1024 * 1024); }
                Page page = parse(new String(out.toByteArray(), StandardCharsets.UTF_8), bucket);
                result.addAll(page.objects);
                token = page.next;
            } finally {
                conn.disconnect();
            }
        } while (!token.isEmpty());
        return result;
    }

    @Override public void download(WallpaperFeed.Item item, OutputStream out) throws Exception {
        boolean icons = IconLibrary.fromKey(item.key)!=null && CloudIconCache.validObject(item.etag, item.size);
        if (!icons && !WallpaperFeed.validKey(item.key) && !(item.key.equals(PREFIX + "_catalog.v1.json")
                && item.size > 0 && item.size <= 1024 * 1024 && item.etag.matches("\"[0-9a-zA-Z_-]{1,128}\""))) throw new IOException("Invalid object");
        HttpsURLConnection conn = open(encode(item.key, true), "");
        try {
            conn.setRequestProperty("If-Match", item.etag);
            check(conn);
            if (!item.etag.equals(conn.getHeaderField("ETag"))) throw new WallpaperFeed.Failure("OSS 版本已变化");
            String expected = conn.getHeaderField("x-oss-meta-sha256");
            MessageDigest check = MessageDigest.getInstance("SHA-256");
            try (InputStream in = conn.getInputStream()) {
                WallpaperFeed.copy(in, expected == null ? out : new java.security.DigestOutputStream(out, check), item.size);
            }
            if (expected != null && !expected.equalsIgnoreCase(hex(check.digest())))
                throw new WallpaperFeed.Failure("文件校验失败");
        } finally {
            conn.disconnect();
        }
    }

    static Page parse(String body, String bucket) throws Exception {
        // Only the list response is accepted. No DTD, entities or external resources.
        if (body.contains("<!")) throw new IOException("Invalid XML");
        Page page = new Page();
        SAXParserFactory.newInstance().newSAXParser().parse(new InputSource(new StringReader(body)), page);
        if (!bucket.equals(page.bucket) || !PREFIX.equals(page.prefix) || !page.encoded
                || !page.complete || page.count != page.objects.size()
                || page.truncated == null || page.truncated == page.next.isEmpty()) {
            throw new WallpaperFeed.Failure("清单不完整");
        }
        return page;
    }

    static final class Page extends DefaultHandler {
        final List<WallpaperFeed.Item> objects = new ArrayList<>();
        String next = "", prefix, bucket, key, etag;
        Boolean truncated;
        boolean complete, encoded, inObject;
        int count = -1, depth;
        long size;
        private final StringBuilder text = new StringBuilder();
        @Override public void startElement(String uri, String local, String name, Attributes a) throws SAXException {
            text.setLength(0);
            depth++;
            if (depth > 6 || depth == 1 && !name.equals("ListBucketResult")) throw new SAXException("Bad list");
            if (depth == 2 && name.equals("Contents")) { inObject = true; key = etag = null; size = -1; }
        }
        @Override public void characters(char[] buf, int start, int len) { text.append(buf, start, len); }
        private static String decode(String s) throws SAXException {
            try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); }
            catch (Exception e) { throw new SAXException("Bad encoding"); }
        }
        @Override public void endElement(String uri, String local, String name) throws SAXException {
            String s = text.toString();
            if (depth == 3 && inObject) switch (name) {
                case "Key": key = decode(s); break;
                case "ETag": etag = s; break;
                case "Size": size = Long.parseLong(s); break;
                default: break;
            }
            if (depth == 2) switch (name) {
                case "Name": bucket = s; break;
                case "EncodingType": encoded = s.equals("url"); break;
                case "Prefix": prefix = decode(s); break;
                case "IsTruncated":
                    if (!s.equals("false") && !s.equals("true")) throw new SAXException("Bad continuation");
                    truncated = Boolean.valueOf(s); break;
                case "NextContinuationToken": next = s; break;
                case "KeyCount": count = Integer.parseInt(s); break;
                case "Contents":
                    if (key == null || !key.startsWith(PREFIX) || size < 0 || etag == null)
                        throw new SAXException("Incomplete object");
                    objects.add(new WallpaperFeed.Item(key, etag, size));
                    inObject = false; break;
                default: break;
            }
            if (--depth == 0) complete = true;
        }
    }
}
