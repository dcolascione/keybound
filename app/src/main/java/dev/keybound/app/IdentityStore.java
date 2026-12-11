package dev.keybound.app;

import android.app.admin.DevicePolicyManager;
import android.content.*;
import android.content.pm.PackageManager;
import android.security.*;
import android.security.keystore.*;
import android.util.AtomicFile;
import java.io.*;
import java.security.*;
import java.security.cert.*;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

final class IdentityStore {
    final String keyAlias;
    final File directory;
    final Context context; final DevicePolicyManager dpm; final android.content.SharedPreferences prefs;
    IdentityStore(Context context,String alias) {
        IdentityFiles.validateAlias(alias);this.keyAlias=alias;
        this.context=context;dpm=context.getSystemService(DevicePolicyManager.class);
        directory=IdentityFiles.directory(context.getFilesDir(),alias);
        prefs=context.getSharedPreferences(IdentityFiles.preferences(alias),Context.MODE_PRIVATE);
    }
    boolean managed() { return KeyChain.isCredentialManagementApp(context); }
    boolean exists() { return managed() && dpm.hasKeyPair(keyAlias); }
    KeyPair pair() throws Exception {
        PrivateKey privateKey=KeyChain.getPrivateKey(context,keyAlias);
        X509Certificate[] chain=KeyChain.getCertificateChain(context,keyAlias);
        if(privateKey==null || chain==null || chain.length==0)throw new GeneralSecurityException("KeyChain identity unavailable. Reopen the app after unlocking the phone.");
        return new KeyPair(chain[0].getPublicKey(),privateKey);
    }
    KeyInfo keyInfo(PrivateKey key) throws Exception {
        return KeyFactory.getInstance(key.getAlgorithm(),"AndroidKeyStore").getKeySpec(key,KeyInfo.class);
    }
    static boolean supportsPq(Context context) {
        // Android 17 introduced the public ML-DSA API; KeyMint 5 advertises TEE ML-DSA.
        return android.os.Build.VERSION.SDK_INT >= 37 &&
            context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_HARDWARE_KEYSTORE,500);
    }
    KeyUse configuredKeyUse(){
        return new KeyUse(prefs.getBoolean("use_unlocked",false),
            Integer.parseInt(prefs.getString("use_auth_seconds","0")),Integer.parseInt(prefs.getString("use_auth_method","3")));
    }
    static int androidAuth(int method){
        return ((method&KeyUse.PIN)!=0?KeyProperties.AUTH_DEVICE_CREDENTIAL:0)
            | ((method&KeyUse.BIOMETRIC)!=0?KeyProperties.AUTH_BIOMETRIC_STRONG:0);
    }
    static int keyUseMethod(int mask){
        return ((mask&KeyProperties.AUTH_DEVICE_CREDENTIAL)!=0?KeyUse.PIN:0)
            | ((mask&KeyProperties.AUTH_BIOMETRIC_STRONG)!=0?KeyUse.BIOMETRIC:0);
    }
    String generate(CsrSubject subject, EnrollmentKey key, String challengeHex) throws Exception {
        if(!managed())throw new SecurityException("Approve credential management first.");
        if(exists())throw new IllegalStateException("An identity already exists. Use Create CSR to keep its key.");
        boolean strongbox=key.strongBox,rsa="RSA".equals(key.algorithm),ecdsa="EC".equals(key.algorithm);
        if(strongbox && !context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE))
            throw new GeneralSecurityException("This device does not advertise StrongBox. Choose TEE explicitly if desired.");
        KeyUse use=configuredKeyUse();
        if(use.unlocked&&android.os.Build.VERSION.SDK_INT<35)
            throw new IllegalArgumentException("Unlocked-only keys require Android 15 or later in Keybound.");
        if(use.unlocked&&!context.getSystemService(android.app.KeyguardManager.class).isDeviceSecure())
            throw new IllegalArgumentException("Set a secure screen lock in Android first. No key was generated.");
        if(use.seconds>0){
            int available=context.getSystemService(android.hardware.biometrics.BiometricManager.class)
                .canAuthenticate(MainActivity.promptAuthenticators(use.method));
            if(available!=android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS)
                throw new IllegalArgumentException("Set up the selected lock-screen authentication method on Android first. No key was generated.");
        }
        // Validate the subject and challenge before generating a persistent key.
        byte[] challenge;
        if(challengeHex.trim().isEmpty()){challenge=new byte[32];new SecureRandom().nextBytes(challenge);}else challenge=Pki.hex(challengeHex.replaceAll("\\s", ""));
        if(challenge.length<16 || challenge.length>128)throw new IllegalArgumentException("Use a challenge of 16–128 bytes (32–256 hex digits).");
        if(!CsrSettings.edit(prefs,subject).putString("challenge",Pki.hexString(challenge)).putBoolean("strongbox",strongbox).commit())
            throw new IOException("Could not save enrollment details; no key was generated.");
        KeyGenParameterSpec.Builder builder=new KeyGenParameterSpec.Builder(keyAlias,KeyProperties.PURPOSE_SIGN)
            .setAttestationChallenge(challenge).setIsStrongBoxBacked(strongbox);
        if(use.unlocked)builder.setUnlockedDeviceRequired(true);
        if(use.seconds>0)builder.setUserAuthenticationRequired(true).setUserAuthenticationParameters(use.seconds,androidAuth(use.method));
        if(rsa)builder.setAlgorithmParameterSpec(new RSAKeyGenParameterSpec(key.bits,RSAKeyGenParameterSpec.F4))
            .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_NONE)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,KeyProperties.SIGNATURE_PADDING_RSA_PSS);
        else if(ecdsa)builder.setAlgorithmParameterSpec(new ECGenParameterSpec(key.curve))
            .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_NONE);
        else if("Ed25519".equals(key.algorithm))builder.setAlgorithmParameterSpec(new ECGenParameterSpec(key.curve))
            .setDigests(KeyProperties.DIGEST_NONE);
        if(rawRsaRequested()){
            if(!key.supportsRawRsa)throw new GeneralSecurityException("Conscrypt compatibility requires a new RSA-2048 StrongBox key.");
            // Android's private-key Cipher.ENCRYPT_MODE maps to SIGN on this path.
            // Do not authorize PURPOSE_DECRYPT (or PURPOSE_ENCRYPT).
            builder.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE);
        }
        AttestedKeyPair attested=dpm.generateKeyPair(null,key.generator,builder.build(),0);
        if(attested==null)throw new GeneralSecurityException("Android could not generate/attest the key. No software fallback was attempted. Check device attestation provisioning and connectivity.");
        try {
            KeyPair pair=attested.getKeyPair();
            List<java.security.cert.Certificate> chain=attested.getAttestationRecord();
            if(chain==null || chain.isEmpty())throw new GeneralSecurityException("No attestation record returned.");
            if(!key.matches(pair.getPublic()))throw new GeneralSecurityException("Android returned an unexpected key algorithm.");
            checkHardware(pair,chain,challenge,strongbox);
            KeyInfo info=keyInfo(pair.getPrivate());
            if(info.isUserAuthenticationRequired()!=(use.seconds>0) ||
                (use.seconds>0&&(info.getUserAuthenticationValidityDurationSeconds()!=use.seconds ||
                 keyUseMethod(info.getUserAuthenticationType())!=use.method)))
                throw new GeneralSecurityException("Android did not apply the requested authentication policy.");
            if(key.supportsRawRsa&&!hasDigest(info,KeyProperties.DIGEST_NONE))
                throw new GeneralSecurityException("StrongBox did not retain prehashed RSA authorization. No fallback was attempted.");
            if(rawRsaRequested())requireRawSignAuthorization(info);
            write("attestation.pem",Pki.pemChain(chain).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            // Credential-manager approval doesn't necessarily open the key's authentication window.
            // Keep the attested hardware key; the user can authenticate and create the CSR afterward.
            if(use.seconds>0)return "Hardware key created. Tap Authenticate for this key, then finish the certificate wizard.";
            int selfSignedDays=prefs.getInt("self_signed_draft_days",0);
            if(selfSignedDays>0)return selfSign(pair,subject,selfSignedDays);
            String tls="";
            if(rsa||ecdsa)try{checkTlsKey(pair);}catch(GeneralSecurityException|ProviderException e){
                tls="\nTLS signing self-test did not pass: "+e.getMessage();
            }
            saveCsr(pair,subject);
            String compatibility=rsa?"\n"+prehashedRsaStatus(pair)+(rawRsaRequested()?
                "\nRaw RSA bridge self-test passed. Test actual TLS 1.3 mTLS separately.":""):"";
            return "First CSR created.\nRequested subject:\n"+subject.preview()+"\n\nKey generated in "+(strongbox?"StrongBox":"TEE")+" ("+Pki.keyLabel(pair.getPublic())+"). Export the CSR, have your CA sign it, then import the issued certificate. The enrollment bundle also includes hardware attestation."+compatibility+tls;
        } catch(Exception failure) {
            // This key has never been enrolled; do not leave a failed hardware check usable.
            if(!dpm.removeKeyPair(null,keyAlias))failure.addSuppressed(new GeneralSecurityException("Android could not remove the failed key."));
            clearFiles(); throw failure;
        }
    }
    void checkHardware(KeyPair pair,List<? extends java.security.cert.Certificate> chain,byte[] challenge,boolean strongbox) throws Exception {
        int expected=strongbox?KeyProperties.SECURITY_LEVEL_STRONGBOX:KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT;
        if(checkLocalHardware(pair)!=expected)throw new GeneralSecurityException("Unexpected security level for enrollment.");
        if(chain==null||chain.isEmpty())throw new GeneralSecurityException("Hardware attestation chain unavailable.");
        X509Certificate leaf=(X509Certificate)chain.get(0);
        if(!Arrays.equals(pair.getPublic().getEncoded(),leaf.getPublicKey().getEncoded()))throw new GeneralSecurityException("Attestation key mismatch.");
        Pki.Attestation details=Pki.attestation(leaf);
        if(details.keymasterLevel!=expected || details.attestationLevel!=expected || !Arrays.equals(details.challenge,challenge))
            throw new GeneralSecurityException("Attestation challenge or reported hardware level mismatch.");
    }
    private int checkLocalHardware(KeyPair pair) throws Exception {
        int level=keyInfo(pair.getPrivate()).getSecurityLevel();
        if(level!=KeyProperties.SECURITY_LEVEL_STRONGBOX&&level!=KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT)
            throw new GeneralSecurityException("Key is not hardware-backed.");
        if(prefs.contains("strongbox")&&prefs.getBoolean("strongbox",true)!=(level==KeyProperties.SECURITY_LEVEL_STRONGBOX))
            throw new GeneralSecurityException("Key does not match the saved hardware level.");
        if(pair.getPrivate().getEncoded()!=null)throw new GeneralSecurityException("Private key unexpectedly exportable.");
        return level;
    }
    private static boolean hasDigest(KeyInfo info,String digest){return Arrays.asList(info.getDigests()).contains(digest);}
    private static final String TLS_REPLACEMENT="This key lacks raw ECDSA authorization required by Android TLS. Add a new identity with this version, have its CSR signed, and import the new certificate. Creating another CSR with this old key cannot fix its authorizations.";
    private boolean allowsTls(KeyInfo info,boolean rsa){
        return rsa?Arrays.asList(info.getDigests()).contains(KeyProperties.DIGEST_SHA256)
            && Arrays.asList(info.getSignaturePaddings()).contains(KeyProperties.SIGNATURE_PADDING_RSA_PSS)
            : Arrays.asList(info.getDigests()).contains(KeyProperties.DIGEST_NONE);
    }
    private void checkTlsKey(KeyPair pair) throws Exception {
        boolean rsa=Pki.isRsa(pair.getPublic());
        if(!allowsTls(keyInfo(pair.getPrivate()),rsa))throw new GeneralSecurityException(rsa?"This RSA key does not authorize PSS with SHA-256.":TLS_REPLACEMENT);
        if(rsa){Pki.checkRsaTlsSigning(pair);return;}
        try{Pki.checkTlsSigning(pair);}catch(GeneralSecurityException e){throw new GeneralSecurityException("TLS prehashed-signing check failed: "+e.getMessage(),e);}
    }
    private String prehashedRsaStatus(KeyPair pair) throws Exception {
        if(!hasDigest(keyInfo(pair.getPrivate()),KeyProperties.DIGEST_NONE))
            return "This older key lacks prehashed PKCS#1 authorization.";
        List<String> failed=new ArrayList<>();
        for(boolean cipher:new boolean[]{false,true})try{
            Pki.checkRsaPkcs1Prehashed(pair,cipher);
        }catch(GeneralSecurityException|ProviderException e){
            failed.add(cipher?"Keystore Cipher":"NONEwithRSA");
        }
        return failed.isEmpty()?"Prehashed PKCS#1 signing passed through both Android interfaces."
            :"Prehashed PKCS#1 self-test failed through "+String.join(" and ",failed)+". Some Android TLS apps may be unable to use this key.";
    }
    String createCsr(CsrSubject subject) throws Exception {
        if(!managed())throw new IllegalStateException("Approve Keybound in Android before creating a CSR.");
        if(!exists())throw new IllegalStateException("Finish creating this identity to generate its hardware key and first CSR together.");
        KeyPair pair=pair();
        checkLocalHardware(pair);
        if(pendingCsr())throw new IllegalStateException("Complete or abort the pending CSR before creating a new one.");
        saveCsr(pair,subject);
        return "CSR created.\nRequested subject:\n"+subject.preview()+"\n\nUses your existing hardware key. Export the CSR, have your CA sign it, then import the issued certificate. This works for first enrollment and certificate renewal.";
    }
    boolean pendingCsr(){return prefs.getBoolean("csr_pending",false);}
    long sentAt(){return pendingCsr()?prefs.getLong("csr_sent_at",0):0;}
    boolean selfSigningPending(){return prefs.getInt("self_signed_draft_days",0)>0;}
    void markCsrSent()throws Exception{
        if(!pendingCsr()||!hasSavedCsr())throw new IllegalStateException("No pending CSR to mark as sent.");
        if(sentAt()==0&&!prefs.edit().putLong("csr_sent_at",System.currentTimeMillis()).commit())
            throw new IOException("Could not record the CSR as sent.");
        CsrReminders.refresh(context);
    }
    void abortCsr()throws Exception{
        if(!pendingCsr())throw new IllegalStateException("There is no pending CSR.");
        clearPendingCsr();
    }
    private void clearPendingCsr()throws IOException{
        if(!prefs.edit().putBoolean("csr_pending",false).remove("csr_sent_at").remove("csr_notified_at").commit())
            throw new IOException("Could not update the pending CSR.");
        CsrReminders.clearNotification(context,keyAlias);
        CsrReminders.refresh(context);
    }
    String selfSign(CsrSubject subject,int days)throws Exception{
        KeyPair pair=pair();checkLocalHardware(pair);
        if(pendingCsr())throw new IllegalStateException("Complete or abort the pending CSR first.");
        return selfSign(pair,subject,days);
    }
    private String selfSign(KeyPair pair,CsrSubject subject,int days)throws Exception{
        byte[] der=Pki.selfSigned(pair,subject,days,java.time.Instant.now());
        install(der);
        if(!CsrSettings.edit(prefs,subject).putInt("self_signed_draft_days",0).commit())
            throw new IOException("Certificate installed, but could not save the wizard fields.");
        return "Self-signed client certificate installed. Export the public certificate and configure the server to trust it explicitly.";
    }
    byte[] certificateBytes()throws Exception{
        if(!exists())throw new IllegalStateException("No installed client certificate.");
        X509Certificate[] chain=KeyChain.getCertificateChain(context,keyAlias);
        if(chain==null||chain.length==0||chain[0].getExtensionValue("1.3.6.1.4.1.11129.2.1.17")!=null)
            throw new IllegalStateException("No installed client certificate.");
        return Pki.pemChain(Arrays.asList(chain)).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }
    boolean rawRsaRequested(){return prefs.getBoolean("rsa_raw_compat",false);}
    private static boolean hasRawPadding(KeyInfo info){
        return Arrays.asList(info.getEncryptionPaddings()).contains(KeyProperties.ENCRYPTION_PADDING_NONE);
    }
    private static void requireRawSignAuthorization(KeyInfo info)throws GeneralSecurityException{
        if(info.getPurposes()!=KeyProperties.PURPOSE_SIGN||!hasDigest(info,KeyProperties.DIGEST_NONE)||!hasRawPadding(info))
            throw new GeneralSecurityException("StrongBox did not retain the requested SIGN-only raw RSA authorization.");
    }
    private void saveCsr(KeyPair pair,CsrSubject subject) throws Exception {
        boolean dedicated=Pki.isRsa(pair.getPublic())&&hasRawPadding(keyInfo(pair.getPrivate()));
        if(rawRsaRequested()||dedicated){
            requireRawSignAuthorization(keyInfo(pair.getPrivate()));
            try{Pki.checkRsaRawBridge(pair);}catch(GeneralSecurityException|ProviderException e){
                throw new GeneralSecurityException("This device could not use the raw RSA signing bridge. No fallback was attempted.",e);
            }
        }
        byte[] bytes=Pki.pem("CERTIFICATE REQUEST",Pki.csr(pair,subject,dedicated)).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        write("identity.csr",bytes);
        if(!CsrSettings.edit(prefs,subject).putBoolean("csr_pending",true)
            .putInt("self_signed_draft_days",0).remove("csr_sent_at").remove("csr_notified_at").putString("csr_key_sha256",Pki.fingerprint(pair.getPublic())).putString("csr_bytes_sha256",digest(bytes)).commit())
            throw new IOException("Could not save CSR attributes. Reopen Create CSR and try again before exporting.");
    }
    private static String digest(byte[] bytes) throws GeneralSecurityException {return Pki.hexString(MessageDigest.getInstance("SHA-256").digest(bytes));}
    byte[] csrBytes() throws Exception {
        if(!pendingCsr())throw new IllegalStateException("Create a CSR before exporting it.");
        String fingerprint=Pki.fingerprint(pair().getPublic());
        byte[] bytes=file("identity.csr").exists()?read("identity.csr"):null;
        String savedDigest=prefs.getString("csr_bytes_sha256","");
        if(bytes==null || !fingerprint.equals(prefs.getString("csr_key_sha256","")) || (!savedDigest.isEmpty()&&!digest(bytes).equals(savedDigest))) {
            throw new IOException("The saved CSR is missing or does not match this key. Abort it and create a new CSR.");
        }
        return bytes;
    }
    IdentityRow row(boolean approved,boolean authorized) throws Exception {
        String cn=prefs.getString("cn",""),name=prefs.getString("name",cn.isEmpty()?keyAlias:cn);
        String requestedHardware=prefs.getBoolean("strongbox",true)?"StrongBox":"TEE";
        if(!approved || !authorized)return new IdentityRow(keyAlias,name,cn,"","Approval needed",requestedHardware,"—",keyAlias,false,false,false);
        if(!exists())return new IdentityRow(keyAlias,name,cn,"","Ready to create",requestedHardware,"—",keyAlias,false,false,false);
        X509Certificate[] chain=KeyChain.getCertificateChain(context,keyAlias);
        if(chain==null||chain.length==0)throw new GeneralSecurityException("Certificate chain unavailable.");
        X509Certificate leaf=chain[0];boolean installed=leaf.getExtensionValue("1.3.6.1.4.1.11129.2.1.17")==null;
        boolean csr=pendingCsr();
        String request=sentAt()>0?"Awaiting signed certificate":"CSR ready to export";
        String stage=csr?request:"Key created";
        if(installed){
            String state=leaf.getNotAfter().before(new Date())?"Expired":leaf.getNotBefore().after(new Date())?"Certificate not yet valid":
                leaf.getIssuerX500Principal().equals(leaf.getSubjectX500Principal())?"Self-signed certificate installed":"Certificate installed";
            stage=csr?request+" · "+state:state;
        }
        KeyInfo info=keyInfo(pair().getPrivate());int level=info.getSecurityLevel();
        boolean nativeSignature=Pki.mlDsaName(leaf.getPublicKey())!=null||Pki.isEd25519(leaf.getPublicKey());
        boolean rsa=Pki.isRsa(leaf.getPublicKey()),tls=!nativeSignature&&allowsTls(info,rsa);
        String keyLabel=Pki.keyLabel(leaf.getPublicKey());
        stage+=" · "+keyLabel;
        if(!nativeSignature&&!tls)stage+=" · TLS signing not authorized";
        String hardware=level==2?"StrongBox":level==1?"TEE":"Unexpected level "+level;
        String expires=installed?new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.US).format(leaf.getNotAfter()):"—";
        String subject=installed?leaf.getSubjectX500Principal().getName():"";
        String details=(nativeSignature?keyLabel+": TLS interoperability not verified.":(rsa?(tls?"RSA-PSS/SHA-256 authorized; client TLS interoperability not verified.":"RSA-PSS/SHA-256 not authorized."):(tls?"TLS raw signing authorized (NONE).":"TLS INCOMPATIBLE: "+TLS_REPLACEMENT))+"\nAuthorized digests: "+String.join(", ",info.getDigests()))+"\nAlias: "+keyAlias+"\nRequested subject: "+CsrSettings.read(prefs).preview()+(installed?"\nInstalled subject: "+subject+alternativeNames(leaf)+"\nExpires: "+expires:"")+"\nPublic key SHA-256\n"+Pki.fingerprint(leaf.getPublicKey());
        if(rsa)details+="\nPrehashed PKCS#1 signing: "+(hasDigest(info,KeyProperties.DIGEST_NONE)?"authorized":"not authorized on this key; create a new identity for the Conscrypt PKCS#1 path");
        if(rsa)details+="\nConscrypt raw RSA bridge: "+(hasRawPadding(info)?"authorized; use only with this dedicated mTLS identity":"not enabled; requires a new RSA identity")+
            "\nAndroid grants key access to the app you approve in its certificate picker. A grant is not limited to one server.";
        details+="\nKey use\nUnlocked-only: "+(prefs.contains("use_unlocked")?(prefs.getBoolean("use_unlocked",false)?"configured":"off"):"not recorded for this identity");
        int authMethod=info.isUserAuthenticationRequired()?keyUseMethod(info.getUserAuthenticationType()):0;
        details+="\nRecent authentication: "+(info.isUserAuthenticationRequired()
            ?info.getUserAuthenticationValidityDurationSeconds()+" s · "+(authMethod==0?"method not reported":KeyUse.methodLabel(authMethod)):"off");
        return new IdentityRow(keyAlias,name,cn,subject,stage,hardware,expires,details,true,csr,installed,Pki.isP256(leaf.getPublicKey()),authMethod);
    }
    String preview(byte[] bytes) throws Exception {
        KeyPair pair=pair(); List<X509Certificate> chain=Pki.clientChain(bytes,pair.getPublic()); X509Certificate leaf=chain.get(0);
        return "Requested subject: "+CsrSettings.read(prefs).preview()+"\n\nIssued subject: "+leaf.getSubjectX500Principal()+alternativeNames(leaf)+"\nIssuer: "+leaf.getIssuerX500Principal()+"\nExpires: "+leaf.getNotAfter()+"\nCertificates: "+chain.size()+"\n\nThe public key matches this phone. "+((Pki.mlDsaName(leaf.getPublicKey())!=null||Pki.isEd25519(leaf.getPublicKey()))?"Import as a KeyChain identity? TLS support depends on the client app.":"Import and enable selection in Chrome, K-9, and other KeyChain apps?");
    }
    private static String alternativeNames(X509Certificate certificate) throws CertificateParsingException {
        StringBuilder text=new StringBuilder();Collection<List<?>> names=certificate.getSubjectAlternativeNames();
        if(names!=null)for(List<?> name:names){int type=(Integer)name.get(0);if(type==1||type==2)text.append(type==2?"\nDNS SAN: ":"\nEmail SAN: ").append(name.get(1));}
        return text.toString();
    }
    String install(byte[] bytes) throws Exception {
        KeyPair pair=pair();
        checkLocalHardware(pair);
        X509Certificate[] existing=KeyChain.getCertificateChain(context,keyAlias);
        if(existing==null||existing.length==0)throw new GeneralSecurityException("Current KeyChain certificate unavailable.");
        List<X509Certificate> chain=Pki.clientChain(bytes,pair.getPublic());
        if(Pki.attestationRequiredForImport(existing[0],chain.get(0)))ensureAttestation();
        List<java.security.cert.Certificate> certificates=new ArrayList<>(chain);
        if(!dpm.setKeyPairCertificate(null,keyAlias,certificates,true))throw new GeneralSecurityException("Android refused certificate association/user-selectability.");
        write("issued-chain.pem",Pki.pemChain(chain).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        if(!prefs.edit().putBoolean("installed",true).putInt("self_signed_draft_days",0).commit())
            throw new IOException("Certificate installed, but could not update its status.");
        clearPendingCsr();
        return "Certificate installed; Android accepted user-selectable=true. "+((Pki.mlDsaName(chain.get(0).getPublicKey())!=null||Pki.isEd25519(chain.get(0).getPublicKey()))
            ?"Test certificate picker and HTTPS separately; client app interoperability is not established."
            :"Run Test certificate picker, then select the identity in Chrome or K-9.");
    }
    void preparePicker() throws Exception {
        if(!managed())throw new IllegalStateException("Approve Keybound in Android before testing certificate selection.");
        if(!exists())throw new IllegalStateException("Finish creating this identity, export its CSR, and import the certificate issued by your CA.");
        X509Certificate[] chain=KeyChain.getCertificateChain(context,keyAlias);
        if(chain==null||chain.length==0)throw new GeneralSecurityException("KeyChain returned no certificate chain for this identity.");
        if(chain[0].getExtensionValue("1.3.6.1.4.1.11129.2.1.17")!=null)
            throw new IllegalStateException("Import the CA-signed certificate after exporting and signing this identity’s CSR. The key currently has its Android attestation certificate, which is not yet enabled in the system picker.");
        chain[0].checkValidity();
        KeyPair pair=pair();
        checkLocalHardware(pair);
        // Selection itself doesn't sign; sign after the picker returns the selected alias.
        // Reassert picker availability while preserving the same private key and certificate chain.
        List<java.security.cert.Certificate> certificates=new ArrayList<>(Arrays.asList(chain));
        if(!dpm.setKeyPairCertificate(null,keyAlias,certificates,true))
            throw new GeneralSecurityException("Android refused to make this certificate user-selectable.");
    }
    String verifyAlias(String alias) throws Exception {
        if(!keyAlias.equals(alias))throw new GeneralSecurityException("A different certificate was selected: "+alias);
        KeyPair pair=pair();checkLocalHardware(pair);byte[] nonce=new byte[32];new SecureRandom().nextBytes(nonce);
        Pki.signAndVerify(pair,nonce);
        if(Pki.mlDsaName(pair.getPublic())!=null||Pki.isEd25519(pair.getPublic()))return "System picker returned this identity and "+Pki.keyLabel(pair.getPublic())+" signing passed. This was not a TLS handshake.";
        checkTlsKey(pair);
        if(Pki.isRsa(pair.getPublic())){
            String raw="";
            if(hasRawPadding(keyInfo(pair.getPrivate()))){Pki.checkRsaRawBridge(pair);raw=" Raw RSA bridge self-test passed.";}
            return "System picker returned this identity. RSA PKCS#1 v1.5 and RSA-PSS SHA-256 signing passed. "+
                prehashedRsaStatus(pair)+raw+" This was not a TLS handshake.";
        }
        return "System picker returned this identity with no host hint (the K-9 selection path). SHA256withECDSA and TLS-style NONEwithECDSA signing and verification passed.";
    }
    byte[] enrollmentBundle() throws Exception {
        ensureAttestation();
        byte[] request=csrBytes();
        JSONObject metadata=new JSONObject(); metadata.put("alias",keyAlias);metadata.put("public_key_sha256",Pki.fingerprint(pair().getPublic()));
        metadata.put("public_key_algorithm",Pki.keyLabel(pair().getPublic()));
        metadata.put("requested_subject",CsrSettings.read(prefs).preview());
        metadata.put("challenge_hex",prefs.getString("challenge",""));metadata.put("requested_hardware",checkLocalHardware(pair())==KeyProperties.SECURITY_LEVEL_STRONGBOX?"StrongBox":"TEE");
        metadata.put("verification_note","Local level/challenge checks passed. Independently validate attestation trust chain, revocation, authorization lists, boot state, and fresh CA challenge before issuance.");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(bytes)) {
            entry(zip,"phone.csr",request); entry(zip,"attestation.pem",read("attestation.pem"));
            entry(zip,"metadata.json",metadata.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }return bytes.toByteArray();
    }
    private void ensureAttestation() throws Exception {
        String savedChallenge=prefs.getString("challenge","");
        if(savedChallenge.isEmpty())throw new GeneralSecurityException("Original attestation challenge is missing. An enrollment bundle cannot be verified for this key.");
        List<X509Certificate> chain;
        boolean saved=file("attestation.pem").exists();
        if(saved)chain=Pki.certificates(read("attestation.pem"));
        else{
            X509Certificate[] current=KeyChain.getCertificateChain(context,keyAlias);
            if(current==null||current.length==0||current[0].getExtensionValue("1.3.6.1.4.1.11129.2.1.17")==null)
                throw new GeneralSecurityException("Original attestation certificate is missing. You can still create a CSR or renew an issued certificate.");
            chain=Arrays.asList(current);
        }
        KeyPair pair=pair();
        checkHardware(pair,chain,Pki.hex(savedChallenge),checkLocalHardware(pair)==KeyProperties.SECURITY_LEVEL_STRONGBOX);
        if(!saved)write("attestation.pem",Pki.pemChain(chain).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
    void delete() throws Exception {
        if(!managed() || !dpm.removeKeyPair(null,keyAlias))throw new GeneralSecurityException("Android could not remove the identity.");
        clearFiles();prefs.edit().clear().commit();
        CsrReminders.clearNotification(context,keyAlias);CsrReminders.refresh(context);
    }
    private void clearFiles(){for(String name:new String[]{"attestation.pem","identity.csr","issued-chain.pem"})file(name).delete();}
    private static void entry(ZipOutputStream zip,String name,byte[] content)throws IOException{zip.putNextEntry(new ZipEntry(name));zip.write(content);zip.closeEntry();}
    boolean hasSavedCsr(){return pendingCsr()&&file("identity.csr").exists();}
    File file(String name){return new File(directory,name);}
    byte[] read(String name)throws IOException{try(InputStream in=new AtomicFile(file(name)).openRead()){return Pki.readBounded(in,1024*1024);}}
    void write(String name,byte[] bytes)throws IOException{
        if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Could not create identity directory.");
        AtomicFile atomic=new AtomicFile(file(name));FileOutputStream out=atomic.startWrite();
        try{out.write(bytes);atomic.finishWrite(out);}catch(IOException e){atomic.failWrite(out);throw e;}
    }
}
