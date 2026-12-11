package dev.keybound.app;
import android.content.*;import java.util.*;
final class IdentityStore {
 static final Set<String> keys=new HashSet<>();static int generated;
 final SharedPreferences prefs;final String alias;
 IdentityStore(Context context,String alias){this.alias=alias;prefs=context.getSharedPreferences(IdentityFiles.preferences(alias),0);}
 boolean hasSavedCsr(){return exists();}
 boolean exists(){return keys.contains(alias);}
 String generate(CsrSubject cn,EnrollmentKey key,String ch){generated++;keys.add(alias);return "First CSR: "+cn;}
 String createCsr(CsrSubject cn){return "CSR: "+cn;}
 boolean selfSigningPending(){return prefs.getInt("self_signed_draft_days",0)>0;}
 String selfSign(CsrSubject subject,int days){return "Self-signed certificate";}
 IdentityRow row(boolean approved,boolean authorized){return new IdentityRow(alias,prefs.getString("name",alias),prefs.getString("cn",""),"",exists()?"CSR ready":"Ready to create","TEE","—",alias,exists(),exists(),false);}
}
