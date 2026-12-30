// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.concurrent.TimeUnit;

import net.minecraft.client.Minecraft;

/** The existing projection owns this clock. It carries no geometry, tool or permission to build. */
final class HologramLockedProjectionLifetime {

    static final long IDLE = TimeUnit.SECONDS.toNanos(180);
    static final long WARN_AT = IDLE - TimeUnit.SECONDS.toNanos(15);

    enum Step {
        KEEP,
        WARN,
        RELEASE
    }

    private long lastAction;
    private boolean active, warned, protecting;

    void start(long now) {
        active = true;
        warned = protecting = false;
        lastAction = now;
    }

    void end() {
        active = protecting = warned = false;
    }

    /** Only an accepted gesture on this owner can renew it; a late click cannot revive an expired lock. */
    boolean interact(long now) {
        if (!visible(now)) return false;
        lastAction = now;
        warned = false;
        return true;
    }

    /** Rendering/looking is read-only. Subtraction works across nanoTime wraparound. */
    boolean visible(long now) {
        return active && (protecting || now - lastAction < IDLE);
    }

    Step tick(long now, boolean protectedWork) {
        if (!visible(now)) {
            end();
            return Step.RELEASE;
        }
        if (protectedWork) {
            protecting = true;
            return Step.KEEP;
        }
        if (protecting) start(now); // The user gets a fresh idle interval after closing the owning panel/job.
        long elapsed = now - lastAction;
        if (!warned && elapsed >= WARN_AT) {
            warned = true;
            return Step.WARN;
        }
        return Step.KEEP;
    }

    /** Vanilla's transient line above the hotbar; never opens a screen or appends to chat history. */
    static void warn(Minecraft mc) {
        if (mc.ingameGUI != null) mc.ingameGUI
            .func_110326_a(HologramUiText.projectorOr("placement.idle_warning", "投影即将收起，操作投影可继续保留。"), false);
    }
}
