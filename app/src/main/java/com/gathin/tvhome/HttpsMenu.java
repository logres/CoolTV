package com.gathin.tvhome;

import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;

import java.net.URI;
import java.util.Arrays;
import java.util.function.IntConsumer;

import static com.gathin.tvhome.WallpaperMenu.*;

/** The only address field belongs to HTTPS. It never edits an existing private connection. */
final class HttpsMenu {
    private static final String URI_PREFIX = "https://";
    private final WallpaperLibraryActivity activity;
    private final WallpaperSheet sheet;
    private final Runnable update;

    HttpsMenu(WallpaperLibraryActivity activity, WallpaperSheet sheet, Runnable update) {
        this.activity=activity;
        this.sheet=sheet;
        this.update=update;
    }

    void open() {
        if (HttpsSubscription.enabled(activity)) options(true);
        else address();
    }

    private void options(boolean enter) {
        boolean auto=HttpsSubscription.automatic(activity);
        WallpaperMenu menu=new WallpaperMenu("HTTPS 订阅",0,2,Arrays.asList(
                new Row("refresh","立即同步",HttpsSubscription.status(activity)),
                toggle("cycle","持续同步",auto),new Row("remove","停止订阅")))
                .caption(HttpsSubscription.host(activity));
        IntConsumer action=which -> {
            if (which==0) {
                sheet.leave();
                HttpsSubscription.refresh(activity,true,this::finished);
            } else if (which==1) {
                WallpaperSubscription.prefs(activity).edit().putBoolean(HttpsSubscription.AUTO,!auto).apply();
                WallpaperSyncJob.reconcile(activity);
                if (!auto) HttpsSubscription.refresh(activity,true,this::finished);
                options(false);
            } else {
                TvStyle.dialog(activity).setTitle("停止 HTTPS 订阅？")
                        .setMessage("保留已下载的壁纸和预设。")
                        .setNegativeButton("取消",null).setPositiveButton("停止订阅",(d,i)->{
                            if (HttpsSubscription.stop(activity)) sheet.leave();
                            else toast("正在刷新，请稍后重试");
                        }).show();
            }
        };
        if (enter) sheet.push(menu,action); else sheet.replacePage(menu,action);
    }

    private void address() {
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
        field.setText(URI_PREFIX);
        field.setSelection(field.length());
        AlertDialog dialog=TvStyle.dialog(activity).setTitle("HTTPS 订阅地址").setView(field)
                .setNegativeButton("取消",null).setPositiveButton("订阅",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            URI address;
            try { address=HttpsWallpaperSource.address(field.getText().toString()); }
            catch (WallpaperFeed.Failure invalid) {
                field.setError(invalid.getMessage());
                field.requestFocus();
                return;
            }
            dialog.dismiss();
            sheet.leave();
            toast("正在连接 " + address.getHost());
            HttpsSubscription.connect(activity,address.toASCIIString(),this::finished);
        });
        field.setOnEditorActionListener((v,action,event)->{
            if (action!=EditorInfo.IME_ACTION_DONE) return false;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            return true;
        });
    }

    private void finished(boolean ok) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        if (ok) { activity.galleryChanged(); update.run(); }
        toast(ok ? "HTTPS 订阅已更新" : HttpsSubscription.status(activity));
    }

    private void toast(String message) { Toast.makeText(activity,message,Toast.LENGTH_SHORT).show(); }
}
