package dev.keybound.app;
import android.content.Context;
import android.net.Uri;
import android.security.*;
import android.os.Handler;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class PolicyHarness {
 static int checks;
 static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
 public static void main(String[] args)throws Exception {
  check(IdentityChoice.initial(0,true,true)==IdentityChoice.RSA_STRONGBOX,"RSA must be the default on a StrongBox device");
  check(IdentityChoice.initial(0,true,false)==IdentityChoice.RSA_STRONGBOX,"RSA default must not require PQ");
  check(IdentityChoice.initial(0,false,true)==IdentityChoice.EC_TEE,"Unsupported StrongBox must not be preselected");
  check(IdentityChoice.initial(0,false,false)==IdentityChoice.EC_TEE,"Keep the existing non-StrongBox default");
  for(int saved:new int[]{IdentityChoice.EC_STRONGBOX,IdentityChoice.EC_TEE,IdentityChoice.ML_DSA_TEE,IdentityChoice.RSA_STRONGBOX})
   check(IdentityChoice.initial(saved,true,true)==saved,"Explicit choice must survive recreation");
  check(IdentityChoice.initial(IdentityChoice.RSA_STRONGBOX,false,true)==IdentityChoice.EC_TEE,"Restored unsupported selection");
  Context context=new Context();IdentityCatalog catalog=new IdentityCatalog(context);
  String legacy=IdentityFiles.LEGACY_ALIAS;
  Uri original=Uri.parse("//keybound.invalid:443"),chrome=Uri.parse("//mail.example.com:443");
  KeyChain.policy=new AppUriAuthenticationPolicy.Builder().addAppAndUriMapping("dev.keybound.app",original,legacy).addAppAndUriMapping("com.android.chrome",chrome,legacy).build();
  String first=catalog.draft("Mail","dan@example.com",true,"");
  String second=catalog.draft("Work","dan@work.example",false,"00112233445566778899aabbccddeeff");
  check(!first.equals(second)&&catalog.aliases().size()==2,"Each identity needs a unique alias");
  AppUriAuthenticationPolicy expanded=catalog.policyFor(second);
  check(legacy.equals(expanded.getAppAndUriMappings().get("dev.keybound.app").get(original)),"Lost legacy policy mapping");
  check(legacy.equals(expanded.getAppAndUriMappings().get("com.android.chrome").get(chrome)),"Lost existing Chrome mapping");
  Set<String> mapped=new HashSet<>();expanded.getAppAndUriMappings().values().forEach(m->mapped.addAll(m.values()));
  check(mapped.containsAll(Arrays.asList(legacy,first,second)),"An alias was orphaned during policy expansion");
  KeyChain.policy=new AppUriAuthenticationPolicy.Builder().addAppAndUriMapping("dev.keybound.app",Uri.parse("//"+second+".keybound.invalid:443"),legacy).build();
  boolean collision=false;try{catalog.policyFor(second);}catch(IllegalStateException expected){collision=true;}check(collision,"URI collision silently overwrote an existing mapping");
  KeyChain.policy=expanded;

  check("dan@example.com".equals(catalog.store(first).prefs.getString("cn",""))&&"dan@work.example".equals(catalog.store(second).prefs.getString("cn","")),"Identity preferences leaked across aliases");
  CsrSubject rich=new CsrSubject(Map.of("cn","alice","ou","Example Test Device","dns","test-device.home.example","email","alice@example.com"));
  String third=catalog.draft("",rich,true,"");
  check(CsrSettings.read(catalog.store(third).prefs).preview().equals(rich.preview()),"Draft lost CSR attributes");
  check(catalog.store(third).prefs.getString("name","").equals(rich.defaultLabel()),"Default label omitted device");
  CsrSettings.edit(catalog.store(third).prefs,CsrSubject.commonName("alice")).commit();
  check(CsrSettings.read(catalog.store(third).prefs).get("ou").isEmpty()&&CsrSettings.read(catalog.store(third).prefs).get("dns").isEmpty(),"Cleared fields retained old values");
  check(CsrSettings.read(catalog.store(first).prefs).cn().equals("dan@example.com"),"CSR update crossed identity boundary");
  File root=Files.createTempDirectory("identity-files-").toFile();
  check(IdentityFiles.directory(root,legacy).equals(root)&&IdentityFiles.preferences(legacy).equals("identity"),"Upgrade moved legacy storage");
  File a=IdentityFiles.directory(root,first),b=IdentityFiles.directory(root,second);a.mkdirs();b.mkdirs();
  Files.writeString(new File(a,"identity.csr").toPath(),"first");Files.writeString(new File(b,"identity.csr").toPath(),"second");
  new File(a,"identity.csr").delete();check("second".equals(Files.readString(new File(b,"identity.csr").toPath())),"Deleting one identity affected another");
  boolean rejected=false;try{IdentityFiles.directory(root,"../another-app");}catch(IllegalArgumentException expected){rejected=true;}check(rejected,"Unsafe alias accepted");
  catalog.forget(first);check(catalog.aliases().contains(second)&&!catalog.aliases().contains(first),"Removing one catalog row removed another");
  AppUriAuthenticationPolicy pruned=catalog.policyFor(null);
  check(!pruned.getAppAndUriMappings().get("dev.keybound.app").containsKey(Uri.parse("//"+first+".keybound.invalid:443")),"Explicitly deleted synthetic mapping survived policy update");
  check(first.equals(expanded.getAppAndUriMappings().get("dev.keybound.app").get(Uri.parse("//"+first+".keybound.invalid:443"))),"Previous policy mutated before approval");
  IdentityStore.keys.add(first);
  check(first.equals(catalog.policyFor(null).getAppAndUriMappings().get("dev.keybound.app").get(Uri.parse("//"+first+".keybound.invalid:443"))),"Pruned an existing key absent from the catalog");
  IdentityStore.keys.remove(first);
  String protectedKey=catalog.draft("Protected",rich,true,"",false,true,new KeyUse(true,600,KeyUse.PIN));
  check(catalog.store(protectedKey).prefs.getBoolean("use_unlocked",false)
    &&"600".equals(catalog.store(protectedKey).prefs.getString("use_auth_seconds",""))
    &&"1".equals(catalog.store(protectedKey).prefs.getString("use_auth_method","")),"Draft lost key use options");
  check(!catalog.store(second).prefs.getBoolean("use_unlocked",false)
    &&"0".equals(catalog.store(second).prefs.getString("use_auth_seconds","")),"Auth defaults affected an existing identity");
  boolean authRejected=false;try{new KeyUse(true,86401,KeyUse.EITHER);}catch(IllegalArgumentException expected){authRejected=true;}
  check(authRejected,"Accepted out-of-bounds authentication duration");
  String rsa=catalog.draft("RSA",rich,true,"",false,true);
  check(catalog.store(rsa).prefs.getBoolean("strongbox_rsa",false)&&catalog.store(rsa).prefs.getBoolean("strongbox",false),"Lost the RSA-StrongBox draft selection");
  check(!catalog.store(second).prefs.getBoolean("strongbox_rsa",false),"RSA choice leaked into an existing identity");
  String compatible=catalog.draft("TLS 1.3",rich,true,"",false,true,KeyUse.DEFAULT,true);
  check(catalog.store(compatible).prefs.getBoolean("rsa_raw_compat",false),"Lost explicit raw RSA opt-in");
  check(!catalog.store(rsa).prefs.getBoolean("rsa_raw_compat",false),"Ordinary RSA must not opt in");
  check(!catalog.store(second).prefs.getBoolean("rsa_raw_compat",false),"Existing keys must not change");
  boolean rawRejected=false;
  try{catalog.draft("EC",rich,true,"",false,false,KeyUse.DEFAULT,true);}catch(IllegalArgumentException expected){rawRejected=true;}
  check(rawRejected,"Raw RSA opt-in must not work for EC");
  for(boolean[] mode:new boolean[][]{{false,false},{true,true}}){
   boolean invalid=false;try{catalog.draft("Invalid",rich,mode[0],"",mode[1],true);}catch(IllegalArgumentException expected){invalid=true;}
   check(invalid,"Accepted RSA without StrongBox or together with ML-DSA");
  }
  check(EnrollmentKey.fromPreferences(catalog.store(rsa).prefs)==EnrollmentKey.DEFAULT,"Lost legacy RSA selection");
  check("p-256-tee".equals(EnrollmentKey.fromPreferences(catalog.store(second).prefs).id),"Lost legacy TEE selection");
  EnrollmentKey p384=EnrollmentKey.fromId("p-384-tee");
  String modern=catalog.draft("P-384",rich,p384,"",KeyUse.DEFAULT,false);
  check(EnrollmentKey.fromPreferences(catalog.store(modern).prefs)==p384,"Lost canonical enrollment selection");
  // Approval cancellation must never generate a key; a successful approval must use the approved alias.
  KeyboundApp app=new KeyboundApp();app.onCreate();
  try{
   String pending=app.catalog.draft("Test","dan@example.com",true,"");app.catalog.setPendingApproval(pending);
   int before=IdentityStore.generated;app.finishApproval(false);SessionHarness.idle(app);
   check(IdentityStore.generated==before,"Canceled approval generated a key");
   KeyChain.policy=app.catalog.policyFor(pending);app.catalog.setPendingApproval(pending);app.finishApproval(true);SessionHarness.idle(app);
   check(IdentityStore.generated==before+1&&IdentityStore.keys.contains(pending),"Approval generated the wrong identity");
   check(app.result!=null&&pending.equals(app.result.alias)&&"csr".equals(app.result.exportKind),"Export result lost its identity binding");
  }finally{app.worker.shutdownNow();}
  new File(b,"identity.csr").delete();a.delete();b.delete();new File(root,"identities").delete();root.delete();
  System.out.println("Passed "+checks+" identity isolation, legacy upgrade, policy preservation, and approval checks.");
 }
}
