package com.gathin.tvhome;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Small, versioned request and response frames for the permission-protected receiver. */
final class WallpaperAgentProtocol {
    static final String PREFIX="COOLTV1_";
    private static final Pattern FRAME=Pattern.compile("[A-Za-z0-9_-]{1,4096}");
    private static final Pattern TOKEN=Pattern.compile("[0-9a-f]{32}");
    private static final Pattern TEXT=Pattern.compile("[^\\p{Cc}\\p{Cs}]{1,600}");
    private WallpaperAgentProtocol() { }

    static final class Invalid extends Exception {
        Invalid(String message) { super(message); }
    }

    static final class Request {
        final String op,token,id,variant,source,fingerprint,url,scope,name,library;
        final int offset,limit,number;

        Request(JSONObject fields) throws Invalid {
            op=text(fields,"op",false);
            List<String> allowed;
            switch (op) {
                case "cleanup": allowed=Arrays.asList("op","fingerprint"); break;
                case "storage": case "status": case "dock": allowed=Arrays.asList("op"); break;
                case "icons": allowed=Arrays.asList("op","app"); break;
                case "setIcons": allowed=Arrays.asList("op","source"); break;
                case "list": allowed=Arrays.asList("op","offset","limit"); break;
                case "import": allowed=Arrays.asList("op","token","fingerprint","name"); break;
                case "stopIcons": allowed=Arrays.asList("op","scope","token"); break;
                case "subscribeIcons": case "subscribe": allowed=Arrays.asList("op","token","url","source"); break;
                case "unsubscribe": allowed=Arrays.asList("op","source","scope"); break;
                case "oss": allowed=Arrays.asList("op","token","source","library"); break;
                case "refresh": allowed=Arrays.asList("op","token","source"); break;
                case "result": allowed=Arrays.asList("op","token"); break;
                case "use": allowed=Arrays.asList("op","id","variant","source","scope"); break;
                case "preset": allowed=Arrays.asList("op","number"); break;
                default: throw new Invalid("命令无效");
            }
            for (Iterator<String> keys=fields.keys();keys.hasNext();) {
                if (!allowed.contains(keys.next())) throw new Invalid("请求包含未知字段");
            }
            Object suppliedToken=fields.opt("token");
            token=suppliedToken instanceof String?(String)suppliedToken:null;
            if (allowed.contains("token") && !validToken(token)) throw new Invalid("任务令牌无效");
            fingerprint=text(fields,"fingerprint",!"import".equals(op) && !"cleanup".equals(op));
            if (fingerprint!=null && !fingerprint.matches("[a-f0-9]{64}")) throw new Invalid("传输摘要无效");
            boolean iconCommand="icons".equals(op) || "setIcons".equals(op);
            id=iconCommand ? text(fields,"app",true) : "use".equals(op)?text(fields,"id",false):null;
            if (iconCommand && id!=null && (id.length()>200 ||
                    !id.matches("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+")))
                throw new Invalid("应用包名无效");
            variant=text(fields,"variant",true);
            source=text(fields,"source",true);
            name=text(fields,"name",true);
            library=text(fields,"library",true);
            if (name!=null && !IconLibrary.validName(name)) throw new Invalid("名称无效");
            if ("setIcons".equals(op)) {
                if (!IconPlan.whole(source)) throw new Invalid("请选择一个图标库");
            } else if ("oss".equals(op)) {
                if (source==null || !source.matches("(?:icons|wallpapers)-(?:once|sync|pause)|icons-(?:replace|update)"))
                    throw new Invalid("OSS 操作无效");
                if (library!=null && (!source.matches("icons-(?:once|replace|update)") || !IconLibrary.remote(library)))
                    throw new Invalid("图标库无效");
            } else if (("subscribe".equals(op) || "subscribeIcons".equals(op)) && source!=null && !"oss".equals(source))
                throw new Invalid("订阅类型无效");
            else if (source!=null && !source.equals("local") && !source.equals("oss") && !source.equals("https"))
                throw new Invalid("来源无效");
            if ("refresh".equals(op) && "local".equals(source)) throw new Invalid("本地图库不支持远程刷新");
            if ("unsubscribe".equals(op) && !"https".equals(source)) throw new Invalid("仅能停止 HTTPS 订阅");
            scope=text(fields,"scope",!"stopIcons".equals(op));
            if (scope!=null && !scope.matches("[0-9a-f]{64}")) throw new Invalid("来源编号无效");
            if ("subscribe".equals(op) || "subscribeIcons".equals(op)) {
                try { url=HttpsWallpaperSource.address(text(fields,"url",false),"subscribeIcons".equals(op)).toASCIIString(); }
                catch (WallpaperFeed.Failure invalid) { throw new Invalid(invalid.getMessage()); }
            } else url=null;
            offset=integer(fields,"offset",0,0,Integer.MAX_VALUE);
            limit=integer(fields,"limit",20,1,50);
            number="preset".equals(op)?integer(fields,"number",0,1,5):0;
            if ("preset".equals(op) && number==0) throw new Invalid("预设编号无效");
        }
    }

    static boolean validToken(String token) { return token!=null && TOKEN.matcher(token).matches(); }

    static Request decode(String encoded) throws Invalid {
        if (encoded==null || !FRAME.matcher(encoded).matches()) throw new Invalid("请求编码无效");
        JSONObject fields;
        try {
            byte[] bytes=Base64.getUrlDecoder().decode(encoded);
            if (!Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(encoded)) throw new IllegalArgumentException();
            String raw=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            fields=readFields(raw);
        } catch (Exception invalid) {
            throw new Invalid("请求格式无效");
        }
        return new Request(fields);
    }

    private static JSONObject readFields(String raw) throws JSONException {
        JsonTokens parser=new JsonTokens(raw);
        parser.take('{');
        JSONObject fields=new JSONObject();
        Set<String> seen=new HashSet<>();
        if (!parser.maybe('}')) {
            do {
                String field=parser.field(seen);
                switch (field) {
                    case "offset": case "limit": case "number":
                        fields.put(field,Long.parseLong(parser.number()));
                        break;
                    default: fields.put(field,parser.string());
                }
            } while (parser.maybe(','));
            parser.take('}');
        }
        if (!parser.finished()) throw new IllegalArgumentException();
        return fields;
    }

    private static String text(JSONObject json,String name,boolean optional) throws Invalid {
        if (optional && !json.has(name)) return null;
        Object value=json.opt(name);
        if (!(value instanceof String) || !TEXT.matcher((String)value).matches()) throw new Invalid("请求字段无效");
        return (String)value;
    }

    private static int integer(JSONObject json,String name,int fallback,int min,int max) throws Invalid {
        if (!json.has(name)) return fallback;
        Object value=json.opt(name);
        if (value instanceof Integer || value instanceof Long) {
            long count=((Number)value).longValue();
            if (count>=min && count<=max) return (int)count;
        }
        throw new Invalid("请求数值超出范围");
    }

    static JSONObject object(Object... pairs) {
        JSONObject json=new JSONObject();
        try {
            for (int i=0;i<pairs.length;i+=2) json.put((String)pairs[i],pairs[i+1]);
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        return json;
    }

    static String encode(JSONObject json) {
        return PREFIX+Base64.getUrlEncoder().withoutPadding().encodeToString(json.toString().getBytes(StandardCharsets.UTF_8));
    }
}
