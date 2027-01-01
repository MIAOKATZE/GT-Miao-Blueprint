// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramPreviewHatchFacings;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.common.blocks.ItemMachines;

public final class HologramControllerDetailsRegression {

    private HologramControllerDetailsRegression() {}

    public static void run() {
        initialTargetConfiguration();
        observedFormationGeometry();
        verifiedObservationGate();
        replacementDraft();
        replacementDifference();
        NBTTagCompound target = new NBTTagCompound();
        target.setString("session", "controller");
        target.setString("generation", "read-1");
        target.setBoolean("localStandardController", true);
        target.setBoolean("capturePending", true);
        var block = new HologramControllerTarget.Cell(
            16,
            64,
            0,
            0,
            0,
            0,
            "minecraft:air",
            "minecraft:stone",
            0,
            0,
            Blocks.air,
            Blocks.stone,
            null,
            new ItemStack(Blocks.stone),
            null,
            null,
            false,
            false,
            false,
            "missing",
            "block",
            "",
            "block",
            "",
            -1,
            -1,
            null,
            null,
            -1,
            true,
            HologramControllerTarget.TargetKind.MATERIAL);
        wholeNativeConstructionWhileDetailsPending(block);
        var targetPreparation = new HologramState.Preparation(
            new HologramControllerTarget.Projection(target, java.util.Collections.singletonList(block)));
        SimpleAssert.that(targetPreparation.step(4, Long.MAX_VALUE), "typed target prepares a complete spatial index");
        HologramState early = targetPreparation.result();
        SimpleAssert.that(
            early.cells.get(0)
                .block(false) == Blocks.stone && early.cells.get(0)
                    .tag()
                    .equals(block.tag())
                && early.cells.get(0)
                    .localObservationMissing(),
            "serialization preserves the original typed target");

        NBTTagCompound details = new NBTTagCompound();
        details.setString("session", "controller");
        details.setString("generation", "read-1");
        details.setBoolean("capturePending", false);
        details.setBoolean("projectionDataComplete", true);
        NBTTagCompound options = new NBTTagCompound();
        options.setString("role", "hatch");
        options.setBoolean("candidateComplete", true);
        options.setTag("candidates", list(new ItemStack(Blocks.dirt).writeToNBT(new NBTTagCompound())));
        options.setInteger("chosenChoice", 0);
        details.setTag("cells", list(options));
        HologramState.Cell requested = new HologramState.Cell(early.cells.get(0), options);
        independentSelectedRow(early, options);
        SimpleAssert.that(
            requested.chosenChoice == 0 && requested.candidateComplete
                && requested.tag()
                    .getTagList("candidates", 10)
                    .tagCount() == 1,
            "only requested candidate row is resolved");
        SimpleAssert.that(
            early.cells.get(0).candidates.isEmpty() && "block".equals(early.cells.get(0).role)
                && early.regions.at(16, 64, 0) == early.cells.get(0),
            "requesting an option does not rewrite target geometry or its spatial index");

        NBTTagCompound update = new NBTTagCompound();
        update.setString("status", "Ready");
        update.setTag("capabilities", new NBTTagList());
        HologramState earlyMetadata = early.withMetadata(update);
        SimpleAssert.that(
            earlyMetadata.reusesControllerGeometry(early),
            "capability-only publication reuses render preparation");
        update = new NBTTagCompound();
        update.setBoolean("nativeBuildSatisfied", true);
        HologramState receipt = earlyMetadata.withMetadata(update);
        SimpleAssert.that(receipt.reusesControllerGeometry(earlyMetadata), "receipt metadata keeps the mesh");
        for (int i = 1; i <= 4; i++) {
            update = new NBTTagCompound();
            update.setInteger("nativeAction", 0);
            update.setString("nativeStage", "UNFORMED");
            update.setLong("nativeTargetRevision", 1);
            update.setBoolean("nativeTargetReady", true);
            update.setString("nativeObservationReason", "");
            update.setString("nativeTargetReason", "");
            HologramState observed = receipt.withMetadata(update);
            SimpleAssert.that(
                observed.reusesControllerGeometry(receipt) && observed.cells == receipt.cells
                    && observed.regions == receipt.regions,
                "repeated native observations retain geometry and unfinished renderer cursors");
            receipt = observed;
        }
        update = new NBTTagCompound();
        NBTTagCompound changedChannel = new NBTTagCompound();
        changedChannel.setInteger("width", 7);
        update.setTag("channels", changedChannel);
        SimpleAssert.that(
            !receipt.withMetadata(update)
                .reusesControllerGeometry(receipt),
            "a genuine channel change cannot retain the old target presentation");
        update = new NBTTagCompound();
        update.setInteger("mode", 2);
        SimpleAssert.that(
            !earlyMetadata.withMetadata(update)
                .reusesControllerGeometry(earlyMetadata),
            "a material-view mode change still invalidates the presentation");
        update = new NBTTagCompound();
        NBTTagCompound publishedSettings = HologramScreen.targetSettings(earlyMetadata);
        publishedSettings.setInteger("main", 4);
        NBTTagCompound sector = new NBTTagCompound();
        sector.setInteger("ore_center_sectors", 1);
        publishedSettings.setTag("channels", sector);
        HologramState published = earlyMetadata.withMetadata(publishedSettings);
        NBTTagCompound sealedMetadata = new NBTTagCompound();
        sealedMetadata.setBoolean("nativeTargetReady", true);
        sealedMetadata.setBoolean("nativeExecutionSupported", true);
        HologramState sealed = published.withMetadata(sealedMetadata);
        HologramState failed = HologramScreen.failedControllerTarget(sealed, new NBTTagCompound(), "native failed");
        SimpleAssert.that(
            !failed.data.getBoolean("nativeTargetReady") && !failed.data.getBoolean("nativeExecutionSupported")
                && !failed.data.getBoolean("capturePending"),
            "failure publication retires stale execution evidence without consulting the broken capture");
        SimpleAssert.that(
            failed.cells == sealed.cells && failed.materials == sealed.materials
                && failed.reusesControllerGeometry(sealed),
            "failure metadata retains the same renderer geometry and material preparation");
        SimpleAssert.that(
            sealed.data.getBoolean("nativeTargetReady") && sealed.data.getBoolean("nativeExecutionSupported"),
            "retiring a failed presentation does not mutate the previous immutable publication");
        var rejected = (NBTTagCompound) publishedSettings.copy();
        rejected.setBoolean("presetActive", true);
        var recovered = HologramScreen.recoverableNativeBuildSettings(sealed, rejected);
        SimpleAssert.eq(publishedSettings, recovered, "a rejected replan recovers only the accepted target input");
        SimpleAssert.eq(
            null,
            HologramScreen.recoverableNativeBuildSettings(sealed, recovered),
            "failure of the restored target does not schedule another retry");
        SimpleAssert.eq(
            null,
            HologramScreen.recoverableNativeBuildSettings(failed, rejected),
            "an unsealed preview is not a recoverable target");
        NBTTagCompound requestedSettings = (NBTTagCompound) publishedSettings.copy();
        requestedSettings.getCompoundTag("channels")
            .setInteger("ore_center_sectors", 5);
        SimpleAssert.that(
            HologramScreen.requiresControllerCapture(published, requestedSettings, publishedSettings, true),
            "a changed sector requires a complete new target");
        NBTTagCompound failedState = new NBTTagCompound();
        failedState.setBoolean("nativeTargetReady", false);
        HologramState retained = published.withMetadata(failedState);
        SimpleAssert.that(
            retained.cells == published.cells && HologramScreen.targetSettings(retained)
                .equals(publishedSettings),
            "failure retains the exact published geometry together with its original sector parameters");
        SimpleAssert.that(
            HologramScreen.requiresControllerCapture(retained, publishedSettings, publishedSettings, false),
            "an explicit retry with the same value still regenerates a failed target");
        var demolitionState = new HologramNativeControllerState();
        demolitionState.targetFailed("failed new target");
        demolitionState.observe(
            new com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation(
                1,
                0,
                0,
                0,
                com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage.UNFORMED,
                demolitionState.targetRevision(),
                ""));
        NBTTagCompound unsupportedTarget = new NBTTagCompound();
        unsupportedTarget.setBoolean("nativeExecutionSupported", false);
        SimpleAssert.that(
            !HologramScreen
                .nativeTargetBlocker(
                    demolitionState,
                    unsupportedTarget,
                    com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.DEMOLISH)
                .isEmpty(),
            "unformed structures and incomplete scopes cannot authorize demolition");
        SimpleAssert.that(
            !HologramScreen
                .nativeTargetBlocker(
                    demolitionState,
                    unsupportedTarget,
                    com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.BUILD)
                .isEmpty(),
            "unsupported target materials still block material placement actions");
        update.setString("generation", "read-2");
        SimpleAssert.that(
            !earlyMetadata.withMetadata(update)
                .reusesControllerGeometry(earlyMetadata),
            "a new capture generation is never allowed to reuse the old frame");

        options.setString("role", "interface");
        SimpleAssert.that(
            "interface".equals(new HologramState.Cell(early.cells.get(0), options).role)
                && "block".equals(early.cells.get(0).role),
            "an option may describe a role without changing the world preview");
    }

