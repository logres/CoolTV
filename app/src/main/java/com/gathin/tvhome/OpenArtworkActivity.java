package com.gathin.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import java.util.List;

/** The only external media entry. Never accept file paths, network URLs or an unattended import. */
public final class OpenArtworkActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent incoming=getIntent();
        String action=incoming.getAction();
        if (state!=null || !Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)
                && !Intent.ACTION_VIEW.equals(action)) { finish(); return; }
        List<Uri> uris;
        try { uris=ImportNodes.selection(incoming); }
        catch(RuntimeException invalid) { finish(); return; }
        if (uris.isEmpty() || uris.size()>WallpaperFeed.MAX_FILES) {
            Toast.makeText(this,"请选择本地图片或 MP4",Toast.LENGTH_SHORT).show();
            finish(); return;
        }
        TvStyle.dialog(this).setTitle("导入 "+uris.size()+" 个文件到 CoolTV？")
                .setNegativeButton("取消",(d,w)->finish())
                .setOnCancelListener(d->finish())
                .setPositiveButton("导入",(d,w)->{
                    Toast.makeText(this,"正在导入",Toast.LENGTH_SHORT).show();
                    LibraryImport.submit(getApplicationContext(),app -> ImportNodes.selection(app.getContentResolver(),uris,false),summary->{
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this,summary,Toast.LENGTH_LONG).show();
                        startActivity(new Intent(this,WallpaperLibraryActivity.class));
                        finish();
                    });
                }).show();
    }
}
