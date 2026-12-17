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

    static JSONObject enqueue(Context app,String op,String token,String fingerprint) throws WallpaperAgentProtocol.Invalid {
        JSONObject prior=record(app,token);
        if (prior!=null) {
            if (!op.equals(prior.optString("op"))) throw new WallpaperAgentProtocol.Invalid("该令牌已用于其他操作");
            if ("import".equals(op) && !fingerprint.equals(prior.optString("fingerprint")))
                throw new WallpaperAgentProtocol.Invalid("该令牌已用于另一批文件，请使用新令牌");
            JSONObject receipt=get(app,token);
            if (receipt==null) throw new WallpaperAgentProtocol.Invalid("任务回执不可读取");
            return receipt;
        }
        if (busy(last(app))) throw new WallpaperAgentProtocol.Invalid("另一个任务正在运行");
        if ("refresh".equals(op) && !WallpaperPairReceiver.paired(app)) throw new WallpaperAgentProtocol.Invalid("电视尚未配对");
        JSONObject queued=object("ok",true,"state","queued","token",token);
        if (!save(app,token,op,queued,fingerprint)) throw new WallpaperAgentProtocol.Invalid("无法保存任务回执");
        if (WallpaperSyncJob.scheduleAgent(app,token)) return queued;
        JSONObject receipt=failed(token,"无法安排任务");
        save(app,token,op,receipt);
        return receipt;
    }

    static boolean run(Context app,String token,Runnable complete) {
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
        if ("refresh".equals(op)) {
            if (!WallpaperPairReceiver.paired(app)) {
                finish(app,token,op,failed(token,"电视尚未配对"),complete);
            } else {
                WallpaperSubscription.request(app,true,()->{
                    JSONObject receipt=WallpaperSubscription.prefs(app).getBoolean("failed",false)
                            ?failed(token,"刷新失败或部分媒体待重试")
                            :object("ok",true,"state","done","token",token,"message","刷新完成");
                    finish(app,token,op,receipt,complete);
                });
            }
            return true;
        }
        if (!"import".equals(op)) {
            finish(app,token,op,failed(token,"任务无效"),complete);
            return true;
        }
        WallpaperSubscription.runOnWorker(()->{
            JSONObject outcome;
            try {
                LocalImport batch=ImportNodes.agentInbox(app.getExternalFilesDir(null),token);
                LocalImport.Result result=LibraryImport.saveResult(app,batch);
                outcome=object("ok",true,"state","done","token",token,"added",result.added,"updated",result.updated,
                        "reused",result.reused,"skipped",result.skipped);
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