    private static void wholeNativeConstructionWhileDetailsPending(HologramControllerTarget.Cell cell) {
        NBTTagCompound target = new NBTTagCompound();
        target.setString("session", "whole-native-before-details");
        target.setString("generation", "target-1");
        target.setBoolean("target", true);
        target.setBoolean("supported", true);
        target.setBoolean("localStandardController", true);
        target.setBoolean("capturePending", true);
        target.setLong("nativeTargetRevision", 1);
        var counts = new com.miaokatze.gtmb.hologram.HologramControllerMaterialCounts.Builder();
        counts.add(cell, 0, 0, 0);
        var preparation = new HologramState.Preparation(
            new HologramControllerTarget.Projection(target, java.util.Collections.singletonList(cell), counts.seal()));
        SimpleAssert.that(preparation.step(32, Long.MAX_VALUE), "native target and ledger are published together");
        NBTTagCompound published = new NBTTagCompound();
        published.setBoolean("nativeTargetReady", true);
        HologramState ready = HologramFinalizedMaterialReviewChecks.withMaterials(
            preparation.result()
                .withMetadata(published));
        NBTTagCompound settings = new NBTTagCompound();
        settings.setInteger("scope", 0);
        SimpleAssert.that(
            HologramPlacementConfirmation.localStructureReviewBlocker(ready)
                .isEmpty()
                && HologramPlacementConfirmation.localStructureReviewBlocker(ready, settings, true)
                    .isEmpty(),
            "a complete native target can be reviewed independently of candidate-browser enrichment");
        SimpleAssert.that(
            !HologramPlacementConfirmation.localStructureReviewBlocker(new HologramState(target))
                .isEmpty(),
            "a controller header without the published target cannot claim material readiness");
        var liveReview = new HologramLocalMaterialReview(ready, settings);
        liveReview.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        SimpleAssert.that(
            liveReview.ready() && liveReview.current(ready, 0)
                && liveReview.hatchDelta.unknown == 1
                && liveReview.hatchDelta.theory.getInteger("unaccounted") == 1,
            "formal review can open before candidate details while unread world observations remain explicitly unaccounted");
        NBTTagCompound details = new NBTTagCompound();
        details.setBoolean("capturePending", false);
        details.setBoolean("projectionDataComplete", true);
        HologramState enriched = ready.withMetadata(details);
        SimpleAssert.that(
            liveReview.current(enriched, 0) && liveReview.current(enriched, 7),
            "candidate and visual-layer changes preserve the same complete target review");
        NBTTagCompound nextTarget = new NBTTagCompound();
        nextTarget.setLong("nativeTargetRevision", 2);
        nextTarget.setBoolean("nativeTargetReady", false);
        SimpleAssert.that(
            !liveReview.current(enriched.withMetadata(nextTarget), 0),
            "a new target revision retires the old confirmation even before new cells arrive");
        NBTTagCompound closed = new NBTTagCompound();
        closed.setBoolean("targetClosed", true);
        SimpleAssert.that(
            !liveReview.current(enriched.withMetadata(closed), 0),
            "a closed controller cannot retain a live material confirmation");
    }

    private static void independentSelectedRow(HologramState early, NBTTagCompound selected) {
        HologramState.Cell known = new HologramState.Cell(early.cells.get(0), selected);
        NBTTagCompound request = new NBTTagCompound();
        request.setInteger("selected", 0);
        request.setInteger("choiceindex", 0);
        try {
            NBTTagCompound row = HologramLocalControllerEdits.selectedRow(known, known, "pin", request);
            HologramState edited = HologramLocalControllerEdits.applySelectedRows(early, list(row), 1);
            SimpleAssert.that(
                edited.data.getBoolean("capturePending") && edited.cells.get(0).wantId.equals("minecraft:dirt")
                    && early.cells.get(0).wantId.equals("minecraft:stone")
                    && "manual".equals(edited.cells.get(0).pinScope),
                "a real local pin renders as a sparse patch without unlocking whole capture or mutating its baseline");
            request.setInteger("selected", 1);
            try {
                HologramLocalControllerEdits.selectedRow(known, known, "pin", request);
                throw new AssertionError("stale position accepted");
            } catch (java.io.IOException expected) {}
            request.setInteger("selected", 0);
            request.removeTag("choiceindex");
            try {
                HologramLocalControllerEdits.selectedRow(known, known, "pin", request);
                throw new AssertionError("omitted candidate became default index zero");
            } catch (java.io.IOException expected) {}
            SimpleAssert.that(
                !HologramLocalControllerEdits.selectedOnly("customPin")
                    && !HologramLocalControllerEdits.selectedOnly("hatchPreset"),
                "no off-scope early mutation");
        } catch (java.io.IOException failure) {
            throw new AssertionError("independent native selection", failure);
        }
        NBTTagCompound input = new NBTTagCompound();
        input.setInteger("mode", 1);
        input.setBoolean("materialMe", true);
        input.setBoolean("presetActive", true);
        input.setBoolean("capturePending", false);
        NBTTagCompound prefs = HologramScreen.localControllerPreferences(input);
        SimpleAssert.that(
            prefs.getInteger("mode") == 1 && prefs.getBoolean("materialMe")
                && !prefs.hasKey("presetActive")
                && !prefs.hasKey("capturePending"),
            "controls carry only local preferences and cannot force readiness or claim quota");
    }

