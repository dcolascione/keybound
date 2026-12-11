package dev.keybound.app;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;
import android.net.Uri;

/** One persistent, inexact job; only explicitly sent requests start the clock. */
public final class CsrReminders extends JobService {
    static final String ENABLED="csr_reminders_enabled", CHANNEL="pending_csr", SELECT="pending_csr_alias";
    static final long DELAY=24*60*60*1000L;
    private static final int JOB=43720;
    private static final int NOTIFICATION=1;

    static boolean enabled(Context c){return new IdentityCatalog(c).prefs.getBoolean(ENABLED,false);}
    private static boolean permitted(Context c){
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        NotificationChannel channel=manager.getNotificationChannel(CHANNEL);
        return (Build.VERSION.SDK_INT<33||c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
            &&manager.areNotificationsEnabled()&&(channel==null||channel.getImportance()!=NotificationManager.IMPORTANCE_NONE);
    }
    static void clearNotification(Context c,String alias){c.getSystemService(NotificationManager.class).cancel(alias,NOTIFICATION);}
    static void refresh(Context c){schedule(c,false);}
    private static void schedule(Context c,boolean fromJob){
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        IdentityCatalog catalog=new IdentityCatalog(c);
        boolean active=enabled(c)&&permitted(c);
        long now=System.currentTimeMillis(),next=Long.MAX_VALUE;
        for(String alias:catalog.aliases()){
            IdentityStore store=catalog.store(alias);long sent=store.sentAt();
            if(!active||sent==0){clearNotification(c,alias);continue;}
            if(store.prefs.getLong("csr_notified_at",0)!=sent)next=Math.min(next,sent+DELAY);
        }
        if(next==Long.MAX_VALUE){if(!fromJob)jobs.cancel(JOB);return;}
        JobInfo waiting=jobs.getPendingJob(JOB);
        if(!fromJob&&waiting!=null&&waiting.getExtras().getLong("due",0)==next)return;
        long delay=Math.max(fromJob?60_000:0,next-now);
        android.os.PersistableBundle metadata=new android.os.PersistableBundle();metadata.putLong("due",next);
        jobs.schedule(new JobInfo.Builder(JOB,new ComponentName(c,CsrReminders.class))
            .setExtras(metadata).setMinimumLatency(delay).setPersisted(true).build());
    }
    private void deliver(){
        if(!enabled(this)||!permitted(this))return;
        NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Pending certificate requests",NotificationManager.IMPORTANCE_DEFAULT));
        if(manager.getNotificationChannel(CHANNEL).getImportance()==NotificationManager.IMPORTANCE_NONE)return;
        IdentityCatalog catalog=new IdentityCatalog(this);
        long now=System.currentTimeMillis();
        for(String alias:catalog.aliases()){
            IdentityStore store=catalog.store(alias);long sent=store.sentAt();
            if(sent==0||now-sent<DELAY||store.prefs.getLong("csr_notified_at",0)==sent)continue;
            Intent open=new Intent(this,MainActivity.class).setData(Uri.parse("keybound://pending/"+alias))
                .putExtra(SELECT,alias).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent intent=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            manager.notify(alias,NOTIFICATION,new Notification.Builder(this,CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Certificate still pending")
                .setContentText("Open Keybound to import the certificate or abort the request.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(intent).setAutoCancel(true).build());
            store.prefs.edit().putLong("csr_notified_at",sent).apply();
        }
    }
    @Override public boolean onStartJob(JobParameters params){
        KeyboundApp app=(KeyboundApp)getApplication();
        app.worker.execute(()->{
            try{deliver();}
            finally{
                jobFinished(params,false);
                schedule(this,true);
            }
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params){return true;}
}

