package com.gathin.tvhome;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Imports are additive. Only a same-ID, same-version import can update an existing local entry. */
final class LocalImport implements AutoCloseable {
    private WallpaperPack archive;
    private final List<File> uncommitted = new ArrayList<>();

    static LocalImport pack(Node input, File cacheDir) throws Exception {
        WallpaperPack archive = WallpaperPack.open(input,cacheDir);
        LocalImport batch = archive.batch();
        batch.archive = archive;
        return batch;
    }

    static LocalImport icons(Node node) throws IOException {
        if (node.directory()) throw new IOException();
        LocalImport batch = new LocalImport();
        batch.icons = read(node,CloudIconCatalog.MAX_BYTES);
        CloudIconCatalog.parse(batch.icons);
        return batch;
    }

    void committed() { uncommitted.clear(); }

    @Override public void close() throws IOException {
        for (File file : uncommitted) {
            try { Files.deleteIfExists(file.toPath()); } catch (IOException ignored) {}
        }
        uncommitted.clear();
        if (archive != null) archive.close();
    }
    private static final int MAX_CATALOG = 1 << 20;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,79}");
    private static final String PREFIX = OssWallpaperSource.PREFIX + "works/";

    interface Node {
        String name();
        boolean directory();
        List<Node> children() throws IOException;
        InputStream open() throws IOException;
        long size();
    }

    private static final class Pick {
        final Node source;
        final String work,variant,extension;
        Pick(Node source, String work, String variant, String extension) {
            this.source=source; this.work=work; this.variant=variant; this.extension=extension;
        }
        String key(String id) { return PREFIX+id+"/"+variant+"."+extension; }
    }

    private final List<Pick> picks=new ArrayList<>();
    private final Set<String> names=new HashSet<>();
    private JSONObject titles;
    private byte[] icons;
    private String kit="", kitScope="";
    String iconId=IconPlan.LOCAL;
    LocalImport named(String title) throws Exception {
        if (title==null || title.isEmpty()) return this;
        if (!IconLibrary.validName(title)) throw new IOException("资源名称无效");
        if (icons!=null) iconId="local:"+title;
        else { kit=title; kitScope=OssWallpaperSource.digest("kit-v1/"+title); }
        return this;
    }

    private int rejected;
    private String issue="";

    static LocalImport files(List<Node> files) throws IOException {
        LocalImport batch=new LocalImport();
        for (Node file : files) if (!file.directory()) batch.add(file,null);
        return batch;
    }

    // Only traverse the published structure. Never recursively scan unrelated folders on a USB drive.
    static LocalImport tree(Node root) throws Exception {
        return tree(root,false);
    }

    static LocalImport tree(Node root,boolean requireCatalog) throws Exception {
        Map<String,Node> children=index(root);
        if (!requireCatalog && children.containsKey("tv")) children=index(children.get("tv"));
        if (!requireCatalog && children.containsKey("live")) children=index(children.get("live"));
        if (requireCatalog && !children.containsKey("_catalog.v1.json")) throw new IOException("缺少作品目录");
        if (!children.containsKey("works") && !children.containsKey("_catalog.v1.json"))
            return files(new ArrayList<>(children.values()));
        LocalImport batch=new LocalImport();
        Node catalog=children.get("_catalog.v1.json");
        if (catalog!=null) {
            JSONObject data=new JSONObject(new String(read(catalog,MAX_CATALOG),StandardCharsets.UTF_8));
            if (data.optInt("version")!=1) throw new IOException("作品目录版本不支持");
            batch.titles=data.getJSONObject("works");
        }
        if (children.containsKey("works")) {
            for (Node work:index(children.get("works")).values()) {
                if (!work.directory() || !ID.matcher(work.name()).matches()) continue;
                for(Node file:index(work).values()) if(!file.directory()) batch.add(file,work.name());
            }
        }
        return batch;
    }

    private static Map<String,Node> index(Node node) throws IOException {
        if (!node.directory()) throw new IOException("需要选择目录");
        Map<String,Node> out=new LinkedHashMap<>();
        for (Node file:node.children()) {
            String name=file.name();
            if (name==null || name.startsWith(".") || name.contains("/") || name.contains("\\")) continue;
            if (out.size()>=1024 || out.put(name,file)!=null) throw new IOException("目录过大或包含重名文件");
        }
        return out;
    }

    private static byte[] read(Node node,int limit) throws IOException {
        try (InputStream in=node.open(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            WallpaperFeed.copy(in,out,limit);
            return out.toByteArray();
        }
    }

    private void add(Node file,String id) throws IOException {
        String name=file.name();
        if (name==null || name.startsWith(".")) return;
        int dot=name.lastIndexOf('.');
        if (dot<=0 || !WallpaperFeed.validKey(OssWallpaperSource.PREFIX+name)) return;
        String variant=id==null?"original":name.substring(0,dot);
        if (!ID.matcher(variant).matches()) throw new IOException("版本 ID 无效");
        if (id!=null && !names.add(id+"/"+variant)) throw new IOException("版本 ID 重复");
        if (picks.size()>=WallpaperFeed.MAX_FILES) throw new IOException("单次导入最多 500 个版本");
        picks.add(new Pick(file,id,variant,name.substring(dot+1).toLowerCase(Locale.ROOT)));
    }

    static final class Result {
        final List<WallpaperFeed.Item> entries;
        final int added,updated,reused,skipped;
        final String issue;
        final byte[] icons;
        Result(List<WallpaperFeed.Item> all,int added,int updated,int reused,int skipped,String issue,byte[] icons) {
            this.entries=all; this.added=added; this.updated=updated; this.reused=reused;
            this.skipped=skipped; this.issue=issue; this.icons=icons;
        }
        String summary() {
            if (icons!=null) return "已导入图标库";
            String s="新增 "+added+"   更新 "+updated+"   已有 "+reused;
            return skipped==0 ? s : s+"   跳过 "+skipped+"  "+issue;
        }
    }

    interface Recommender {
        WallpaperDesign inspect(File file, WallpaperFeed.Item item);
    }

    Result apply(File folder,List<WallpaperFeed.Item> previous,WallpaperFeed.Validator validator) throws Exception {
        return apply(folder, previous, validator, LocalWallpaperDesign::inspect);
    }

    Result apply(File folder, List<WallpaperFeed.Item> previous, WallpaperFeed.Validator validator,
                 Recommender recommender) throws Exception {
        if (icons!=null) return new Result(previous,0,0,0,0,"",icons);
        if (folder==null || !folder.isDirectory() && !folder.mkdirs()) throw new IOException("存储不可用");
        if (picks.isEmpty()) throw new IOException("没有找到图片或视频");
        Map<String,WallpaperFeed.Item> local=new LinkedHashMap<>();
        long total=0,pictures=0;
        for (WallpaperFeed.Item f:previous) if(f.imported) {
            local.put(LocalWallpapers.id(f),f);
            total+=f.size;
            if (!f.video()) pictures+=f.size;
        }
        List<WallpaperFeed.Item> named=new ArrayList<>();
        for (Pick p:picks) if (p.work!=null)
            named.add(new WallpaperFeed.Item(p.key(p.work),"",0,true));
        if (titles!=null) WallpaperIndex.select(titles,named);
        int added=0, updated=0, reused=0, pos=0;
        for (Pick pick:picks) {
            if (pick.work!=null) {
                WallpaperFeed.Item namedItem=named.get(pos++);
                if (!namedItem.subscribed) continue;
            }
            File part=File.createTempFile("import-", ".part",folder);
            try {
                boolean video=pick.extension.equals("mp4");
                long limit=video ? WallpaperFeed.MAX_VIDEO : WallpaperFeed.MAX_BYTES;
                long room=folder.getUsableSpace()-(256L<<20);
                if (room<=0 || pick.source.size()>room) throw new WallpaperFeed.Failure("电视空间不足");
                MessageDigest md5=MessageDigest.getInstance("MD5"),sha=MessageDigest.getInstance("SHA-256");
                try (InputStream in=pick.source.open(); FileOutputStream out=new FileOutputStream(part)) {
                    byte[] buffer=new byte[64*1024];
                    long left=Math.min(limit,room);
                    int n;
                    while((n=in.read(buffer))!=-1) {
                        if ((left-=n)<0) throw new WallpaperFeed.Failure("文件太大或空间不足");
                        sha.update(buffer,0,n); md5.update(buffer,0,n);
                        out.write(buffer,0,n);
                    }
                    out.getFD().sync();
                }
                String hash=OssWallpaperSource.hex(sha.digest());
                String work=pick.work==null?"file-"+hash:pick.work;
                WallpaperFeed.Item f=new WallpaperFeed.Item(pick.key(work),"\""+OssWallpaperSource.hex(md5.digest())+"\"",part.length(),true,kitScope);
                f.kit=kit;
                if (!f.supported() || pick.source.size()>0 && pick.source.size()!=f.size)
                    throw new WallpaperFeed.Failure("文件不完整");
                if (pick.work!=null && titles!=null) {
                    JSONObject details=titles.getJSONObject(work);
                    JSONObject metadata=details.optJSONObject("metadata");
                    JSONObject version=metadata==null ? null : metadata.optJSONObject(pick.variant);
                    if (version!=null && (version.has("etag") && !WallpaperDesign.matchesEtag(f.etag,version.opt("etag"))
                            || version.has("sha256") && !hash.equalsIgnoreCase(version.optString("sha256"))))
                        throw new WallpaperFeed.Failure("文件与清单不一致");
                    WallpaperIndex.annotate(f,details);
                    // The imported work/version path identifies an entry even when no hash was supplied.
                    // All hashes that the manifest declares have been checked against the staged bytes.
                    if (version != null) f.design = WallpaperDesign.read(version.optJSONObject("design"));
                }
                if (f.title.isEmpty()) f.title = defaultTitle(pick);
                String id=LocalWallpapers.id(f);
                WallpaperFeed.Item old=local.get(id);
                long next=total+f.size-(old==null?0:old.size);
                long pics=pictures+(video?0:f.size)-(old!=null && !old.video()?old.size:0);
                if (local.size()>=WallpaperFeed.MAX_FILES && old==null || next>WallpaperFeed.MAX_TOTAL
                        || pics>WallpaperFeed.MAX_TOTAL/6) throw new WallpaperFeed.Failure("本地图库已满");
                File to=f.local(folder);
                boolean sameRevision = f.same(old);
                boolean reusedMedia = sameRevision && old.matchesLocal(to);
                if (reusedMedia) {
                    f.reuse(old); f.stamp=old.stamp;
                    if (pick.work==null) f.title=old.title;
                } else if (!validator.valid(part,f)) {
                    throw new WallpaperFeed.Failure("媒体格式不支持");
                }
                if (f.design == null) {
                    f.design = sameRevision ? old.design : null;
                    if (f.design == null) f.design = recommender.inspect(part, f);
                    if (f.design == null) f.design = LocalWallpaperDesign.fallback(f);
                }
                if (reusedMedia) {
                    if (WallpaperIndex.encode(f).toString().equals(WallpaperIndex.encode(old).toString())) reused++;
                    else updated++;
                } else {
                    if (archive!=null && !to.exists()) uncommitted.add(to);
                    Files.move(part.toPath(),to.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    f.stamp=to.lastModified();
                    if (old==null) added++; else updated++;
                }
                local.put(id,f); total=next; pictures=pics;
            } catch (Exception problem) {
                if (archive!=null) throw problem;
                if (rejected++==0) issue=problem instanceof WallpaperFeed.Failure ? problem.getMessage() : "无法读取文件";
            } finally {
                if (part.isFile()) part.delete();
            }
        }
        List<WallpaperFeed.Item> all=WallpaperIndex.in(previous,false);
        all.addAll(local.values());
        return new Result(all,added,updated,reused,rejected,issue,icons);
    }

    private static String defaultTitle(Pick pick) {
        if (pick.work != null) return pick.work.replace('-', ' ').replace('_', ' ');
        String name = pick.source.name();
        String title = name.substring(0, name.lastIndexOf('.')).replaceAll("\\p{Cntrl}", " ").trim();
        int end = title.offsetByCodePoints(0, Math.min(120, title.codePointCount(0, title.length())));
        return end > 0 ? title.substring(0, end) : "壁纸";
    }
}
