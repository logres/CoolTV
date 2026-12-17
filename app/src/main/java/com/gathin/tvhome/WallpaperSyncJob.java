package com.gathin.tvhome;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.PersistableBundle;

/** A one-shot pairing check while an external HDMI source is foreground. No periodic background job. */
public final class WallpaperSyncJob extends JobService {
    private static final int CHECK = 31927;
    private static final int AGENT = 31928;
    private static final String TOKEN="token";
    private JobParameters current;
    private JobParameters agent;

    static boolean schedule(Context context) {
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        return jobs != null && jobs.schedule(new JobInfo.Builder(CHECK, new ComponentName(context, WallpaperSyncJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build()) == JobScheduler.RESULT_SUCCESS;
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

    @Override public boolean onStartJob(JobParameters params) {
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
        current = params;
        WallpaperSubscription.request(this, true, () -> {
            if (current == params) {
                current = null;
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (params.getJobId()==AGENT) {
            if (agent==params) agent=null;
        } else if (current==params) current=null;
        return false;
    }
}
