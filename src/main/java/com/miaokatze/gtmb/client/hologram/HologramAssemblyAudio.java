// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.world.World;

import com.miaokatze.gtmb.hologram.HologramAnimationConfig;

public final class HologramAssemblyAudio {

    private static final int[] CHARGE_TICKS = { 20, 18, 19, 16 };

    private HologramAssemblyAudio() {}

    public static int chargeTicks(int group) {
        return CHARGE_TICKS[variant(group)];
    }

    public static void charge(World world, double x, double y, double z, int group) {
        play(world, x, y, z, "charge", group);
    }

    public static void impact(World world, double x, double y, double z, int group) {
        play(world, x, y, z, "impact", group);
    }

    private static int variant(int group) {
        return Math.floorMod(group, CHARGE_TICKS.length);
    }

    private static void play(World world, double x, double y, double z, String name, int group) {
        if (world != null && world.isRemote && HologramAnimationConfig.enabled()) {
            world.playSound(x, y, z, "gtmb:assembly." + name + variant(group), 3.0F, 1.0F, false);
        }
    }
}
