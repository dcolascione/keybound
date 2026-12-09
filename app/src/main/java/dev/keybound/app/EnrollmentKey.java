package dev.keybound.app;

import android.content.SharedPreferences;
import android.security.keystore.KeyProperties;
import java.security.PublicKey;
import java.security.cert.CertificateException;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** A hardware signing key with a matching PKCS#10 implementation. */
final class EnrollmentKey {
    static final String PREFERENCE = "enrollment_key";
    final String id,label,algorithm,generator,curve,backing,role="Signing",pqCategory,keySize;
    final int bits;
    final boolean p256,postQuantum,strongBox,supportsRawRsa;

    private EnrollmentKey(String algorithm,int bits,String curve,boolean strongBox){
        this.algorithm=algorithm;
        this.bits=bits; this.curve=curve; this.strongBox=strongBox;
        p256="secp256r1".equals(curve);
        postQuantum=algorithm.startsWith("ML-DSA-");
        generator=postQuantum?algorithm:"RSA".equals(algorithm)?KeyProperties.KEY_ALGORITHM_RSA:KeyProperties.KEY_ALGORITHM_EC;
        backing=strongBox?"StrongBox":"TEE";
        supportsRawRsa=strongBox&&"RSA".equals(algorithm)&&bits==2048;
        pqCategory=postQuantum?"Post-quantum public key":"Classical public key";
        keySize=bits>0?bits+" bits":"Not applicable";
        String name="RSA".equals(algorithm)?"RSA-"+bits:"EC".equals(algorithm)?"P-"+bits:algorithm;
        id=name.toLowerCase(java.util.Locale.ROOT)+(strongBox?"-strongbox":"-tee");
        label=name+" · "+backing;
    }

    static final EnrollmentKey DEFAULT=new EnrollmentKey("RSA",2048,null,true);
    private static final List<EnrollmentKey> ALL=all();
    private static List<EnrollmentKey> all(){
        List<EnrollmentKey> list=new ArrayList<>();
        list.add(DEFAULT);
        for(boolean sb:new boolean[]{true,false}){
            for(int bits:new int[]{2048,3072,4096})if(bits!=2048||!sb)list.add(new EnrollmentKey("RSA",bits,null,sb));
            for(int bits:new int[]{224,256,384,521})list.add(new EnrollmentKey("EC",bits,"secp"+bits+"r1",sb));
            list.add(new EnrollmentKey("Ed25519",255,"ed25519",sb));
            for(int variant:new int[]{44,65,87})list.add(new EnrollmentKey("ML-DSA-"+variant,0,null,sb));
        }
        return List.copyOf(list);
    }
    static EnrollmentKey fromId(String id){
        for(EnrollmentKey key:ALL)if(key.id.equals(id))return key;
        return null;
    }
    static EnrollmentKey fromPreferences(SharedPreferences prefs){
        String saved=prefs.getString(PREFERENCE,null);
        if(saved!=null){
            EnrollmentKey key=fromId(saved);
            if(key==null)throw new IllegalArgumentException("Unknown enrollment key choice. Select a key type again.");
            return key;
        }
        boolean sb=prefs.getBoolean("strongbox",true);
        if(prefs.getBoolean("post_quantum",false))return fromId("ml-dsa-65-tee");
        if(prefs.getBoolean("strongbox_rsa",false))return DEFAULT;
        return fromId(sb?"p-256-strongbox":"p-256-tee");
    }
    boolean matches(PublicKey key)throws CertificateException{
        if("RSA".equals(algorithm))return key instanceof RSAPublicKey
            && ((RSAPublicKey)key).getModulus().bitLength()==bits
            && RSAKeyGenParameterSpec.F4.equals(((RSAPublicKey)key).getPublicExponent())
            && "RSA".equalsIgnoreCase(key.getAlgorithm());
        if(postQuantum)return algorithm.equals(Pki.mlDsaName(key));
        if("Ed25519".equals(algorithm))return Pki.isEd25519(key);
        return key instanceof ECPublicKey && Pki.isCurve(key,curve);
    }
    private String probeLabel(){
        String name=label.substring(0,label.indexOf(" · "));
        return "RSA".equals(algorithm)?name+" · PKCS#1":"EC".equals(algorithm)?name+" · ECDSA":name;
    }
    static List<EnrollmentKey> available(String report) {
        if(report==null)return List.of();
        List<EnrollmentKey> result=new ArrayList<>();
        try{
            JSONArray rows=new JSONObject(report).getJSONArray("profiles");
            for(EnrollmentKey key:ALL){
                for(int i=0;i<rows.length();i++){
                    JSONObject row=rows.getJSONObject(i);
                    if(!"sign".equals(row.optString("operation"))||!key.probeLabel().equals(row.optString("profile")))continue;
                    JSONObject probe=row.optJSONObject(key.strongBox?"strongbox":"tee");
                    if(probe!=null && probe.optBoolean("passed") && key.backing.equals(probe.optString("backing")))result.add(key);
                    break;
                }
            }
        }catch(JSONException invalidReport){return List.of();}
        return result;
    }
}
