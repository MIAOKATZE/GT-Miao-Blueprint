// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramCarriedController;

import gregtech.api.enums.ItemList;

/** Actual EBF declarations, two seeded hatches, attached candidate-row presses and an independent native replay. */
final class HologramIsoHatchBatchProbe {

    @FunctionalInterface
    interface Press {

        boolean click(String key) throws ReflectiveOperationException;
    }

    private enum Step {
        SEED,
        SEEDED,
        OPEN_CONFLICT,
        PAGE_CONFLICT,
        BEFORE_CONFLICT,
        CONFLICT_AGAIN,
        CONFLICT_RESULT,
        SELECT_PAIR,
        OPEN_PAIR,
        PAGE_PAIR,
        FIRST_PRESS,
        SECOND_PRESS,
        APPLIED,
        REPLAY,
        REOPENED,
        END
    }

    private static final class Slot {

        final int x, y, z, facing;

        Slot(HologramState.Cell cell, int facing) {
            x = cell.dx;
            y = cell.dy;
            z = cell.dz;
            this.facing = facing;
        }

        String key() {
            return x + "/" + y + "/" + z;
        }

        HologramState.Cell at(HologramState state) {
            for (var cell : state.cells) if (x == cell.dx && y == cell.dy && z == cell.dz) return cell;
            throw new AssertionError("EBF lost offset " + key());
        }
    }

    private final HologramScreen screen;
    private final Press press;
    private final JsonObject out;
    private final Minecraft mc = Minecraft.getMinecraft();
    private final ItemStack ebf = ItemList.Machine_Multi_BlastFurnace.get(1);
    private final List<Slot> pair = new ArrayList<>();
    private Step step = Step.SEED;
    private long started = System.nanoTime(), revision, targetRevision;
    private ItemStack oldModel, newModel;
    private Slot blocked;
    private int candidate, row;
    private String uninspected;
    private boolean dismissedTutorial;
    private Map<String, NBTTagCompound> baselinePlan, baselineChoices, afterPlan;

    HologramIsoHatchBatchProbe(HologramScreen screen, Press press, JsonObject out) {
        this.screen = screen;
        this.press = press;
        this.out = out;
        out.addProperty(
            "selectionInput",
            "Fixture offsets set with the production selection model; candidate rows clicked through attached MUI.");
    }

