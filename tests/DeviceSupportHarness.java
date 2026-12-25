package dev.keybound.app;

import android.content.SharedPreferences;
import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

public final class DeviceSupportHarness {
    private static void require(boolean ok, String failure) {
        if (!ok) throw new AssertionError(failure);
    }

    public static void main(String[] args) throws Exception {
        require(DeviceSupport.timeoutFor(DeviceSupport.Backend.STRONGBOX) == 60_000, "StrongBox budget must be 60 seconds");
        require(DeviceSupport.timeoutFor(DeviceSupport.Backend.TEE) == 20_000, "TEE budget changed");
        require(DeviceSupport.timeoutFor(DeviceSupport.Backend.SOFTWARE) == 20_000, "Software budget changed");
        DeviceSupport.ProbeLane lane = new DeviceSupport.ProbeLane("timeout-test");
        var entered = new java.util.concurrent.CountDownLatch(1);
        var released = new java.util.concurrent.CountDownLatch(1);
        var finished = new java.util.concurrent.CountDownLatch(1);
        try {
            lane.run(() -> {
                entered.countDown();
                try { released.await(); return "late"; }
                finally { finished.countDown(); }
            }, 30);
            throw new AssertionError("A stuck provider did not time out");
        } catch (java.util.concurrent.TimeoutException expected) {
            require(entered.await(2, java.util.concurrent.TimeUnit.SECONDS), "Provider was never called");
            try {
                lane.run(() -> "overlap", 30);
                throw new AssertionError("Started a second check in a blocked backend");
            } catch (java.util.concurrent.TimeoutException blocked) {
                require(blocked.getMessage().contains("Previous check"), "Lost blocked-backend detail");
            }
        } finally {
            released.countDown();
        }
        require(finished.await(2, java.util.concurrent.TimeUnit.SECONDS), "Provider did not finish cleanup");
        boolean recovered = false;
        for (int i = 0; i < 100 && !recovered; ++i) {
            try { recovered = "ok".equals(lane.run(() -> "ok", 1000)); }
            catch (java.util.concurrent.TimeoutException blocked) { Thread.sleep(10); }
        }
        require(recovered, "Refresh could not retry an unblocked provider");

        var sample = DeviceSupport.profiles(java.util.Set.of()).subList(0, 3);
        var overlap = new java.util.concurrent.CyclicBarrier(DeviceSupport.Backend.values().length);
        var active = new java.util.concurrent.atomic.AtomicIntegerArray(DeviceSupport.Backend.values().length);
        var events = new java.util.ArrayList<String>();
        var columns = DeviceSupport.parallelScan(sample, (profile, backend) -> {
            require(active.incrementAndGet(backend.ordinal()) == 1, "Overlapping probes within a backend");
            try {
                if (profile == sample.get(0)) overlap.await(2, java.util.concurrent.TimeUnit.SECONDS);
                // An unavailable cell must count toward completed progress too.
                return new DeviceSupport.ProbeResult(false, backend.label, profile.label, "unavailable");
            } catch (Exception e) {
                throw new AssertionError("Backend checks did not overlap", e);
            } finally { active.decrementAndGet(backend.ordinal()); }
        }, events::add);
        int total = sample.size() * DeviceSupport.Backend.values().length;
        require(events.size() == total + 1, "Missing overall progress event");
        for (int i = 0; i <= total; ++i)
            require(events.get(i).startsWith(i + "/" + total + " · "), "Progress out of order: " + events);
        for (var backend : DeviceSupport.Backend.values()) {
            require(columns.get(backend).size() == sample.size(), "Missing backend results");
            for (int i = 0; i < sample.size(); ++i)
                require(columns.get(backend).get(i).detail.equals(sample.get(i).label) &&
                    columns.get(backend).get(i).backing.equals(backend.label), "Mixed up parallel result rows");
        }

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

        DeviceSupport incompatible = new DeviceSupport(cache, "linkage", worker::add, main::add,
            () -> { throw new NoClassDefFoundError("provider feature"); }, () -> {});
        incompatible.start(false);
        worker.remove().run();
        main.remove().run();
        require(!incompatible.running() && incompatible.error().contains("provider feature"),
            "Incompatible provider left scan permanently active");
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
        System.out.println("Passed parallel scan, progress, device support cache, refresh, update and error tests, plus nine software crypto profiles.");
    }
}
