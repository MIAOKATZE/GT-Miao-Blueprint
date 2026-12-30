// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.File;

import net.minecraftforge.common.config.Configuration;

import com.miaokatze.gtmb.main.GTMiaoBlueprint;

public final class HologramAnimationConfig {

    private static boolean enabled = true;
    private static boolean isometricEntry = true;

    public static boolean isometricEntry() {
        return isometricEntry;
    }

    public static boolean direct(long changes) {
        return changes > 0 && changes <= 16_384;
    }

    private HologramAnimationConfig() {}

    public static void configure(File directory) {
        try {
            Configuration config = new Configuration(new File(directory, "gtmb-animation.cfg"));
            config.load();
            enabled = config
                .get(
                    "construction",
                    "enabled",
                    true,
                    "Show construction, dismantling and replacement animations. Restart to apply.")
                .getBoolean(true);
            isometricEntry = config
                .get(
                    "camera",
                    "isometricEntry",
                    true,
                    "Animate keyboard transitions into and out of isometric mode. Restart to apply.")
                .getBoolean(true);
            if (config.hasChanged()) config.save();
        } catch (RuntimeException failure) {
            GTMiaoBlueprint.LOG.warn("Could not load construction animation settings", failure);
        }
    }

    public static boolean enabled() {
        return enabled;
    }
}
