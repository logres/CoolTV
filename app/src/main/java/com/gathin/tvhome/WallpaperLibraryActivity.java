package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.widget.Toast;

import java.util.List;

/** All gallery entry points share the same local grid, preview and settings. */
public final class WallpaperLibraryActivity extends Activity {
    static final int FILES=21, TREE=22, PACK=23;
    final EdgeMotion panelMotion=new EdgeMotion();
    private UnifiedWallpaperLibrary gallery;
    private boolean importing;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener agentListener=(prefs,key)->{
        if (WallpaperAgentTasks.GALLERY_CHANGE.equals(key) && gallery!=null && !isFinishing()) {
            gallery.refresh();
            galleryChanged();
        } else if (gallery!=null && !isFinishing() && (OssRepositories.ENVELOPE.equals(key)
                || "oss.additional".equals(key) || "oss.host".equals(key) || "https.urls".equals(key)
                || "https.url".equals(key) || "index".equals(key))) {
            gallery.refreshSources();
        }
    };

    void galleryChanged() {
        setResult(RESULT_CANCELED,new Intent().putExtra(LocalWallpapers.CHANGED,true));
    }

    @Override public void finish() {
        super.finish();
        PageMotion.gallery(this,false);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setBackgroundDrawable(new ColorDrawable(0xff17191c));
        getWindow().getDecorView().setSystemUiVisibility(5894);
        gallery=new UnifiedWallpaperLibrary(this);
        gallery.openSubscription();
        WallpaperSubscription.prefs(this).registerOnSharedPreferenceChangeListener(agentListener);
        if(state==null && WallpaperSubscription.empty(this))
            getWindow().getDecorView().post(() -> { if(!isFinishing() && !isDestroyed()) showSources(); });
    }

    void showSources() {
        if(!importing && gallery!=null && gallery.isShowing()) gallery.sources();
    }

    void chooseLocal(int option) {
        if (importing) return;
        if (option==3) { submit(app -> ImportNodes.inbox(app.getExternalFilesDir(null),app.getCacheDir())); return; }
        boolean tree=option==2, pack=option==1;
        Intent choose=new Intent(tree?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
        if (!tree) choose.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        if (!tree && !pack) choose.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/jpeg","image/png","image/webp","video/mp4"})
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        if(!tree && !realPicker(this,choose)) choose.setAction(Intent.ACTION_GET_CONTENT);
        try {
            if(realPicker(this,choose)) { startActivityForResult(choose,tree?TREE:pack?PACK:FILES); return; }
        } catch (ActivityNotFoundException | SecurityException unavailable) { /* Other file managers can share media. */ }
        TvStyle.dialog(this).setTitle(tree?"无法选择文件夹":"无法选择文件")
                .setMessage("可用文件管理器打开，或用电脑发送到电视。")
                .setPositiveButton(android.R.string.ok,null).show();
    }

    static boolean realPicker(Activity activity,Intent intent) {
        for (ResolveInfo match:activity.getPackageManager().queryIntentActivities(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)) {
            android.content.pm.ActivityInfo info=match.activityInfo;
            if(info!=null && info.exported && info.enabled && !info.packageName.contains("frameworkpackagestubs")
                    && !info.name.contains("DocumentsStub")) return true;
        }
        return false;
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if ((request!=FILES && request!=TREE && request!=PACK) || result!=RESULT_OK || data==null) return;
        try {
            List<Uri> uris=ImportNodes.selection(data);
            submit(app -> ImportNodes.selection(app,uris,request==TREE?ImportNodes.TREE:request==PACK?ImportNodes.PACK:ImportNodes.MEDIA));
        }
        catch(RuntimeException invalid) { Toast.makeText(this,"无法读取该选择",Toast.LENGTH_SHORT).show(); }
    }

    private void submit(LibraryImport.Source source) {
        if(importing) return;
        importing=true;
        gallery.importing(true);
        LibraryImport.submit(getApplicationContext(),source,summary->{
            importing=false;
            if(isFinishing() || isDestroyed()) return;
            galleryChanged();
            gallery.importing(false);
            Toast.makeText(this,summary,Toast.LENGTH_LONG).show();
        });
    }

    @Override public void onBackPressed() {
        if(gallery!=null && (gallery.backFromRemoved() || gallery.backFromSource())) return;
        super.onBackPressed();
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if(keyCode==KeyEvent.KEYCODE_MENU) { showSources(); return true; }
        return super.onKeyUp(keyCode,event);
    }

    @Override protected void onPause() {
        panelMotion.clear();
        if(gallery!=null) gallery.pausePreview();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if(gallery!=null) gallery.resumePreview();
    }

    @Override protected void onDestroy() {
        WallpaperSubscription.prefs(this).unregisterOnSharedPreferenceChangeListener(agentListener);
        if(gallery!=null) { gallery.close(); gallery=null; }
        super.onDestroy();
    }
}
