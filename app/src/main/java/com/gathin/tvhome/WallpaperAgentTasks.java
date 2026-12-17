package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static com.gathin.tvhome.WallpaperAgentProtocol.object;

/** Durable receipts for work run by the same queue as the interactive library. Main thread only. */
final class WallpaperAgentTasks {
    static final String GALLERY_CHANGE="agent_gallery_revision";
    private static final String RECORD="task.", LAST="last";
    private static final int MAX_RECORDS=32;
    private static String running;

    private WallpaperAgentTasks() { }

    private static SharedPreferences prefs(Context app) {
        return app.getSharedPreferences("wallpaper_agent_tasks",Context.MODE_PRIVATE);
    }

    private static JSONObject parse(Object value) {
        if (value instanceof String) try { return new JSONObject((String)value); }
        catch (Exception invalid) { /* No valid receipt exists. */ }
        return null;
    }

    private static JSONObject record(Context app,String token) {
        return token==null?null:parse(prefs(app).getString(RECORD+token,null));
    }

    private static boolean save(Context app,String token,String op,JSONObject result) {
        JSONObject previous=record(app,token);
        return save(app,token,op,result,previous==null?null:previous.optString("fingerprint",null));
    }

    private static boolean save(Context app,String token,String op,JSONObject result,String fingerprint) {
        SharedPreferences p=prefs(app);
        String key=RECORD+token;
        SharedPreferences.Editor edit=p.edit().putString(RECORD+token,object("op",op,"receipt",result,"fingerprint",fingerprint,
                "updated",System.currentTimeMillis()).toString());
        if (!p.contains(key)) edit.putString(LAST,token);
        List<Map.Entry<String,?>> entries=new ArrayList<>(p.getAll().entrySet());
        entries.removeIf(entry->!entry.getKey().startsWith(RECORD) || entry.getKey().equals(RECORD+token));
        entries.sort(Comparator.comparingLong(entry->{
            JSONObject record=parse(entry.getValue());
            return record==null?0:record.optLong("updated");
        }));
        for (int i=0;i<=entries.size()-MAX_RECORDS;i++) edit.remove(entries.get(i).getKey());
        return edit.commit();
    }

    private static JSONObject failed(String token,String error) {
        return object("ok",false,"state","failed","token",token,"error",error);
    }

    private static String lastToken(Context app) { return prefs(app).getString(LAST,null); }

    static JSONObject get(Context app,String token) {
        JSONObject record=record(app,token);
        if (record==null) return null;
        JSONObject receipt=record.optJSONObject("receipt");
        if (receipt==null) return null;
        String state=receipt.optString("state");
        if (state.equals("running") && !token.equals(running) || state.equals("queued") && !WallpaperSyncJob.agentPending(app,token)) {
            receipt=failed(token,"任务已中断，请使用新令牌重试");
            save(app,token,record.optString("op"),receipt);
        }
        return receipt;
    }

    static JSONObject last(Context app) { return get(app,lastToken(app)); }

    static boolean busy(JSONObject last) {
        return last!=null && ("queued".equals(last.optString("state")) || "running".equals(last.optString("state")));
    }

