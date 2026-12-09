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
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;

/** Local signing probes. These aliases never enter KeyChain or its grants. */
final class DeviceSupport {
    private static final String PROVIDER = "AndroidKeyStore";
    private static final String PREFIX = "dev.keybound.app.device-support.";
    private static final int PROBE_VERSION = 1;

    private final SharedPreferences cache;
    private final String fingerprint;
    private final Executor worker;
    private final java.util.concurrent.Callable<String> scanner;
    private final Executor main;
    private final Runnable changed;
    private boolean running;
    private String report;

    DeviceSupport(Context context, Runnable changed) {
        this(context.getSharedPreferences("device-support", Context.MODE_PRIVATE),
            buildFingerprint(context), Executors.newSingleThreadExecutor(), context.getMainExecutor(),
            DeviceSupport::scan, changed);
    }

    DeviceSupport(SharedPreferences cache, String fingerprint, Executor worker, Executor main,
                  java.util.concurrent.Callable<String> scanner, Runnable changed) {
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
    String report() {
        if (running) return "Testing TEE and StrongBox…\n\n" + (report == null ? "" : "Previous results:\n\n" + report);
        return report == null ? "No results yet." : report;
    }

    // Called only on the UI thread. Dedupe across Activity recreation.
    void start(boolean force) {
        if (running || (!force && report != null)) return;
        running = true;
        changed.run();
        worker.execute(() -> {
            String result;
            boolean completed;
            try {
                result = scanner.call();
                completed = true;
            } catch (Exception e) {
                result = "Could not run device checks: " + describe(e);
                completed = false;
            }
            final String text = result;
            final boolean cacheable = completed;
            main.execute(() -> {
                report = text;
                running = false;
                if (cacheable) cache.edit().putString("fingerprint", fingerprint)
                    .putString("report", text).apply();
                changed.run();
            });
        });
    }

    private static String scan() throws Exception {
        KeyStore keys = KeyStore.getInstance(PROVIDER);
        keys.load(null);
        StringBuilder out = new StringBuilder("Tested ").append(
            DateFormat.getDateTimeInstance().format(new Date())).append("\n");
        // Recover temporary aliases left by a process death, not identity aliases.
        for (String alias : Collections.list(keys.aliases())) {
            if (!alias.startsWith(PREFIX)) continue;
            try { keys.deleteEntry(alias); }
            catch (KeyStoreException e) {
                out.append("Could not remove an earlier test key: ").append(describe(e)).append('\n');
            }
        }
        Provider provider = Security.getProvider(PROVIDER);
        Set<String> advertised = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (provider != null) {
            for (Provider.Service service : provider.getServices()) {
                if ("KeyPairGenerator".equals(service.getType())) advertised.add(service.getAlgorithm());
            }
        }
        // These are framework names, not a list of what either backend implements.
        for (Field field : KeyProperties.class.getFields()) {
            if (!field.getName().startsWith("KEY_ALGORITHM_") || field.getType() != String.class) continue;
            String name = (String) field.get(null);
            if (!name.toUpperCase(Locale.ROOT).startsWith("HMAC")
                && !name.equalsIgnoreCase("AES") && !name.equalsIgnoreCase("DESede")) advertised.add(name);
        }
        List<Profile> profiles = profiles();
        Set<String> withoutSigningTest = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        withoutSigningTest.addAll(advertised);
        for (Profile profile : profiles) {
            withoutSigningTest.remove(profile.algorithm);
        }
        withoutSigningTest.remove("ML-DSA"); // Public alias for ML-DSA-65.
        for (boolean strongBox : new boolean[] {false, true}) {
            out.append("\n").append(strongBox ? "STRONGBOX" : "TEE").append("\n");
            for (Profile profile : profiles) {
                out.append(profile.label).append(": ").append(probe(keys, profile, strongBox)).append("\n");
            }
        }
        if (!withoutSigningTest.isEmpty()) {
            out.append("\nDiscovered without a signing test: ")
                .append(String.join(", ", withoutSigningTest)).append("\n");
        }
        return out.append("\nThese are app-private signing tests, not attestation or TLS tests.").toString();
    }

    private static final class Profile {
        final String label, algorithm, signature, digest, curve;
        final int rsaBits;
        Profile(String label, String algorithm, String signature, String digest, String curve, int rsaBits) {
            this.label = label;
            this.algorithm = algorithm;
            this.signature = signature;
            this.digest = digest;
            this.curve = curve;
            this.rsaBits = rsaBits;
        }

        KeyGenParameterSpec spec(String alias, boolean strongBox) {
            KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setIsStrongBoxBacked(strongBox);
            if (rsaBits != 0) {
                spec.setAlgorithmParameterSpec(new RSAKeyGenParameterSpec(rsaBits, RSAKeyGenParameterSpec.F4))
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1);
            }
            if (curve != null) spec.setAlgorithmParameterSpec(new ECGenParameterSpec(curve));
            if (digest != null) spec.setDigests(digest);
            return spec.build();
        }
    }

