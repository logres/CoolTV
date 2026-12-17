package com.gathin.tvhome;

import android.app.Activity;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntConsumer;

import static com.gathin.tvhome.WallpaperMenu.*;

/** An OSS subscription and an independent local copy have distinct cache files. */
final class IconResources {
    private final Activity host;
    private final WallpaperSheet sheet;
    private boolean working;

    IconResources(Activity host,WallpaperSheet sheet) {
        this.host=host;
        this.sheet=sheet;
    }

    void open() {
        CloudIconSubscription.Snapshot cache=CloudIconSubscription.ready(host);
        List<Row> rows=new ArrayList<>();
        List<Runnable> actions=new ArrayList<>();
        boolean paired=WallpaperPairReceiver.paired(host);
        boolean active=paired && CloudIconSubscription.useOss(host);
        AppIconPreview remote=AppIconPreview.pack("OSS 仓库",cache.cloudPack());
        AppIconPreview local=AppIconPreview.pack("本地导入",cache.localPack());
        if (paired) {
            rows.add(toggle("cycle","OSS 订阅",active));
            actions.add(()->{
                CloudIconSubscription.useOss(host,!active);
                open();
                if (!active) sync();
            });
            if (active) {
                boolean failed=CloudIconSubscription.prefs(host).getBoolean(CloudIconSubscription.FAILED,false);
                rows.add(new Row("refresh","立即同步",failed?"待重试":cache.cloudPack().size()+" 枚"));
                actions.add(this::sync);
            }
            rows.add(new Row("input","从 OSS 导入"));
            actions.add(()->{
                boolean replace=!CloudIconSubscription.ready(host).localPack().isEmpty();
                if (replace) confirm("替换本地图标包？","替换",()->write(true,true));
                else write(true,false);
            });
            if (remote.multiple()) {
                rows.add(new Row("cycle","订阅下一页"));
                actions.add(()->{ remote.next(); sheet.preview(remote); });
            }
        } else {
            rows.add(new Row("network","OSS 仓库","未连接"));
            actions.add(()->toast("用电脑上的 PairTv 配对 OSS 仓库"));
        }
        int split=rows.size();
        if (cache.localPack().isEmpty()) {
            rows.add(new Row("folder","本地导入","ADB"));
            actions.add(()->toast("用 CoolTV CLI 发送 .coolicons 图标包"));
        } else {
            if (local.multiple()) {
                rows.add(new Row("cycle","本地下一页"));
                actions.add(()->{ local.next(); sheet.preview(local); });
            }
            rows.add(link("remove","移除本地包",cache.localPack().size()+" 枚"));
            actions.add(()->confirm("移除本地图标包？","移除",()->write(false,false)));
        }
        WallpaperMenu page=new WallpaperMenu("外部资源",0,split,rows);
        sheet.highlight(m->{ if (m==page) sheet.preview(m.focus<split?remote:local); });
        IntConsumer action=i->{ if (!working) actions.get(i).run(); };
        if (sheet.isShowing()) sheet.replacePage(page,action);
        else sheet.page(page,null,action);
    }

    private void confirm(String title,String label,Runnable action) {
        sheet.push(new WallpaperMenu(title,0,-1,Arrays.asList(
                new Row("back","取消"),new Row("remove",label))),i->{
            sheet.onBackPressed();
            if (i==1) action.run();
        });
    }

    private void sync() {
        working=true;
        toast("正在同步图标");
        WallpaperSubscription.refreshIcons(host,true,ok->finish(ok?"图标已同步":"同步未完成，保留上次缓存"));
    }

    private void write(boolean copy,boolean replace) {
        working=true;
        if (copy) toast("正在导入图标");
        android.content.Context app=host.getApplicationContext();
        WallpaperSubscription.runOnWorker(()->{
            String result;
            try {
                if (copy) result="已导入 "+CloudIconSubscription.importOnce(app,replace)+" 枚图标";
                else { CloudIconSubscription.clearLocal(app); result="已移除本地包"; }
            } catch (WallpaperFeed.Failure issue) { result=issue.getMessage(); }
            catch (Exception | OutOfMemoryError failure) { result=copy?"无法导入，已保留本地包":"无法移除本地包"; }
            String notice=result;
            host.runOnUiThread(()->finish(notice));
        });
    }

    private void finish(String message) {
        working=false;
        if (!sheet.isShowing()) return;
        open();
        toast(message);
    }

    private void toast(String message) { Toast.makeText(host,message,Toast.LENGTH_SHORT).show(); }
}
