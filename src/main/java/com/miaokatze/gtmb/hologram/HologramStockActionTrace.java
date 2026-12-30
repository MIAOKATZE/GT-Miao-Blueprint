// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.io.File;
import java.util.concurrent.TimeUnit;

import net.minecraftforge.common.config.Configuration;

import com.miaokatze.gtmb.main.GTMiaoBlueprint;

/** Operation-level diagnostics only. Never log inventories, NBT, player/tool IDs, positions or individual cells. */
public final class HologramStockActionTrace {

    private HologramStockActionTrace() {}

    private static long windowStart = System.nanoTime();
    private static int count;
    private static volatile boolean detailed;

    public static void configure(File configDirectory) {
        try {
            var config = new Configuration(new File(configDirectory, "gtmb-diagnostics.cfg"));
            config.load();
            detailed = config
                .get(
                    "diagnostics",
                    "detailedCheckpoints",
                    false,
                    "Log aggregated blueprint identification, preview and construction timings. Default: false.")
                .getBoolean(false);
            if (config.hasChanged()) config.save();
            if (detailed) GTMiaoBlueprint.LOG.info("GTMB detailed checkpoints enabled");
        } catch (RuntimeException badConfig) {
            detailed = false;
            GTMiaoBlueprint.LOG.warn("GTMB diagnostics configuration could not be loaded", badConfig);
        }
    }

    public static boolean detailed() {
        return detailed;
    }

    public static void checkpoint(String stage, long id, long startedNanos, String detail) {
        if (detailed) GTMiaoBlueprint.LOG.info(
            "GTMB checkpoint stage={} id={} elapsedUs={} {}",
            stage,
            id,
            startedNanos == 0 ? -1 : TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startedNanos),
            detail);
    }

    public static void event(String phase, HologramStockNativeWire.Key key, String outcome) {
        synchronized (HologramStockActionTrace.class) {
            long now = System.nanoTime();
            if (now - windowStart >= TimeUnit.MINUTES.toNanos(1)) {
                count = 0;
                windowStart = now;
            }
            if (count >= 120) return;
            count++;
        }
        GTMiaoBlueprint.LOG.info(
            "GTMB stock action phase={} request={} seq={} outcome={}",
            phase,
            key == null ? "-" : key.request(),
            key == null ? 0 : key.sequence(),
            outcome);
    }
}
