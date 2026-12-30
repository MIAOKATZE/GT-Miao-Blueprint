// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

import gregtech.common.blocks.ItemMachines;

/** Creates editable local documents from the workspace's own blueprint or controller input. */
public final class HologramLocalBlueprintInputs {

    private HologramLocalBlueprintInputs() {}

    public static HologramLocalBlueprintDocument empty() {
        HologramPresets.Preset draft = new HologramPresets.Preset();
        draft.name = "未命名蓝图";
        draft.controllerType = "area";
        return HologramLocalBlueprintDocument.fromCapture(draft);
    }

    public static HologramLocalBlueprintDocument controller(NBTTagCompound source) throws IOException {
        NBTTagList rows = source.getTagList("cells", 10);
        return controller(source, rows.tagCount(), rows::getCompoundTagAt);
    }

    /** Converts already finalized controller rows one at a time without duplicating the whole snapshot. */
    public static HologramLocalBlueprintDocument controller(NBTTagCompound source, int cellCount,
        java.util.function.IntFunction<NBTTagCompound> cells) throws IOException {
        var input = new ControllerInput(source, cellCount);
        for (int i = 0; i < cellCount; i++) input.add(cells.apply(i));
        return HologramLocalBlueprintDocument.fromCapture(
            input.finish(),
            source.getInteger("dimension"),
            source.getInteger("x"),
            source.getInteger("y"),
            source.getInteger("z"));
    }

    /**
     * Converts a finalized client-edited carried controller into a grounded native blueprint (anchorY = minY)
     * ready for the standard HologramLocalPlacement and HologramNativeLocalConstruction pipeline.
     */
    public static com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintMigration.Result encodeCarriedController(
        NBTTagCompound source, int cellCount, java.util.function.IntFunction<NBTTagCompound> cells,
        ItemStack controllerStack, java.util.function.BooleanSupplier current) throws IOException {
        var input = new ControllerInput(source, cellCount);
        input.draft.schema = 2;
        input.draft.controllerId = -1;
        input.draft.controllerFacing = null;
        input.draft.controllerType = "area";
        input.draft.deidentificationChosen = true;
        input.carriedController = controllerStack;
        for (int i = 0; i < cellCount; i++) {
            if (!current.getAsBoolean()) throw new IOException("已取消准备放置");
            NBTTagCompound row = cells.apply(i);
            if (row == null || HologramNativeSourceWater.previewRow(row)) continue;
            input.add(row);
        }
        return new HologramLocalBlueprintCodec().writeNativeGrounded(input.finish(), current);
    }

    /** Both local imports and carried controller placement convert the same finalized native rows. */
    static final class ControllerInput {

        final HologramPresets.Preset draft = new HologramPresets.Preset();
        final HologramPresets.Structure structure = new HologramPresets.Structure();
        final Map<String, HologramPresets.Cell> palette = new LinkedHashMap<>();
        final String id;
        ItemStack carriedController;

        ControllerInput(NBTTagCompound source, int cellCount) throws IOException {
            draft.name = source.getString("title");
            draft.controllerType = "area";
            if (source.hasKey("facing", 3)) {
                int facing = source.getInteger("facing");
                if (facing >= 0 && facing < ExtendedFacing.values().length) draft.controllerFacing = facing;
            }
            int x = source.getInteger("x"), y = source.getInteger("y"), z = source.getInteger("z");
            id = x + "," + y + "," + z;
            structure.id = id;
            structure.name = draft.name;
            structure.sourceClass = emptyAsNull(source.getString("sourceClass"));
            structure.sourceMod = emptyAsNull(source.getString("sourceMod"));
            structure.main = Math.max(1, source.getInteger("main"));
            structure.mainExplicit = source.getBoolean("mainExplicit");
            structure.noHatches = source.getBoolean("noHatches");
            NBTTagCompound channels = source.getCompoundTag("channels");
            for (Object key : channels.func_150296_c()) {
                String channel = String.valueOf(key);
                structure.channels.put(channel, channels.getInteger(channel));
            }
            HologramBlueprintLimits.require(cellCount);
        }

