package dev.keybound.app;

import android.content.SharedPreferences;
import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

public final class DeviceSupportHarness {
    private static void require(boolean ok, String failure) {
        if (!ok) throw new AssertionError(failure);
    }

    public static void main(String[] args) {
        SharedPreferences cache = new SharedPreferences();
        String fingerprint = DeviceSupport.fingerprint("android-1", 15, 100);
        ArrayDeque<Runnable> worker = new ArrayDeque<>(), main = new ArrayDeque<>();
        AtomicInteger count = new AtomicInteger();
        Callable<String> scanner = () -> "TEE P-384 report " + count.incrementAndGet();

        DeviceSupport support = new DeviceSupport(cache, fingerprint, worker::add, main::add, scanner, () -> {});
        support.start(false);
        support.start(true);
        require(support.running() && worker.size() == 1, "Did not dedupe active scans");
        worker.remove().run();
        require(support.running(), "Published results off the UI executor");
        main.remove().run();
        require(!support.running() && support.report().contains("report 1"), "First results not shown");

        DeviceSupport restarted = new DeviceSupport(cache, fingerprint, worker::add, main::add, scanner, () -> {});
        restarted.start(false);
        require(worker.isEmpty() && restarted.report().contains("report 1"), "Did not reuse matching cache");
        restarted.start(true);
        require(restarted.report().contains("report 1"), "Refresh should keep previous results visible");
        worker.remove().run();
        main.remove().run();
        require(restarted.report().contains("report 2"), "Manual refresh did not replace results");

        String[] changes = {
            DeviceSupport.fingerprint("android-2", 15, 100),
            DeviceSupport.fingerprint("android-1", 16, 100),
            DeviceSupport.fingerprint("android-1", 15, 200)
        };
        for (String updated : changes) {
            DeviceSupport afterUpdate = new DeviceSupport(cache, updated, worker::add, main::add, scanner, () -> {});
            afterUpdate.start(false);
            require(worker.size() == 1 && afterUpdate.report() == null,
                "Previous results should not survive changed Android, app version, or install time");
            worker.remove(); // Don't overwrite the original cache used by the next case.
        }

        DeviceSupport failing = new DeviceSupport(cache, "failed", worker::add, main::add,
            () -> { throw new IllegalStateException("Keystore unavailable"); }, () -> {});
        failing.start(false);
        worker.remove().run();
        main.remove().run();
        require(!failing.running() && failing.error().contains("Keystore unavailable"), "Lost diagnostic failure");
        require(fingerprint.equals(cache.getString("fingerprint", "")), "Cached a failed whole-device scan");
        var profiles = DeviceSupport.profiles(java.util.Set.of("HmacSHA3-256"));
        require(profiles.stream().anyMatch(p -> p.algorithm.equals("HmacSHA3-256")),
            "Runtime MAC discovery did not create a test");
        for (String label : java.util.List.of("RSA-2048 · PKCS#1", "RSA-2048 · PSS",
                "P-256 · ECDSA", "P-256 · ECDH", "Ed25519", "X25519",
                "AES-128 · GCM", "Triple DES · CBC", "HmacSHA256")) {
            var profile = profiles.stream().filter(p -> label.equals(p.label)).findFirst().orElseThrow();
            var tested = DeviceSupport.probe(null, profile, DeviceSupport.Backend.SOFTWARE);
            require(tested.passed && "Software".equals(tested.backing), label + ": " + tested.detail);
        }
        System.out.println("Passed device support cache, refresh, update and error tests, plus nine software crypto profiles.");
    }
}