    public static void hatchFacings() {
        Block priorMachines = GregTechAPI.sBlockMachines;
        Block machines = new Block(net.minecraft.block.material.Material.iron) {};
        Block.blockRegistry.addObject(4090, "gtmb:local_hatch_facing_machines", machines);
        Item.itemRegistry.addObject(4090, "gtmb:local_hatch_facing_machines", new ItemMachines(machines));
        GregTechAPI.sBlockMachines = machines;
        try {
            ItemStack hatch = new ItemStack(machines, 1, 101);
            NBTTagCompound sidePayload = new NBTTagCompound();
            sidePayload.setString("variant", "a");
            hatch.setTagCompound(sidePayload);
            ItemStack other = hatch.copy();
            other.getTagCompound()
                .setString("variant", "b");
            var block = new HologramControllerTarget.Cell(
                16,
                64,
                0,
                0,
                0,
                0,
                "minecraft:air",
                "minecraft:stone",
                0,
                0,
                Blocks.air,
                Blocks.stone,
                null,
                new ItemStack(Blocks.stone),
                null,
                null,
                false,
                false,
                false,
                "missing",
                "block",
                "",
                "block",
                "",
                -1,
                -1,
                null,
                null,
                -1,
                true,
                HologramControllerTarget.TargetKind.MATERIAL);
            NBTTagCompound header = new NBTTagCompound();
            header.setString("session", "local-facing");
            header.setString("generation", "read-1");
            header.setBoolean("localStandardController", true);
            header.setBoolean("capturePending", true);
            var target = new HologramState.Preparation(
                new HologramControllerTarget.Projection(header, java.util.Collections.singletonList(block)));
            SimpleAssert.that(target.step(4, Long.MAX_VALUE), "typed target prepared");
            HologramState early = target.result();

            NBTTagCompound details = (NBTTagCompound) header.copy();
            details.setBoolean("capturePending", false);
            details.setBoolean("projectionDataComplete", true);
            NBTTagCompound options = new NBTTagCompound();
            NBTTagList candidates = list(hatch.writeToNBT(new NBTTagCompound()));
            candidates.appendTag(other.writeToNBT(new NBTTagCompound()));
            options.setTag("candidates", candidates);
            options.setIntArray("candidateTiers", new int[] { 1, 2 });
            options.setByteArray("candidateFacingMasks", new byte[] { 1 << 2 | 1 << 5, 1 << 4 });
            details.setTag("cells", list(options));
            HologramState baseline = fixtureOptionRow(early, options);

            HologramState pinned = edit(baseline, baseline, "pin", "choice", 0);
            SimpleAssert.that(
                Arrays.equals(
                    new int[] { 2, 5 },
                    pinned.cells.get(0)
                        .tag()
                        .getIntArray("hatchFacings")),
                "manual pin sees only the selected exact candidate's facing proof");
            HologramState turned = edit(pinned, baseline, "hatchFacing", "facing", 5);
            NBTTagCompound turnedRow = turned.cells.get(0)
                .tag();
            SimpleAssert.that(
                turnedRow.getBoolean("hasFacingPin") && turned.cells.get(0).targetFacing == 5
                    && turnedRow.getCompoundTag("targetDisplay")
                        .getInteger("facing") == 5,
                "explicit face updates both construction intent and display, and enables Restore Facing");
            try {
                edit(pinned, baseline, "hatchFacing", "facing", 4);
                throw new AssertionError("A face proved only for another candidate was accepted");
            } catch (IOException expected) {}

            HologramState reset = edit(turned, baseline, "hatchFacing", "facing", -1);
            SimpleAssert.that(
                reset.cells.get(0).targetFacing == -1 && !reset.cells.get(0)
                    .tag()
                    .getBoolean("hasFacingPin"),
                "restoring facing leaves an alternate candidate on its native auto default");
            HologramState changed = edit(turned, baseline, "pin", "choice", 1);
            NBTTagCompound changedRow = changed.cells.get(0)
                .tag();
            SimpleAssert.that(
                Arrays.equals(new int[] { 4 }, changedRow.getIntArray("hatchFacings"))
                    && !changedRow.getBoolean("hasFacingPin")
                    && changed.cells.get(0).targetFacing == -1,
                "same GT ID but different exact NBT replaces the proof and clears the old override");

            ItemStack unknown = hatch.copy();
            unknown.getTagCompound()
                .setString("variant", "not-in-list");
            NBTTagCompound sample = new NBTTagCompound();
            sample.setInteger("selected", 0);
            sample.setTag("expectedSample", unknown.writeToNBT(new NBTTagCompound()));
            HologramState custom = edit(turned, baseline, "customPin", sample);
            SimpleAssert.eq(
                0,
                custom.cells.get(0)
                    .tag()
                    .getIntArray("hatchFacings").length,
                "a custom sample without exact proof cannot inherit facing choices");
            NBTTagCompound supplementalDetails = (NBTTagCompound) details.copy();
            NBTTagCompound supplementalOptions = supplementalDetails.getTagList("cells", 10)
                .getCompoundTagAt(0);
            supplementalOptions.setInteger("nativeCandidateCount", 1);
            HologramState separated = fixtureOptionRow(early, supplementalOptions);
            SimpleAssert.that(
                separated.cells.get(0)
                    .tag()
                    .getInteger("nativeCandidateCount") == 1,
                "the native prefix is retained on requested candidate data");
            HologramState manual = edit(separated, separated, "pin", "choice", 1);
            SimpleAssert.that(
                manual.cells.get(0).chosenChoice == 1 && Arrays.equals(
                    new int[] { 4 },
                    manual.cells.get(0)
                        .tag()
                        .getIntArray("hatchFacings")),
                "the supplementary offer can still be pinned manually with exact facing proof");
            SimpleAssert.that(
                !HologramLocalControllerEdits.handles("hatchPreset")
                    && !HologramLocalControllerEdits.handles("clearHatchPreset"),
                "the native preset no longer uses the deprecated row-by-row operation");
            HologramState original = edit(turned, baseline, "restoreCell", "selected", 0);
            SimpleAssert.that(
                original.cells.get(0).targetStack.getItem() == Item.getItemFromBlock(Blocks.stone)
                    && !original.cells.get(0)
                        .tag()
                        .getBoolean("hasFacingPin"),
                "restore default restores the original target and clears the hatch override");
            nativeFacingChoices(machines, turnedRow);
            localSamplesAndFullTargetReview(machines);
        } catch (IOException failure) {
            throw new AssertionError("local controller hatch facing edits", failure);
        } finally {
            GregTechAPI.sBlockMachines = priorMachines;
        }
    }

