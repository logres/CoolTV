package com.gathin.tvhome;

import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;

import java.net.URI;

/** Only public HTTPS catalogues are typed here. Private OSS credentials go through PairTv. */
final class HttpsMenu {
    private HttpsMenu() {}

    static void add(WallpaperLibraryActivity activity,boolean oss,Runnable update) {
        EditText field=new EditText(activity);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.setSingleLine(true);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(600)});
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setTextColor(PosterStyle.INK);
        field.setTextSize(17);
        field.setBackground(TvStyle.rounded(PosterRibbon.PAPER,7,activity));
        int padding=TvStyle.dp(activity,12);
        field.setPadding(padding,padding,padding,padding);
        field.setText("https://");
        field.setSelection(field.length());
        AlertDialog dialog=TvStyle.dialog(activity).setTitle(oss?"公开 OSS 图集地址":"HTTPS 订阅地址").setView(field)
                .setNegativeButton("取消",null).setPositiveButton("订阅",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            URI address;
            try { address=HttpsWallpaperSource.address(field.getText().toString()); }
            catch (WallpaperFeed.Failure invalid) {
                field.setError(invalid.getMessage());
                field.requestFocus();
                return;
            }
            v.setEnabled(false);
            dialog.dismiss();
            Toast.makeText(activity,"正在连接 "+address.getHost(),Toast.LENGTH_SHORT).show();
            HttpsSubscription.connect(activity,address.toASCIIString(),oss,ok->{
                if (activity.isDestroyed() || activity.isFinishing()) return;
                if (ok) update.run();
                else Toast.makeText(activity,HttpsSubscription.status(activity),Toast.LENGTH_LONG).show();
            });
        });
        field.setOnEditorActionListener((v,action,event)->{
            if (action!=EditorInfo.IME_ACTION_DONE) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
    }
}
