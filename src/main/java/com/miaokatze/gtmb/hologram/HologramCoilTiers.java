// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.common.blocks.BlockCasings5;

/** The GT heating-coil channel is one-based. Coil items use the native world metadata. */
public final class HologramCoilTiers {

    private HologramCoilTiers() {}

    static int count() {
        return HeatingCoilLevel.getMaxTier() + 1;
    }

    public static boolean valid(int setting) {
        return setting >= 1 && setting <= count();
    }

    static HeatingCoilLevel level(int setting) {
        return valid(setting) ? HeatingCoilLevel.getFromTier((byte) (setting - 1)) : HeatingCoilLevel.None;
    }

    static int metadata(HeatingCoilLevel level) {
        return BlockCasings5.getMetaFromCoilHeat(level);
    }

    static ItemStack material(HeatingCoilLevel level) {
        return HologramBlockIdentity.materialStack(GregTechAPI.sBlockCasings5, metadata(level));
    }

    public static boolean matches(ItemStack item, int setting) {
        return valid(setting) && item != null
            && Block.getBlockFromItem(item.getItem()) == GregTechAPI.sBlockCasings5
            && item.getItemDamage() == metadata(level(setting));
    }
}
