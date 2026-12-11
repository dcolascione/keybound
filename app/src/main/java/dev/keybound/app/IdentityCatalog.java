package dev.keybound.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.AppUriAuthenticationPolicy;
import android.security.KeyChain;
import java.io.IOException;
import java.util.*;

final class IdentityCatalog {
    final Context context;
    final SharedPreferences prefs;
    IdentityCatalog(Context context){this.context=context;prefs=context.getSharedPreferences("catalog",Context.MODE_PRIVATE);}
    boolean managed(){return KeyChain.isCredentialManagementApp(context);}
    IdentityStore store(String alias){return new IdentityStore(context,alias);}
    Set<String> aliases(){return new TreeSet<>(prefs.getStringSet("aliases",Collections.emptySet()));}
    void add(String alias)throws IOException{
        IdentityFiles.validateAlias(alias);Set<String> ids=aliases();if(!ids.add(alias))return;
        if(!prefs.edit().putStringSet("aliases",ids).commit())throw new IOException("Could not save the identity list.");
    }
    void forget(String alias)throws IOException{
        IdentityFiles.validateAlias(alias);
        if(store(alias).exists())throw new IOException("The key still exists; its mapping was preserved.");
        Set<String> ids=aliases();ids.remove(alias);
        Set<String> deleted=deletedAliases();deleted.add(alias);
        if(!prefs.edit().putStringSet("aliases",ids).putStringSet("deleted_aliases",deleted).commit())throw new IOException("Could not update the identity list.");
    }
    private Set<String> deletedAliases(){return new HashSet<>(prefs.getStringSet("deleted_aliases",Collections.emptySet()));}
    private Uri synthetic(String alias){return Uri.parse("//"+alias+".keybound.invalid:443");}
    String draft(String name,String cn,boolean strongbox,String challenge)throws Exception{
        return draft(name,CsrSubject.commonName(cn),strongbox,challenge);
    }
    String draft(String name,CsrSubject subject,boolean strongbox,String challenge)throws Exception{
        return draft(name,subject,strongbox,challenge,false,false);
    }
    String draft(String name,CsrSubject subject,boolean strongbox,String challenge,boolean pq,boolean rsa)throws Exception{
        return draft(name,subject,strongbox,challenge,pq,rsa,KeyUse.DEFAULT);
    }
    String draft(String name,CsrSubject subject,boolean strongbox,String challenge,boolean pq,boolean rsa,KeyUse use)throws Exception{
        return draft(name,subject,strongbox,challenge,pq,rsa,use,false);
    }
    String draft(String name,CsrSubject subject,boolean strongbox,String challenge,boolean pq,boolean rsa,KeyUse use,
                 boolean rawRsa)throws Exception{
        if(rawRsa&&!rsa)throw new IllegalArgumentException("Conscrypt compatibility requires RSA StrongBox.");
        if(rsa&&(!strongbox||pq))throw new IllegalArgumentException("RSA-2048 requires StrongBox.");
        if(pq&&strongbox)throw new IllegalArgumentException("ML-DSA-65 requires TEE.");
        return persistDraft(name,subject,strongbox,challenge,pq,rsa,use,rawRsa,null,0);
    }
    String draft(String name,CsrSubject subject,EnrollmentKey key,String challenge,KeyUse use,
                 boolean rawRsa)throws Exception{
        return draft(name,subject,key,challenge,use,rawRsa,0);
    }
    String draft(String name,CsrSubject subject,EnrollmentKey key,String challenge,KeyUse use,
                 boolean rawRsa,int selfSignedDays)throws Exception{
        if(rawRsa&&!key.supportsRawRsa)throw new IllegalArgumentException("Conscrypt compatibility requires RSA-2048 StrongBox.");
        boolean strongbox="StrongBox".equalsIgnoreCase(key.backing);
        return persistDraft(name,subject,strongbox,challenge,key.postQuantum,strongbox&&"RSA".equalsIgnoreCase(key.algorithm),use,rawRsa,key.id,selfSignedDays);
    }
    private String persistDraft(String name,CsrSubject subject,boolean strongbox,String challenge,boolean pq,
                                boolean rsa,KeyUse use,boolean rawRsa,String enrollmentKey,int selfSignedDays)throws Exception{
        String compact=challenge.replaceAll("\\s","");
        if(!compact.isEmpty()){int size=Pki.hex(compact).length;if(size<16||size>128)throw new IllegalArgumentException("Attestation challenge must contain 16–128 bytes.");}
        String alias="keybound-"+UUID.randomUUID();
        IdentityStore store=store(alias);
        android.content.SharedPreferences.Editor draft=CsrSettings.edit(store.prefs,subject);
        if(enrollmentKey!=null)draft.putString("enrollment_key",enrollmentKey);
        if(!draft.putInt("self_signed_draft_days",selfSignedDays).putString("name",name.isEmpty()?subject.defaultLabel():name).putBoolean("strongbox",strongbox).putBoolean("post_quantum",pq).putBoolean("strongbox_rsa",rsa).putString("requested_challenge",compact)
            .putBoolean("use_unlocked",use.unlocked).putString("use_auth_seconds",Integer.toString(use.seconds))
            .putString("use_auth_method",Integer.toString(use.method)).putBoolean("rsa_raw_compat",rawRsa).commit())
            throw new IOException("Could not save identity details.");
        add(alias);return alias;
    }
    boolean authorized(String alias){
        if(!managed())return false;
        for(Map<Uri,String> mappings:KeyChain.getCredentialManagementAppPolicy(context).getAppAndUriMappings().values())
            if(mappings.containsValue(alias))return true;
        return false;
    }
    AppUriAuthenticationPolicy policyFor(String additionalAlias){
        AppUriAuthenticationPolicy.Builder builder=new AppUriAuthenticationPolicy.Builder();
        Map<String,Map<Uri,String>> previous=Collections.emptyMap();
        // Android can remove keys orphaned by policy replacement. Only omit a proven deleted key's synthetic URI.
        Set<String> ids=aliases(), prunable=new HashSet<>();
        if(managed())for(String alias:deletedAliases()){
            try{IdentityFiles.validateAlias(alias);}catch(IllegalArgumentException corrupt){continue;}
            if(!ids.contains(alias)&&!alias.equals(additionalAlias)&&!store(alias).exists())prunable.add(alias);
        }
        if(managed()){
            AppUriAuthenticationPolicy current=KeyChain.getCredentialManagementAppPolicy(context);
            previous=current.getAppAndUriMappings();
            for(Map.Entry<String,Map<Uri,String>> app:previous.entrySet())
                for(Map.Entry<Uri,String> mapping:app.getValue().entrySet())
                    if(!canPrune(app.getKey(),mapping,prunable))builder.addAppAndUriMapping(app.getKey(),mapping.getKey(),mapping.getValue());
        }
        if(!prunable.contains(IdentityFiles.LEGACY_ALIAS))ids.add(IdentityFiles.LEGACY_ALIAS);
        if(additionalAlias!=null){IdentityFiles.validateAlias(additionalAlias);ids.add(additionalAlias);}
        for(String alias:ids)builder.addAppAndUriMapping(context.getPackageName(),synthetic(alias),alias);
        AppUriAuthenticationPolicy proposed=builder.build();
        // Fail before requesting approval if a URI collision would replace any prior mapping.
        for(Map.Entry<String,Map<Uri,String>> app:previous.entrySet())
            for(Map.Entry<Uri,String> mapping:app.getValue().entrySet())
                if(!canPrune(app.getKey(),mapping,prunable)&&
                    !mapping.getValue().equals(proposed.getAppAndUriMappings().getOrDefault(app.getKey(),Collections.emptyMap()).get(mapping.getKey())))
                    throw new IllegalStateException("Policy update would change an existing identity mapping.");
        return proposed;
    }
    private boolean canPrune(String app,Map.Entry<Uri,String> mapping,Set<String> prunable){
        return app.equals(context.getPackageName())&&prunable.contains(mapping.getValue())&&synthetic(mapping.getValue()).equals(mapping.getKey());
    }
    void setPendingApproval(String alias)throws IOException{
        if(!prefs.edit().putString("pending_approval",alias).commit())throw new IOException("Could not save pending approval.");
    }
    String pendingApproval(){return prefs.getString("pending_approval",null);}
    List<IdentityRow> rows()throws Exception{
        boolean approved=managed();
        if(approved){
            // Adopt the original alias without moving its key, preferences, or files.
            if(store(IdentityFiles.LEGACY_ALIAS).exists())add(IdentityFiles.LEGACY_ALIAS);
            // Recover catalog entries after interruption between policy approval and generation.
            for(Map<Uri,String> mappings:KeyChain.getCredentialManagementAppPolicy(context).getAppAndUriMappings().values())
                for(String alias:mappings.values()){
                    try{IdentityFiles.validateAlias(alias);}catch(IllegalArgumentException ignored){continue;}
                    if(store(alias).exists())add(alias);
                }
        }
        List<IdentityRow> rows=new ArrayList<>();
        for(String alias:aliases()){
            IdentityStore store=store(alias);
            try{rows.add(store.row(approved,approved&&authorized(alias)));}
            catch(Exception e){rows.add(new IdentityRow(alias,store.prefs.getString("name",store.prefs.getString("cn",alias)),store.prefs.getString("cn",""),"","Check failed","—","—",KeyboundApp.error(e),false,false,false));}
        }
        rows.sort(Comparator.comparing(row->row.name.toLowerCase(Locale.ROOT)));
        return Collections.unmodifiableList(rows);
    }
}