    String advance() throws Exception {
        long age = (System.nanoTime() - started) / 1_000_000L;
        var ui = screen.ui;
        var state = ui.session.state();
        long deadline = step == Step.SEEDED || step == Step.APPLIED || step == Step.REOPENED ? 18000 : 10000;
        if (age > deadline) throw new AssertionError(
            "EBF batch stalled at " + step
                + ": "
                + ui.session.notice
                + ", modal="
                + ui.shell.tutorialModalIdentity()
                + ", cells="
                + state.cells.size());
        if (ui.tutorial.active()) {
            if (!dismissedTutorial) HologramMuiProbeInput.key(screen, (char) 0, org.lwjgl.input.Keyboard.KEY_ESCAPE);
            dismissedTutorial = true;
            return null;
        }
        dismissedTutorial = false;
        if (age < 650) return null; // Keep settled post-action frames, not just the tick that dispatched the action.
        switch (step) {
            case SEED -> {
                if (!ready()) return null;
                seed(state);
                return next(Step.SEEDED, null);
            }
            case SEEDED -> {
                if (!ready() || !both(state, oldModel)) return null;
                verifySparse(choices(saved()), oldModel);
                baselinePlan = geometry(state);
                baselineChoices = choices(saved());
                revision = ui.session.revision();
                targetRevision = screen.nativeControllerState()
                    .targetRevision();
                for (var cell : state.cells) {
                    if (cell.anchor || cell.targetStack == null
                        || HologramLocalControllerEdits.isNativeHatch(cell.targetStack)) continue;
                    if (screen.nativeDeclarationRow(cell)
                        .candidateIndex(newModel) < 0) {
                        blocked = new Slot(cell, -1);
                        break;
                    }
                }
                require(blocked != null, "No non-anchor EBF position rejects the chosen hatch");
                out.add("before", actualPair(state));
                out.addProperty("incompatibleOffset", blocked.key());
                out.addProperty("seedPlanCells", baselinePlan.size());
                select(pair.get(0), blocked);
                return next(Step.OPEN_CONFLICT, null);
            }
            case OPEN_CONFLICT, OPEN_PAIR -> {
                if (!openDrawer()) return null;
                return next(step == Step.OPEN_CONFLICT ? Step.PAGE_CONFLICT : Step.PAGE_PAIR, null);
            }
            case PAGE_CONFLICT, PAGE_PAIR -> {
                if (!ui.config.hatchDrawer() || ui.config.candidateCell() == null) return null;
                candidate = ui.config.candidateCell()
                    .candidateIndex(newModel);
                int index = ui.config.filteredHatches()
                    .indexOf(candidate);
                require(candidate >= 0 && index >= 0, "Requested real EBF hatch missing from candidate drawer");
                // Like the other carried-controller witnesses, page fixture rows into view; activation itself is MUI.
                ui.config.hatchOffset = Math.min(
                    index,
                    Math.max(
                        0,
                        ui.config.filteredHatches()
                            .size() - 5));
                row = index - ui.config.hatchOffset;
                uninspected = ui.config.candidateNote();
                return next(step == Step.PAGE_CONFLICT ? Step.BEFORE_CONFLICT : Step.FIRST_PRESS, null);
            }
            case BEFORE_CONFLICT -> {
                unchanged(blocked);
                if (!pressRow()) return null;
                return next(Step.CONFLICT_AGAIN, "batch-selection");
            }
            case CONFLICT_AGAIN -> {
                unchanged(blocked);
                require(
                    "×".equals(mark()) && !uninspected.equals(ui.config.candidateNote()),
                    "Actual candidate click did not explain the mixed selection conflict");
                out.addProperty("conflictNote", ui.config.candidateNote());
                if (!pressRow()) return null;
                return next(Step.CONFLICT_RESULT, null);
            }
            case CONFLICT_RESULT -> {
                unchanged(blocked);
                require("×".equals(mark()), "Incompatible row entered confirmation after a repeated click");
                out.addProperty("conflictRetained", true);
                if (!press.click("config.candidates.close")) return null;
                return next(Step.SELECT_PAIR, "batch-conflict");
            }
            case SELECT_PAIR -> {
                if (ui.config.hatchDrawer() || ui.shell.hasModalPanel()) return null;
                select(pair.get(0), pair.get(1));
                return next(Step.OPEN_PAIR, null);
            }
            case FIRST_PRESS -> {
                unchanged(pair.get(1));
                if (!pressRow()) return null;
                return next(Step.SECOND_PRESS, null);
            }
            case SECOND_PRESS -> {
                unchanged(pair.get(1));
                require("✓".equals(mark()), "First compatible click did not arm confirmation");
                out.addProperty("confirmationNote", ui.config.candidateNote());
                out.addProperty("confirmationWasReadOnly", true);
                if (!pressRow()) return null;
                return next(Step.APPLIED, "batch-confirm");
            }
            case APPLIED -> {
                if (!ready() || !both(state, newModel)) return null;
                var after = choices(saved());
                verifySparse(after, newModel);
                unrelated(after, baselineChoices, "Native choices changed outside the approved pair");
                unrelated(geometry(state), baselinePlan, "Editor changed cells outside the approved pair");
                out.add("after", actualPair(state));
                out.addProperty("applied", true);
                require(!ui.config.hatchDrawer(), "Stale candidates remained open after successful batch edit");
                out.addProperty("drawerClosed", true);
                return next(Step.REPLAY, null);
            }
            case REPLAY -> {
                if (!presented(state)) return null;
                out.addProperty("editedMeshPresented", true);
                // New capture from the production controller picker's saved state, never from the edited preview.
                NBTTagCompound persisted = saved();
                try (var replay = HologramCarriedController
                    .openLocal(ebf, mc.thePlayer.getHeldItem(), persisted, ExtendedFacing.of(ForgeDirection.NORTH))) {
                    var actual = HologramHatchDragProbe.prepare(replay);
                    require(both(actual, newModel), "Independent construction replay lost a hatch or its facing");
                    afterPlan = geometry(actual);
                    require(geometry(state).equals(afterPlan), "Editor geometry differs from fresh EBF construction");
                    var observed = actualPair(actual);
                    out.add("nativeReadback", observed);
                    out.addProperty("replayedOffsets", observed.size());
                    out.addProperty("nativePlanCells", actual.cells.size());
                }
                screen.openCarriedController(ebf, persisted);
                return next(Step.REOPENED, "batch-applied");
            }
            case REOPENED -> {
                if (!ready() || !both(state, newModel) || !presented(state)) return null;
                out.addProperty("reopenedMeshPresented", true);
                require(
                    geometry(state).equals(afterPlan),
                    "Reopened EBF editor does not match the independent construction");
                out.addProperty("verified", true);
                return next(Step.END, "batch-readback");
            }
            case END -> {
                return "batchDone";
            }
            default -> throw new AssertionError(step);
        }
    }