    static JSONObject enqueue(Context app,WallpaperAgentProtocol.Request request) throws Exception {
        String op=request.op, token=request.token;
        String argument=request.url==null ? request.source : request.url;
        String fingerprint=argument==null ? request.fingerprint : OssWallpaperSource.digest(argument);
        if ("stopIcons".equals(op)) {
            argument="https@"+request.scope;
            fingerprint=OssWallpaperSource.digest(argument);
        } else if (request.name!=null) {
            argument=request.name;
            fingerprint=OssWallpaperSource.digest(request.fingerprint+"\n"+argument);
        } else if (request.library!=null || ("subscribe".equals(op) || "subscribeIcons".equals(op)) && "oss".equals(request.source)) {
            argument=request.library==null?"oss|"+request.url:request.source+"|"+request.library;
            fingerprint=OssWallpaperSource.digest(argument);
        }
        JSONObject prior=record(app,token);
        if (prior!=null) {
            if (!op.equals(prior.optString("op"))) throw new WallpaperAgentProtocol.Invalid("该令牌已用于其他操作");
            if (!java.util.Objects.equals(fingerprint,prior.optString("fingerprint",null)))
                throw new WallpaperAgentProtocol.Invalid("该令牌已用于另一批文件，请使用新令牌");
            JSONObject receipt=get(app,token);
            if (receipt==null) throw new WallpaperAgentProtocol.Invalid("任务回执不可读取");
            return receipt;
        }
        if (busy(last(app))) throw new WallpaperAgentProtocol.Invalid("另一个任务正在运行");
        if ("oss".equals(op) && !WallpaperPairReceiver.paired(app))
            throw new WallpaperAgentProtocol.Invalid("请先添加 OSS 访问凭证");
        if ("refresh".equals(op) && (!WallpaperSubscription.connected(app)
                || "https".equals(argument) && !HttpsSubscription.enabled(app) && !HttpsIconFeeds.enabled(app)
                || "oss".equals(argument) && !WallpaperPairReceiver.paired(app)))
            throw new WallpaperAgentProtocol.Invalid("没有该来源的订阅");
        JSONObject queued=object("ok",true,"state","queued","token",token);
        if (!save(app,token,op,queued,fingerprint)) throw new WallpaperAgentProtocol.Invalid("无法保存任务回执");
        if (WallpaperSyncJob.scheduleAgent(app,token,argument)) return queued;
        JSONObject receipt=failed(token,"无法安排任务");
        save(app,token,op,receipt);
        return receipt;
    }

    static boolean run(Context app,String token,String argument,Runnable complete) {
        if (!WallpaperAgentProtocol.validToken(token) || running!=null) return false;
        JSONObject record=record(app,token);
        JSONObject before=record==null?null:record.optJSONObject("receipt");
        if (before==null || !"queued".equals(before.optString("state"))) return false;
        String op=record.optString("op");
        running=token;
        if (!save(app,token,op,object("ok",true,"state","running","token",token))) {
            finish(app,token,op,failed(token,"无法保存任务回执"),complete);
            return true;
        }
        if ("subscribeIcons".equals(op) || "stopIcons".equals(op)) {
            java.util.function.Consumer<String> done=error->finish(app,token,op,
                    error==null?object("ok",true,"state","done","token",token):failed(token,error),complete);
            if ("stopIcons".equals(op)) HttpsIconFeeds.stop(app,argument,done);
            else {
                boolean oss=argument.startsWith("oss|");
                HttpsIconFeeds.connect(app,oss?argument.substring(4):argument,oss,done);
            }
            return true;
        }
        if ("oss".equals(op)) {
            manageOss(app,argument,token,complete);
            return true;
        }
        if ("subscribe".equals(op) || "refresh".equals(op)) {
            java.util.function.Consumer<Boolean> done=success -> {
                boolean web="subscribe".equals(op);
                JSONObject receipt=success
                        ?object("ok",true,"state","done","token",token,"message",web?"HTTPS 订阅已更新":"刷新完成")
                        :failed(token,web?HttpsSubscription.status(app):"刷新失败或部分媒体待重试");
                finish(app,token,op,receipt,complete);
            };
            if ("subscribe".equals(op)) {
                boolean oss=argument.startsWith("oss|");
                HttpsSubscription.connect(app,oss?argument.substring(4):argument,oss,done);
            }
            else if ("https".equals(argument)) {
                HttpsSubscription.refresh(app,true,wallsOk->
                        HttpsIconFeeds.refresh(app,iconsOk->done.accept(wallsOk && iconsOk)));
            } else if ("oss".equals(argument)) {
                if (!WallpaperPairReceiver.paired(app)) done.accept(false);
                else WallpaperSubscription.request(app,true,()->done.accept(WallpaperSubscription.ossOk(app)));
            } else if (WallpaperSubscription.connected(app)) WallpaperSubscription.requestAll(app,true,done);
            else done.accept(false);
            return true;
        }
        if (!"import".equals(op)) {
            finish(app,token,op,failed(token,"任务无效"),complete);
            return true;
        }
        WallpaperSubscription.runOnWorker(()->{
            JSONObject outcome;
            try {
                LocalImport batch=ImportNodes.agentInbox(app.getExternalFilesDir(null),token,app.getCacheDir()).named(argument);
                LocalImport.Result result=LibraryImport.saveResult(app,batch);
                outcome=object("ok",true,"state","done","token",token,"added",result.added,"updated",result.updated,
                        "reused",result.reused,"skipped",result.skipped,
                        "icons",result.icons==null ? null : CloudIconSubscription.localCount(app));
            } catch (ImportNodes.InboxMissing missing) {
                outcome=failed(token,"缺少有效的暂存图库");
            } catch (Exception | OutOfMemoryError unavailable) {
                outcome=failed(token,"导入失败，请检查图库和电视存储");
            }
            JSONObject receipt=outcome;
            new Handler(app.getMainLooper()).post(()->finish(app,token,op,receipt,complete));
        });
        return true;
    }

