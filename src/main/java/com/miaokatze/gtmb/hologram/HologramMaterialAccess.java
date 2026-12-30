// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.Collections;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;

import gregtech.common.blocks.BlockFrameBox;

/** Inventory/material queries and accounting snapshots shared by planning and transactions. */
final class HologramMaterialAccess {

    private HologramMaterialAccess() {}

    static List<ItemStack> drops(Block block, World world, HologramCapture.Cell cell, int meta) {
        if (world.getTileEntity(cell.x, cell.y, cell.z) != null)
            return HologramRecovery.drops(world, cell.x, cell.y, cell.z);
        if (block instanceof BlockFrameBox && !block.hasTileEntity(meta))
            return Collections.singletonList(((BlockFrameBox) block).getStackForm(1, meta));
        return block.getDrops(world, cell.x, cell.y, cell.z, meta, 0);
    }

    static ItemStack[] copyInventory(EntityPlayerMP p) {
        return copyInventory(p, -1);
    }

    static ItemStack[] copyInventory(EntityPlayerMP p, int untouchedSlot) {
        ItemStack[] result = new ItemStack[p.inventory.mainInventory.length];
        for (int i = 0; i < result.length; i++)
            result[i] = i == untouchedSlot || p.inventory.mainInventory[i] == null ? null
                : p.inventory.mainInventory[i].copy();
        return result;
    }

    static void restoreInventory(EntityPlayerMP p, ItemStack[] saved) {
        restoreInventory(p, saved, p.inventory.currentItem, null);
    }

    static void restoreInventory(HologramSession s, ItemStack[] saved) {
        restoreInventory(s.player, saved, s.slot, s.boundTool);
    }

    private static void restoreInventory(EntityPlayerMP p, ItemStack[] saved, int protectedSlot, ItemStack boundTool) {
        for (int i = 0; i < saved.length; i++) {
            ItemStack current = p.inventory.mainInventory[i];
            if (i == protectedSlot && current != null
                && saved[i] != null
                && current.getItem() == saved[i].getItem()
                && current.hasTagCompound()
                && saved[i].hasTagCompound()
                && current.getTagCompound()
                    .getString(HologramSessionKeys.TOOL_ID)
                    .equals(
                        saved[i].getTagCompound()
                            .getString(HologramSessionKeys.TOOL_ID))) {
                ItemStack tool = boundTool == null ? current : boundTool;
                tool.stackSize = saved[i].stackSize;
                tool.setItemDamage(saved[i].getItemDamage());
                tool.setTagCompound(
                    saved[i].hasTagCompound() ? (NBTTagCompound) saved[i].getTagCompound()
                        .copy() : null);
                p.inventory.mainInventory[i] = tool;
            } else if (i != protectedSlot) p.inventory.mainInventory[i] = saved[i] == null ? null : saved[i].copy();
        }
        p.inventory.markDirty();
    }

    static boolean fuzzyBlueprintShells(HologramSession s) {
        return s.virtual && HologramDeidentification.level(s.virtualPreset) > 0;
    }

    static boolean freeShell(HologramSession s, HologramCapture.Cell cell, ItemStack sample) {
        return voucherSelected(s) && !HologramRecovery.hasSeal(sample)
            && HologramDecorationVoucher.covered(cell.block, sample)
            || s.virtual && s.virtualPreset != null
                && s.virtualPreset.schema >= 2
                && HologramGtswnPlacementMaterials.freeShell(cell.block, sample);
    }

    static boolean voucherSupported(HologramSession s) {
        return s.virtual ? s.mode != 2 && s.virtualPreset != null && s.virtualPreset.schema >= 2
            : s.mode == 0 && HologramEditorWorkspaceRegistry.physicalProjection(s);
    }

    /** A live controller only keeps the waiver for its review or the job that explicitly accepted it. */
    static boolean voucherSelected(HologramSession s) {
        return voucherSupported(s) && s.jobVoucherRequested
            && HologramDecorationVoucher.enabled()
            && (s.virtual || (s.job == 1 || s.job == 2 ? s.controllerVoucherApproved : s.operationReviewSequence >= 0));
    }

    static HologramDecorMaterials.Descriptor payableDecoration(HologramSession s, HologramCapture.Cell cell,
        HologramDecorMaterials.Descriptor descriptor) {
        return voucherSelected(s) ? HologramDecorationVoucher.payable(cell.block, descriptor) : descriptor;
    }

    static boolean fuzzyBlueprintShells(HologramSession s, ItemStack target) {
        return fuzzyBlueprintShells(s) && target != null
            && !HologramRecovery.hasSeal(target)
            && HologramEssentia.allowsFuzzyShell(target);
    }

    static int shellCount(HologramSession s, ItemStack stack, int limit) {
        return fuzzyBlueprintShells(s, stack) ? materialSource(s).countFuzzy(stack, limit)
            : materialSource(s).count(stack, limit);
    }

    static void refreshMaterialChoices(HologramSession s) {
        beginMaterialChoicesRefresh(s, materialSource(s), false);
    }

    static void refreshMaterialChoices(HologramSession s, HologramMaterials.Context source) {
        beginMaterialChoicesRefresh(s, source, true);
    }

    static boolean beginMaterialChoicesRefresh(HologramSession s, HologramMaterials.Context source, boolean browseMe) {
        HologramMaterials.Context.CatalogCursor cursor = source.beginCatalog(96, browseMe);
        if (cursor.advance(HologramMaterials.CATALOG_TICK_BUDGET_NANOS)) {
            s.materialCatalogCursor = null;
            s.materialCatalogNotifyClient = false;
            s.materialChoices.clear();
            s.materialChoices.addAll(cursor.items());
            return true;
        }
        s.materialChoices.clear();
        s.materialChoices.addAll(cursor.items());
        s.materialCatalogCursor = cursor;
        s.materialCatalogNotifyClient = true;
        return false;
    }

    static boolean hasPendingMaterialChoices(HologramSession s) {
        return s != null && s.materialCatalogCursor != null;
    }

    static void clearPendingMaterialChoices(HologramSession s) {
        if (s == null) return;
        s.materialCatalogCursor = null;
        s.materialCatalogNotifyClient = false;
    }

    static boolean tickMaterialChoices(HologramSession s) {
        return tickMaterialChoices(s, HologramMaterials.CATALOG_TICK_BUDGET_NANOS);
    }

    static boolean tickMaterialChoices(HologramSession s, long budgetNanos) {
        HologramMaterials.Context.CatalogCursor cursor = s.materialCatalogCursor;
        if (cursor == null) return false;
        if (!cursor.advance(budgetNanos)) return false;
        s.materialCatalogCursor = null;
        s.materialChoices.clear();
        s.materialChoices.addAll(cursor.items());
        boolean notify = s.materialCatalogNotifyClient;
        s.materialCatalogNotifyClient = false;
        if (notify && !s.cancelled && s.player != null && HologramWorkspace.find(s.player.getUniqueID()) == s) {
            HologramSnapshots.sendMaterialChoices(s);
        }
        return true;
    }

    static HologramMaterials.Context materialSource(HologramSession s) {
        if (s.materialContext == null) {
            s.materialContext = new HologramMaterials.Context(s.player, s.materialSettings, s.slot);
            // A real material access may deliver pending recovery; UI-only actions never construct this context.
            s.materialContext.flushRecovery();
        }
        return s.materialContext;
    }
}
