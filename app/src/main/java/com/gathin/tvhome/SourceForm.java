package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.net.URI;
import java.util.Arrays;
import java.util.function.Consumer;

/** One OSS entry point on both screens. Anonymous links and credentialed buckets have different transports. */
final class SourceForm {
    private SourceForm() {}

    static EditText field(Activity activity,String hint,boolean password) {
        EditText input=new EditText(activity);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setHintTextColor(0xff5e7182);
        input.setTextColor(PosterStyle.INK);
        input.setTextSize(17);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | (password?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_VARIATION_URI));
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        android.graphics.drawable.StateListDrawable surface=new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable focus=TvStyle.rounded(PosterRibbon.PAPER,7,activity);
        focus.setStroke(TvStyle.dp(activity,3),PosterRibbon.SKY);
        surface.addState(new int[]{android.R.attr.state_focused},focus);
        surface.addState(new int[]{},TvStyle.rounded(0xffcfdae6,7,activity));
        input.setBackground(surface);
        int px=TvStyle.dp(activity,11);
        input.setPadding(px,px,px,px);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(password?90:600)});
        input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        return input;
    }

    private static char[] take(EditText input) {
        char[] value=new char[input.length()];
        input.getText().getChars(0,value.length,value,0);
        return value;
    }

    static void disconnect(Activity host,OssRepositories.Repo repo,Runnable changed) {
        TvStyle.dialog(host).setTitle("断开共享连接？")
                .setMessage(repo.host+"\n\n这会移除访问凭证，停止该地址的壁纸和图标同步。未使用的订阅壁纸将在 7 天后清理。本地图标和预设保留。")
                .setNegativeButton("取消",null).setPositiveButton("断开共享连接",(d,i)->{
                    if (WallpaperPairReceiver.forget(host,repo)) changed.run();
                    else Toast.makeText(host,"正在更新，请稍后重试",Toast.LENGTH_SHORT).show();
                }).show();
    }

    static void computer(Activity host,boolean icons) {
        String file=icons?"Icons.coolicons":"Travel.cooltv";
        TvStyle.dialog(host).setTitle(icons?"导入本地图标":"导入本地图集")
                .setMessage("电脑用 ADB 连接电视后运行\n\nnode tools/cooltv.mjs tv push "+file+" --serial SERIAL --apply")
                .setPositiveButton("知道了",null).show();
    }

    static void add(Activity owner,boolean oss,boolean icons,Runnable refreshed) {
        LinearLayout form=new LinearLayout(owner);
        form.setOrientation(LinearLayout.VERTICAL);
        String hint=icons?"https://…/icons.coolicons":"https://…/index.json";
        EditText url=field(owner,hint,false);
        form.addView(url,new LinearLayout.LayoutParams(-1,-2));
        Button auth=new Button(owner);
        auth.setAllCaps(false);
        auth.setTextSize(17);
        auth.setTextColor(TvStyle.TEXT);
        auth.setBackground(WallpaperLibraryRail.states(true));
        TvStyle.styleFocusable(auth);
        EditText id=field(owner,"AccessKey ID",true);
        EditText secret=field(owner,"AccessKey Secret",true);
        if (oss) {
            for (View view:new View[]{auth,id,secret}) {
                LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(-1,TvStyle.dp(owner,48));
                row.topMargin=TvStyle.dp(owner,9);
                form.addView(view,row);
            }
        }
        id.setVisibility(View.GONE);
        secret.setVisibility(View.GONE);
        auth.setText("＋  添加访问凭证");
        auth.setOnClickListener(v->{
            boolean on=id.getVisibility()!=View.VISIBLE;
            auth.setText(on?"－  使用公开链接":"＋  添加访问凭证");
            auth.setSelected(on);
            url.setHint(on?"bucket.oss-cn-hangzhou.aliyuncs.com":hint);
            id.setVisibility(on?View.VISIBLE:View.GONE);
            secret.setVisibility(on?View.VISIBLE:View.GONE);
            if (on) { if (url.length()==0) url.requestFocus(); else id.requestFocus(); }
            else { id.getText().clear(); secret.getText().clear(); }
        });
        AlertDialog dialog=TvStyle.dialog(owner).setTitle(oss?"添加 OSS":icons?"订阅图标库":"订阅图集")
                .setView(form).setNegativeButton("取消",null).setPositiveButton("添加",null).create();
        if (oss) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d->{ id.getText().clear(); secret.getText().clear(); });
        dialog.show();
        url.requestFocus();
        Button add=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Consumer<String> done=problem->{
            if (owner.isFinishing() || owner.isDestroyed()) return;
            refreshed.run();
            Toast.makeText(owner,problem==null?"已添加":problem,Toast.LENGTH_LONG).show();
        };
        add.setOnClickListener(v->{
            boolean credentials=oss && id.getVisibility()==View.VISIBLE;
            String value=url.getText().toString().trim();
            if (credentials) {
                OssEndpoint endpoint;
                try { endpoint=OssEndpoint.parse(value); }
                catch (WallpaperFeed.Failure invalid) { url.setError(invalid.getMessage()); url.requestFocus(); return; }
                if (id.length()<12) { id.setError("请填写只读 AccessKey ID"); id.requestFocus(); return; }
                if (secret.length()<16) { secret.setError("请填写 AccessKey Secret"); secret.requestFocus(); return; }
                char[] user=take(id),key=take(secret);
                byte[] body;
                try { body=endpoint.payload(user,key); }
                catch (WallpaperFeed.Failure invalid) { secret.setError(invalid.getMessage()); secret.requestFocus(); return; }
                finally { Arrays.fill(user,'\0'); Arrays.fill(key,'\0'); }
                add.setEnabled(false);
                dialog.dismiss();
                Toast.makeText(owner,"正在验证 OSS 访问权限",Toast.LENGTH_SHORT).show();
                WallpaperPairReceiver.add(owner,body,icons,done);
                return;
            }
            URI uri;
            try { uri=HttpsWallpaperSource.address(value,icons); }
            catch (WallpaperFeed.Failure invalid) { url.setError(invalid.getMessage()); url.requestFocus(); return; }
            add.setEnabled(false);
            dialog.dismiss();
            Toast.makeText(owner,"正在连接 "+uri.getHost(),Toast.LENGTH_SHORT).show();
            if (icons) HttpsIconFeeds.connect(owner,uri.toASCIIString(),oss,done);
            else HttpsSubscription.connect(owner,uri.toASCIIString(),oss,
                    ok->done.accept(ok?null:HttpsSubscription.status(owner)));
        });
        for (EditText input:new EditText[]{url,id,secret}) input.setOnEditorActionListener((v,action,event)->{
            if (action!=EditorInfo.IME_ACTION_DONE) return false;
            if (input==url && id.getVisibility()==View.VISIBLE) return id.requestFocus();
            if (input==id) return secret.requestFocus();
            return add.performClick();
        });
    }
}
