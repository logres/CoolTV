package com.gathin.tvhome;

import android.content.Context;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

/** Imports and cloud refreshes run on one queue so an older snapshot cannot replace a newer index. */
final class LibraryImport {
    interface Source { LocalImport read(Context app) throws Exception; }

    static void submit(Context app,Source source,Consumer<String> done) {
        WallpaperSubscription.runOnWorker(()->{
            String status;
            try {
                status=save(app,source.read(app));
            } catch (ImportNodes.InboxMissing empty) {
                status="请将壁纸放入应用的 files/inbox 目录";
            } catch (Exception | OutOfMemoryError unavailable) {
                status="导入失败，请检查媒体和目录";
            }
            final String result=status;
            new android.os.Handler(app.getMainLooper()).post(()->done.accept(result));
        });
    }

    static String save(Context context,LocalImport batch) throws Exception {
        return saveResult(context,batch).summary();
    }

    static LocalImport.Result saveResult(Context context,LocalImport batch) throws Exception {
        File folder=WallpaperSubscription.directory(context);
        List<WallpaperFeed.Item> before=WallpaperSubscription.items(context);
        LocalImport.Result result=batch.apply(folder,before,WallpaperSubscription::decodes);
        if(result.added+result.updated>0) {
            String index=WallpaperIndex.write(result.entries);
            if (!WallpaperSubscription.prefs(context).edit().putString("index",index).commit())
                throw new java.io.IOException();
        }
        WallpaperSubscription.retire(context, folder, before, result.entries);
        if (result.icons!=null && !WallpaperPairReceiver.paired(context)) LocalImport.installIcons(context,result.icons);
        return result;
    }
}
