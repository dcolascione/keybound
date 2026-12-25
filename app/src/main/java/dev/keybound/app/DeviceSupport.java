package dev.keybound.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import java.lang.reflect.Field;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.security.spec.AlgorithmParameterSpec;
import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.BiFunction;

/** Local crypto probes. These aliases never enter KeyChain or its grants. */
final class DeviceSupport {
    private static final String PROVIDER = "AndroidKeyStore";
    private static final String PREFIX = "dev.keybound.app.device-support.";
    private static final int PROBE_VERSION = 6;
    private static final long PROBE_TIMEOUT_MS = 20_000;
    private static final long STRONGBOX_PROBE_TIMEOUT_MS = 60_000;

    static long timeoutFor(Backend backend) {
        return backend == Backend.STRONGBOX ? STRONGBOX_PROBE_TIMEOUT_MS : PROBE_TIMEOUT_MS;
    }

    private final SharedPreferences cache;
    private final String fingerprint;
    private final Executor worker;
    interface Scanner { String run(Consumer<String> progress) throws Exception; }
    private final Scanner scanner;
    private final Executor main;
    private final Runnable changed;
    private boolean running;
    private String report;
    private String error;
    private String progress;

    DeviceSupport(Context context, Runnable changed) {
        this(context.getSharedPreferences("device-support", Context.MODE_PRIVATE),
            buildFingerprint(context), Executors.newSingleThreadExecutor(), context.getMainExecutor(),
            new Runner(context), changed);
    }

    DeviceSupport(SharedPreferences cache, String fingerprint, Executor worker, Executor main,
                  Callable<String> scanner, Runnable changed) {
        this(cache, fingerprint, worker, main, progress -> scanner.call(), changed);
    }

    private DeviceSupport(SharedPreferences cache, String fingerprint, Executor worker, Executor main,
                          Scanner scanner, Runnable changed) {
        this.cache = cache;
        this.fingerprint = fingerprint;
        this.worker = worker;
        this.main = main;
        this.scanner = scanner;
        this.changed = changed;
        if (fingerprint.equals(cache.getString("fingerprint", ""))) {
            report = cache.getString("report", null);
        }
    }

    static String fingerprint(String os, long appVersion, long lastUpdate) {
        return PROBE_VERSION + ":" + appVersion + ":" + lastUpdate + ":" + os;
    }

    private static String buildFingerprint(Context context) {
        try {
            android.content.pm.PackageInfo info =
                context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return fingerprint(Build.FINGERPRINT, info.getLongVersionCode(), info.lastUpdateTime);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return UUID.randomUUID().toString();
        }
    }

    boolean running() { return running; }
    String report() { return report; }
    String error() { return error; }
    String progress() { return progress; }

    // Called only on the UI thread. Dedupe across Activity recreation.
    void start(boolean force) {
        if (running || (!force && report != null)) return;
        running = true;
        error = null;
        progress = null;
        changed.run();
        worker.execute(() -> {
            String result;
            boolean completed;
            try {
                result = scanner.run(step -> main.execute(() -> {
                    progress = step;
                    changed.run();
                }));
                completed = true;
            } catch (Exception | LinkageError e) {
                result = "Could not run device checks: " + describe(e);
                completed = false;
            }
            final String text = result;
            final boolean cacheable = completed;
            main.execute(() -> {
                running = false;
                progress = null;
                if (cacheable) {
                    report = text;
                    cache.edit().putString("fingerprint", fingerprint).putString("report", text).apply();
                } else {
                    error = text;
                }
                changed.run();
            });
        });
    }