    private void seed(HologramState state) throws IOException {
        var draft = new HologramHatchPlacementDraft(state);
        var proof = new HologramHatchPlacementDraft.Acceptance() {

            public boolean accepts(HologramState.Cell c, ItemStack model) throws IOException {
                return screen.acceptsHatchPlacement(c, model);
            }

            public int[] facings(HologramState.Cell c, ItemStack model) throws IOException {
                return screen.hatchPlacementFacings(c, model);
            }
        };
        ItemStack[] models = sampleModels();
        for (ItemStack old : models) {
            for (ItemStack replacement : models) {
                if (matches(old, replacement)) continue;
                pair.clear();
                Slot fallback = null;
                var eligible = draft.compatible(old, screen.hatchPlacementCandidates(old));
                eligible.and(draft.compatible(replacement, screen.hatchPlacementCandidates(replacement)));
                for (int i = eligible.nextSetBit(0); i >= 0; i = eligible.nextSetBit(i + 1)) {
                    var cell = state.cells.get(i);
                    if (!proof.accepts(cell, old) || !proof.accepts(cell, replacement)) continue;
                    int[] newer = proof.facings(cell, replacement);
                    int shared = -1;
                    for (int dir : proof.facings(cell, old)) if (dir >= 0 && dir < 6 && contains(newer, dir)) {
                        shared = dir;
                        if (pair.isEmpty() || dir != pair.get(0).facing) break;
                    }
                    if (shared < 0) continue;
                    var slot = new Slot(cell, shared);
                    if (!pair.isEmpty() && shared == pair.get(0).facing) {
                        if (fallback == null) fallback = slot;
                        continue;
                    }
                    pair.add(slot);
                    if (pair.size() == 2) break;
                }
                if (pair.size() == 1 && fallback != null) pair.add(fallback);
                if (pair.size() == 2) {
                    oldModel = old;
                    newModel = replacement;
                    break;
                }
            }
            if (oldModel != null) break;
        }
        require(
            oldModel != null && pair.size() == 2,
            "No two EBF casing slots accept two native hatches with retained faces");
        var entries = new JsonArray();
        for (var slot : pair) {
            draft.pick(slot.at(state).index, oldModel, slot.facing, proof);
            var item = new JsonObject();
            item.addProperty("offset", slot.key());
            item.addProperty("facing", slot.facing);
            item.add("legalOldFacings", directions(proof.facings(slot.at(state), oldModel)));
            item.add("legalNewFacings", directions(proof.facings(slot.at(state), newModel)));
            entries.add(item);
        }
        var seed = saved();
        HologramLocalControllerEdits.mergeNativeChoices(seed, draft.checkedChoices(state, proof), false);
        out.add("seededOffsets", entries);
        out.addProperty("distinctFacings", pair.get(0).facing != pair.get(1).facing);
        out.addProperty("oldGtId", oldModel.getItemDamage());
        out.addProperty("newGtId", newModel.getItemDamage());
        screen.openCarriedController(ebf, seed);
    }

    static ItemStack[] sampleModels() {
        return new ItemStack[] { ItemList.Hatch_Energy_LV.get(1), ItemList.Hatch_Input_LV.get(1),
            ItemList.Hatch_Input_Bus_LV.get(1), ItemList.Hatch_Output_Bus_LV.get(1),
            ItemList.Hatch_Maintenance.get(1) };
    }

    private boolean presented(HologramState state) {
        var shown = HologramRenderer.previewDisplayState();
        return !screen.ui.shell.hasModalPanel() && shown != null
            && shown.identity == state.identity
            && HologramRenderer.editor()
                .previewMeshReady(shown)
            && HologramRenderer.editor()
                .lessonInspection(shown)
                .getBoolean("snapshotPresented");
    }

    private boolean ready() {
        return screen.nativeCandidatesReady() && screen.canPrepareCarriedPlacement()
            && !screen.ui.session.state().data.getBoolean("capturePending");
    }

    private NBTTagCompound saved() {
        NBTTagCompound settings = HologramControllerPicker.rememberedSettings(mc);
        require(
            settings != null && matches(ebf, HologramControllerPicker.rememberedController(mc)),
            "Expected saved options for this carried EBF");
        return settings;
    }

    private static boolean matches(ItemStack first, ItemStack second) {
        return HologramLocalControllerEdits.matchesCandidate(first, second);
    }

    private static JsonArray directions(int[] values) {
        var result = new JsonArray();
        for (int value : values) result.add(new com.google.gson.JsonPrimitive(value));
        return result;
    }

    private static boolean contains(int[] values, int value) {
        for (int candidate : values) if (candidate == value) return true;
        return false;
    }

    private void select(Slot primary, Slot other) {
        var ui = screen.ui;
        var s = ui.session.state();
        ui.preview.selection()
            .click(other.at(s).index, false);
        ui.preview.selection()
            .click(primary.at(s).index, true);
        ui.preview.selected = primary.at(s).index;
        ui.config.requestSelectedDetails();
        checkSelection(other);
    }

