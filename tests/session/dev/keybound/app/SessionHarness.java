package dev.keybound.app;
import android.os.Handler;
public class SessionHarness {
 static void idle(KeyboundApp app)throws Exception{
  long until=System.nanoTime()+3_000_000_000L;
  while(app.isBusy() && System.nanoTime()<until)Thread.sleep(5);
  if(app.isBusy())throw new AssertionError("Worker did not finish");
  Handler.drain();
 }
 public static void main(String[] args)throws Exception{
  KeyboundApp app=new KeyboundApp();app.onCreate();
  try {
   // An immediate Android cancellation can race with the returning Activity's refresh.
   app.showResult("Android returned no certificate.");
   app.run(null,()->null);idle(app);
   if(!"Android returned no certificate.".equals(app.message) || app.result==null || !app.message.equals(app.result.message))throw new AssertionError("Resume erased picker result");
   app.clearResult(app.result);
   // A preflight failure must remain visible after a queued refresh.
   app.run("Preparing picker",()->{throw new IllegalStateException("Import CA certificate first");});
   app.run(null,()->null);idle(app);
   if(app.result==null || !app.result.message.contains("Import CA certificate first"))throw new AssertionError("Preflight error not presented");
   if(!app.result.message.equals(app.message))throw new AssertionError("Refresh erased preflight failure");
   app.clearResult(app.result);
   app.runWithDialog("Testing selected key",()->"Signing verified");
   app.run(null,()->null);idle(app);
   if(app.result==null || !"Signing verified".equals(app.result.message))throw new AssertionError("Success callback not presented");
   app.clearResult(app.result);
   app.runForExport("Creating first CSR","keybound-personal-v1","csr",()->"CSR created for CN=dan@example.com");
   app.run(null,()->null);idle(app);
   KeyboundApp.Result first=app.result;
   if(first==null || !"csr".equals(first.exportKind) || !first.message.contains("dan@example.com"))throw new AssertionError("CSR result lost subject or export action");
   // An Activity can detach and reattach without consuming a result on display.
   app.listener.clear();app.run(null,()->null);idle(app);
   if(app.result!=first)throw new AssertionError("Activity refresh consumed pending CSR result");
   app.showResult("Newer result");app.clearResult(first);
   if(app.result==null || !"Newer result".equals(app.result.message))throw new AssertionError("Stale dialog cleared newer result");
   app.runForExport("Creating CSR","keybound-personal-v1","csr",()->{throw new IllegalStateException("Signing unavailable");});idle(app);
   if(app.result==null || app.result.exportKind!=null || !app.result.message.contains("Signing unavailable"))throw new AssertionError("Failed signing offered CSR export");
   app.clearResult(app.result);
   if(app.result!=null)throw new AssertionError("Explicit dismissal failed");
   System.out.println("Passed 8 callback/result/export regression scenarios using the actual KeyboundApp task code.");
  }finally{app.worker.shutdownNow();}
 }
}
