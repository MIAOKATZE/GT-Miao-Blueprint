// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.Collections;
import java.util.function.BooleanSupplier;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramCarriedController;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;

/** A declaration belongs to the exact transient carried source that produced it, never to a library filename. */
final class HologramIsoDeclaration {

    final ItemStack controller;
    final NBTTagCompound settings;
    // Client-only view state. Never serialized as a target, quote or authorization.
    int[] selectedOffsets = new int[0];
    HologramEditHistory<NBTTagCompound> history = new HologramEditHistory<>();

    HologramIsoDeclaration(ItemStack controller, NBTTagCompound settings) {
        this.controller = controller.copy();
        this.settings = (NBTTagCompound) settings.copy();
    }

    /** Server submission never uses this guard: this authorizes replacing only the captured client preview. */
    static final class Replacement {

        final HologramLocalPlacement.Submission expected;
        final HologramPlacementQueue.Spot spot;
        final BooleanSupplier authoring, stillEditing;

        Replacement(HologramLocalPlacement.Submission expected, HologramPlacementQueue.Spot spot,
            BooleanSupplier authoring, BooleanSupplier stillEditing) {
            this.expected = expected;
            this.spot = spot;
            this.authoring = authoring;
            this.stillEditing = stillEditing;
        }

        boolean current() {
            return stillEditing.getAsBoolean() && expected.draftCurrent();
        }

        void verifySource() throws IOException {
            if (!expected.source().temporary) throw unavailable();
            verifyReceipt(expected.source().nativeReceipt);
        }
    }

    /** The IO worker checks the original pair; a matching local filename isn't proof of the selected source. */
    static void verifyReceipt(NativeBlueprintPairStore.Receipt receipt) throws IOException {
        if (receipt == null) throw unavailable();
        try (var ignored = NativeBlueprintPairStore
            .openExact(receipt.source, receipt.png, receipt.physicalHash, receipt.pngHash)) {
            // openExact verifies the exact source revision and its bound preview image.
        } catch (IOException changed) {
            throw new IOException(HologramUiText.projectorOr("native.iso.structure.changed", "投影已变化，请重新选择。"), changed);
        }
    }

    static final class Plan implements AutoCloseable {

        private HologramLocalControllerCapture capture;
        private final NBTTagCompound carriedSettings;
        private HologramState.Preparation preparation;
        private HologramCompactViewport viewport;
        HologramState state;

        Plan(HologramIsoDeclaration source, ItemStack held) throws IOException {
            if (!HologramLocalControllerCapture.validSettings(source.settings)) throw unavailable();
            carriedSettings = source.settings;
            capture = HologramCarriedController
                .openLocal(source.controller, held, source.settings, ExtendedFacing.of(ForgeDirection.NORTH));
            collect();
        }

        Plan(HologramLocalControllerCapture site) {
            carriedSettings = null;
            capture = site;
            collect();
        }

        private Plan(Plan previous, HologramState updated, NBTTagCompound settings) {
            state = updated;
            carriedSettings = settings;
            capture = previous.capture;
            previous.capture = null;
        }

        Plan edit(HologramIsoDeclaration next, ItemStack tool) throws IOException {
            if (!HologramLocalControllerCapture.validSettings(next.settings)) throw unavailable();
            var updated = HologramLocalControllerEdits.revise(capture, state, carriedSettings, next.settings);
            return updated == null ? new Plan(next, tool) : new Plan(this, updated, next.settings);
        }

        boolean transferred() {
            return capture == null;
        }

        private void collect() {
            try {
                viewport = HologramCompactViewport.collect(capture);
            } catch (RuntimeException | LinkageError e) {
                capture.close();
                throw e;
            }
        }

        /** Match the editor's incremental declaration capture; no game world is ever passed to it. */
        void step() throws IOException {
            if (state != null) return;
            long end = System.nanoTime() + 1_500_000L;
            if (preparation == null) {
                var target = capture.stepTarget(128, Math.max(1, end - System.nanoTime()));
                if (target == null) return;
                if (!target.metadata()
                    .getBoolean("nativeTargetReady")) throw unavailable();
                preparation = new HologramState.Preparation(target, viewport);
                viewport = null;
            }
            long remaining = end - System.nanoTime();
            if (remaining <= 0 || !preparation.step(128, remaining)) return;
            state = preparation.result();
            // The native plan describes geometry. The palette also needs the policy that produced it.
            if (carriedSettings != null) HologramPaletteChoices.copyPreset(carriedSettings, state.data);
            preparation = null;
        }

        HologramState.Cell at(int dx, int dy, int dz) {
            return selectedAt(state, dx, dy, dz);
        }

        HologramState.Cell details(int x, int y, int z, NBTTagCompound settings) throws IOException {
            var cell = at(x, y, z);
            if (cell == null) return null;
            var offers = capture.selectedOffersByOffset(cell.index, x, y, z);
            if (offers == null) return null;
            var row = HologramLocalControllerEdits.nativeFacingRow(cell, settings.getTagList("nativeHatchChoices", 10));
            return new HologramState.Cell(new HologramState.Cell(cell.index, row), offers);
        }