    private static void nativeFacingChoices(Block machines, NBTTagCompound template) throws IOException {
        NBTTagCompound row = (NBTTagCompound) template.copy();
        row.setTag("targetStack", new ItemStack(machines, 1, 101).writeToNBT(new NBTTagCompound()));
        row.setIntArray("hatchFacings", new int[] { 2, 5 });
        NBTTagCompound display = row.getCompoundTag("targetDisplay");
        display.setInteger("casingTexture", 73);
        display.setString("channelPayload", "retained");
        row.setTag("targetDisplay", display);
        HologramState.Cell turned = new HologramState.Cell(0, row);
        NBTTagCompound choice = HologramLocalControllerEdits.nativeChoice(turned);
        SimpleAssert.that(
            choice.getInteger("id") == 101 && choice.getInteger("facing") == 5,
            "the existing native choice carries the selected model and explicit legal facing");

        var kept = new NBTTagCompound();
        kept.setBoolean("presetActive", true);
        kept.setInteger("hatchTier", 1);
        kept.setTag("nativeHatchChoices", list((NBTTagCompound) choice.copy()));
        HologramLocalControllerEdits.clearNativePreset(kept);
        SimpleAssert.eq(
            choice,
            kept.getTagList("nativeHatchChoices", 10)
                .getCompoundTagAt(0),
            "clear preset preserves the manual hatch and facing");
        SimpleAssert.that(
            !kept.getBoolean("presetActive") && kept.getInteger("hatchTier") == -1,
            "clearing a preset returns to the explicit unselected state");

        NBTTagCompound replayed = (NBTTagCompound) row.copy();
        replayed.removeTag("hatchFacing");
        replayed.removeTag("hasFacingPin");
        NBTTagCompound intent = HologramLocalControllerEdits
            .nativeFacingRow(new HologramState.Cell(0, replayed), list(choice));
        SimpleAssert.that(
            intent.getInteger("hatchFacing") == 5 && intent.getBoolean("hasFacingPin")
                && intent.getCompoundTag("targetDisplay")
                    .equals(display),
            "replayed native geometry retains restore intent without replacing casing or display NBT");
        NBTTagCompound request = new NBTTagCompound();
        request.setInteger("selected", 0);
        request.setInteger("facing", -1);
        HologramState.Cell selected = new HologramState.Cell(0, intent);
        NBTTagCompound restored = HologramLocalControllerEdits.selectedRow(selected, selected, "hatchFacing", request);
        NBTTagCompound restoredChoice = HologramLocalControllerEdits.nativeChoice(new HologramState.Cell(0, restored));
        SimpleAssert.that(
            restoredChoice.getInteger("id") == 101 && restoredChoice.getInteger("facing") == -1
                && !restored.getBoolean("hasFacingPin"),
            "restore submits the same native model with no direction override");

        NBTTagCompound changedModel = (NBTTagCompound) replayed.copy();
        changedModel.setTag("targetStack", new ItemStack(machines, 1, 102).writeToNBT(new NBTTagCompound()));
        NBTTagCompound changedIntent = HologramLocalControllerEdits
            .nativeFacingRow(new HologramState.Cell(0, changedModel), list(choice));
        SimpleAssert.that(
            changedIntent.getInteger("hatchFacing") == -1 && !changedIntent.getBoolean("hasFacingPin"),
            "changing the native model cannot inherit the previous model's facing pin");
        NBTTagCompound wrongPosition = (NBTTagCompound) choice.copy();
        wrongPosition.setInteger("x", choice.getInteger("x") + 1);
        SimpleAssert.that(
            !HologramLocalControllerEdits.nativeFacingRow(turned, list(wrongPosition))
                .getBoolean("hasFacingPin"),
            "direction intent is attached only to its selected native coordinate");
    }

    /** Local documents retain exact samples; native confirmation reviews the complete revisioned target. */
    private static void localSamplesAndFullTargetReview(Block machines) throws IOException {
        IMetaTileEntity[] prototypes = GregTechAPI.METATILEENTITIES;
        int id = Math.min(prototypes.length - 1, Short.MAX_VALUE);
        while (id > 1 && (prototypes[id] != null || prototypes[id - 1] != null)) id--;
        SimpleAssert.that(id > 1, "two free registered GT prototype slots for native review regression");
        final int machineId = id, hatchId = id - 1;
        // A real registry entry on an ItemMachines backpack stack, but not a production controller class:
        // loading the live EBF here would bind its static StructureLib casing definition before GT5U is bootstrapped.
        prototypes[machineId] = (IMetaTileEntity) Proxy.newProxyInstance(
            IMetaTileEntity.class.getClassLoader(),
            new Class<?>[] { IMetaTileEntity.class },
            (fixture, method, args) -> {
                throw new AssertionError("Local sample only needs prototype identity: " + method.getName());
            });
        try {
            prototypes[hatchId] = new MTEHatchOutput("gtmb_test_legacy_backpack_hatch", 1, new String[0], null);
            ItemStack existingMachine = new ItemStack(machines, 2, machineId);
            NBTTagCompound retained = new NBTTagCompound();
            retained.setByte("mColor", (byte) 4);
            existingMachine.setTagCompound(retained);
            ItemStack hatch = new ItemStack(machines, 3, hatchId);
            ItemStack coloredHatch = hatch.copy();
            coloredHatch.setTagCompound((NBTTagCompound) retained.copy());
            ItemStack[] backpack = { existingMachine, hatch, coloredHatch };
            NBTTagCompound header = new NBTTagCompound();
            header.setString("session", "local-backpack-review");
            header.setString("generation", "review-1");
            header.setBoolean("localStandardController", true);
            header.setBoolean("projectionDataComplete", true);
            header.setBoolean("supported", true);
            NBTTagList rows = new NBTTagList();
            for (int i = 0; i < 2; i++) {
                NBTTagCompound row = new NBTTagCompound();
                row.setInteger("x", 16 + i);
                row.setInteger("y", 64);
                row.setInteger("dx", i + 1);
                row.setString("id", "minecraft:air");
                row.setString("wantId", "minecraft:stone");
                row.setString("family", "review-fixture");
                row.setBoolean("inScope", true);
                row.setTag("targetStack", new ItemStack(Blocks.stone).writeToNBT(new NBTTagCompound()));
                rows.appendTag(row);
            }
            header.setTag("cells", rows);
            HologramState baseline = new HologramState(header);
            HologramState pinnedMachine = drag(baseline, baseline, backpack, 0, 0);
            HologramState mixed = drag(pinnedMachine, baseline, backpack, 1, 1);
            HologramState.Cell first = mixed.cells.get(0), second = mixed.cells.get(1);
            SimpleAssert.that(
                first.x == 16 && first.targetStack.getItemDamage() == machineId
                    && retained.equals(first.targetStack.getTagCompound())
                    && second.x == 17
                    && second.targetStack.getItemDamage() == hatchId
                    && !second.targetStack.hasTagCompound(),
                "local document edits preserve exact samples and independent coordinates without granting construction authority");
            HologramState tagged = drag(baseline, baseline, backpack, 2, 0);
            SimpleAssert.eq(
                retained,
                tagged.cells.get(0).targetStack.getTagCompound(),
                "the local document never strips a tagged hatch into a different material identity");
            nativeSelectionChoices(header, hatch);
            wholeNativeTargetContract(header);
        } finally {
            prototypes[machineId] = null;
            prototypes[hatchId] = null;
        }
    }