        void add(NBTTagCompound row) throws IOException {
            ItemStack material = ItemStack.loadItemStackFromNBT(row.getCompoundTag("targetStack"));
            if (material == null && row.getString("wantId")
                .isEmpty()) return;
            HologramPresets.Cell cell = material == null ? new HologramPresets.Cell()
                : HologramPresets
                    .cell(material, row.getInteger("dx"), row.getInteger("dy"), row.getInteger("dz"), -1, false);
            cell.x = row.getInteger("dx");
            cell.y = row.getInteger("dy");
            cell.z = row.getInteger("dz");
            cell.block = emptyAsNull(row.getString("wantId"));
            cell.metadata = row.getInteger("wantMeta");
            boolean gtMachine = material != null && material.getItem() instanceof ItemMachines;
            cell.facing = gtMachine && row.hasKey("targetFacing", 3) ? row.getInteger("targetFacing") : -1;
            cell.controller = row.getBoolean("anchor");
            cell.excluded = row.getBoolean("excluded") || row.getBoolean("iconOnly") || row.getBoolean("missingBlock");
            cell.structureRole = emptyAsNull(row.getString("role"));
            cell.structureFamily = emptyAsNull(row.getString("family"));
            cell.structureHint = emptyAsNull(row.getString("prompt"));
            if (row.hasKey("candidateComplete", 1))
                cell.structureCandidatesComplete = row.getBoolean("candidateComplete");
            if (row.hasKey("hatchFacings", 11)) cell.structureHatchFacings = row.getIntArray("hatchFacings");
            cell.structureId = id;
            if (cell.controller && material != null && material.getItem() instanceof ItemMachines)
                structure.controllerId = material.getItemDamage();
            NBTTagCompound display = row.getCompoundTag("targetDisplay");
            Block block = cell.block();
            if (block != null && display.hasKey("nativeTile", 10)) cell.tileNbt = HologramBlueprintNbt
                .encodeCapturedWithSize(block, display.getCompoundTag("nativeTile")).value;
            else if (carriedController != null && block != null
                && material != null
                && material.getItem() instanceof ItemMachines
                && (display.hasKey("eRotation") || display.hasKey("eFlip") || display.hasKey("textureIndex"))) {
                    NBTTagCompound data = new NBTTagCompound();
                    data.setShort("mID", (short) material.getItemDamage());
                    if (cell.facing >= 0) data.setShort("mFacing", (short) cell.facing);
                    for (String key : new String[] { "eRotation", "eFlip", "texturePage", "textureIndex" })
                        if (display.hasKey(key)) data.setTag(
                            key,
                            display.getTag(key)
                                .copy());
                    cell.tileNbt = HologramBlueprintNbt.encodeCapturedWithSize(block, data).value;
                }
            ItemStack itemSource = cell.controller && carriedController != null ? carriedController : material;
            if (block != null && itemSource != null
                && itemSource.hasTagCompound()
                && (gtMachine || HologramNativePlacement.supported(block, null)))
                cell.itemNbt = HologramBlueprintNbt.encodeCapturedWithSize(block, itemSource.getTagCompound()).value;
            NBTTagList candidates = row.getTagList("candidates", 10);
            List<ItemStack> allowed = new ArrayList<>(candidates.tagCount());
            for (int c = 0; c < candidates.tagCount(); c++) {
                ItemStack candidate = ItemStack.loadItemStackFromNBT(candidates.getCompoundTagAt(c));
                if (candidate != null) allowed.add(candidate);
            }
            if (!allowed.isEmpty()) cell.allowedTargets = HologramBlueprintData.savedTargets(allowed);
            draft.cells.add(cell);
            if (material != null) palette.computeIfAbsent(
                cell.item + ":" + cell.damage,
                ignored -> HologramPresets.cell(material, 0, 0, 0, -1, false));
        }

        HologramPresets.Preset finish() {
            draft.schema = 2;
            draft.palette.addAll(palette.values());
            draft.structures.add(structure);
            return draft;
        }
    }

    private static String emptyAsNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