        int[] facings(HologramState.Cell cell, ItemStack model) throws IOException {
            return HologramLocalControllerEdits.isNativeHatch(model)
                ? capture.hatchPlacementFacings(cell.dx, cell.dy, cell.dz, model)
                : new int[0];
        }

        void batch(NBTTagCompound settings, HologramSelection selected, ItemStack model) throws IOException {
            HologramHatchBatch.merge(
                settings,
                state,
                selected,
                model,
                cell -> details(cell.dx, cell.dy, cell.dz, settings),
                (cell, stack) -> capture.acceptsHatchChoice(cell.index, cell.dx, cell.dy, cell.dz, stack)
                    ? facings(cell, stack)
                    : new int[0]);
        }

        ItemStack paletteDefaultCasing(com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset offset) {
            return state == null ? null : capture.defaultCasingAt(offset);
        }

        ItemStack casing(HologramState.Cell cell) {
            if (cell == null || !HologramLocalControllerEdits.isNativeHatch(cell.targetStack)) return null;
            return capture.defaultCasingAt(
                new com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset(cell.dx, cell.dy, cell.dz));
        }

        void choose(NBTTagCompound settings, HologramState.Cell selected, ItemStack expected, int facing)
            throws IOException {
            var fresh = details(selected.dx, selected.dy, selected.dz, settings);
            if (fresh == null) throw invalidChoice();
            int choice = fresh.candidateIndex(expected);
            if (choice < 0 || !HologramLocalControllerEdits.matchesCandidate(fresh.candidates.get(choice), expected)
                || !HologramLocalControllerEdits.canPinNativeTarget(fresh, expected)) throw invalidChoice();
            NBTTagCompound changed;
            if (HologramLocalControllerEdits.isNativeHatch(expected)) {
                int[] legal = facings(fresh, expected);
                if (!capture.acceptsHatchChoice(fresh.index, fresh.dx, fresh.dy, fresh.dz, expected)
                    || !HologramHatchBatch.compatible(legal, facing)) throw invalidChoice();
                changed = HologramLocalControllerEdits.hatchPlacementRow(fresh, expected, facing, legal);
            } else {
                if (facing != -1) throw invalidChoice();
                NBTTagCompound request = new NBTTagCompound();
                request.setInteger("selected", fresh.index);
                request.setInteger("choiceindex", choice);
                changed = HologramLocalControllerEdits.selectedRow(fresh, fresh, "pin", request);
            }
            HologramLocalControllerEdits.mergeNativeChoices(
                settings,
                Collections.singletonList(new HologramState.Cell(fresh.index, changed)),
                false);
        }

        @Override
        public void close() {
            if (capture != null) capture.close();
            viewport = null;
            preparation = null;
            state = null;
        }
    }

    static HologramState.Cell selectedAt(HologramState state, int dx, int dy, int dz) {
        if (state == null) return null;
        // The native temporary blueprint stores the original controller-relative XYZ, independently of its
        // grounded placement pivot. Never use the native file's spatial ordinal as a declaration index.
        var data = state.data;
        int rank = new HologramRenderGeometry(state)
            .ordinalAt(dx + data.getInteger("x"), dy + data.getInteger("y"), dz + data.getInteger("z"));
        if (rank < 0 || rank >= state.cells.size()) return null;
        var cell = state.cells.get(rank);
        return !cell.anchor && cell.dx == dx && cell.dy == dy && cell.dz == dz ? cell : null;
    }

    static boolean setChannel(NBTTagCompound settings, NBTTagCompound cap, int option) {
        if (cap == null || !cap.getBoolean("editable")) return false;
        NBTTagList options = cap.getTagList("options", 10);
        if (option < 0 || option >= options.tagCount()) return false;
        var entry = options.getCompoundTagAt(option);
        String key = cap.getString("id");
        if (key.isEmpty()) return false;
        if (!entry.getBoolean("present")) {
            if ("main".equals(key)) return false;
            settings.getCompoundTag("channels")
                .removeTag(key);
        } else HologramChannelChoices.specify(settings, key, entry.getInteger("value"));
        return HologramLocalControllerCapture.validSettings(settings);
    }

    static boolean channelReplayed(NBTTagCompound data, NBTTagCompound cap, int option) {
        if (cap == null) return false;
        NBTTagList entries = cap.getTagList("options", 10);
        if (option < 0 || option >= entries.tagCount()) return false;
        String key = cap.getString("id");
        var entry = entries.getCompoundTagAt(option);
        if ("main".equals(key)) return entry.getBoolean("present") && data.getBoolean("mainExplicit")
            && data.getInteger("main") == entry.getInteger("value");
        var channels = data.getCompoundTag("channels");
        return entry.getBoolean("present")
            ? channels.hasKey(key, 3) && channels.getInteger(key) == entry.getInteger("value")
            : !key.isEmpty() && !channels.hasKey(key);
    }

    static IOException invalidChoice() {
        return new IOException(HologramUiText.projectorOr("native.iso.structure.invalid", "当前选择不能用于这份原生结构。"));
    }

    static IOException unavailable() {
        return new IOException(HologramUiText.projectorOr("native.iso.structure.unavailable", "只有带原生结构声明的单份锁定投影可以编辑。"));
    }
}
