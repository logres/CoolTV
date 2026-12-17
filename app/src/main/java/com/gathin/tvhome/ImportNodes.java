package com.gathin.tvhome;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Sources for the same bounded import. No external storage permission or retained URI grants. */
final class ImportNodes {
    private ImportNodes() {}

    static final class InboxMissing extends IOException { }

    static LocalImport inbox(File base,File cache) throws Exception {
        if (base==null) throw new IOException();
        File dir=new File(base,"inbox");
        if (!dir.isDirectory() || Files.isSymbolicLink(dir.toPath())) throw new InboxMissing();
        Disk root = new Disk(dir);
        List<LocalImport.Node> files = root.children();
        if (files.size()==1 && !files.get(0).directory() && isPack(files.get(0).name()))
            return LocalImport.pack(files.get(0),cache);
        return LocalImport.tree(root);
    }

    static LocalImport agentInbox(File base,String token,File cacheDir) throws Exception {
        File live=agentInboxRoot(base,token);
        Disk directory=new Disk(live,true);
        List<LocalImport.Node> items=directory.children();
        if (items.size()==1 && !items.get(0).directory()) {
            LocalImport.Node only=items.get(0);
            if ("wallpapers.cooltv".equals(only.name())) return LocalImport.pack(only,cacheDir);
            if ("icons.coolicons".equals(only.name())) return LocalImport.icons(only);
        }
        return LocalImport.tree(directory,true);
    }

    static File agentInboxRoot(File base,String token) throws IOException {
        if (base==null || !WallpaperAgentProtocol.validToken(token)) throw new InboxMissing();
        File live=base.getCanonicalFile();
        for (String part:new String[]{".cooltv-inbox",token,"tv","live"}) {
            live=new File(live,part);
            if (!Files.isDirectory(live.toPath(),LinkOption.NOFOLLOW_LINKS) || !live.equals(live.getCanonicalFile()))
                throw new InboxMissing();
        }
        int manifests=0;
        for (String name:new String[]{"_catalog.v1.json","wallpapers.cooltv","icons.coolicons"}) {
            File file=new File(live,name);
            if (!Files.exists(file.toPath(),LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS) || !file.equals(file.getCanonicalFile()))
                throw new InboxMissing();
            manifests++;
        }
        if (manifests!=1) throw new InboxMissing();
        return live;
    }

