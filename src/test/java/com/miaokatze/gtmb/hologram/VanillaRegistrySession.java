// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockButtonStone;
import net.minecraft.block.BlockButtonWood;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockColored;
import net.minecraft.block.BlockDispenser;
import net.minecraft.block.BlockDropper;
import net.minecraft.block.BlockEnderChest;
import net.minecraft.block.BlockFurnace;
import net.minecraft.block.BlockHay;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.BlockLadder;
import net.minecraft.block.BlockNewLog;
import net.minecraft.block.BlockOldLog;
import net.minecraft.block.BlockPistonBase;
import net.minecraft.block.BlockPistonExtension;
import net.minecraft.block.BlockQuartz;
import net.minecraft.block.BlockRedstoneTorch;
import net.minecraft.block.BlockSign;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockStone;
import net.minecraft.block.BlockTorch;
import net.minecraft.item.Item;
import net.minecraft.util.RegistrySimple;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/** Seed shared vanilla entries before any test freezes Blocks or Items static fields in this worker. */
public final class VanillaRegistrySession implements LauncherSessionListener {

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        try {
            seed();
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot initialize vanilla test registries", failure);
        }
    }

    @SuppressWarnings("unchecked")
    private static void seed() throws Exception {
        Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Field mapField = TestSupport.field(RegistrySimple.class, "registryObjects");
        Map<Object, Object> registryMap = (Map<Object, Object>) mapField.get(Block.blockRegistry);
        Object[][] stubs = { { "air", BlockAir.class }, { "stone", BlockStone.class }, { "wool", BlockColored.class },
            { "chest", BlockChest.class }, { "trapped_chest", BlockChest.class }, { "furnace", BlockFurnace.class },
            { "lit_furnace", BlockFurnace.class }, { "ender_chest", BlockEnderChest.class },
            { "wall_sign", BlockSign.class }, { "standing_sign", BlockSign.class }, { "ladder", BlockLadder.class },
            { "stone_button", BlockButtonStone.class }, { "wooden_button", BlockButtonWood.class },
            { "torch", BlockTorch.class }, { "redstone_torch", BlockRedstoneTorch.class },
            { "unlit_redstone_torch", BlockRedstoneTorch.class }, { "hopper", BlockHopper.class },
            { "dispenser", BlockDispenser.class }, { "dropper", BlockDropper.class },
            { "piston", BlockPistonBase.class }, { "sticky_piston", BlockPistonBase.class },
            { "piston_head", BlockPistonExtension.class }, { "oak_stairs", BlockStairs.class },
            { "log", BlockOldLog.class }, { "log2", BlockNewLog.class }, { "hay_block", BlockHay.class },
            { "quartz_block", BlockQuartz.class } };
        for (Object[] entry : stubs) {
            String key = "minecraft:" + entry[0];
            if (!registryMap.containsKey(key)) {
                registryMap.put(key, unsafe.allocateInstance((Class<?>) entry[1]));
            }
        }
        BlueprintMaterialQuotePropertyTest.ensureItem(unsafe, "minecraft:feather", 288, Item.class);
    }
}