    private static void manageOss(Context app,String argument,String token,Runnable complete) {
        int split=argument==null?-1:argument.indexOf('|');
        String action=split<0?argument:argument.substring(0,split);
        String library=split<0?null:argument.substring(split+1);
        java.util.function.Consumer<JSONObject> end=outcome->new Handler(app.getMainLooper())
                .post(()->finish(app,token,"oss",outcome,complete));
        if (action==null || !WallpaperPairReceiver.paired(app)) {
            end.accept(failed(token,"尚未配置 OSS 访问凭证"));
            return;
        }
        if ("icons-once".equals(action) || "icons-replace".equals(action)) {
            WallpaperSubscription.runOnWorker(()->{
                try {
                    int count=CloudIconSubscription.importOnce(app,library==null?IconPlan.OSS:library,"icons-replace".equals(action));
                    end.accept(object("ok",true,"state","done","token",token,"icons",count,"message","已导入本地图标包"));
                } catch (WallpaperFeed.Failure problem) { end.accept(failed(token,problem.getMessage())); }
                catch (Exception | OutOfMemoryError problem) { end.accept(failed(token,"图标导入失败，保留本地包")); }
            });
            return;
        }
        boolean icons=action.startsWith("icons-");
        boolean pause=action.endsWith("-pause");
        if (icons) {
            if (!"icons-update".equals(action)) CloudIconSubscription.automatic(app,!pause);
        } else if (!action.endsWith("-once")) OssRepositories.setAutomatic(app,null,!pause);
        java.util.function.Consumer<Boolean> result=ok->end.accept(ok?
                object("ok",true,"state","done","token",token,"message",pause?"已暂停同步":"已更新",
                        "sync",icons?CloudIconSubscription.automatic(app):OssRepositories.automatic(app))
                :failed(token,"本次同步未完成，请查看 tv status"));
        if (pause) result.accept(true);
        else if (icons) WallpaperSubscription.refreshPrivateIcons(app,library,result);
        else WallpaperSubscription.updateRepository(app,null,result);
    }

    private static void finish(Context app,String token,String op,JSONObject receipt,Runnable complete) {
        try {
            save(app,token,op,receipt);
            if (receipt.optBoolean("ok") || "refresh".equals(op)) {
                SharedPreferences p=WallpaperSubscription.prefs(app);
                p.edit().putLong(GALLERY_CHANGE,p.getLong(GALLERY_CHANGE,0)+1).apply();
            }
        }
        finally {
            running=null;
            complete.run();
        }
    }
}
