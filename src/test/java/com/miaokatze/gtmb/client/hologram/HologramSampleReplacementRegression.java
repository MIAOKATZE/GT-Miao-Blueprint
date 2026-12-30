// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.BitSet;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramHatchPreferences;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;

/** Runs in the registered native shell/output/muffler declaration, not a hand-written candidate table. */
public final class HologramSampleReplacementRegression {

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static HologramIsoDeclaration.Plan open(ItemStack controller, NBTTagCompound settings) throws IOException {
        var plan = new HologramIsoDeclaration.Plan(
            new HologramIsoDeclaration(controller, settings),
            new ItemStack(Items.stick));
        for (int i = 0; i < 20000 && plan.state == null; i++) plan.step();
        check(plan.state != null && plan.state.data.getBoolean("nativeTargetReady"), "native declaration ready");
        return plan;
    }

    private static boolean stage(HologramPaletteChoices.Sample tx, HologramIsoDeclaration.Plan p,
        HologramSelection selected, NBTTagCompound settings, ItemStack sample, int face) throws IOException {
        return tx
            .merge(settings, p.state, selected, sample, face, c -> p.details(c.dx, c.dy, c.dz, settings), p::facings);
    }

    private static NBTTagCompound fromOwner(int owner, ItemStack controller, net.minecraft.tileentity.TileEntity site,
        NBTTagCompound base, ItemStack model) throws IOException {
        var draft = (NBTTagCompound) base.copy();
        var selected = new HologramSelection();
        var tx = new HologramPaletteChoices.Sample();
        if (owner == 2) {
            try (var carried = open(controller, base)) {
                selected.click(carried.at(1, 0, 0).index, false);
                var editor = HologramIsoStructure.INSTANCE;
                field(editor, "plan", carried);
                try {
                    check(
                        tx.merge(
                            draft,
                            carried.state,
                            selected,
                            model,
                            -1,
                            c -> carried.details(c.dx, c.dy, c.dz, base),
                            (c, stack) -> editor.sampleFacings(c, stack, -1)),
                        "carried native admission and facings");
                } finally {
                    field(editor, "plan", null);
                }
            }
            return draft;
        }
        try (var capture = new HologramLocalControllerCapture(
            site,
            0,
            2,
            new ItemStack(Items.stick),
            base,
            "sample-site")) {
            if (owner == 1) {
                try (var onsite = new HologramIsoDeclaration.Plan(capture)) {
                    for (int i = 0; i < 20000 && onsite.state == null; i++) onsite.step();
                    check(onsite.state != null, "site declaration ready");
                    selected.click(onsite.at(1, 0, 0).index, false);
                    check(
                        tx.merge(
                            draft,
                            onsite.state,
                            selected,
                            model,
                            -1,
                            c -> onsite.details(c.dx, c.dy, c.dz, base),
                            (c, s) -> capture.acceptsHatchChoice(c.index, c.dx, c.dy, c.dz, s)
                                ? capture.hatchPlacementFacings(c.dx, c.dy, c.dz, s)
                                : new int[0]),
                        "site native row and facings");
                }
            } else {
                HologramControllerTarget.Projection geometry = null;
                for (int i = 0; i < 20000 && geometry == null; i++) geometry = capture.stepTarget(128, 1500000L);
                check(geometry != null, "workstation declaration ready");
                var preparation = new HologramState.Preparation(geometry);
                while (!preparation.step(128, 1500000L)) {}
                var state = preparation.result();
                selected.click(HologramIsoDeclaration.selectedAt(state, 1, 0, 0).index, false);
                // Use the actual workstation row reader; only the player/window and renderer are absent.
                HologramUiModules ui = headless();
                var root = ui.host.parent();
                field(root, "localController", capture);
                field(root, "localControllerTarget", state);
                field(root, "nativeTargetSettings", base);
                check(
                    tx.merge(
                        draft,
                        state,
                        selected,
                        model,
                        -1,
                        root::nativeDeclarationRow,
                        (c, s) -> capture.hatchPlacementFacings(c.dx, c.dy, c.dz, s)),
                    "full workstation declared row and facings");
                fullReceipts(ui, controller, state, selected, base, draft, model);
                var siteEditor = new HologramIsoSiteEditor(null);
                field(siteEditor, "previous", base);
                field(siteEditor, "requested", draft);
                siteEditor.acknowledgeDraft(base);
                field(siteEditor, "previous", base);
                field(siteEditor, "requested", draft);
                siteEditor.acknowledgeDraft(draft);
                siteEditor.acknowledgeDraft(draft);
                try {
                    var f = HologramIsoSiteEditor.class.getDeclaredField("history");
                    f.setAccessible(true);
                    @SuppressWarnings("unchecked")
                    var history = (HologramEditHistory<NBTTagCompound>) f.get(siteEditor);
                    check(
                        history.travel(false, draft)
                            .equals(base) && history.peek(false) == null,
                        "site records exactly one accepted draft, not the rejection or duplicate");
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
        }
        return draft;
    }

    private static HologramUiModules headless() {
        try {
            var method = HologramUiModuleRegression.class.getDeclaredMethod("headlessUi");
            method.setAccessible(true);
            return (HologramUiModules) method.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("headless workstation fixture", e);
        }
    }

    private static void field(Object owner, String key, Object value) {
        try {
            var f = owner.getClass()
                .getDeclaredField(key);
            f.setAccessible(true);
            f.set(owner, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(key, e);
        }
    }

    private static Object value(Object owner, String key) {
        try {
            var f = owner.getClass()
                .getDeclaredField(key);
            f.setAccessible(true);
            return f.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object call(Object owner, String name, Object... args) {
        try {
            for (var m : owner.getClass()
                .getDeclaredMethods())
                if (m.getName()
                    .equals(name)) {
                        m.setAccessible(true);
                        return m.invoke(owner, args);
                    }
            throw new NoSuchMethodException(name);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void display(HologramUiModules ui, HologramState state) {
        ui.session.initializeIsolated(
            state,
            (op, req) -> { throw new AssertionError("unexpected blueprint command: " + op); });
    }

    // Seed only the native publication boundary; build both images using the same point capture as submitSample.
    private static void arm(HologramUiModules ui, HologramState source, int[] edited, NBTTagCompound before,
        NBTTagCompound draft, ItemStack model, int face, long revision, Boolean direction, Object historyTarget) {
        try {
            display(ui, source);
            ui.preview.selection()
                .restoreController(source, edited);
            var points = historyTarget == null ? call(ui.config, "selectedSample", model, face)
                : call(historyTarget, "points");
            var inverse = call(ui.config, "inverseSample", before, points);
            var ctor = inverse.getClass()
                .getDeclaredConstructor(NBTTagCompound.class, java.util.List.class);
            ctor.setAccessible(true);
            field(ui.config, "sampleBefore", inverse);
            field(ui.config, "sampleRequested", ctor.newInstance(draft, points));
            field(ui.config, "sampleOffsets", edited);
            field(ui.config, "sampleDirection", direction);
            field(ui.config, "pendingSampleRevision", revision);
            field(ui.host.parent(), "nativeTargetSettings", draft);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static HologramState receipt(HologramState state, HologramNativeControllerState nativeState,
        boolean capture) {
        var meta = nativeState.metadata();
        meta.setBoolean("localStandardController", true);
        meta.setBoolean("capturePending", capture);
        return state.withMetadata(meta);
    }

    private static HologramState reordered(HologramState source) {
        var data = (NBTTagCompound) source.data.copy();
        var rows = new net.minecraft.nbt.NBTTagList();
        for (int i = 1; i <= source.cells.size(); i++) rows.appendTag(
            source.cells.get(i % source.cells.size())
                .tag());
        data.setTag("cells", rows);
        return new HologramState(data);
    }

    private static void fullReceipts(HologramUiModules ui, ItemStack controller, HologramState original,
        HologramSelection selected, NBTTagCompound base, NBTTagCompound draft, ItemStack model) throws IOException {
        var control = ui.host.parent()
            .nativeControllerState();
        control.assumeLocalUnformed();
        control.targetChanged();
        long first = control.targetRevision();
        var xyz = selected.controllerOffsets(original);
        @SuppressWarnings("unchecked")
        var history = (HologramEditHistory<Object>) value(ui.config, "sampleHistory");
        arm(ui, original, xyz, base, draft, model, -1, first, null, null);
        check(
            ui.config.acknowledgeSample(receipt(original, control, true)) && !ui.preview.sampleReady()
                && !ui.preview.replaceSample(model, -1)
                && !ui.config.canTravelSample(false),
            "genuine pending kept; next edit refused");
        var preparing = receipt(original, control, false);
        var replace = new NBTTagCompound();
        replace.setInteger(
            "nativeAction",
            com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.REPLACE.uiIndex());
        check(
            ui.config.acknowledgeSample(preparing.withMetadata(replace)) && value(ui.config, "sampleRequested") != null,
            "native replacement PREPARE can still be in flight after local capture has stopped");
        control.targetFailed("fixture rejected this target");
        var failure = receipt(original, control, false).withMetadata(replace);
        check(
            !ui.config.acknowledgeSample(failure) && value(ui.config, "sampleRequested") == null
                && !ui.config.acknowledgeSample(failure)
                && history.peek(false) == null,
            "R1: terminal failure releases latch without history");

        control.targetReady();
        var unchanged = receipt(original, control, false);
        arm(ui, original, xyz, base, draft, model, -1, first, null, null);
        check(
            !ui.config.acknowledgeSample(unchanged) && history.peek(false) == null
                && value(ui.config, "sampleRequested") == null,
            "R1: matching settings and stale casing cannot commit");
        try (var changed = open(controller, draft)) {
            var staleButMatches = receipt(changed.state, control, false);
            check(
                !ui.config.acknowledgeSample(staleButMatches) && history.peek(false) == null,
                "late geometry cannot revive a terminal transaction");
            control.targetChanged();
            long second = control.targetRevision();
            check(first < second, "fixture revisions increase");
            arm(ui, original, xyz, base, draft, model, -1, second, null, null);
            check(
                !ui.config.acknowledgeSample(unchanged) && value(ui.config, "sampleRequested") != null
                    && history.peek(false) == null,
                "R1: same-draft older receipt leaves newer edit alone");
            check(
                !ui.config.acknowledgeSample(staleButMatches) && value(ui.config, "sampleRequested") != null,
                "older correct geometry cannot commit the newer request either");
            control.targetReady();
            int natural = changed.at(1, 0, 0).targetFacing;
            int alternative = java.util.Arrays.stream(changed.facings(changed.details(1, 0, 0, draft), model))
                .filter(f -> f != natural)
                .findFirst()
                .getAsInt();
            var alternate = (NBTTagCompound) draft.copy();
            var one = new HologramSelection();
            one.click(changed.at(1, 0, 0).index, false);
            check(
                stage(new HologramPaletteChoices.Sample(), changed, one, alternate, model, alternative),
                "alternate facing");
            try (var otherFace = open(controller, alternate)) {
                check(otherFace.at(1, 0, 0).targetFacing == alternative, "alternate placement differs");
                check(
                    !ui.config.acknowledgeSample(receipt(otherFace.state, control, false))
                        && history.peek(false) == null,
                    "automatic placement must reject the other legal direction");
            }
            arm(ui, original, xyz, base, draft, model, -1, second, null, null);
            var applied = receipt(reordered(changed.state), control, false);
            int mapped = HologramIsoDeclaration.selectedAt(applied, xyz[0], xyz[1], xyz[2]).index;
            check(mapped != selected.first(), "fixture reordered the real target");
            check(
                ui.config.acknowledgeSample(applied) && !ui.config.acknowledgeSample(applied)
                    && ui.preview.selection()
                        .size() == 1
                    && ui.preview.selection()
                        .contains(mapped)
                    && history.peek(false) != null
                    && history.peek(true) == null,
                "R1: real later receipt commits once and maps by XYZ");

            check(
                (Boolean) call(ui.config, "sampleHistoryAt", false, second, second)
                    && !(Boolean) call(ui.config, "sampleHistoryAt", true, second, second)
                    && !(Boolean) call(ui.config, "sampleHistoryAt", false, first, second)
                    && !(Boolean) call(ui.config, "sampleHistoryAt", false, second, first),
                "history direction requires both the owner and publication revision");
            Object undo = history.peek(false);
            control.targetChanged();
            arm(ui, applied, xyz, draft, base, null, -1, control.targetRevision(), false, undo);
            control.targetReady();
            check(
                !ui.config.acknowledgeSample(receipt(changed.state, control, false)) && history.peek(false) == undo
                    && history.peek(true) == null,
                "failed undo does not move history");
            arm(ui, applied, xyz, draft, base, null, -1, control.targetRevision(), false, undo);
            int[] other = { 2, 0, 0 };
            ui.preview.selection()
                .restoreController(applied, other);
            field(ui.config, "sampleOffsets", other);
            var restored = receipt(original, control, false);
            check(
                ui.config.acknowledgeSample(restored) && history.peek(false) == null
                    && history.peek(true) != null
                    && java.util.Arrays.equals(
                        ui.preview.selection()
                            .controllerOffsets(restored),
                        other)
                    && (Boolean) call(
                        ui.config,
                        "sampleHistoryAt",
                        true,
                        control.targetRevision(),
                        control.targetRevision()),
                "undo verifies the original edit point and preserves the independent current selection");
            Object redo = history.peek(true);
            control.targetChanged();
            arm(ui, original, xyz, base, draft, null, -1, control.targetRevision(), true, redo);
            control.targetReady();
            check(
                ui.config.acknowledgeSample(receipt(changed.state, control, false)) && history.peek(false) != null
                    && history.peek(true) == null,
                "redo verifies actual hatch before moving history");

            var both = new HologramSelection();
            both.click(changed.at(1, 0, 0).index, false);
            both.click(changed.at(2, 0, 0).index, true);
            int[] batch = both.controllerOffsets(changed.state);
            check(batch.length == 6, "batch fixture has two locations");
            int[] legal = changed.facings(changed.details(2, 0, 0, draft), model);
            var autoBoth = (NBTTagCompound) draft.copy();
            check(stage(new HologramPaletteChoices.Sample(), changed, both, autoBoth, model, -1), "automatic pair");
            try (var pair = open(controller, autoBoth)) {
                int actual = pair.at(2, 0, 0).targetFacing;
                int otherSide = java.util.Arrays.stream(legal)
                    .filter(f -> f != actual)
                    .findFirst()
                    .getAsInt();
                var mixed = (NBTTagCompound) autoBoth.copy();
                var secondOnly = new HologramSelection();
                secondOnly.click(pair.at(2, 0, 0).index, false);
                check(
                    stage(new HologramPaletteChoices.Sample(), pair, secondOnly, mixed, model, otherSide),
                    "alternate second");
                try (var otherPair = open(controller, mixed)) {
                    var previous = history.peek(false);
                    control.targetChanged();
                    control.targetReady();
                    arm(ui, original, batch, base, autoBoth, model, -1, control.targetRevision(), null, null);
                    check(
                        !ui.config.acknowledgeSample(receipt(otherPair.state, control, false))
                            && history.peek(false) == previous,
                        "wrong second automatic face must not commit the batch");
                    arm(ui, original, batch, base, autoBoth, model, -1, control.targetRevision(), null, null);
                    var good = receipt(pair.state, control, false);
                    check(
                        ui.config.acknowledgeSample(good) && !ui.config.acknowledgeSample(good)
                            && history.peek(false) != previous,
                        "automatic pair commits once");
                }
            }
            int face = legal[0], wrong = legal[1];
            var desired = (NBTTagCompound) draft.copy();
            check(
                stage(new HologramPaletteChoices.Sample(), changed, both, desired, model, face),
                "both declared rows accept explicit face");
            // Point one matches the model; two is still an ordinary casing.
            control.targetChanged();
            arm(ui, changed.state, batch, draft, desired, model, face, control.targetRevision(), null, null);
            control.targetReady();
            Object prev = history.peek(false);
            check(
                !ui.config.acknowledgeSample(receipt(changed.state, control, false)) && history.peek(false) == prev,
                "R1: no partial success for an echoed batch");
            var wrongFace = (NBTTagCompound) desired.copy();
            var single = new HologramSelection();
            single.click(changed.at(2, 0, 0).index, false);
            check(
                stage(new HologramPaletteChoices.Sample(), changed, single, wrongFace, model, wrong),
                "wrong-face fixture prepared");
            try (var wrongPlan = open(controller, wrongFace); var goodPlan = open(controller, desired)) {
                check(
                    wrongPlan.at(2, 0, 0).targetFacing == wrong && goodPlan.at(2, 0, 0).targetFacing == face,
                    "two genuine native facing results differ");
                arm(ui, changed.state, batch, draft, desired, model, face, control.targetRevision(), null, null);
                check(
                    !ui.config.acknowledgeSample(receipt(wrongPlan.state, control, false))
                        && history.peek(false) == prev,
                    "R1: correct model but wrong facing on second point is rejected");
                arm(ui, changed.state, batch, draft, desired, model, face, control.targetRevision(), null, null);
                check(
                    ui.config.acknowledgeSample(receipt(goodPlan.state, control, false)) && history.peek(false) != prev,
                    "verified batch commits once");
            }
        }
        // Even a snapshot advertising normal blueprint undo must not use the ordinary command path in native mode.
        var data = new NBTTagCompound();
        data.setBoolean("editCanUndo", true);
        data.setBoolean("editCanRedo", true);
        display(ui, unchanged.withMetadata(data));
        check(
            !ui.config.canTravelSample(false) && !ui.config.canTravelSample(true),
            "inactive owner cannot travel in either direction");
        ui.session.pendingSequence(99L); // Blueprint fallback would queue even without a window.
        ui.session.notice = "native history sentinel";
        ui.preview.editAction("editUndo");
        ui.preview.editAction("editRedo");
        check(
            ((HologramEditQueue) value(ui.preview, "editQueue")).isEmpty()
                && "native history sentinel".equals(ui.session.notice),
            "unavailable native history never queues a blueprint action or posts its ordinary notice");
        System.out.println(
            "PASS R1: rejected capture, echoed-only, older/current/duplicate ACK, coordinate reorder, partial batch, wrong facing, native undo/redo");
    }

    public static void declared(ItemStack controller, net.minecraft.tileentity.TileEntity site, NBTTagCompound profile,
        int hatchId, ItemStack otherOutput) throws IOException {
        var sample = HologramHatchPreferences.available(profile)
            .get(hatchId);
        check(sample != null, "resolved preset sample without consulting player inventory");
        sample.stackSize = 13;
        var base = new NBTTagCompound();
        base.setInteger("main", 1);
        base.setTag("channels", new NBTTagCompound());
        var declared = fromOwner(0, controller, site, base, sample);
        check(
            declared.equals(fromOwner(1, controller, site, base, sample))
                && declared.equals(fromOwner(2, controller, site, base, sample)),
            "three declaration representations serialize the same draft");
        var draft = (NBTTagCompound) base.copy();
        var tx = new HologramPaletteChoices.Sample();
        var selected = new HologramSelection();
        var history = new HologramEditHistory<NBTTagCompound>();
        int[] offsets;
        int north, south;
        try (var p = open(controller, base)) {
            var a = p.at(1, 0, 0);
            var b = p.at(2, 0, 0);
            var fixed = p.at(3, 0, 0);
            check(a != null && b != null && fixed != null, "two optional rows and mandatory muffler");
            selected.load(new int[] { a.index, fixed.index, b.index }, a.index, p.state.cells.size());
            check(!stage(tx, p, selected, draft, sample, -1) && draft.equals(base), "late conflict has zero writes");
            var expected = new BitSet();
            expected.set(fixed.index);
            check(
                tx.incompatible(p.state, selected)
                    .equals(expected),
                "exact conflicting rank");
            tx.incompatible(p.state, selected)
                .clear();
            check(
                tx.incompatible(p.state, selected)
                    .equals(expected),
                "caller cannot erase internal marks");
            selected.click(a.index, false);
            check(
                tx.incompatible(p.state, selected)
                    .isEmpty(),
                "changed selection expires marks");
            check(stage(tx, p, selected, draft, sample, -1), "single independent model, no inventory");
            check(
                draft.getTagList("nativeHatchChoices", 10)
                    .getCompoundTagAt(0)
                    .getInteger("facing") == -1,
                "a casing has no previous facing");
            int[] legal = p.facings(p.details(a.dx, a.dy, a.dz, base), sample);
            check(legal.length > 1, "real declaration has multiple legal sides");
            north = legal[0];
            south = legal[1];
            check(stage(tx, p, selected, draft, sample, north), "single explicit allowed face");
            selected.click(b.index, false);
            check(stage(tx, p, selected, draft, sample, south), "next point is its own position");
            selected.load(new int[] { a.index, b.index }, a.index, p.state.cells.size());
            offsets = selected.controllerOffsets(p.state);
            history.record(base);
        }
        // The same retained declaration must produce exactly the fresh target, including both explicit faces.
        var tool = new ItemStack(net.minecraft.init.Items.stick);
        try (var p = open(controller, base);
            var pair = p.edit(new HologramIsoDeclaration(controller, draft), tool);
            var fresh = open(controller, draft)) {
            check(
                pair.state != null && pair.state.follows(p.state) && pair.state.changedIndices.length == 2,
                "two declared slots must use one local patch");
            for (int dx : new int[] { 1, 2, 3 }) {
                var actual = pair.at(dx, 0, 0);
                var expected = fresh.at(dx, 0, 0);
                check(
                    ItemStack.areItemStacksEqual(actual.targetStack, expected.targetStack)
                        && actual.targetFacing == expected.targetFacing,
                    "sparse model and face match native plan");
            }
            try (var undo = pair.edit(new HologramIsoDeclaration(controller, base), tool)) {
                check(undo.state != null && undo.state.follows(pair.state), "undo uses the same native slots");
                for (int dx : new int[] { 1, 2 }) check(
                    ItemStack.areItemStacksEqual(p.at(dx, 0, 0).targetStack, undo.at(dx, 0, 0).targetStack),
                    "undo restores original casing");
            }
        }
        try (var p = open(controller, draft)) {
            selected.restoreController(p.state, offsets);
            var a = p.at(1, 0, 0);
            var b = p.at(2, 0, 0);
            check(
                selected.contains(a.index) && selected.contains(b.index)
                    && HologramLocalControllerEdits.matchesCandidate(a.targetStack, sample)
                    && HologramLocalControllerEdits.matchesCandidate(b.targetStack, sample)
                    && a.targetFacing == north
                    && b.targetFacing == south,
                "replay verifies each point and its own facing");
            try (var original = open(controller, base)) {
                var editor = HologramIsoStructure.INSTANCE;
                field(editor, "plan", original);
                field(editor, "replay", p);
                field(editor, "sampleOffsets", offsets);
                field(editor, "replaySample", sample);
                try {
                    field(editor, "replayFacing", -1);
                    check(editor.sampleReplayed(), "carried publication checks both frozen points");
                    field(editor, "replayFacing", north);
                    check(!editor.sampleReplayed(), "wrong second facing cannot acknowledge the carried publication");
                    check(
                        !editor.sampleReady() && !editor.replaceSample(sample, south),
                        "busy carried editor refuses second submit");
                } finally {
                    field(editor, "plan", null);
                    field(editor, "replay", null);
                    field(editor, "sampleOffsets", null);
                    field(editor, "replaySample", null);
                }
            }
            var prev = (NBTTagCompound) draft.copy();
            check(
                stage(tx, p, selected, draft, sample, -1) && draft.equals(prev),
                "matching batch leaves both independent facings");
            var upgrade = (NBTTagCompound) draft.copy();
            check(stage(tx, p, selected, upgrade, otherOutput, -1), "both ports offer a different output model");
            try (var next = open(controller, upgrade)) {
                var x = next.at(1, 0, 0);
                var y = next.at(2, 0, 0);
                check(HologramSelection.sameType(a, b), "same hatch with different facings");
                check(!HologramSelection.sameType(a, x), "same machine block with different hatch metadata");
                var tagged = a.targetStack.copy();
                tagged.setStackDisplayName("intake");
                var tag = a.tag();
                tag.setTag("targetStack", tagged.writeToNBT(new NBTTagCompound()));
                check(
                    !HologramSelection.sameType(a, new HologramState.Cell(a.index, tag)),
                    "same machine item with a different tag");
                check(
                    x.targetStack.isItemEqual(otherOutput) && y.targetStack.isItemEqual(otherOutput)
                        && x.targetFacing == north
                        && y.targetFacing == south,
                    "changed model preserves two different native directions");
            }
            check(
                !stage(tx, p, selected, draft, sample, 6) && draft.equals(prev)
                    && tx.incompatible(p.state, selected)
                        .cardinality() == 2,
                "invalid direction is atomic");
            tx.clear();
            check(
                tx.incompatible(p.state, selected)
                    .isEmpty(),
                "explicit clear");
            ItemStack casing = new ItemStack(Blocks.wool);
            check(stage(tx, p, selected, draft, casing, -1), "both declared ordinary casings");
            history.record(prev);
        }
        try (var p = open(controller, draft)) {
            check(
                p.at(1, 0, 0).targetStack.isItemEqual(new ItemStack(Blocks.wool))
                    && p.at(2, 0, 0).targetStack.isItemEqual(new ItemStack(Blocks.wool)),
                "both casing choices replayed");
            var undo = history.travel(false, draft);
            try (var restored = open(controller, undo)) {
                check(
                    restored.at(1, 0, 0).targetFacing == north && restored.at(2, 0, 0).targetFacing == south,
                    "one undo restores the entire batch");
            }
            check(
                history.travel(true, undo)
                    .equals(draft),
                "redo restores the same draft");
        }
        check(
            sample.stackSize == 13 && base.getTagList("nativeHatchChoices", 10)
                .tagCount() == 0,
            "source plan and independent sample unchanged");
        System.out.println(
            "PASS sample transaction: real two-shell/mandatory-muffler declaration, conflicts, per-cell facing, detached preset, undo/redo, replay");
    }
}