    private static void nativeSelectionChoices(NBTTagCompound header, ItemStack hatch) throws IOException {
        NBTTagCompound source = (NBTTagCompound) header.copy();
        NBTTagList rows = source.getTagList("cells", 10);
        NBTTagCompound casing = new ItemStack(Blocks.stone).writeToNBT(new NBTTagCompound());
        NBTTagCompound hatchSample = hatch.writeToNBT(new NBTTagCompound());
        NBTTagList first = list(hatchSample);
        first.appendTag(casing);
        NBTTagList second = list(casing);
        second.appendTag(hatchSample);
        rows.getCompoundTagAt(0)
            .setTag("candidates", first);
        rows.getCompoundTagAt(1)
            .setTag("candidates", second);
        rows.getCompoundTagAt(0)
            .setByteArray("candidateFacingMasks", new byte[] { 4, 0 });
        rows.getCompoundTagAt(1)
            .setByteArray("candidateFacingMasks", new byte[] { 0, 8 });
        HologramState nativeTarget = new HologramState(source);
        NBTTagCompound request = new NBTTagCompound();
        request.setInteger("selected", 0);
        request.setIntArray("selectedIndices", new int[] { 0, 1 });
        request.setInteger("choiceindex", 0);
        request.setTag("expectedSample", hatchSample);
        HologramHatchBatchRegression.run(source, request, hatch);
        List<HologramState.Cell> changed = new ArrayList<>();
        changed.addAll(
            HologramLocalControllerEdits.editedCells(
                nativeTarget,
                nativeTarget,
                "pin",
                request,
                c -> c,
                (c, model) -> HologramPreviewHatchFacings.forCandidate(c.tag(), model)));
        SimpleAssert.that(
            changed.size() == 2 && changed.get(0).chosenChoice == 0
                && changed.get(1).chosenChoice == 1
                && HologramLocalControllerEdits.matchesCandidate(changed.get(1).targetStack, hatch),
            "the same selected model matches each native row's own candidate index");

        NBTTagCompound settings = new NBTTagCompound();
        HologramLocalControllerEdits.mergeNativeChoices(settings, changed, false);
        SimpleAssert.eq(
            2,
            settings.getTagList("nativeHatchChoices", 10)
                .tagCount(),
            "both hatch offsets are recorded");
        HologramLocalControllerEdits
            .mergeNativeChoices(settings, Collections.singletonList(nativeTarget.cells.get(0)), false);
        NBTTagList materials = settings.getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10);
        SimpleAssert.that(
            settings.getTagList("nativeHatchChoices", 10)
                .tagCount() == 1 && materials.tagCount() == 1
                && materials.getCompoundTagAt(0)
                    .getInteger("x") == 1
                && materials.getCompoundTagAt(0)
                    .getString("item")
                    .equals("minecraft:stone"),
            "a casing choice supersedes a hatch at one offset and leaves the other hatch intact");
        HologramLocalControllerEdits.mergeNativeChoices(settings, changed, true);
        SimpleAssert.that(
            !settings.hasKey("nativeHatchChoices") && !settings.hasKey(HologramStockNativeWire.REPLACEMENT_CHOICES),
            "resetting the selection clears both kinds of choice");

