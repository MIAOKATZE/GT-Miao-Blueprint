// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.firstframe;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;

/** One real client render-thread sample. Nested timings deliberately retain their inclusive scope. */
public final class FirstFrameAudit {

    public enum Stage {
        PREVIEW_SLICE,
        TARGET_PLAN,
        SIMULATION,
        NATIVE_CONSTRUCT,
        EXECUTION_ROW,
        MATERIAL_ROW,
        MATERIAL_SEAL,
        DISPLAY_INDEX
    }

    private static final ThreadLocal<Sample> CURRENT = new ThreadLocal<>();

    private FirstFrameAudit() {}

    public static void begin(boolean shareExecutionRows, boolean directNativeConstruct) {
        if (!Boolean.getBoolean("gtmb.testlab.firstFrameAB") || CURRENT.get() != null)
            throw new IllegalStateException("Invalid first-frame sample start");
        if (directNativeConstruct && (!Boolean.getBoolean("gtmb.testlab.nativeConstructAB") || shareExecutionRows))
            throw new IllegalStateException("Native construct probe must be the only A/B change");
        CURRENT.set(new Sample(shareExecutionRows, directNativeConstruct));
    }

    public static boolean directNativeConstruct() {
        Sample sample = CURRENT.get();
        return sample != null && sample.directNativeConstruct;
    }

    public static boolean active() {
        return CURRENT.get() != null;
    }

    public static void markFirstVisible() {
        Sample sample = requireSample();
        if (sample.firstVisible != null) throw new IllegalStateException("First-frame sample already marked");
        sample.firstVisible = sample.snapshot();
    }

    public static Map<String, Object> end() {
        Sample sample = requireSample();
        try {
            var result = new LinkedHashMap<String, Object>();
            result.put(
                "arm",
                sample.directNativeConstruct ? "nativeConstruct"
                    : sample.shareExecutionRows ? "sharedExecutionPayload" : "baseline");
            result.put("atFirstVisible", sample.firstVisible);
            result.put("atFirstConfirmableMaterialFrame", sample.snapshot());
            var gc = gcTotals();
            result.put("jvmGcCollections", gc[0] - sample.initialGc[0]);
            result.put("jvmGcMillis", gc[1] - sample.initialGc[1]);
            return result;
        } finally {
            CURRENT.remove();
        }
    }

    public static void discard() {
        CURRENT.remove();
    }

    public static long enter(Stage stage) {
        Sample sample = CURRENT.get();
        if (sample == null) return 0;
        int i = stage.ordinal();
        sample.calls[i]++;
        if (sample.depth[i]++ > 0) return 0;
        long now = System.nanoTime();
        if (stage == Stage.PREVIEW_SLICE) {
            if (sample.lastSliceEnd != 0) sample.interSliceNanos += now - sample.lastSliceEnd;
            else sample.firstSliceStart = now;
        }
        return now;
    }

    public static void exit(Stage stage, long started) {
        Sample sample = CURRENT.get();
        if (sample == null) return;
        int i = stage.ordinal();
        sample.depth[i]--;
        if (started == 0) return;
        long now = System.nanoTime();
        sample.nanos[i] += now - started;
        if (stage == Stage.PREVIEW_SLICE) sample.lastSliceEnd = now;
    }

    public static boolean shouldSharePayload(boolean hasItemStack, int nbtCopies) {
        Sample sample = CURRENT.get();
        if (sample == null || sample.depth[Stage.EXECUTION_ROW.ordinal()] == 0) return false;
        if (hasItemStack) sample.itemStackCopies++;
        sample.nbtCopies += nbtCopies;
        return sample.shareExecutionRows;
    }

    private static Sample requireSample() {
        Sample sample = CURRENT.get();
        if (sample == null) throw new IllegalStateException("No active first-frame sample");
        return sample;
    }

    private static long[] gcTotals() {
        long count = 0, duration = 0;
        for (var bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            count += Math.max(bean.getCollectionCount(), 0);
            duration += Math.max(bean.getCollectionTime(), 0);
        }
        return new long[] { count, duration };
    }

    private static final class Sample {

        final boolean shareExecutionRows, directNativeConstruct;
        final int[] depth = new int[Stage.values().length];
        final long[] calls = new long[depth.length], nanos = new long[depth.length];
        final long[] initialGc = gcTotals();
        final long started = System.nanoTime();
        long firstSliceStart, lastSliceEnd, interSliceNanos, itemStackCopies, nbtCopies;
        Map<String, Object> firstVisible;

        Sample(boolean shareExecutionRows, boolean directNativeConstruct) {
            this.shareExecutionRows = shareExecutionRows;
            this.directNativeConstruct = directNativeConstruct;
        }

        Map<String, Object> snapshot() {
            long now = System.nanoTime();
            var result = new LinkedHashMap<String, Object>();
            result.put("wallNanos", now - started);
            result.put("beforeFirstSliceNanos", firstSliceStart == 0 ? 0 : firstSliceStart - started);
            result.put("interSliceNanos", interSliceNanos);
            result.put("afterLastSliceNanos", lastSliceEnd == 0 ? 0 : now - lastSliceEnd);
            result.put("itemStackCopySites", itemStackCopies);
            result.put("nbtCopySites", nbtCopies);
            for (Stage stage : Stage.values()) {
                int i = stage.ordinal();
                if (depth[i] != 0)
                    throw new IllegalStateException("Stage active at first-frame sample boundary " + stage);
                var timing = new LinkedHashMap<String, Long>();
                timing.put("calls", calls[i]);
                timing.put("nanos", nanos[i]);
                result.put(stage.name(), timing);
            }
            return result;
        }
    }
}