    private static List<Profile> profiles() {
        List<Profile> profiles = new ArrayList<>();
        for (int bits : new int[] {2048, 3072, 4096}) {
            profiles.add(new Profile("RSA-" + bits + " / PKCS#1 SHA-256", "RSA", "SHA256withRSA",
                KeyProperties.DIGEST_SHA256, null, bits));
        }
        for (int bits : new int[] {224, 256, 384, 521}) {
            profiles.add(new Profile("P-" + bits + " / ECDSA SHA-256", "EC", "SHA256withECDSA",
                KeyProperties.DIGEST_SHA256, "secp" + bits + "r1", 0));
        }
        profiles.add(new Profile("Ed25519", "EC", "Ed25519", KeyProperties.DIGEST_NONE, "ed25519", 0));
        for (int variant : new int[] {44, 65, 87}) {
            String name = "ML-DSA-" + variant;
            profiles.add(new Profile(name, name, name, null, null, 0));
        }
        return profiles;
    }

    private static String probe(KeyStore keys, Profile profile, boolean strongBox) {
        String alias = PREFIX + UUID.randomUUID();
        String result;
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(profile.algorithm, PROVIDER);
            generator.initialize(profile.spec(alias, strongBox));
            KeyPair pair = generator.generateKeyPair();
            KeyInfo info = KeyFactory.getInstance(pair.getPrivate().getAlgorithm(), PROVIDER)
                .getKeySpec(pair.getPrivate(), KeyInfo.class);
            int expected = strongBox ? KeyProperties.SECURITY_LEVEL_STRONGBOX
                                     : KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT;
            if (info.getSecurityLevel() != expected) {
                result = "Wrong backing (" + securityLevel(info.getSecurityLevel()) + ")";
            } else {
                byte[] message = { 0x4b, 0x42, 0x01 };
                Signature signer = Signature.getInstance(profile.signature);
                signer.initSign(pair.getPrivate());
                signer.update(message);
                byte[] signature = signer.sign();
                Signature verifier = Signature.getInstance(profile.signature);
                verifier.initVerify(pair.getPublic());
                verifier.update(message);
                result = verifier.verify(signature) ? "Passed" : "Signature did not verify";
            }
        } catch (Exception e) {
            result = describe(e);
        }
        // All failure paths, including failures after a successful generation.
        try { if (keys.containsAlias(alias)) keys.deleteEntry(alias); }
        catch (KeyStoreException e) { result += "; test-key cleanup failed: " + describe(e); }
        return result;
    }

    private static String securityLevel(int level) {
        switch (level) {
            case KeyProperties.SECURITY_LEVEL_SOFTWARE: return "software";
            case KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT: return "TEE";
            case KeyProperties.SECURITY_LEVEL_STRONGBOX: return "StrongBox";
            default: return "security level " + level;
        }
    }

    private static String describe(Exception error) {
        Throwable reason = error.getCause() == null ? error : error.getCause();
        String detail = reason.getMessage();
        if (detail == null) return reason.getClass().getSimpleName();
        detail = detail.replaceAll(PREFIX.replace(".", "\\.") + "[0-9a-f-]{36}", "[test alias]").replaceAll("\\s+", " ").trim();
        if (detail.length() > 180) detail = detail.substring(0, 177) + "…";
        return reason.getClass().getSimpleName() + (detail.isEmpty() ? "" : ": " + detail);
    }
}
