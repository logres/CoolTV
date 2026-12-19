package com.gathin.tvhome;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.PersistableBundle;

/** Separate one-shot jobs for pairing/ADB and one network-constrained job for active subscriptions. */
public final class WallpaperSyncJob extends JobService {
    private static final int CHECK = 31927;
    private static final int AGENT = 31928;
    private static final int PERIODIC = 31929;
    private static final int CLEANUP = 31930;
    private static final String TOKEN="token";
    private JobParameters current;
    private JobParameters agent,periodic;

    static boolean wanted(Context context) {
        return OssRepositories.automatic(context)
                || CloudIconSubscription.connected(context) && CloudIconSubscription.automatic(context)
                || HttpsSubscription.automatic(context);
    }

    static synchronized void reconcile(Context context) {
        try {
            JobScheduler jobs=context.getSystemService(JobScheduler.class);
            if (jobs==null) return;
            JobInfo job=jobs.getPendingJob(PERIODIC);
            if (!wanted(context)) {
                if (job!=null) jobs.cancel(PERIODIC);
                return;
            }
            if (job!=null && job.isPeriodic() && job.isPersisted()
                    && job.getIntervalMillis()==WallpaperSubscription.INTERVAL) return;
            int result=jobs.schedule(new JobInfo.Builder(PERIODIC,new ComponentName(context,WallpaperSyncJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(WallpaperSubscription.INTERVAL).setPersisted(true).build());
            if (result!=JobScheduler.RESULT_SUCCESS) android.util.Log.w("CoolTV.Sync","Periodic sync deferred");
        } catch (RuntimeException unavailable) {
            android.util.Log.w("CoolTV.Sync","Foreground sync only: "+unavailable.getClass().getSimpleName());
        }
    }

    static boolean scheduled(Context context) {
        try {
            JobScheduler jobs=context.getSystemService(JobScheduler.class);
            return jobs!=null && jobs.getPendingJob(PERIODIC)!=null;
        } catch (RuntimeException unavailable) { return false; }
    }

    static boolean schedule(Context context) { return schedule(context,false); }

    static boolean schedule(Context context,boolean pairing) {
        PersistableBundle extras=new PersistableBundle();
        extras.putBoolean("pairing",pairing);
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        return jobs != null && jobs.schedule(new JobInfo.Builder(CHECK, new ComponentName(context, WallpaperSyncJob.class))
                .setExtras(extras).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()) == JobScheduler.RESULT_SUCCESS;
    }

    static boolean scheduleAgent(Context context,String token,String argument) {
        JobScheduler jobs=context.getSystemService(JobScheduler.class);
        if (jobs==null) return false;
        PersistableBundle extras=new PersistableBundle();
        extras.putString(TOKEN,token);
        if (argument!=null) extras.putString("source",argument);
        try {
            return jobs.schedule(new JobInfo.Builder(AGENT,new ComponentName(context,WallpaperSyncJob.class))
                    .setExtras(extras).setOverrideDeadline(1).build())==JobScheduler.RESULT_SUCCESS;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static boolean agentPending(Context context,String token) {
        JobScheduler jobs=context.getSystemService(JobScheduler.class);
        JobInfo pending=jobs==null?null:jobs.getPendingJob(AGENT);
        return pending!=null && token.equals(pending.getExtras().getString(TOKEN));
    }

    // This job is independent of network sync, including after the last feed is removed.
    static void scheduleCleanup(Context app,boolean pending,long next,long now) {
        try {
            JobScheduler jobs=app.getSystemService(JobScheduler.class);
            if(jobs==null) return;
            JobInfo existing=jobs.getPendingJob(CLEANUP);
            if(!pending) {
                if(existing!=null) jobs.cancel(CLEANUP);
                return;
            }
            long due=next<=now || next==Long.MAX_VALUE ? now+86400000L : next;
            if(existing!=null) {
                long old=existing.getExtras().getLong("due",0);
                if(old>now && old<=due) return;
            }
            PersistableBundle data=new PersistableBundle();
            data.putLong("due",due);
            jobs.schedule(new JobInfo.Builder(CLEANUP,new ComponentName(app,WallpaperSyncJob.class))
                    .setPersisted(true).setExtras(data).setMinimumLatency(due-now)
                    .setOverrideDeadline(due-now+3600000L).build());
        } catch(RuntimeException unavailable) { android.util.Log.w("CoolTV.Storage","Deferred until next sync"); }
    }

    @Override public boolean onStartJob(JobParameters params) {
        if(params.getJobId()==CLEANUP) {
            WallpaperSubscription.runOnWorker(()->{
                WallpaperStorage.sweep(getApplicationContext(),null);
                new Handler(getMainLooper()).post(()->jobFinished(params,false));
            });
            return true;
        }
        if (params.getJobId()==AGENT) {
            agent=params;
            if (WallpaperAgentTasks.run(getApplicationContext(),params.getExtras().getString(TOKEN),params.getExtras().getString("source"),()->new Handler(getMainLooper()).post(()->{
                if (agent==params) {
                    agent=null;
                    jobFinished(params,false);
                }
            }))) return true;
            agent=null;
            return false;
        }
        if (params.getJobId()==PERIODIC) {
            if (!wanted(this)) { reconcile(this); return false; }
            periodic=params;
            new Handler(getMainLooper()).post(()->{
                if (periodic!=params) return;
                WallpaperSubscription.requestAll(this,false,ok->{
                    if (periodic!=params) return;
                    periodic=null;
                    jobFinished(params,false);
                });
            });
            return true;
        }
        current = params;
        WallpaperSubscription.request(this,!params.getExtras().getBoolean("pairing",false),()->{
            if (current == params) {
                current = null;
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if(params.getJobId()==CLEANUP) return true;
        if (params.getJobId()==AGENT) {
            if (agent==params) agent=null;
        } else if (periodic==params) periodic=null;
        else if (current==params) current=null;
        return false;
    }
}
