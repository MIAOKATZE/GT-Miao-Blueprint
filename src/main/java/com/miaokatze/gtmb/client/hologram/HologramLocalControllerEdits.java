// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;
import static com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.choicesByOffset;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;
import com.miaokatze.gtmb.hologram.HologramPreviewHatchFacings;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.ItemMachines;

/** Local controller planning edits expressed as sparse changes to the existing projection. */
final class HologramLocalControllerEdits {

    private HologramLocalControllerEdits() {}

    static boolean handles(String operation) {
        return switch (operation) {
            case "pin", "sourcePin", "customPin", "restoreCell", "clearPin", "hatchFacing" -> true;
            default -> false;
        };
    }

    @FunctionalInterface
    interface DeclarationDetails {

        HologramState.Cell read(HologramState.Cell cell) throws IOException;
    }

    static List<HologramState.Cell> editedCells(HologramState base, HologramState initial, String operation,
        NBTTagCompound request, DeclarationDetails details, HologramHatchBatch.Facings facings) throws IOException {
        boolean reshaped = base.data.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL);
        if (initial == null || !reshaped && base.cells.size() != initial.cells.size()
            || base.data.getBoolean("capturePending"))
            throw new IOException(projectorOr("native.ui.wait_for_local_structure_capture_to_finish", "请先等待本地结构采集完成"));
        int primary = request.hasKey("selected", 3) ? request.getInteger("selected") : -1;
        boolean restore = "restoreCell".equals(operation) || "clearPin".equals(operation);
        boolean pinCandidate = "pin".equals(operation);
        boolean matchSelection = pinCandidate && request.hasKey("expectedSample", 10);
        Set<Integer> indices = new LinkedHashSet<>();
        if (primary < 0 || primary >= base.cells.size())
            throw new IOException(projectorOr("native.ui.select_a_structure_cell_first", "请先选中结构格"));
        indices.add(primary);
        if (!"hatchFacing".equals(operation) && (!pinCandidate || matchSelection)) {
            for (int index : request.getIntArray("selectedIndices")) {
                if (index >= 0 && index < base.cells.size()) indices.add(index);
                else if (matchSelection) throw changedSelection();
            }
        }
        ItemStack picked = ItemStack.loadItemStackFromNBT(request.getCompoundTag("expectedSample"));
        List<HologramState.Cell> rows = new ArrayList<>(indices.size());
        for (int index : indices) {
            HologramState.Cell current = base.cells.get(index);
            if (HologramNativeDifference.removedFromTarget(current))
                throw new IOException(projectorOr("native.replace.remove_read_only", "待拆除的旧格只能查看。"));
            if (current.anchor) {
                if (matchSelection) throw changedSelection();
                continue;
            }
            HologramState.Cell captured = reshaped ? initial.regions.at(current.x, current.y, current.z)
                : initial.cells.get(index);
            if (captured == null) captured = current;
            if (!restore) current = details.read(current);
            NBTTagCompound row = current.tag(), original = captured.tag();
            if (restore) {
                row = original;
            } else if ("hatchFacing".equals(operation)) {
                row = selectedRow(current, captured, operation, request);
            } else if (pinCandidate) {
                int choice = request.hasKey("choiceindex", 3) ? request.getInteger("choiceindex")
                    : request.getInteger("choice");
                if (matchSelection && index != primary) choice = current.candidateIndex(picked);
                if (choice < 0 || choice >= current.candidates.size()) throw changedSelection();
                ItemStack candidate = current.candidates.get(choice);
                if (matchSelection && !matchesCandidate(candidate, picked)) throw changedSelection();
                boolean same = matchesCandidate(current.targetStack, candidate);
                if (matchSelection && same && indices.size() > 1 && isNativeHatch(candidate)) continue;
                if (matchSelection && !same && isNativeHatch(candidate)) {
                    if (!canPinNativeTarget(current, candidate)) throw changedSelection();
                    int facing = HologramHatchBatch.preservedFacing(current);
                    int[] legal = facings.read(current, candidate);
                    if (!HologramHatchBatch.compatible(legal, facing))
                        throw new IOException(projectorOr("native.selection.batch_facing", "新型号无法确认原朝向可用，请重新选择仓室或朝向。"));
                    row = hatchPlacementRow(current, candidate, facing, legal);
                } else pin(row, original, candidate, choice, "manual");
            } else {
                pin(row, original, picked, -1, "manual");
            }
            row.setInteger("index", index);
            rows.add(new HologramState.Cell(index, row));
        }
        return rows;
    }

    static boolean selectedOnly(String operation) {
        return "pin".equals(operation) || "hatchFacing".equals(operation);
    }

    private static IOException changedSelection() {
        return new IOException(projectorOr("native.ui.block_candidates_changed", "方块候选已变化"));
    }

    static boolean matchesCandidate(ItemStack candidate, ItemStack expected) {
        return candidate != null && expected != null
            && candidate.isItemEqual(expected)
            && ItemStack.areItemStackTagsEqual(candidate, expected);
    }

    static boolean isNativeHatch(ItemStack stack) {
        return stack != null && stack.getItem() instanceof ItemMachines
            && ItemMachines.getMetaTileEntity(stack) instanceof MTEHatch;
    }

    static boolean canPinNativeTarget(HologramState.Cell cell, ItemStack stack) {
        if (stack == null || stack.getItem() == null) return false;
        if (isNativeHatch(stack)) return !stack.hasTagCompound() || matchesCandidate(stack, cell.actualStack);
        Block block = Block.getBlockFromItem(stack.getItem());
        return !stack.hasTagCompound() && block != null && block != Blocks.air;
    }

    /** Update the existing sparse choices atomically. One position can override a material or a hatch. */
    static void mergeNativeChoices(NBTTagCompound settings, List<HologramState.Cell> changed, boolean restore)
        throws IOException {
        mergeNativeChoices(settings, changed, restore, offset -> null);
    }

    static void mergeNativeChoices(NBTTagCompound settings, List<HologramState.Cell> changed, boolean restore,
        java.util.function.Function<Offset, ItemStack> defaultCasing) throws IOException {
        String hatchesKey = "nativeHatchChoices", materialsKey = HologramStockNativeWire.REPLACEMENT_CHOICES;
        Map<Offset, NBTTagCompound> hatches = choicesByOffset(settings.getTagList(hatchesKey, 10));
        Map<Offset, NBTTagCompound> materials = choicesByOffset(settings.getTagList(materialsKey, 10));
        for (HologramState.Cell cell : changed) {
            Offset offset = new Offset(cell.dx, cell.dy, cell.dz);
            hatches.remove(offset);
            materials.remove(offset);
            ItemStack target = restore ? defaultCasing.apply(offset) : cell.targetStack;
            if (restore && target == null) continue;
            if (!canPinNativeTarget(cell, target))
                throw new IOException(projectorOr("native.selection.use_channel", "请在结构信道里选择这个目标。"));
            if (isNativeHatch(target)) {
                hatches.put(offset, nativeChoice(cell));
            } else {
                NBTTagCompound material = new NBTTagCompound();
                material.setInteger("x", cell.dx);
                material.setInteger("y", cell.dy);
                material.setInteger("z", cell.dz);
                material.setString("item", String.valueOf(Item.itemRegistry.getNameForObject(target.getItem())));
                material.setInteger("meta", target.getItemDamage());
                materials.put(offset, material);
            }
        }
        if (hatches.size() + materials.size() > HologramStockNativeWire.MAX_EXPLICIT_CHOICES)
            throw new IOException(projectorOr("native.selection.total_limit", "最多可以手动更改 128 格。"));
        putChoices(settings, hatchesKey, hatches);
        putChoices(settings, materialsKey, materials);
    }

    static void clearNativePreset(NBTTagCompound settings) {
        settings.setBoolean("presetActive", false);
        settings.setInteger("hatchTier", -1);
        settings.removeTag("hatchProfile");
    }

    static boolean clearOptionalNativeHatches(NBTTagCompound settings, java.util.function.Predicate<Offset> optional) {
        Map<Offset, NBTTagCompound> hatches = choicesByOffset(settings.getTagList("nativeHatchChoices", 10));
        boolean removed = hatches.keySet()
            .removeIf(optional);
        if (!removed && !settings.getBoolean("presetActive")) return false;
        clearNativePreset(settings);
        putChoices(settings, "nativeHatchChoices", hatches);
        return true;
    }

    static void putChoices(NBTTagCompound settings, String key, Map<Offset, NBTTagCompound> choices) {
        if (choices.isEmpty()) {
            settings.removeTag(key);
            return;
        }
        NBTTagList rows = new NBTTagList();
        for (NBTTagCompound row : choices.values()) rows.appendTag(row);
        settings.setTag(key, rows);
    }

    /** The existing native choice protocol owns both model and optional facing. */
    static NBTTagCompound nativeChoice(HologramState.Cell cell) throws IOException {
        ItemStack stack = cell.targetStack;
        boolean installedState = stack != null && cell.actualStack != null
            && stack.isItemEqual(cell.actualStack)
            && ItemStack.areItemStackTagsEqual(stack, cell.actualStack);
        if (stack == null || !(stack.getItem() instanceof ItemMachines) || stack.hasTagCompound() && !installedState)
            throw new IOException(
                projectorOr("native.ui.choose_this_target_through_structure_channels_it", "此目标请通过结构信道选择，不能作为仓室型号提交。"));
        NBTTagCompound choice = new NBTTagCompound();
        choice.setInteger("x", cell.dx);
        choice.setInteger("y", cell.dy);
        choice.setInteger("z", cell.dz);
        choice.setInteger("id", stack.getItemDamage());
        choice.setInteger("facing", cell.hatchFacing);
        return choice;
    }

    /** Reattach intent only for this exact replayed model; target display/NBT remain the native result. */
    static NBTTagCompound nativeFacingRow(HologramState.Cell cell, NBTTagList choices) {
        NBTTagCompound row = cell.tag();
        row.setInteger("hatchFacing", -1);
        row.setBoolean("hasFacingPin", false);
        if (cell.targetStack == null || !(cell.targetStack.getItem() instanceof ItemMachines)) return row;
        for (int i = 0; i < choices.tagCount(); i++) {
            NBTTagCompound choice = choices.getCompoundTagAt(i);
            if (choice.getInteger("x") != cell.dx || choice.getInteger("y") != cell.dy
                || choice.getInteger("z") != cell.dz
                || choice.getInteger("id") != cell.targetStack.getItemDamage()) continue;
            int facing = choice.hasKey("facing", 3) ? choice.getInteger("facing") : -1;
            if (facing >= 0 && facing < 6) {
                row.setInteger("hatchFacing", facing);
                row.setBoolean("hasFacingPin", true);
            }
            break;
        }
        return row;
    }

    /** One already validated local candidate row; never accepts a file/inventory sample or broad scope. */
    static NBTTagCompound selectedRow(HologramState.Cell current, HologramState.Cell initial, String operation,
        NBTTagCompound request) throws IOException {
        if (!selectedOnly(operation) || current.anchor
            || initial.index != current.index
            || !request.hasKey("selected", 3)
            || request.getInteger("selected") != current.index)
            throw new IOException(projectorOr("native.ui.the_selected_structure_cell_changed", "所选结构格已变化"));
        NBTTagCompound row = current.tag(), original = initial.tag();
        if ("pin".equals(operation)) {
            if (!request.hasKey("choiceindex", 3) && !request.hasKey("choice", 3))
                throw new IOException(projectorOr("native.ui.block_candidates_changed", "方块候选已变化"));
            int choice = request.hasKey("choiceindex", 3) ? request.getInteger("choiceindex")
                : request.getInteger("choice");
            if (choice < 0 || choice >= current.candidates.size())
                throw new IOException(projectorOr("native.ui.block_candidates_changed", "方块候选已变化"));
            pin(row, original, current.candidates.get(choice), choice, "manual");
        } else {
            int facing = request.getInteger("facing");
            if (!request.hasKey("facing", 3) || facing < -1
                || facing > 5
                || current.targetStack == null
                || !(current.targetStack.getItem() instanceof ItemMachines)
                || facing >= 0 && !allowsFacing(row, facing))
                throw new IOException(projectorOr("native.ui.this_structure_cell_does_not_support_the", "该结构格不支持所选方向"));
            setFacing(row, original, current.targetStack, facing);
        }
        row.setInteger("index", current.index);
        return row;
    }

    static HologramState applySelectedRows(HologramState base, NBTTagList rows, long revision) {
        return rows.tagCount() == 0 ? base : HologramState.apply(base, partial(base, rows, revision));
    }

    /** Share the declaration and untouched pages. Only the owner may publish the new revision. */
    static HologramState revise(HologramLocalControllerCapture capture, HologramState base, NBTTagCompound previous,
        NBTTagCompound settings) throws IOException {
        if (previous.getInteger("main") != settings.getInteger("main")
            || previous.getBoolean("noHatches") != settings.getBoolean("noHatches")
            || !previous.getCompoundTag("channels")
                .equals(settings.getCompoundTag("channels")))
            return null;
        var patch = capture.reviseChoices(previous, settings);
        if (patch == null) return null;
        var delta = partial(base, patch.getTagList("cells", 10), base.data.getLong("planRevision") + 1);
        delta.setString("presetReason", patch.getString("presetReason"));
        delta.setBoolean("nativeBuildSatisfied", false);
        var result = HologramState.apply(base, delta);
        for (String key : new String[] { "nativeHatchChoices", HologramStockNativeWire.REPLACEMENT_CHOICES }) {
            if (settings.hasKey(key)) result.data.setTag(
                key,
                settings.getTag(key)
                    .copy());
            else result.data.removeTag(key);
        }
        return result;
    }

    static NBTTagCompound partial(HologramState base, NBTTagList rows, long revision) {
        NBTTagCompound patch = new NBTTagCompound();
        patch.setBoolean("partial", true);
        patch.setString("session", base.session);
        patch.setString("generation", base.data.getString("generation"));
        patch.setInteger("cellCount", base.cells.size());
        patch.setLong("baseRevision", base.data.getLong("planRevision"));
        patch.setLong("planRevision", revision);
        patch.setTag("cells", rows);
        return patch;
    }

    private static void pin(NBTTagCompound row, NBTTagCompound original, ItemStack sample, int choice, String scope)
        throws IOException {
        if (sample == null || sample.getItem() == null)
            throw new IOException(projectorOr("native.ui.the_sample_is_no_longer_available", "样本已不可用"));
        Block block = sample.getItem() instanceof ItemMachines ? GregTechAPI.sBlockMachines
            : Block.getBlockFromItem(sample.getItem());
        if (block == null || block == Blocks.air)
            throw new IOException(projectorOr("native.ui.the_inventory_sample_is_not_a_placeable", "库存样本不是可放置方块"));
        boolean unchanged = sameTarget(row, sample);
        ItemStack target = sample.copy();
        target.stackSize = 1;
        row.setTag("targetStack", target.writeToNBT(new NBTTagCompound()));
        row.setString("wantId", Block.blockRegistry.getNameForObject(block));
        row.setInteger("wantMeta", sample.getItem() instanceof ItemMachines ? 0 : sample.getItemDamage() & 15);
        row.setString("renderKind", sample.getItem() instanceof ItemMachines ? "item" : "cube");
        row.setInteger("chosenChoice", choice);
        row.setString("pinScope", scope);
        row.setBoolean("iconOnly", false);
        row.setBoolean("missingBlock", false);
        if (!unchanged) {
            int[] legal = sameTarget(original, target) ? original.getIntArray("hatchFacings")
                : HologramPreviewHatchFacings.forCandidate(row, target);
            if (legal.length == 0) row.removeTag("hatchFacings");
            else row.setIntArray("hatchFacings", legal);
            setFacing(row, original, target, -1);
        }
    }

    static NBTTagCompound hatchPlacementRow(HologramState.Cell cell, ItemStack sample, int facing, int[] legal)
        throws IOException {
        NBTTagCompound original = cell.tag();
        NBTTagCompound row = (NBTTagCompound) original.copy();
        pin(row, original, sample, cell.candidateIndex(sample), "manual");
        if (facing != -1) {
            if (facing < 0 || facing > 5
                || Arrays.stream(legal)
                    .noneMatch(direction -> direction == facing))
                throw new IOException(projectorOr("native.ui.this_cell_has_no_valid_hatch_facing", "本格没有合法仓室朝向"));
            row.setIntArray("hatchFacings", legal);
            setFacing(row, original, sample, facing);
        }
        row.setString("role", "hatch");
        row.setInteger("index", cell.index);
        return row;
    }

    private static boolean sameTarget(NBTTagCompound row, ItemStack target) {
        ItemStack previous = ItemStack.loadItemStackFromNBT(row.getCompoundTag("targetStack"));
        return previous != null && previous.isItemEqual(target) && ItemStack.areItemStackTagsEqual(previous, target);
    }

    private static boolean allowsFacing(NBTTagCompound row, int facing) {
        return Arrays.stream(row.getIntArray("hatchFacings"))
            .anyMatch(direction -> direction == facing);
    }

    private static void setFacing(NBTTagCompound row, NBTTagCompound original, ItemStack target, int override) {
        boolean originalTarget = sameTarget(original, target);
        row.setInteger("hatchFacing", override);
        row.setBoolean("hasFacingPin", override >= 0);
        if (override < 0) {
            row.setInteger("targetFacing", originalTarget ? original.getInteger("targetFacing") : -1);
            if (originalTarget && original.hasKey("targetDisplay", 10)) row.setTag(
                "targetDisplay",
                original.getCompoundTag("targetDisplay")
                    .copy());
            else row.removeTag("targetDisplay");
        } else {
            row.setInteger("targetFacing", override);
            NBTTagCompound display = row.getCompoundTag("targetDisplay");
            display.setInteger("facing", override);
            row.setTag("targetDisplay", display);
        }
    }
}
