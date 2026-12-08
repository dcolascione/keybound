package dev.keybound.app;
import android.content.*;import java.util.*;
final class IdentityStore {
 static final Set<String> keys=new HashSet<>();static int generated;
 final SharedPreferences prefs;final String alias;
 IdentityStore(Context context,String alias){this.alias=alias;prefs=context.getSharedPreferences(IdentityFiles.preferences(alias),0);}
 boolean hasSavedCsr(){return exists();}
 boolean exists(){return keys.contains(alias);}
 String generate(CsrSubject cn,boolean sb,String ch,boolean pq){generated++;keys.add(alias);return "First CSR: "+cn;}
 String createCsr(CsrSubject cn){return "CSR: "+cn;}
 IdentityRow row(boolean approved,boolean authorized){return new IdentityRow(alias,prefs.getString("name",alias),prefs.getString("cn",""),"",exists()?"CSR ready":"Ready to create","TEE","—",alias,exists(),exists(),false);}
}
