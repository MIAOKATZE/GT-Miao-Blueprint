// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;

import com.google.gson.JsonObject;

/** Common sampling window for both animation settings in the full center fixture. */
public final class HologramDedicatedPerformance {

    // 35 groups spaced 33 ticks apart, plus the last group's approach and afterglow.
    public static final long WORLD_WINDOW_NANOS = 75_000_000_000L;

    private HologramDedicatedPerformance() {}

    public static boolean enabled() {
        return HologramDedicatedAssemblyProbe.enabled()
            && "center-full".equals(System.getProperty("gtmb.testlab.dedicatedScenario"))
            && HologramDedicatedConstructionProbe.formedAction()
                .isEmpty();
    }

    /** Heap usage at native boundaries and existing ticks or frames, without triggering GC. */
    public static final class HeapWindow {

        private final Runtime vm = Runtime.getRuntime();
        private final List<GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();
        private long initial, last, peak, countBefore, millisBefore, collections, collectionMillis;
        private int samples;

        public void start() {
            countBefore = collectionCount();
            millisBefore = collectionMillis();
            sample();
            initial = last;
        }

        public void sample() {
            last = vm.totalMemory() - vm.freeMemory();
            peak = Math.max(peak, last);
            samples++;
        }

        public void finish() {
            sample();
            collections = collectionCount() - countBefore;
            collectionMillis = collectionMillis() - millisBefore;
        }

        public JsonObject receipt() {
            var result = new JsonObject();
            result.addProperty("samples", samples);
            result.addProperty("initialUsedBytes", initial);
            result.addProperty("peakUsedBytes", peak);
            result.addProperty("finalUsedBytes", last);
            result.addProperty("gcCollections", collections);
            result.addProperty("gcMillis", collectionMillis);
            return result;
        }

        private long collectionCount() {
            long count = 0;
            for (var collector : collectors) count += Math.max(0, collector.getCollectionCount());
            return count;
        }

        private long collectionMillis() {
            long millis = 0;
            for (var collector : collectors) millis += Math.max(0, collector.getCollectionTime());
            return millis;
        }
    }
}
