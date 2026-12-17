package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputFilter;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

/** Titles are local presentation only. Renaming a row never re-keys the user's cached media. */
final class SourceNames {
    private SourceNames() {}

    private static String key(String type,String id) { return "library.name."+type+"."+id; }

    static String get(Context app,String type,String id,String fallback) {
        return WallpaperSubscription.prefs(app).getString(key(type,id),fallback);
    }

    static void rename(Activity host,String type,String id,String title,Runnable changed) {
        EditText field=SourceForm.field(host,"名称",false);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setText(title);
        field.selectAll();
        AlertDialog dialog=TvStyle.dialog(host).setTitle("重命名").setView(field)
                .setNegativeButton("取消",null).setPositiveButton("保存",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String value=field.getText().toString().trim();
            if (value.isEmpty()) { field.setError("请输入名称"); return; }
            WallpaperSubscription.prefs(host).edit().putString(key(type,id),value).apply();
            dialog.dismiss();
            changed.run();
        });
        field.setOnEditorActionListener((v,a,e)->a==EditorInfo.IME_ACTION_DONE && dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick());
    }

    static String icon(Context app,String id) {
        if (IconLibrary.web(id)) {
            HttpsIconFeeds.Feed f=HttpsIconFeeds.find(app,id);
            if (f!=null) return get(app,"icon",id,f.name());
        }
        if (IconLibrary.remote(id)) {
            OssRepositories.Repo repo=OssRepositories.owner(app,id);
            String name=IconLibrary.name(id);
            return get(app,"icon",repo==null?id:repo.id+":"+name,IconLibrary.title(id));
        }
        return IconLibrary.title(id);
    }
}
