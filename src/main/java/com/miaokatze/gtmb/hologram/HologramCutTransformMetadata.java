// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockButton;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockDispenser;
import net.minecraft.block.BlockEnderChest;
import net.minecraft.block.BlockFurnace;
import net.minecraft.block.BlockHay;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.BlockLadder;
import net.minecraft.block.BlockLog;
import net.minecraft.block.BlockPistonBase;
import net.minecraft.block.BlockPistonExtension;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockTorch;
import net.minecraft.init.Blocks;

import com.miaokatze.gtmb.api.CutTransforms;

/** Vanilla metadata schemas only; unknown mod metadata is never inferred from numeric coincidences. */
final class HologramCutTransformMetadata {

    private HologramCutTransformMetadata() {}

    static final int LEGACY = -1, UNREPRESENTABLE = -2;
    private static final int DOWN = 0, UP = 1;
    private static final int[] WALL_SUPPORTS = { 0, 5, 4, 3, 2, 1 };
    private static final int[] STAIR_FACES = { 5, 4, 3, 2 };
    private static final int[] SIGN_HEADINGS = { 3, 4, 2, 5 };

    static boolean horizontalController(Block block) {
        return block == Blocks.chest || block == Blocks.trapped_chest
            || block == Blocks.furnace
            || block == Blocks.lit_furnace
            || block == Blocks.ender_chest
            || block == Blocks.wall_sign;
    }

    /** Exact known vanilla persisted metadata, not a promise about unqualified blocks or texture reflections. */
    static int placementMetadata(Block block, String id, int meta, CutTransforms.Transform pose) {
        if (block == null || !id.startsWith("minecraft:") || !id.equals(Block.blockRegistry.getNameForObject(block)))
            return LEGACY;
        return transform(block, meta, pose, true);
    }

    /**
     * Tri-state vanilla metadata transformation: >=0 updated, LEGACY unhandled, UNREPRESENTABLE rejected without
     * mutation.
     */
    static int applyResult(CutTransforms.State state, CutTransforms.Transform pose) {
        if (state.block == null || state.block == Blocks.air) return Math.max(0, state.metadata);
        int next = transform(state.block, state.metadata, pose, false);
        if (next >= 0) state.metadata = next;
        return next;
    }

    /** Returns true only when the state was validly transformed; UNREPRESENTABLE leaves state.metadata unchanged. */
    static boolean apply(CutTransforms.State state, CutTransforms.Transform pose) {
        return applyResult(state, pose) >= 0;
    }

    private static int transform(Block b, int m, CutTransforms.Transform pose, boolean strict) {
        int up = pose.direction(UP);
        boolean verticalAxis = up == UP || up == DOWN, nibble = m >= 0 && m <= 15;
        if (strict ? horizontalController(b) || b == Blocks.ladder
            : b instanceof BlockChest || b instanceof BlockFurnace
                || b instanceof BlockEnderChest
                || b instanceof BlockLadder
                || b == Blocks.wall_sign) {
            if (strict) return (b == Blocks.ladder ? verticalAxis : up == UP) && m >= 2 && m <= 5 ? pose.direction(m)
                : UNREPRESENTABLE;
            int face = m & 7, next = pose.direction(face);
            return face < 6 && next >= 2 ? (m & ~7) | next : UNREPRESENTABLE;
        }
        if (strict
            ? b == Blocks.hopper || b == Blocks.dispenser
                || b == Blocks.dropper
                || b == Blocks.piston
                || b == Blocks.sticky_piston
                || b == Blocks.piston_head
            : b instanceof BlockDispenser || b instanceof BlockHopper
                || b instanceof BlockPistonBase
                || b instanceof BlockPistonExtension) {
            int face = m & 7;
            if (strict && !nibble || face >= 6) return UNREPRESENTABLE;
            int next = pose.direction(face);
            if (b instanceof BlockHopper && (up != UP || face == UP || next == UP)) return UNREPRESENTABLE;
            return (m & ~7) | next;
        }
        if (strict
            ? b == Blocks.stone_button || b == Blocks.wooden_button
                || b == Blocks.torch
                || b == Blocks.redstone_torch
                || b == Blocks.unlit_redstone_torch
            : b instanceof BlockTorch || b instanceof BlockButton) {
            boolean button = b instanceof BlockButton;
            if (strict && (button ? !nibble || !verticalAxis : m < 1 || m > 5)) return UNREPRESENTABLE;
            int min = !strict && button ? 0 : 1, end = strict && button ? 5 : 6, face = m & 7;
            if (face < min || face >= end) return UNREPRESENTABLE;
            int encoded = indexOf(WALL_SUPPORTS, pose.direction(WALL_SUPPORTS[face]), min, end);
            return encoded == UNREPRESENTABLE ? UNREPRESENTABLE : (m & ~7) | encoded;
        }
        if (b == Blocks.standing_sign) {
            if (strict && (!nibble || up != UP)) return UNREPRESENTABLE;
            int[] x = pose.vector(1, 0, 0), z = pose.vector(0, 0, 1);
            if (x[1] != 0 || z[1] != 0) return UNREPRESENTABLE;
            int base = indexOf(SIGN_HEADINGS, pose.direction(3), 0, 4);
            return base == UNREPRESENTABLE ? UNREPRESENTABLE
                : Math.floorMod(base * 4 + (x[0] * z[2] - z[0] * x[2]) * m, 16);
        }
        if (strict ? b.getClass() == BlockStairs.class : b instanceof BlockStairs) {
            if (strict && (m < 0 || m > 7 || !verticalAxis)) return UNREPRESENTABLE;
            int encoded = indexOf(STAIR_FACES, pose.direction(STAIR_FACES[m & 3]), 0, 4);
            if (encoded == UNREPRESENTABLE) return UNREPRESENTABLE;
            return (m & ~7) | encoded | ((m & 4) ^ (up == DOWN ? 4 : 0));
        }
        if (strict ? b == Blocks.log || b == Blocks.log2 || b == Blocks.hay_block
            : b instanceof BlockLog || b instanceof BlockHay) {
            int species = m & 3, axis = m & 12;
            if (strict && (!nibble || b == Blocks.log2 && species > 1
                || b == Blocks.hay_block && (species != 0 || axis == 12))) return UNREPRESENTABLE;
            if (axis == 12) return m;
            int next = pose.direction(axis == 4 ? 5 : axis == 8 ? 3 : UP) >> 1;
            return (m & ~12) | (next == 2 ? 4 : next == 1 ? 8 : 0);
        }
        if (b == Blocks.quartz_block) {
            if (m >= 2 && m <= 4) {
                int next = pose.direction(m == 3 ? 5 : m == 4 ? 3 : UP) >> 1;
                return next == 2 ? 3 : next == 1 ? 4 : 2;
            }
            if (m == 0 && up == UP) return 0;
            if (m == 1 && verticalAxis) return 1;
            return strict ? UNREPRESENTABLE : LEGACY;
        }
        if (strict ? b == Blocks.air || b.getClass() == Block.class
            : b.getClass() == Block.class || b.getClass() == BlockAir.class)
            return !strict || nibble ? m : UNREPRESENTABLE;
        return LEGACY;
    }

    private static int indexOf(int[] faces, int face, int start, int end) {
        for (int i = start; i < end; i++) if (faces[i] == face) return i;
        return UNREPRESENTABLE;
    }
}
