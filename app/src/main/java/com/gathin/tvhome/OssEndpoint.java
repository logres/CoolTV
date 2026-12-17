package com.gathin.tvhome;

import java.net.URI;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Credential mode always constructs the official OSS endpoint. User-supplied paths never receive keys. */
final class OssEndpoint {
    private static final Pattern HOST=Pattern.compile("([a-z0-9][a-z0-9-]{1,61}[a-z0-9])[.]oss-([a-z][a-z0-9-]{2,34})[.]aliyuncs[.]com");
    final String bucket,region;
    private OssEndpoint(String bucket,String region) { this.bucket=bucket; this.region=region; }

    static OssEndpoint parse(String value) throws WallpaperFeed.Failure {
        try {
            String text=value.trim();
            URI uri=URI.create(text.contains("://")?text:"https://"+text);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost()==null || uri.getRawUserInfo()!=null
                    || uri.getRawQuery()!=null || uri.getRawFragment()!=null || uri.getRawAuthority().endsWith(":")
                    || uri.getPort()!=-1 && uri.getPort()!=443
                    || !uri.getRawPath().matches("(?:/|/tv/live(?:/|/_(?:catalog|icons)[.]v1[.]json)?)?"))
                throw new IllegalArgumentException();
            Matcher match=HOST.matcher(uri.getHost().toLowerCase(java.util.Locale.ROOT));
            if (!match.matches()) throw new IllegalArgumentException();
            return new OssEndpoint(match.group(1),match.group(2));
        } catch (RuntimeException invalid) {
            throw new WallpaperFeed.Failure("请使用桶的 OSS 外网域名，目录为 tv/live/");
        }
    }

    byte[] payload(char[] access,char[] secret) throws WallpaperFeed.Failure {
        if (!Pattern.matches("[A-Za-z0-9]{12,48}",CharBuffer.wrap(access)) ||
                !Pattern.matches("[A-Za-z0-9_+/=.-]{16,80}",CharBuffer.wrap(secret)))
            throw new WallpaperFeed.Failure("请检查只读访问凭证");
        byte[] header=("TVOSS1\n"+bucket+"\n"+region+"\n").getBytes(StandardCharsets.US_ASCII);
        int length=header.length+access.length+1+secret.length;
        if (length>190) throw new WallpaperFeed.Failure("配置过长，请使用较短的只读凭证");
        byte[] data=Arrays.copyOf(header,length);
        int n=header.length;
        for (char c:access) data[n++]=(byte)c;
        data[n++]='\n';
        for (char c:secret) data[n++]=(byte)c;
        return data;
    }
}