    // A hardware operation can outlive a timeout. Keep one lane per backend, and
    // never start a duplicate in a lane until the previous operation has returned.
    static final class ProbeLane {
        private final ExecutorService executor;
        private final AtomicBoolean busy = new AtomicBoolean();
        ProbeLane(String name) {
            executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "keybound-probe-" + name);
                t.setDaemon(true);
                return t;
            });
        }

        <T> T run(Callable<T> task, long timeoutMs) throws Exception {
            if (!busy.compareAndSet(false, true)) throw new TimeoutException("Previous check is still blocked");
            Future<T> result = executor.submit(() -> {
                try { return task.call(); }
                finally { busy.set(false); }
            });
            try {
                // Do not cancel: allow the operation to finish and clean up its test aliases.
                return result.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Exception) throw (Exception) cause;
                if (cause instanceof LinkageError) throw (LinkageError) cause;
                throw e;
            }
        }
    }

    /** Three independent coordinators; each performs its backend's checks serially. */
    static EnumMap<Backend, List<ProbeResult>> parallelScan(
            List<Profile> profiles, BiFunction<Profile,Backend,ProbeResult> test,
            Consumer<String> progress) throws Exception {
        int total = Math.multiplyExact(profiles.size(), Backend.values().length);
        progress.accept("0/" + total + " · Starting checks");
        Object progressLock = new Object();
        int[] completed = {0};
        ExecutorService coordinators = Executors.newFixedThreadPool(Backend.values().length, r -> {
            Thread t = new Thread(r, "keybound-scan");
            t.setDaemon(true);
            return t;
        });
        EnumMap<Backend, Future<List<ProbeResult>>> futures = new EnumMap<>(Backend.class);
        try {
            for (Backend backend : Backend.values()) {
                futures.put(backend, coordinators.submit(() -> {
                    List<ProbeResult> cells = new ArrayList<>();
                    for (Profile profile : profiles) {
                        cells.add(test.apply(profile, backend));
                        synchronized (progressLock) {
                            progress.accept(++completed[0] + "/" + total + " · " + profile.label + " · " + backend.label);
                        }
                    }
                    return cells;
                }));
            }
            EnumMap<Backend, List<ProbeResult>> results = new EnumMap<>(Backend.class);
            // Await every coordinator before another refresh can start.
            Exception failure = null;
            Error fatal = null;
            for (Backend backend : Backend.values()) {
                try { results.put(backend, futures.get(backend).get()); }
                catch (ExecutionException e) {
                    if (e.getCause() instanceof Error) fatal = (Error) e.getCause();
                    else failure = e;
                }
            }
            if (fatal != null) throw fatal;
            if (failure != null) throw failure;
            return results;
        } finally {
            coordinators.shutdownNow();
        }
    }

    private static final class Runner implements Scanner {
        private final boolean strongBox;
        private final EnumMap<Backend, ProbeLane> lanes = new EnumMap<>(Backend.class);
        private boolean cleaned;
        private volatile boolean cleanupInProgress;

        Runner(Context context) {
            strongBox = context.getPackageManager().hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_STRONGBOX_KEYSTORE);
            for (Backend backend : Backend.values()) lanes.put(backend, new ProbeLane(backend.name()));
        }

        private static KeyStore openStore() throws Exception {
            KeyStore keys = KeyStore.getInstance(PROVIDER);
            keys.load(null);
            return keys;
        }

        private List<String> cleanPriorKeys() throws Exception {
            List<String> warnings = new ArrayList<>();
            KeyStore keys = openStore();
            for (String alias : Collections.list(keys.aliases())) {
                if (!alias.startsWith(PREFIX)) continue;
                try { keys.deleteEntry(alias); }
                catch (KeyStoreException e) {
                    warnings.add("Could not remove an earlier test key: " + describe(e));
                }
            }
            return warnings;
        }

        @Override public String run(Consumer<String> progress) throws Exception {
            List<String> warningList = Collections.synchronizedList(new ArrayList<>());
            Provider provider = Security.getProvider(PROVIDER);
            Set<String> advertised = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            if (provider != null) {
                for (Provider.Service service : provider.getServices()) {
                    if ("KeyPairGenerator".equals(service.getType()) || "KeyGenerator".equals(service.getType())) advertised.add(service.getAlgorithm());
                }
            }
            // These are framework names, not a list of what either backend implements.
            for (Field field : KeyProperties.class.getFields()) {
                if (!field.getName().startsWith("KEY_ALGORITHM_") || field.getType() != String.class) continue;
                String name = (String) field.get(null);
                if (name != null) advertised.add(name);
            }
            List<Profile> profiles = profiles(advertised);
            Set<String> withoutTest = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            withoutTest.addAll(advertised);
            for (Profile profile : profiles) {
                withoutTest.remove(profile.algorithm);
            }
            withoutTest.remove("ML-DSA"); // Public alias for ML-DSA-65.
            withoutTest.remove("EC");
            withoutTest.remove("Ed25519");
            withoutTest.remove("X25519");
            if (!cleaned) {
                // Do this at most once, before any test keys have been issued.
                cleaned = true;
                cleanupInProgress = true;
                progress.accept("0/" + (profiles.size()*Backend.values().length) + " · Opening Android KeyStore");
                try {
                    warningList.addAll(lanes.get(Backend.TEE).run(() -> {
                        try { return cleanPriorKeys(); }
                        finally { cleanupInProgress = false; }
                    }, PROBE_TIMEOUT_MS));
                } catch (TimeoutException e) {
                    warningList.add("Android KeyStore did not respond during test-key cleanup.");
                } catch (Exception | LinkageError e) {
                    warningList.add("Could not clean earlier test keys: " + describe(e));
                }
            }
            // If cleanup is still blocked, skip hardware on this refresh too:
            // that broad sweep must not delete newly minted test aliases.
            boolean hardwareBlocked = cleanupInProgress;
            // Each coordinator accesses only its own array slot.
            boolean[] backendStalled = new boolean[Backend.values().length];
            EnumMap<Backend, List<ProbeResult>> columns = parallelScan(profiles, (profile, backend) -> {
                if (backend == Backend.STRONGBOX && !strongBox)
                    return new ProbeResult(false, null, "This device does not advertise StrongBox.", "unavailable");
                if ((hardwareBlocked && backend != Backend.SOFTWARE) || backendStalled[backend.ordinal()])
                    return new ProbeResult(false, null, "Not run because a previous check timed out. Use Refresh to retry.", "not_run");
                long timeoutMs = timeoutFor(backend);
                try {
                    return lanes.get(backend).run(() ->
                        probe(backend == Backend.SOFTWARE ? null : openStore(), profile, backend), timeoutMs);
                } catch (TimeoutException e) {
                    backendStalled[backend.ordinal()] = true;
                    warningList.add(backend.label + " did not finish all checks. Use Refresh to retry.");
                    String detail = e.getMessage() != null ? e.getMessage() :
                        "Check timed out after " + timeoutMs/1000 + " seconds.";
                    return new ProbeResult(false, null, detail, "timeout");
                } catch (Exception | LinkageError e) {
                    return new ProbeResult(false, null, describe(e));
                }
            }, progress);
            JSONArray warnings = new JSONArray();
            for (String warning : warningList) warnings.put(warning);
            if (hardwareBlocked)
                warnings.put("Hardware checks were skipped while earlier test-key cleanup was still running. Use Refresh to retry.");
            JSONArray results = new JSONArray();
            for (int row = 0; row < profiles.size(); ++row) {
                Profile profile = profiles.get(row);
                JSONObject result = new JSONObject()
                    .put("profile", profile.label)
                    .put("operation", profile.kind.name().toLowerCase(Locale.ROOT))
                    .put("algorithm", profile.family())
                    .put("pq_category", profile.pqCategory())
                    .put("key_size_bits", profile.keyBits()==0?JSONObject.NULL:profile.keyBits());
                for (Backend backend : Backend.values())
                    result.put(backend.name().toLowerCase(Locale.ROOT), columns.get(backend).get(row).json());
                results.put(result);
            }
            JSONArray notTested = new JSONArray();
            for (String name : withoutTest) {
                notTested.put(new JSONObject().put("algorithm", name)
                    .put("reason", "Advertised by Android; no matching test profile in Keybound."));
            }
            return new JSONObject().put("schema_version", 3)
                .put("tested_at", Instant.now().toString()).put("android_api", Build.VERSION.SDK_INT)
                .put("scope", "App-private cryptographic operations.")
                .put("profiles", results).put("not_tested", notTested).put("warnings", warnings)
                .toString(2);
        }
    }

    enum Kind { SIGN, AGREE, CIPHER, MAC }
    enum Backend {
        TEE(KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, "TEE"),
        STRONGBOX(KeyProperties.SECURITY_LEVEL_STRONGBOX, "StrongBox"),
        SOFTWARE(KeyProperties.SECURITY_LEVEL_SOFTWARE, "Software");
        final int securityLevel;
        final String label;
        Backend(int securityLevel, String label) { this.securityLevel=securityLevel; this.label=label; }
    }
    static final class Profile {
        final Kind kind;
        final String label, algorithm, operation, digest, curve;
        final int bits;
        Profile(Kind kind, String label, String algorithm, String operation, String digest, String curve, int bits) {
            this.kind=kind; this.label=label; this.algorithm=algorithm; this.operation=operation;
            this.digest=digest; this.curve=curve; this.bits=bits;
        }

        String family(){
            if(algorithm.startsWith("ML-DSA-"))return "ML-DSA";
            if(kind==Kind.MAC)return "HMAC";
            if("ed25519".equals(curve))return "Ed25519";
            if("x25519".equals(curve))return "X25519";
            return algorithm;
        }
        String pqCategory(){
            if(kind==Kind.CIPHER||kind==Kind.MAC)return "Symmetric";
            return algorithm.startsWith("ML-DSA-")?"Post-quantum public key":"Classical public key";
        }
        int keyBits(){
            if(bits>0)return bits;
            if("ed25519".equals(curve)||"x25519".equals(curve))return 255;
            if(curve!=null&&curve.startsWith("secp"))return Integer.parseInt(curve.substring(4,curve.length()-2));
            return 0;
        }

        KeyGenParameterSpec spec(String alias, Backend backend) {
            int purpose;
            switch(kind){
                case AGREE: purpose=KeyProperties.PURPOSE_AGREE_KEY; break;
                case CIPHER: purpose=KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT; break;
                default: purpose=KeyProperties.PURPOSE_SIGN;
            }
            KeyGenParameterSpec.Builder spec=new KeyGenParameterSpec.Builder(alias,purpose)
                .setIsStrongBoxBacked(backend==Backend.STRONGBOX);
            if(kind==Kind.CIPHER){
                boolean aes="AES".equals(algorithm);
                spec.setBlockModes(aes?KeyProperties.BLOCK_MODE_GCM:KeyProperties.BLOCK_MODE_CBC)
                    .setEncryptionPaddings(aes?KeyProperties.ENCRYPTION_PADDING_NONE:KeyProperties.ENCRYPTION_PADDING_PKCS7);
            }
            if("RSA".equals(algorithm)){
                spec.setAlgorithmParameterSpec(new RSAKeyGenParameterSpec(bits,RSAKeyGenParameterSpec.F4))
                    .setSignaturePaddings(operation.contains("PSS")?KeyProperties.SIGNATURE_PADDING_RSA_PSS:KeyProperties.SIGNATURE_PADDING_RSA_PKCS1);
            }else if(bits!=0)spec.setKeySize(bits);
            if(curve!=null)spec.setAlgorithmParameterSpec(new ECGenParameterSpec(curve));
            if(digest!=null)spec.setDigests(digest);
            return spec.build();
        }

        // AndroidKeyStore uses ECGenParameterSpec for Curve25519; standard
        // software providers commonly expose separate Ed25519/X25519 generators.
        String softwareAlgorithm(){
            if("ed25519".equals(curve))return "Ed25519";
            if("x25519".equals(curve))return "X25519";
            return algorithm;
        }

        AlgorithmParameterSpec softwareParameters(){
            if("RSA".equals(algorithm))return new RSAKeyGenParameterSpec(bits,RSAKeyGenParameterSpec.F4);
            if("ed25519".equals(curve)||"x25519".equals(curve))return null;
            return curve==null?null:new ECGenParameterSpec(curve);
        }
    }

    static List<Profile> profiles(Set<String> advertised) {
        List<Profile> profiles = new ArrayList<>();
        for(int bits:new int[]{2048,3072,4096}){
            profiles.add(new Profile(Kind.SIGN,"RSA-"+bits+" · PKCS#1","RSA","SHA256withRSA",KeyProperties.DIGEST_SHA256,null,bits));
            profiles.add(new Profile(Kind.SIGN,"RSA-"+bits+" · PSS","RSA","SHA256withRSA/PSS",KeyProperties.DIGEST_SHA256,null,bits));
        }
        for(int bits:new int[]{224,256,384,521}){
            profiles.add(new Profile(Kind.SIGN,"P-"+bits+" · ECDSA","EC","SHA256withECDSA",KeyProperties.DIGEST_SHA256,"secp"+bits+"r1",0));
            profiles.add(new Profile(Kind.AGREE,"P-"+bits+" · ECDH","EC","ECDH",null,"secp"+bits+"r1",0));
        }
        profiles.add(new Profile(Kind.SIGN,"Ed25519","EC","Ed25519",KeyProperties.DIGEST_NONE,"ed25519",0));
        profiles.add(new Profile(Kind.AGREE,"X25519","XDH","XDH",null,"x25519",0));
        for(int variant:new int[]{44,65,87}){
            String name="ML-DSA-"+variant;
            profiles.add(new Profile(Kind.SIGN,name,name,name,null,null,0));
        }
        for(int bits:new int[]{128,192,256}){
            profiles.add(new Profile(Kind.CIPHER,"AES-"+bits+" · GCM","AES","AES/GCM/NoPadding",null,null,bits));
        }
        profiles.add(new Profile(Kind.CIPHER,"Triple DES · CBC","DESede","DESede/CBC/PKCS5Padding",null,null,168));
        Set<String> macs=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        macs.addAll(List.of("HmacSHA1","HmacSHA224","HmacSHA256","HmacSHA384","HmacSHA512"));
        for(String name:advertised)if(name.regionMatches(true,0,"Hmac",0,4))macs.add(name);
        for(String mac:macs)profiles.add(new Profile(Kind.MAC,mac,mac,mac,null,null,256));
        return profiles;
    }

    private static boolean isSoftwareProvider(Provider provider){
        return !provider.getName().startsWith(PROVIDER) && !provider.getName().equals("AndroidKeyStoreBCWorkaround");
    }
    private static KeyPair createPair(Profile profile,Backend backend,String alias)throws GeneralSecurityException{
        if(backend!=Backend.SOFTWARE){
            KeyPairGenerator generator=KeyPairGenerator.getInstance(profile.algorithm,PROVIDER);
            generator.initialize(profile.spec(alias,backend));
            return generator.generateKeyPair();
        }
        GeneralSecurityException last=new NoSuchAlgorithmException(profile.softwareAlgorithm());
        for(Provider provider:Security.getProviders()){
            if(!isSoftwareProvider(provider))continue;
            try{
                KeyPairGenerator generator=KeyPairGenerator.getInstance(profile.softwareAlgorithm(),provider);
                AlgorithmParameterSpec parameters=profile.softwareParameters();
                if(parameters!=null)generator.initialize(parameters);
                KeyPair pair=generator.generateKeyPair();
                if(pair.getPrivate().getEncoded()==null)throw new InvalidKeyException("Software key is not encodable");
                return pair;
            }catch(GeneralSecurityException e){last=e;}
            catch(ProviderException e){last=new GeneralSecurityException(e);}
        }
        throw last;
    }
    private static SecretKey createSecret(Profile profile,Backend backend,String alias)throws GeneralSecurityException{
        if(backend!=Backend.SOFTWARE){
            KeyGenerator generator=KeyGenerator.getInstance(profile.algorithm,PROVIDER);
            generator.init(profile.spec(alias,backend));
            return generator.generateKey();
        }
        // A known test key is sufficient for testing a software HMAC provider;
        // several Android providers expose Mac without a KeyGenerator.
        if(profile.kind==Kind.MAC){
            byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);
            return new SecretKeySpec(raw,profile.algorithm);
        }
        GeneralSecurityException last=new NoSuchAlgorithmException(profile.algorithm);
        for(Provider provider:Security.getProviders()){
            if(!isSoftwareProvider(provider))continue;
            try{
                KeyGenerator generator=KeyGenerator.getInstance(profile.algorithm,provider);
                if(profile.bits!=0)generator.init(profile.bits);
                SecretKey key=generator.generateKey();
                if(key.getEncoded()==null)throw new InvalidKeyException("Software key is not encodable");
                return key;
            }catch(GeneralSecurityException e){last=e;}
            catch(ProviderException e){last=new GeneralSecurityException(e);}
        }
        throw last;
    }
    private static String requireBacking(Key key,Backend backend)throws GeneralSecurityException{
        if(backend==Backend.SOFTWARE)return backend.label;
        KeyInfo info;
        if(key instanceof SecretKey){
            info=(KeyInfo)SecretKeyFactory.getInstance(key.getAlgorithm(),PROVIDER)
                .getKeySpec((SecretKey)key,KeyInfo.class);
        }else{
            info=KeyFactory.getInstance(key.getAlgorithm(),PROVIDER).getKeySpec(key,KeyInfo.class);
        }
        if(info.getSecurityLevel()!=backend.securityLevel)
            throw new InvalidKeyException("Wrong backing ("+securityLevel(info.getSecurityLevel())+")");
        return backend.label;
    }

    private static Signature signature(Profile profile)throws GeneralSecurityException{
        if(!profile.operation.endsWith("/PSS"))return Signature.getInstance(profile.operation);
        try{return Signature.getInstance(profile.operation);}
        catch(NoSuchAlgorithmException e){
            Signature signature=Signature.getInstance("RSASSA-PSS");
            signature.setParameter(new java.security.spec.PSSParameterSpec("SHA-256","MGF1",
                java.security.spec.MGF1ParameterSpec.SHA256,32,1));
            return signature;
        }
    }
    private static byte[] agree(Profile p,KeyPair mine,KeyPair peer)throws GeneralSecurityException{
        KeyAgreement agreement=KeyAgreement.getInstance(p.operation);
        agreement.init(mine.getPrivate());
        agreement.doPhase(peer.getPublic(),true);
        return agreement.generateSecret();
    }
    static ProbeResult probe(KeyStore keys, Profile profile, Backend backend) {
        String alias = PREFIX + UUID.randomUUID();
        String peerAlias = alias+"-peer";
        String detail;
        boolean passed = false;
        String backing = null;
        final byte[] message={0x4b,0x42,0x01};
        try {
            switch(profile.kind){
                case SIGN: {
                    KeyPair pair=createPair(profile,backend,alias);
                    backing=requireBacking(pair.getPrivate(),backend);
                    Signature signer=signature(profile);
                    signer.initSign(pair.getPrivate());
                    signer.update(message);
                    byte[] signed=signer.sign();
                    Signature verifier=signature(profile);
                    verifier.initVerify(pair.getPublic());
                    verifier.update(message);
                    passed=verifier.verify(signed);
                    detail=passed?"Signature verified":"Signature did not verify";
                    break;
                }
                case AGREE: {
                    KeyPair pair=createPair(profile,backend,alias);
                    backing=requireBacking(pair.getPrivate(),backend);
                    KeyPair peer=createPair(profile,backend,peerAlias);
                    requireBacking(peer.getPrivate(),backend);
                    byte[] secret=agree(profile,pair,peer);
                    passed=secret.length>0&&MessageDigest.isEqual(secret,agree(profile,peer,pair));
                    detail=passed?"Both sides derived the same secret":"Key agreement did not match";
                    break;
                }
                case CIPHER: {
                    SecretKey key=createSecret(profile,backend,alias);
                    backing=requireBacking(key,backend);
                    Cipher encryptor=Cipher.getInstance(profile.operation);
                    encryptor.init(Cipher.ENCRYPT_MODE,key);
                    byte[] ciphertext=encryptor.doFinal(message);
                    Cipher decryptor=Cipher.getInstance(profile.operation);
                    if("AES".equals(profile.algorithm))
                        decryptor.init(Cipher.DECRYPT_MODE,key,new javax.crypto.spec.GCMParameterSpec(128,encryptor.getIV()));
                    else
                        decryptor.init(Cipher.DECRYPT_MODE,key,new javax.crypto.spec.IvParameterSpec(encryptor.getIV()));
                    passed=Arrays.equals(message,decryptor.doFinal(ciphertext));
                    detail=passed?"Encryption and decryption matched":"Decrypted plaintext did not match";
                    break;
                }
                case MAC: {
                    SecretKey key=createSecret(profile,backend,alias);
                    backing=requireBacking(key,backend);
                    Mac mac=Mac.getInstance(profile.operation);
                    mac.init(key);
                    byte[] first=mac.doFinal(message);
                    Mac check=Mac.getInstance(profile.operation);
                    check.init(key);
                    passed=first.length>0&&MessageDigest.isEqual(first,check.doFinal(message))
                        &&!MessageDigest.isEqual(first,check.doFinal(new byte[]{0x02}));
                    detail=passed?"Message authentication verified":"MAC did not match";
                    break;
                }
                default: throw new AssertionError(profile.kind);
            }
        } catch (Exception | LinkageError e) {
            detail = describe(e);
        }
        if(keys!=null){
            for(String probeAlias:new String[]{alias,peerAlias}){
                try{if(keys.containsAlias(probeAlias))keys.deleteEntry(probeAlias);}
                catch(KeyStoreException e){detail+="; test-key cleanup failed: "+describe(e);}
            }
        }
        return new ProbeResult(passed,backing,detail);
    }

    static final class ProbeResult {
        final boolean passed;
        final String backing, detail, outcome;
        ProbeResult(boolean passed, String backing, String detail) {
            this(passed, backing, detail, passed ? "pass" : "fail");
        }
        ProbeResult(boolean passed, String backing, String detail, String outcome) {
            this.passed = passed;
            this.outcome = outcome;
            this.backing = backing;
            this.detail = detail;
        }
        JSONObject json() throws org.json.JSONException {
            return new JSONObject().put("passed", passed).put("outcome", outcome)
                .put("backing", backing == null ? JSONObject.NULL : backing).put("detail", detail);
        }
    }

    private static String securityLevel(int level) {
        switch (level) {
            case KeyProperties.SECURITY_LEVEL_SOFTWARE: return "software";
            case KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT: return "TEE";
            case KeyProperties.SECURITY_LEVEL_STRONGBOX: return "StrongBox";
            default: return "security level " + level;
        }
    }

    private static String describe(Throwable error) {
        Throwable reason = error.getCause() == null ? error : error.getCause();
        String detail = reason.getMessage();
        if (detail == null) return reason.getClass().getSimpleName();
        detail = detail.replaceAll(PREFIX.replace(".", "\\.") + "[0-9a-f-]{36}(?:-peer)?", "[test alias]").replaceAll("\\s+", " ").trim();
        if (detail.length() > 180) detail = detail.substring(0, 177) + "…";
        return reason.getClass().getSimpleName() + (detail.isEmpty() ? "" : ": " + detail);
    }
}