    private void checkSelection(Slot other) {
        var ui = screen.ui;
        var s = ui.session.state();
        int[] indices = ui.preview.selection()
            .indices();
        require(
            indices.length == 2 && contains(
                indices,
                pair.get(0)
                    .at(s).index)
                && contains(indices, other.at(s).index)
                && ui.preview.selected == pair.get(0)
                    .at(s).index,
            "Selection changed: " + Arrays.toString(indices));
    }

    private boolean openDrawer() throws ReflectiveOperationException {
        if (screen.ui.shell.hasModalPanel()) return screen.ui.config.hatchDrawer();
        if (screen.ui.shell.targetBounds("control.95") != null && press.click("control.95")) return true;
        // A collapsed/narrow dock can hide control 95. Only the setup/navigation uses its production router.
        screen.ui.router.activate(95);
        return screen.ui.config.hatchDrawer();
    }

    private boolean pressRow() throws ReflectiveOperationException {
        var config = screen.ui.config;
        var filtered = config.filteredHatches();
        int absolute = row + config.hatchOffset;
        require(
            row >= 0 && row < 5
                && absolute < filtered.size()
                && filtered.get(absolute) == candidate
                && matches(config.candidateCell().candidates.get(candidate), newModel),
            "Visible candidate row changed");
        return press.click("config.candidate.row." + row);
    }

    private String mark() {
        return screen.ui.config.candidateMark(candidate)
            .trim();
    }

    private JsonArray actualPair(HologramState state) {
        var rows = new JsonArray();
        for (var slot : pair) {
            var c = slot.at(state);
            var observed = new JsonObject();
            observed.addProperty("offset", slot.key());
            observed.addProperty("gtId", c.targetStack.getItemDamage());
            observed.addProperty("facing", c.targetFacing);
            rows.add(observed);
        }
        return rows;
    }

    private boolean both(HologramState state, ItemStack model) {
        for (var slot : pair) {
            var c = slot.at(state);
            if (!matches(c.targetStack, model) || c.targetFacing != slot.facing) return false;
        }
        return true;
    }

    private void unchanged(Slot other) {
        var ui = screen.ui;
        checkSelection(other);
        require(
            ui.session.revision() == revision && screen.nativeControllerState()
                .targetRevision() == targetRevision
                && geometry(ui.session.state()).equals(baselinePlan)
                && choices(saved()).equals(baselineChoices),
            "Rejected or unconfirmed batch changed the plan, selected cells, settings or revisions");
    }

    private static Map<String, NBTTagCompound> choices(NBTTagCompound settings) {
        var result = new LinkedHashMap<String, NBTTagCompound>();
        var rows = settings.getTagList("nativeHatchChoices", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            var r = rows.getCompoundTagAt(i);
            String key = r.getInteger("x") + "/" + r.getInteger("y") + "/" + r.getInteger("z");
            require(result.put(key, (NBTTagCompound) r.copy()) == null, "Duplicate native choice " + key);
        }
        return result;
    }

    private static Map<String, NBTTagCompound> geometry(HologramState state) {
        var result = new LinkedHashMap<String, NBTTagCompound>();
        for (var c : state.cells) {
            var target = new NBTTagCompound();
            if (c.targetStack != null) target.setTag("stack", c.targetStack.writeToNBT(new NBTTagCompound()));
            target.setInteger("facing", c.targetFacing);
            var key = c.dx + "/" + c.dy + "/" + c.dz;
            require(result.put(key, target) == null, "Duplicate EBF plan coordinate " + key);
        }
        return result;
    }

    private void unrelated(Map<String, NBTTagCompound> actual, Map<String, NBTTagCompound> expected, String reason) {
        var left = new LinkedHashMap<>(actual);
        var right = new LinkedHashMap<>(expected);
        for (var chosen : pair) {
            left.remove(chosen.key());
            right.remove(chosen.key());
        }
        require(left.equals(right), reason);
    }

    private void verifySparse(Map<String, NBTTagCompound> persisted, ItemStack model) {
        for (var slot : pair) {
            var row = persisted.get(slot.key());
            require(
                row != null && row.hasKey("id", 3)
                    && row.getInteger("id") == model.getItemDamage()
                    && row.hasKey("facing", 3)
                    && row.getInteger("facing") == slot.facing,
                "Missing explicit model/facing at " + slot.key());
        }
    }

    private String next(Step target, String shot) {
        step = target;
        started = System.nanoTime();
        out.addProperty("step", step.name());
        System.out.println("GTMB_EBF_BATCH " + step);
        return shot;
    }
}