        HologramLocalControllerEdits.mergeNativeChoices(settings, changed, false);
        settings.setBoolean("presetActive", true);
        HologramLocalControllerEdits.mergeNativeChoices(
            settings,
            Collections.singletonList(changed.get(0)),
            true,
            offset -> new ItemStack(Blocks.stone));
        var retainedShells = settings.getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10)
            .copy();
        SimpleAssert.eq(
            1,
            settings.getTagList("nativeHatchChoices", 10)
                .tagCount(),
            "restoring a selected casing removes that hatch and preserves another hand-picked hatch");
        SimpleAssert.eq(
            1,
            settings.getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10)
                .tagCount(),
            "restoring the native casing reserves the selected position while a preset is active");
        NBTTagCompound required = (NBTTagCompound) settings.getTagList("nativeHatchChoices", 10)
            .getCompoundTagAt(0)
            .copy();
        NBTTagCompound optional = (NBTTagCompound) required.copy();
        optional.setInteger("x", 3);
        settings.getTagList("nativeHatchChoices", 10)
            .appendTag(optional);
        SimpleAssert.that(
            HologramLocalControllerEdits.clearOptionalNativeHatches(settings, offset -> offset.x() == 3),
            "whole reset drops an optional manual hatch even with the preset active");
        SimpleAssert.that(
            !settings.getBoolean("presetActive") && !settings.hasKey("hatchProfile"),
            "whole reset retires automatic allocation");
        SimpleAssert.eq(
            1,
            settings.getTagList("nativeHatchChoices", 10)
                .tagCount(),
            "whole reset preserves the mandatory manual choice");
        SimpleAssert.eq(
            required,
            settings.getTagList("nativeHatchChoices", 10)
                .getCompoundTagAt(0),
            "whole reset preserves the mandatory model and facing");
        SimpleAssert.eq(
            retainedShells,
            settings.getTag(HologramStockNativeWire.REPLACEMENT_CHOICES),
            "whole reset preserves explicit materials");

        rows.getCompoundTagAt(1)
            .setTag("candidates", list(casing));
        HologramState incompatible = new HologramState(source);
        changed.clear();
        try {
            changed.addAll(
                HologramLocalControllerEdits.editedCells(
                    incompatible,
                    incompatible,
                    "pin",
                    request,
                    c -> c,
                    (c, model) -> HologramPreviewHatchFacings.forCandidate(c.tag(), model)));
            throw new AssertionError("A target missing from one selected position was accepted");
        } catch (IOException expected) {
            SimpleAssert.that(changed.isEmpty(), "one incompatible cell cancels the entire native selection edit");
        }
    }

    private static HologramState drag(HologramState state, HologramState baseline, ItemStack[] backpack, int slot,
        int row) throws IOException {
        NBTTagCompound request = new NBTTagCompound();
        request.setInteger("selected", row);
        request.setInteger("inventorySlot", slot);
        request.setTag("expectedSample", backpack[slot].writeToNBT(new NBTTagCompound()));
        return edit(state, baseline, "customPin", request);
    }

    private static void wholeNativeTargetContract(NBTTagCompound original) {
        NBTTagCompound input = (NBTTagCompound) original.copy();
        input.setLong("nativeTargetRevision", 7);
        input.setBoolean("nativeTargetReady", true);
        input.setInteger("nativeAction", com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.BUILD.uiIndex());
        input.setInteger("main", 3);
        NBTTagCompound channels = new NBTTagCompound();
        channels.setInteger("width", 9);
        input.setTag("channels", channels);
        NBTTagCompound existing = input.getTagList("cells", 10)
            .getCompoundTagAt(0);
        existing.setString("id", "minecraft:stone");
        existing.setTag("actualStack", new ItemStack(Blocks.stone).writeToNBT(new NBTTagCompound()));
        HologramState source = HologramFinalizedMaterialReviewChecks.withMaterials(new HologramState(input));
        HologramUiModules ui = new HologramUiModules(null);
        try {
            var field = HologramUiSession.class.getDeclaredField("state");
            field.setAccessible(true);
            field.set(ui.session, source);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("detached native configuration fixture", failure);
        }
        ui.preview.selected = 1;
        ui.preview.selection()
            .click(1, false);
        NBTTagCompound full = ui.config.configuration();
        SimpleAssert.that(
            full.getInteger("scope") == 0 && full.getInteger("selected") == -1
                && full.getIntArray("selectedIndices").length == 0
                && full.getString("structureId")
                    .isEmpty(),
            "native execution always reviews the full target rather than a selected hatch or family");
        SimpleAssert.that(
            ui.preview.selected == 1 && ui.preview.selection()
                .size() == 1,
            "full-target execution leaves the user's visual selection intact");
        SimpleAssert.that(
            full.getInteger("main") == 3 && full.getCompoundTag("channels")
                .getInteger("width") == 9,
            "main and auxiliary channels coexist in every native action");
        full.getCompoundTag("channels")
            .setInteger("width", 11);
        SimpleAssert.eq(
            9,
            source.data.getCompoundTag("channels")
                .getInteger("width"),
            "confirmation settings do not mutate the published target configuration");
        full.getCompoundTag("channels")
            .setInteger("width", 9);
        HologramLocalMaterialReview review = new HologramLocalMaterialReview(source, full, ui.preview.selection());
        review.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        SimpleAssert.that(
            review.ready() && review.hatchDelta != null
                && review.hatchDelta.exchanges == 1
                && review.hatchDelta.unchanged == 1,
            "build estimates include the missing unselected cell and leave the same installed material unchanged");
        SimpleAssert.eq(
            1L,
            review.hatchDelta.theory.getTagList("rows", 10)
                .getCompoundTagAt(0)
                .getLong("required"),
            "matching installed material is excluded from the replacement-material estimate");
        NBTTagCompound conflict = (NBTTagCompound) input.copy();
        conflict.getTagList("cells", 10)
            .getCompoundTagAt(0)
            .setTag("actualStack", new ItemStack(Blocks.dirt).writeToNBT(new NBTTagCompound()));
        HologramNativeTargetReview conflictingBuild = new HologramNativeTargetReview(
            HologramFinalizedMaterialReviewChecks.withMaterials(new HologramState(conflict)));
        SimpleAssert.that(
            conflictingBuild.conflicts == 1 && conflictingBuild.exchanges == 2
                && conflictingBuild.blocker.isEmpty()
                && conflictingBuild.removals == 0
                && conflictingBuild.turns == 0,
            "build conflicts pass to the separate server confirmation without assuming recovery or demolition");
        for (int row = 0; row < conflictingBuild.theory.getTagList("rows", 10)
            .tagCount(); row++)
            SimpleAssert.that(
                !conflictingBuild.theory.getTagList("rows", 10)
                    .getCompoundTagAt(row)
                    .getString("hatchChange")
                    .contains("待现场核验回收"),
                "build never advertises recovered materials");
        NBTTagCompound demolition = new NBTTagCompound();
        demolition.setInteger(
            "nativeAction",
            com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.DEMOLISH.uiIndex());
        demolition.setBoolean("nativeTargetReady", true);
        demolition.setString("nativeStage", "FORMED");
        HologramState observed = HologramFinalizedMaterialReviewChecks.withMaterials(source.withMetadata(demolition));
        var removal = new HologramNativeTargetReview(observed);
        SimpleAssert.that(
            !removal.ready(),
            "formed demolition uses its dedicated scope confirmation instead of a material estimate");
    }

    private static HologramState edit(HologramState state, HologramState baseline, String op, NBTTagCompound request)
        throws IOException {
        var changed = HologramLocalControllerEdits.editedCells(
            state,
            baseline,
            op,
            request,
            c -> c,
            (c, model) -> HologramPreviewHatchFacings.forCandidate(c.tag(), model));
        var rows = new NBTTagList();
        for (var cell : changed) rows.appendTag(cell.tag());
        return HologramLocalControllerEdits.applySelectedRows(state, rows, state.data.getLong("planRevision") + 1);
    }

    private static HologramState edit(HologramState state, HologramState baseline, String op, String key, int value)
        throws IOException {
        NBTTagCompound request = new NBTTagCompound();
        request.setInteger("selected", 0);
        request.setInteger(key, value);
        return edit(state, baseline, op, request);
    }

    /** Materializes only the one exact option used by this fixture, never a global detail stage. */
    private static HologramState fixtureOptionRow(HologramState geometry, NBTTagCompound options) {
        NBTTagCompound state = (NBTTagCompound) geometry.data.copy();
        state.setBoolean("capturePending", false);
        state.setBoolean("projectionDataComplete", true);
        state.setTag("cells", list(new HologramState.Cell(geometry.cells.get(0), options).tag()));
        return new HologramState(state);
    }

    private static void initialTargetConfiguration() {
        var preferences = new NBTTagCompound();
        preferences.setInteger("main", 1);
        preferences.setBoolean("materialMe", true);
        preferences.setInteger("scope", 2);
        preferences.setBoolean("presetActive", true);
        var requestedChannels = new NBTTagCompound();
        requestedChannels.setInteger("selected", 3);
        preferences.setTag("channels", requestedChannels);
        var formation = new NBTTagCompound();
        formation.setInteger("main", 4);
        var cachedChannels = new NBTTagCompound();
        cachedChannels.setInteger("ore_center_sectors", 6);
        formation.setTag("channels", cachedChannels);
        var hatch = new NBTTagCompound();
        hatch.setInteger("id", 42);
        formation.setTag("nativeHatchChoices", list(hatch));
        SimpleAssert.eq(
            1,
            HologramScreen.initialTargetConfiguration(preferences, formation)
                .getInteger("main"),
            "a value without exact cached formation proof does not override preferences");
        formation.setBoolean("cachedFormationParameters", true);
        var result = HologramScreen.initialTargetConfiguration(preferences, formation);
        SimpleAssert.eq(4, result.getInteger("main"), "a cached native tier initializes the target main value");
        var targetChannels = result.getCompoundTag("channels");
        SimpleAssert
            .eq(6, targetChannels.getInteger("ore_center_sectors"), "cached sectors initialize the target shape");
        SimpleAssert.that(
            !targetChannels.hasKey("selected") && !result.getBoolean("presetActive"),
            "the installed model starts from the complete native signal and excludes tool presets");
        SimpleAssert.eq(
            0,
            result.getTagList("nativeHatchChoices", 10)
                .tagCount(),
            "formation proof carries scalars only");
        SimpleAssert.that(result.getBoolean("materialMe"), "material preferences survive target initialization");
        SimpleAssert.eq(2, result.getInteger("scope"), "target defaults leave editing preferences intact");
        targetChannels.setInteger("ore_center_sectors", 2);
        SimpleAssert.eq(6, cachedChannels.getInteger("ore_center_sectors"), "player edits cannot change native cache");
        SimpleAssert.eq(1, preferences.getInteger("main"), "initial target creation keeps preferences immutable");

        var localOnly = (NBTTagCompound) result.copy();
        localOnly.setInteger("scope", 0);
        localOnly.setBoolean("materialMe", false);
        SimpleAssert.that(
            HologramScreen.sameControllerTargetInput(localOnly, result),
            "changing preferences has no effect on an ongoing target capture");
        localOnly.getCompoundTag("channels")
            .setInteger("ore_center_sectors", 4);
        SimpleAssert.that(
            !HologramScreen.sameControllerTargetInput(localOnly, result),
            "a changed structural signal invalidates the pending draft target");
    }

    private static void observedFormationGeometry() {
        var preferences = new NBTTagCompound();
        preferences.setInteger("main", 1);
        var toolChannels = new NBTTagCompound();
        toolChannels.setInteger("ore_center_sectors", 1);
        preferences.setTag("channels", toolChannels);
        var formed = new NBTTagCompound();
        formed.setLong(HologramStockNativeWire.FORMATION_REVISION, 20);
        formed.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, true);
        formed.setInteger("main", 6);
        SimpleAssert
            .that(!HologramScreen.hasFormedGeometry(formed), "partial native signals do not select a footprint");
        var piece = new NBTTagCompound();
        piece.setString("name", "observed-piece");
        piece.setInteger("a", 3);
        piece.setInteger("b", 4);
        piece.setInteger("c", 5);
        formed.setTag(HologramStockNativeWire.FORMED_PIECES, list(piece));
        formed.setIntArray(HologramStockNativeWire.FORMED_HATCHES, new int[] { 1, 2, 3, 17, 4 });
        var installed = HologramScreen.initialTargetConfiguration(preferences, formed);
        SimpleAssert.that(HologramScreen.hasFormedGeometry(formed), "confirmed pieces allow an inexact read-only view");
        SimpleAssert.eq(6, installed.getInteger("main"), "piece rendering uses the native material signal");
        SimpleAssert.that(
            !installed.getCompoundTag("channels")
                .hasKey("ore_center_sectors") && !installed.hasKey(HologramStockNativeWire.FORMED_HATCHES),
            "unrepresentable geometry and hatch display proof stay separate from the editable configuration");

        var renewed = (NBTTagCompound) formed.copy();
        renewed.setLong(HologramStockNativeWire.FORMATION_REVISION, 21);
        SimpleAssert.that(
            HologramScreen.sameFormedGeometry(formed, renewed) && HologramScreen.formedRevisionChanged(formed, renewed),
            "a new proof invalidates confirmation while preserving equivalent model geometry");
        renewed.setIntArray(HologramStockNativeWire.FORMED_HATCHES, new int[] { 1, 2, 3, 17, 5 });
        SimpleAssert
            .that(!HologramScreen.sameFormedGeometry(formed, renewed), "a changed registered hatch must redraw");
        renewed.setIntArray(
            HologramStockNativeWire.FORMED_HATCHES,
            formed.getIntArray(HologramStockNativeWire.FORMED_HATCHES));
        renewed.getTagList(HologramStockNativeWire.FORMED_PIECES, 10)
            .getCompoundTagAt(0)
            .setInteger("a", 4);
        SimpleAssert.that(!HologramScreen.sameFormedGeometry(formed, renewed), "a changed piece offset must redraw");
    }

    private static void verifiedObservationGate() {
        var state = new HologramNativeControllerState();
        var pending = new HologramStockNativeWire.Confirmation(
            new HologramStockNativeWire.Key(java.util.UUID.randomUUID(), 7),
            0,
            java.util.UUID.randomUUID(),
            1,
            64,
            2,
            2,
            0,
            32,
            1,
            false,
            false,
            0,
            new HologramStockNativeWire.Projection(
                1000,
                HologramStockNativeWire.Operation.BUILD,
                Collections.emptyMap(),
                Collections.emptyList(),
                0,
                state.targetRevision()));
        var unknown = new HologramStockNativeWire.ServerObservation(
            1000,
            1,
            64,
            2,
            HologramStockNativeWire.Stage.UNKNOWN,
            state.targetRevision(),
            "Await native structure");
        SimpleAssert.that(
            HologramScreen.matchesObservation(pending, unknown) && state.observe(unknown)
                && !state.hasVerifiedStage()
                && !state.canPrepareBuild(),
            "an authoritative unknown result cannot initialize a default build model");
        var elsewhere = new HologramStockNativeWire.ServerObservation(
            1000,
            1,
            64,
            3,
            HologramStockNativeWire.Stage.UNFORMED,
            state.targetRevision(),
            "");
        SimpleAssert
            .that(!HologramScreen.matchesObservation(pending, elsewhere), "another anchor cannot resolve the request");
        var bare = new HologramStockNativeWire.ServerObservation(
            1000,
            1,
            64,
            2,
            HologramStockNativeWire.Stage.UNFORMED,
            state.targetRevision(),
            "");
        SimpleAssert.that(state.observe(bare) && state.canPrepareBuild(), "confirmed unformed still enters build");
        state.targetChanged();
        SimpleAssert.that(!state.observe(bare), "a retired target revision cannot publish a delayed observation");

        var observed = new NBTTagCompound();
        observed.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, true);
        observed.setLong(HologramStockNativeWire.FORMATION_REVISION, 42);
        var formed = new HologramStockNativeWire.ServerObservation(
            1000,
            1,
            64,
            2,
            HologramStockNativeWire.Stage.FORMED,
            state.targetRevision(),
            "",
            observed);
        SimpleAssert
            .that(state.observe(formed) && state.hasVerifiedStage(), "the actual formed footprint can be viewed");
        state.targetReady();
        SimpleAssert.that(
            !state.blocker(HologramStockNativeWire.Operation.REPLACE)
                .isEmpty() && state.select(HologramStockNativeWire.Operation.DEMOLISH)
                && state.select(HologramStockNativeWire.Operation.REPLACE),
            "read-only geometry blocks replacement submission and still permits returning from demolition");
        SimpleAssert.eq(
            42L,
            state.metadata()
                .getLong(HologramStockNativeWire.FORMATION_REVISION),
            "UI metadata carries the latest native proof independently from the target revision");
    }

    private static void replacementDraft() {
        var site = new NBTTagCompound();
        site.setInteger("main", 6);
        site.setBoolean("mainExplicit", true);
        var sourceChannels = new NBTTagCompound();
        sourceChannels.setInteger("ore_center_sectors", 6);
        site.setTag("channels", sourceChannels);
        var draft = (NBTTagCompound) site.copy();
        draft.setInteger("main", 5);
        draft.getCompoundTag("channels")
            .setInteger("height", 3);
        draft.getCompoundTag("channels")
            .setInteger("ore_center_sectors", 5);
        SimpleAssert
            .that(HologramScreen.replacementMainRequested(draft, site), "an explicit main edit prepares a replacement");
        HologramScreen.inheritReplacementChannel(draft, site, "ore_center_sectors");
        HologramScreen.inheritReplacementChannel(draft, site, "height");
        HologramScreen.inheritReplacementChannel(draft, site, "main");
        SimpleAssert.that(
            !HologramScreen.replacementMainRequested(draft, site) && draft.getInteger("main") == 6,
            "main inheritance restores the confirmed value and clears the explicit trigger");
        SimpleAssert.that(
            draft.getCompoundTag("channels")
                .equals(sourceChannels) && !sourceChannels.hasKey("height"),
            "known inheritance restores the site and unknown inheritance omits the trigger");
        var rawMain = new NBTTagCompound();
        rawMain.setString("id", "main");
        var option = new NBTTagCompound();
        option.setBoolean("present", true);
        option.setInteger("value", 6);
        rawMain.setTag("options", list(option));
        var caps = HologramScreen.replacementCapabilities(list(rawMain), sourceChannels, draft);
        var main = caps.getCompoundTagAt(0);
        var options = main.getTagList("options", 10);
        SimpleAssert.that(
            !main.getBoolean("explicit") && main.getInteger("current") == 6
                && options.tagCount() == 2
                && !options.getCompoundTagAt(0)
                    .getBoolean("present")
                && options.getCompoundTagAt(1)
                    .getBoolean("present"),
            "the real main capability offers inheritance before native explicit values");
        SimpleAssert.eq(
            1,
            rawMain.getTagList("options", 10)
                .tagCount(),
            "replacing does not mutate the native capability");
    }

    private static void replacementDifference() {
        var data = new NBTTagCompound();
        data.setString("session", "reshaped");
        data.setString("generation", "reshaped-generation");
        data.setBoolean("localStandardController", true);
        data.setString("nativeStage", "FORMED");
        data.setInteger("nativeAction", HologramStockNativeWire.Operation.REPLACE.uiIndex());
        data.setBoolean(HologramStockNativeWire.REPLACEMENT_FULL, true);
        data.setLong("nativeTargetRevision", 3);
        var counts = new NBTTagCompound();
        counts.setInteger("sourceCells", 4);
        counts.setInteger("targetCells", 3);
        counts.setInteger("added", 1);
        counts.setInteger("removed", 2);
        counts.setInteger("changed", 1);
        data.setTag(HologramStockNativeWire.REPLACEMENT_DIFF, counts);
        data.setTag(com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta.SNAPSHOT_KEY, new NBTTagCompound());
        var anchor = differenceRow(0, "minecraft:stone", "minecraft:stone", "");
        anchor.setBoolean("anchor", true);
        var rows = list(anchor);
        var old = differenceRow(1, "minecraft:stone", "minecraft:air", HologramStockNativeWire.REPLACEMENT_REMOVE);
        rows.appendTag(old);
        rows.appendTag(
            differenceRow(2, "minecraft:cobblestone", "minecraft:air", HologramStockNativeWire.REPLACEMENT_REMOVE));
        rows.appendTag(differenceRow(3, "minecraft:air", "minecraft:stone", HologramStockNativeWire.REPLACEMENT_ADD));
        rows.appendTag(
            differenceRow(4, "minecraft:stone", "minecraft:cobblestone", HologramStockNativeWire.REPLACEMENT_CHANGE));
        data.setTag("cells", rows);
        var target = new HologramState(data);
        var previousDraft = (NBTTagCompound) data.copy();
        previousDraft.removeTag(HologramStockNativeWire.REPLACEMENT_FULL);
        SimpleAssert.that(
            !HologramNativeDifference.sameTarget(target, new HologramState(previousDraft)),
            "an old drawing of the draft cannot authorize picking after its prepared snapshot arrives at the same revision");
        SimpleAssert.that(
            !HologramNativeDifference.sameTarget(target, new HologramState(data)),
            "matching revision and filter do not authorize a different installed coordinate list");
        var decorated = target.withMetadata(new NBTTagCompound());
        SimpleAssert.that(
            HologramNativeDifference.sameTarget(target, decorated)
                && target.controllerPresentationIdentity() == decorated.controllerPresentationIdentity(),
            "metadata refresh leaves the real presented geometry authorized");
        SimpleAssert.that(
            !HologramRenderer.replacementTargetPresented(target),
            "an installed snapshot cannot be confirmed before its model has been drawn");
        int[] expected = { 3, 2, 1, 1 };
        for (int filter = 0; filter < expected.length; filter++) {
            var selectedView = new NBTTagCompound();
            selectedView.setInteger(HologramNativeDifference.FILTER, filter);
            var filtered = target.withMetadata(selectedView);
            SimpleAssert.eq(
                expected[filter],
                HologramNativeDifference.viewportCount(filtered, 0),
                "viewport count for filter " + filter + " uses the sealed category without the locator anchor");
            SimpleAssert.eq(
                4,
                HologramNativeDifference.viewportCount(filtered, 1),
                "the current site count includes the controller independently of the target filter");
        }
        var geometry = new HologramRenderGeometry(target);
        var complete = new HologramBlockAccess(
            geometry,
            false,
            (i, x, y, z, cell) -> HologramNativeDifference.visible(0, cell, false));
        var removals = new HologramBlockAccess(
            geometry,
            false,
            (i, x, y, z, cell) -> HologramNativeDifference.visible(1, cell, false));
        SimpleAssert.that(
            HologramReplacementPreview.completeDifference(target) && target.cells.size() == 5,
            "full snapshot has one union row per position with matching material summary");
        SimpleAssert.that(
            complete.getBlock(1, 64, 0) == Blocks.air && removals.getBlock(1, 64, 0) == Blocks.stone
                && removals.getBlock(2, 64, 0) == Blocks.cobblestone
                && removals.getBlock(3, 64, 0) == Blocks.air
                && removals.getBlock(0, 64, 0) == Blocks.stone,
            "remove filter exposes the original solid blocks and anchor");
        SimpleAssert.that(
            HologramNativeDifference.visible(2, target.cells.get(3), false)
                && HologramNativeDifference.visible(3, target.cells.get(4), false)
                && !HologramInputContext.allowsWorldModel(target),
            "add and change are separate workbench-only views");
        SimpleAssert.that(
            !HologramSelection.sameType(target.cells.get(1), target.cells.get(2))
                && !HologramSelection.sameType(target.cells.get(1), target.cells.get(3)),
            "T compares visible old identities without grouping unrelated removal or target rows");
        var source = (NBTTagCompound) data.copy();
        var sourceRows = list(old);
        sourceRows.appendTag(anchor);
        source.setTag("cells", sourceRows);
        var sourceState = new HologramState(source);
        SimpleAssert.eq(0, target.matchingIndex(sourceState, 1), "selection remaps by the drawn coordinate");
        var selection = new NBTTagCompound();
        selection.setInteger("selected", 3);
        selection.setIntArray("selectedIndices", new int[] { 3, 1 });
        try {
            edit(target, sourceState, "restoreCell", selection);
            throw new AssertionError("A mixed staged edit changed a removed coordinate");
        } catch (IOException refused) {
            SimpleAssert.that(
                !refused.getMessage()
                    .isEmpty(),
                "a removed coordinate rejects the whole edit");
        }
        selection.removeTag("selectedIndices");
        try {
            SimpleAssert.eq(
                3,
                edit(target, sourceState, "restoreCell", selection).cells.get(3).x,
                "new target selection edits at its coordinate even when the source has no such row");
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
    }

    private static NBTTagCompound differenceRow(int x, String before, String target, String status) {
        var row = new NBTTagCompound();
        row.setInteger("x", x);
        row.setInteger("y", 64);
        row.setInteger("dx", x);
        row.setString("id", before);
        row.setString("wantId", target);
        row.setString("status", status);
        return row;
    }

    private static NBTTagList list(NBTTagCompound row) {
        NBTTagList rows = new NBTTagList();
        rows.appendTag(row);
        return rows;
    }
}
