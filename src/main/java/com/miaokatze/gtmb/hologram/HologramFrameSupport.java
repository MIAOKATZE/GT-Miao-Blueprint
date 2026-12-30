// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;

import com.gtnewhorizon.structurelib.structure.IStructureElement;

import gregtech.api.enums.Materials;
import gregtech.api.enums.OrePrefixes;
import gregtech.api.util.GTOreDictUnificator;
import gregtech.api.util.GTStructureUtility;
import gregtech.common.blocks.BlockFrameBox;
import gtPlusPlus.core.block.base.BasicBlock;
import gtPlusPlus.core.block.base.BlockBaseModular;

/** Only the reviewed GT material frame factory grants authority; tinted hints do not encode metadata. */
final class HologramFrameSupport {

    private HologramFrameSupport() {}

    /** GT++ frames inherit BlockContainer, but this exact implementation never creates a tile entity. */
    static boolean inertFrameBlock(Block block, int meta) {
        return block != null && block.getClass() == BlockBaseModular.class
            && meta == 0
            && ((BlockBaseModular) block).blockType == BasicBlock.BlockTypes.FRAME;
    }

    static boolean hasEffectiveTileEntity(Block block, int meta) {
        return block != null && block.hasTileEntity(meta) && !inertFrameBlock(block, meta);
    }

    static Materials material(IStructureElement<?> element) {
        for (IStructureElement<?> part : HologramElementCatalog.parts(element)) {
            Method method = HologramDeclarationWrappers.factory(part.getClass());
            if (method == null || method.getDeclaringClass() != GTStructureUtility.class
                || !"ofFrame".equals(method.getName())) continue;
            try {
                Field field = part.getClass()
                    .getDeclaredField("val$aFrameMaterial");
                if (!field.isSynthetic() || field.getType() != Materials.class) continue;
                field.setAccessible(true);
                return (Materials) field.get(part);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
        }
        return null;
    }

    static ItemStack target(IStructureElement<?> element) {
        Materials material = material(element);
        if (material == null) return null;
        ItemStack stack = GTOreDictUnificator.get(OrePrefixes.frameGt, material, 1);
        return stack != null && Block.getBlockFromItem(stack.getItem()) instanceof BlockFrameBox
            && !Block.getBlockFromItem(stack.getItem())
                .hasTileEntity(stack.getItemDamage()) ? stack.copy() : null;
    }

    static boolean acceptsCovered(IStructureElement<?> element, Block block, int meta) {
        return accepts(element, block, meta & ~BlockFrameBox.MTE_BIT);
    }

    static boolean accepts(IStructureElement<?> element, Block block, int meta) {
        Materials material = material(element);
        return material != null && block instanceof BlockFrameBox
            && !block.hasTileEntity(meta)
            && BlockFrameBox.getMaterial(meta) == material;
    }
}