    static final class Disk implements LocalImport.Node {
        final File file;
        private final boolean confined;
        Disk(File file) { this(file,false); }
        Disk(File file,boolean confined) { this.file=file; this.confined=confined; }
        public String name() { return file.getName(); }
        public boolean directory() { return file.isDirectory(); }
        public long size() { return file.length(); }
        public List<LocalImport.Node> children() throws IOException {
            if (confined && (!Files.isDirectory(file.toPath(),LinkOption.NOFOLLOW_LINKS) || !file.equals(file.getCanonicalFile())))
                throw new InboxMissing();
            File[] entries=file.listFiles();
            if(entries==null || entries.length>1024) throw new IOException();
            List<LocalImport.Node> out=new ArrayList<>();
            for (File f:entries) if (!Files.isSymbolicLink(f.toPath()) && (f.isFile() || f.isDirectory())) out.add(new Disk(f,confined));
            return out;
        }
        public InputStream open() throws IOException {
            if (!file.isFile() || Files.isSymbolicLink(file.toPath())) throw new IOException();
            if (confined) {
                if (!file.equals(file.getCanonicalFile())) throw new InboxMissing();
                return Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS);
            }
            return new FileInputStream(file);
        }
    }

    private static void add(Set<Uri> uris,Uri uri) {
        if(uri!=null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()) && uri.getAuthority()!=null
                && uris.size()<=WallpaperFeed.MAX_FILES) uris.add(uri);
    }

    @SuppressWarnings("deprecation")
    static List<Uri> selection(Intent data) {
        Set<Uri> uris=new LinkedHashSet<>();
        add(uris,data.getData());
        if (data.getClipData()!=null) {
            for(int i=0;i<data.getClipData().getItemCount() && uris.size()<=WallpaperFeed.MAX_FILES;i++)
                add(uris,data.getClipData().getItemAt(i).getUri());
        }
        if(Intent.ACTION_SEND_MULTIPLE.equals(data.getAction())) {
            ArrayList<Uri> list=data.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if(list!=null) for(Uri uri:list) {
                add(uris,uri);
                if(uris.size()>WallpaperFeed.MAX_FILES) break;
            }
        } else if(Intent.ACTION_SEND.equals(data.getAction())) add(uris,data.getParcelableExtra(Intent.EXTRA_STREAM));
        return new ArrayList<>(uris);
    }

    static final int MEDIA=0, TREE=1, AUTO=2, PACK=3, ICONS=4;

    private static boolean isPack(String name) {
        return name!=null && name.toLowerCase(Locale.ROOT).endsWith(".cooltv");
    }

    static LocalImport selection(Context app,List<Uri> uris,int kind) throws Exception {
        ContentResolver resolver=app.getContentResolver();
        if (uris.isEmpty() || uris.size()>WallpaperFeed.MAX_FILES) throw new IOException();
        if(kind==TREE) {
            Uri root=uris.get(0);
            if(!DocumentsContract.isTreeUri(root)) throw new IOException();
            return LocalImport.tree(new DocumentNode(resolver,root,DocumentsContract.getTreeDocumentId(root),"",true,-1));
        }
        List<LocalImport.Node> items=new ArrayList<>();
        for(Uri media:uris) {
            String name=null;
            long size=-1;
            try(Cursor c=resolver.query(media,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)) {
                if(c!=null && c.moveToFirst()) {
                    name=c.getString(0);
                    if(!c.isNull(1)) size=c.getLong(1);
                }
            } catch (RuntimeException unavailable) { /* A provider may only expose its MIME type. */ }
            if(name==null || !name.contains(".")) {
                String ext=MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(media));
                if(ext!=null) name=(name==null?"导入":name)+"."+ext;
            }
            items.add(new DocumentNode(resolver,media,null,name,false,size));
        }
        if (kind==PACK || kind==ICONS || kind==AUTO && items.size()==1) {
            if (items.size()!=1) throw new IOException();
            LocalImport.Node item=items.get(0);
            String name=item.name();
            if (kind==PACK || kind==AUTO && isPack(name)) return LocalImport.pack(item,app.getCacheDir());
            if (kind==ICONS || kind==AUTO && name!=null && name.toLowerCase(Locale.ROOT).endsWith(".coolicons"))
                return LocalImport.icons(item);
        }
        return LocalImport.files(items);
    }

    private static final class DocumentNode implements LocalImport.Node {
        private final ContentResolver resolver;
        private final Uri uri;
        private final String id,name;
        private final boolean directory;
        private final long length;

        DocumentNode(ContentResolver r,Uri uri,String id,String name,boolean dir,long size) {
            this.resolver=r; this.uri=uri; this.id=id; this.name=name; directory=dir; length=size;
        }
        public String name() { return name; }
        public boolean directory() { return directory; }
        public long size() { return length; }
        public InputStream open() throws IOException {
            Uri target=id==null?uri:DocumentsContract.buildDocumentUriUsingTree(uri,id);
            InputStream stream=resolver.openInputStream(target);
            if(stream==null) throw new IOException();
            return stream;
        }
        public List<LocalImport.Node> children() throws IOException {
            if(!directory) return Collections.emptyList();
            List<LocalImport.Node> files=new ArrayList<>();
            Uri list=DocumentsContract.buildChildDocumentsUriUsingTree(uri,id);
            String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
            try(Cursor c=resolver.query(list,columns,null,null,null)) {
                if(c==null) throw new IOException();
                while(c.moveToNext()) {
                    if (files.size()>=1024) throw new IOException();
                    files.add(new DocumentNode(resolver,uri,c.getString(0),c.getString(1),
                            Document.MIME_TYPE_DIR.equals(c.getString(2)),c.isNull(3)?-1:c.getLong(3)));
                }
            }
            return files;
        }
    }
}
