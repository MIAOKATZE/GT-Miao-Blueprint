// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.ItemMachines;

/** Produces the existing frozen snapshot DTO from proved actual cells, without constructing a template. */
final class HologramNativeSiteSnapshot {

    private final BaseMetaTileEntity controller;
    private final long revision;
    private final HologramSnapshotPalette.CompactBuilder compact;
    private final Map<DescriptorKey, Integer> descriptors = new HashMap<>();
    private final HologramNativeMaterialDelta.Builder materials = new HologramNativeMaterialDelta.Builder();
    private boolean executable = true;

    HologramNativeSiteSnapshot(BaseMetaTileEntity controller, int members, long revision) {
        this(controller, members, revision, false);
    }

    HologramNativeSiteSnapshot(BaseMetaTileEntity controller, int members, long revision, boolean growable) {
        this.controller = controller;
        this.revision = revision;
        compact = new HologramSnapshotPalette.CompactBuilder(
            new NBTTagCompound(),
            Math.min(HologramBlueprintLimits.MAX_CELLS, Math.addExact(members, 1)),
            growable);
        // The controller stays at ordinal zero, with its appearance sampled at the final proof boundary.
        compact.add(0, 0, 0, -1);
    }

    NBTTagCompound finish(NBTTagCompound settings) {
        NBTTagCompound metadata = (NBTTagCompound) settings.copy();
        metadata.setString("session", "native-site");
        metadata.setString("generation", "native-site:" + revision);
        metadata.setString("editorWorkspace", "projection");
        metadata.setString("workspaceTab", "structure");
        metadata.setString("openPurpose", "controllerStructure");
        metadata.setBoolean("localStandardController", true);
        metadata.setBoolean("structureProjection", true);
        metadata.setBoolean("target", true);
        metadata.setBoolean("supported", true);
        metadata.setBoolean("keepController", true);
        metadata.setBoolean("quotesIncomplete", true);
        metadata.setBoolean("capturePending", false);
        metadata.setBoolean("projectionDataComplete", true);
        metadata.setBoolean("nativeTargetReady", true);
        metadata.setBoolean("nativeSiteSnapshot", true);
        metadata.setBoolean("nativeExecutionSupported", true);
        metadata.setBoolean("siteFormed", true);
        metadata.setLong("nativeTargetRevision", revision);
        metadata.setInteger("dimension", controller.getWorldObj().provider.dimensionId);
        metadata.setInteger("x", controller.xCoord);
        metadata.setInteger("y", controller.yCoord);
        metadata.setInteger("z", controller.zCoord);
        metadata.setInteger("selected", -1);
        metadata.setInteger("hatchTierMax", gregtech.api.enums.GTValues.VN.length - 1);
        var machine = (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
        metadata.setString("title", machine.getLocalName());
        metadata.setString(
            "sourceClass",
            machine.getClass()
                .getName());
        metadata.setString("sourceMod", HologramSessionPolicy.sourceMod(machine.getClass()));
        metadata.setInteger(
            "facing",
            machine.getExtendedFacing()
                .ordinal());
        metadata.setTag(
            "capabilities",
            HologramCapabilities
                .describeNative(
                    machine,
                    HologramNativeTargetPlan.canonicalTrigger(
                        Math.max(1, settings.getInteger("main")),
                        settings.getCompoundTag("channels")),
                    null,
                    machine.getStructureDefinition())
                .withSavedChannels(settings.getCompoundTag("channels"))
                .toNBT());
        Block block = controller.getWorldObj()
            .getBlock(controller.xCoord, controller.yCoord, controller.zCoord);
        var anchor = new HologramNativeTargetPlan.Cell(
            0,
            0,
            0,
            block,
            controller.getBlockMetadata(),
            new ItemStack(block, 1, controller.getMetaTileID()),
            controller.getFrontFacing()
                .ordinal(),
            HologramDisplaySnapshot.projection(controller),
            null,
            null,
            null,
            false);
        compact.setReference(0, compact.addDescriptor(descriptor(anchor, true)));
        metadata.setBoolean("nativeExecutionSupported", executable);
        metadata.setInteger("siteOccupied", metadata.getInteger("siteNonAir"));
        metadata.setInteger("siteMatchingSolid", metadata.getInteger("siteNonAir"));
        metadata.setInteger(
            "siteHatches",
            metadata.getTagList("nativeHatchChoices", 10)
                .tagCount());
        metadata.setInteger("siteUnknown", 0);
        metadata.setInteger("siteMissing", 0);
        metadata.setInteger("siteDifferent", 0);
        var recovery = materials.seal()
            .forOperation(HologramStockNativeWire.Operation.DEMOLISH);
        NBTTagList recoveryRows = new NBTTagList();
        for (var amount : recovery.rows()) {
            NBTTagCompound row = new NBTTagCompound();
            row.setTag(
                "item",
                amount.sample()
                    .writeToNBT(new NBTTagCompound()));
            row.setLong("recovered", amount.recovered());
            recoveryRows.appendTag(row);
        }
        metadata.setTag("nativeSiteRecoveryRows", recoveryRows);
        metadata.setInteger("nativeSiteRecoveryUnknown", recovery.unknown());
        NBTTagCompound result = compact.finish();
        for (Object name : metadata.func_150296_c()) {
            String key = (String) name;
            if (HologramSnapshotPalette.metadataKey(key) || "cells".equals(key))
                throw new IllegalArgumentException("snapshot compact metadata collision");
            result.setTag(key, metadata.getTag(key));
        }
        return result;
    }

    void append(HologramNativeTargetPlan.Cell cell) {
        ItemStack material = cell.material();
        materials.remove(false, cell.block(), material);
        if (!cell.requiredAir() && (material == null || material.getItem() == null)) executable = false;
        DescriptorKey key = new DescriptorKey(
            cell.block(),
            cell.metadata(),
            material == null ? null : material.getItem(),
            material == null ? 0 : material.getItemDamage(),
            material == null ? 0 : material.stackSize,
            material == null ? null : material.getTagCompound(),
            cell.facing(),
            cell.display(),
            cell.requiredAir());
        Integer index = descriptors.get(key);
        if (index == null) {
            index = compact.addDescriptor(descriptor(cell, false));
            descriptors.put(key, index);
        }
        compact.add(cell.dx(), cell.dy(), cell.dz(), index);
    }

    static NBTTagCompound descriptor(HologramNativeTargetPlan.Cell cell, boolean anchor) {
        String id = Block.blockRegistry.getNameForObject(cell.block());
        boolean machine = cell.material() != null && cell.material()
            .getItem() instanceof ItemMachines;
        boolean hatch = machine && ItemMachines.getMetaTileEntity(cell.material()) instanceof MTEHatch;
        NBTTagCompound row = new NBTTagCompound();
        row.setString("id", id);
        row.setString("wantId", id);
        row.setInteger("meta", cell.metadata());
        row.setInteger("wantMeta", cell.metadata());
        row.setBoolean("anchor", anchor);
        row.setBoolean("inScope", true);
        row.setBoolean("missingBlock", false);
        row.setBoolean("iconOnly", false);
        row.setString("status", anchor ? "protected" : "satisfied");
        row.setString("role", anchor ? "controller" : hatch ? "hatch" : "block");
        row.setString("family", "");
        row.setString("renderKind", machine ? "item" : "block");
        row.setInteger("actualFacing", cell.facing());
        row.setInteger("targetFacing", cell.facing());
        if (cell.material() != null) {
            NBTTagCompound stack = cell.material()
                .writeToNBT(new NBTTagCompound());
            if (stack.hasKey("tag", 10)) stack.setTag(
                "tag",
                stack.getTag("tag")
                    .copy());
            row.setTag("actualStack", stack);
            row.setTag("targetStack", stack.copy());
        }
        if (cell.display() != null) {
            row.setTag(
                "actualDisplay",
                cell.display()
                    .copy());
            row.setTag(
                "targetDisplay",
                cell.display()
                    .copy());
        }
        if (!anchor) row.setString("prompt", "");
        row.setInteger("hintIndex", 0);
        row.setBoolean("nativeRequiredAir", cell.requiredAir());
        return row;
    }

    /** Frozen owner values are compared before any stack/display serialization. Tile NBT is never exposed. */
    @Desugar
    private record DescriptorKey(Block block, int metadata, Item item, int damage, int count, NBTTagCompound itemTag,
        int facing, NBTTagCompound display, boolean requiredAir) {}
}
