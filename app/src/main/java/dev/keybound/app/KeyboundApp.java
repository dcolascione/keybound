package dev.keybound.app;

import android.app.Application;
import android.os.*;
import android.security.AppUriAuthenticationPolicy;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.*;

public final class KeyboundApp extends Application {
    final ExecutorService worker=Executors.newSingleThreadExecutor();
    final Handler main=new Handler(Looper.getMainLooper());
    IdentityCatalog catalog;
    DeviceSupport deviceSupport;
    final java.util.concurrent.atomic.AtomicInteger pending=new java.util.concurrent.atomic.AtomicInteger();
    volatile boolean managed;
    volatile List<IdentityRow> rows=Collections.emptyList();
    volatile String message="Checking Android KeyChain…";
    AppUriAuthenticationPolicy approvalReady;
    boolean approvalInFlight,pickerWaiting;
    String pickerReady,pickerAlias,selectedAlias;
    long pickerStarted;
    int pickerRequest;
    static final class Result {
        final String message,exportKind,alias;
        Result(String message,String exportKind,String alias){this.message=message;this.exportKind=exportKind;this.alias=alias;}
    }
    static final class ImportReview {
        final String alias,preview;final byte[] bytes;
        ImportReview(String alias,String preview,byte[] bytes){this.alias=alias;this.preview=preview;this.bytes=bytes.clone();}
    }
    Result result;
    ImportReview importReview;
    WeakReference<Runnable> listener=new WeakReference<>(null),supportListener=new WeakReference<>(null);
    @Override public void onCreate(){super.onCreate();catalog=new IdentityCatalog(this);deviceSupport=new DeviceSupport(this,()->{Runnable update=supportListener.get();if(update!=null)update.run();});}
    interface Task {String run()throws Exception;}
    void notifyUi(){main.post(()->{Runnable r=listener.get();if(r!=null)r.run();});}
    boolean isBusy(){return pending.get()>0;}
    void showResult(String message){showResult(message,null,null);}
    void showResult(String message,String exportKind,String alias){this.message=message;result=new Result(message,exportKind,alias);notifyUi();}
    void clearResult(Result expected){if(result==expected){result=null;notifyUi();}}
    void runWithDialog(String label,Task task){runForExport(label,null,null,task);}
    void runForExport(String label,String alias,String kind,Task task){
        result=null;
        run(label,()->{String message=task.run();main.post(()->showResult(message,kind,alias));return message;});
    }
    void requestApproval(String alias){
        run("Preparing Android approval…",()->{
            if(alias!=null&&catalog.authorized(alias))return generateDraft(alias);
            catalog.setPendingApproval(alias==null?"":alias);
            AppUriAuthenticationPolicy policy=catalog.policyFor(alias);
            main.post(()->{approvalReady=policy;notifyUi();});
            return "Approve the identity policy in Android to continue.";
        });
    }
    void finishApproval(boolean accepted){
        approvalInFlight=false;
        run("Checking Android approval…",()->{
            String alias=catalog.pendingApproval();catalog.setPendingApproval(null);
            if(!accepted)return "Android approval canceled. Existing identities are unchanged; select the draft to retry.";
            if(!catalog.managed())throw new IllegalStateException("Android did not approve credential management.");
            if(alias==null||alias.isEmpty())return "Android approved Keybound. Tap Add identity to create a key and CSR.";
            if(!catalog.authorized(alias))throw new IllegalStateException("Android did not approve the new identity alias.");
            return generateDraft(alias);
        });
    }
    private String generateDraft(String alias)throws Exception{
        IdentityStore store=catalog.store(alias);
        CsrSubject subject=CsrSettings.read(store.prefs);
        String message;
        if(!store.exists())message=store.generate(subject,EnrollmentKey.fromPreferences(store.prefs),store.prefs.getString("requested_challenge",""));
        else if(store.hasSavedCsr())message="Your existing CSR is ready to export.";
        else if(store.selfSigningPending())message=store.selfSign(subject,store.prefs.getInt("self_signed_draft_days",0));
        else message=store.createCsr(subject);
        boolean csrReady=store.hasSavedCsr();
        boolean selfSigned=store.prefs.getBoolean("installed",false)&&!csrReady;
        String export=csrReady?"csr":selfSigned?"certificate":null;
        main.post(()->{selectedAlias=alias;showResult(message,export,export==null?null:alias);});return message;
    }
    void run(String label,Task task){
        if(pending.incrementAndGet()==1&&label!=null)message=label;notifyUi();
        worker.execute(()->{
            try{
                if(label!=null)message=label;notifyUi();
                try{String result=task.run();if(result!=null)message=result;}
                catch(Exception e){String failure="Failed: "+error(e);message=failure;main.post(()->showResult(failure));}
                try{managed=catalog.managed();rows=catalog.rows();}
                catch(Exception e){message="KeyChain check failed: "+error(e);}
            }finally{pending.decrementAndGet();notifyUi();}
        });
    }
    static String error(Throwable e){
        for(Throwable cause=e;cause!=null;cause=cause.getCause()){
            if(cause.getClass().getName().equals("android.security.keystore.UserNotAuthenticatedException"))
                return "Authenticate for this key (and unlock the phone if required), then retry.";
        }
        String text=e.getClass().getSimpleName()+": "+e.getMessage();Throwable cause=e.getCause();if(cause!=null)text+="\n"+cause.getClass().getSimpleName()+": "+cause.getMessage();return text;}
}
