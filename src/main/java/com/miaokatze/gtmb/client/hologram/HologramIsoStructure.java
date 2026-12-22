// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.BitSet;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.miaokatzecore.api.camera.ViewportCoordinates;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;

/** Edits a declaration, not placed blocks. The old preview and receipt stay live until the rebuilt source is ready. */
final class HologramIsoStructure implements CameraOverlay {

    static final HologramIsoStructure INSTANCE = new HologramIsoStructure();
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private WeakReference<HologramState> bound = new WeakReference<>(null);
    private WeakReference<HologramLibraryClient.DisplaySource> source = new WeakReference<>(null);
    private HologramIsoDeclaration original, revised;
    private HologramLocalPlacement.Submission frozen;
    private HologramIsoDeclaration.Plan plan, replay;
    private HologramState.Cell cell;
    private HologramControllerSelection selection;
    private final HologramPaletteChoices.Sample sample = new HologramPaletteChoices.Sample();
    private int[] sampleOffsets;
    private ItemStack replaySample;
    private int replayFacing;
    private ItemStack directHatch;
    private boolean clearing;

    boolean removeHatch(HologramAdjustPick.Pick hit) {
        if (active()) return direct();
        clearing = true;
        directHatch = ItemStack.copyItemStack(Minecraft.getMinecraft().thePlayer.getHeldItem());
        if (!available()) {
            finish();
            return false;
        }
        pickFromWorld(hit, null);
        if (frozen == null) finish();
        return true;
    }

    private boolean batchSelected;

    boolean direct() {
        return clearing || directHatch != null;
    }

    boolean useHatch(HologramAdjustPick.Pick hit, ItemStack held) {
        if (active()) return direct();
        directHatch = held.copy();
        if (!available()) {
            directHatch = null;
            return false;
        }
        pickFromWorld(hit, held.copy());
        if (frozen == null) directHatch = null;
        return true;
    }

    void tickDirect() {
        if (!direct()) return;
        if (!current(epoch)) {
            finish();
            return;
        }
        step();
    }

    private boolean pendingAdd, pendingSame;
    private boolean openingChannels;
    private Boolean traveling;
    private int candidate = -1, facing = -1, channel, option = -1, pressX, pressY;
    private int startFacing;
    boolean hatchTab;
    private HologramAdjustPick.Pick pendingPick;
    private ItemStack pendingHatch;

    void pickFromWorld(HologramAdjustPick.Pick picked, ItemStack hatch) {
        if (!active()) toggle();
        if (!active()) return;
        boolean edit = hatch == null && HologramFieldScreen.open();
        pendingSame = edit && HologramWorldTools.sameHeld();
        pendingAdd = edit && HologramClient.controlHeld();
        if (ready()) {
            try {
                selectCell(picked.x, picked.y, picked.z, pendingSame, pendingAdd);
                if (hatch != null) offer(hatch);
            } catch (IOException | RuntimeException e) {
                message = reason(e);
            }
            return;
        }
        pendingPick = picked;
        pendingHatch = hatch;
        hatchTab = true;
    }

    private volatile long epoch; // The worker may observe cancellation, never client/world objects.
    private long frameRevision;
    private boolean capturing, installing;
    private String message = "";

    private HologramIsoStructure() {}

    void bind(HologramState display, HologramLibraryClient.DisplaySource input, HologramIsoDeclaration declaration) {
        bound = new WeakReference<>(display);
        source = new WeakReference<>(input);
        original = declaration;
    }

    boolean available() {
        var input = source.get();
        return original != null && bound.get() != null
            && bound.get() == local.display()
            && input != null
            && input.temporary
            && input.nativeReceipt != null
            && input.nativeVersion != null
            && input.nativeVersion.getAsBoolean()
            && local.locked()
            && local.carried()
            && (direct()
                ? (local.hatchShortcut(Minecraft.getMinecraft()) || clearing && local.activeHeld())
                    && ItemStack.areItemStacksEqual(directHatch, Minecraft.getMinecraft().thePlayer.getHeldItem())
                : local.activeHeld() || HologramFieldScreen.emptyDraft() && local.draftProjector() != null)
            && !local.submitting()
            && local.completed() == 0
            && local.queue()
                .others()
                .isEmpty();
    }

    boolean active() {
        if (frozen != null && (!available() || !frozen.draftCurrent())) finish();
        return frozen != null;
    }

    // The native receipt is checked again at the handoff, not just when the player opened this panel.
    private boolean current(long ticket) {
        var input = source.get();
        var mc = Minecraft.getMinecraft();
        return ticket == epoch && active()
            && input == frozen.source()
            && input.nativeVersion != null
            && input.nativeVersion.getAsBoolean()
            && !mc.gameSettings.hideGUI
            && (direct() ? mc.currentScreen == null && mc.inGameHasFocus && !HologramIsometricCamera.INSTANCE.active()
                : HologramFieldScreen.open()
                    || mc.currentScreen == null && mc.inGameHasFocus && HologramIsometricCamera.INSTANCE.active());
    }

    void toggle() {
        if (active()) {
            finish();
            return;
        }
        if (!available()) {
            HologramClient.selectionNotice(
                HologramIsoDeclaration.unavailable()
                    .getMessage());
            return;
        }
        var receipt = local.freeze(HologramLocalPlacement.reviewOptions());
        if (receipt == null || receipt.source() != source.get() || !receipt.draftCurrent()) {
            HologramClient.selectionNotice(tr("changed", "投影已变化，请重新选择。"));
            return;
        }
        frozen = receipt;
        if (!current(epoch)) {
            finish();
            HologramClient.selectionNotice(tr("changed", "投影已变化，请重新选择。"));
            return;
        }
        try {
            plan = new HologramIsoDeclaration.Plan(original, local.draftProjector());
            message = tr("reading", "正在读取原生结构…");
        } catch (IOException | RuntimeException | LinkageError e) {
            finish();
            HologramClient.selectionNotice(reason(e));
        }
    }

    boolean escape() {
        if (!active()) return false;
        finish();
        return true;
    }

    void finish() {
        ++epoch;
        cancel();
        if (plan != null) plan.close();
        if (replay != null) replay.close();
        directHatch = null;
        clearing = false;
        frozen = null;
        originalSelection();
        plan = replay = null;
        traveling = null;
        revised = null;
        installing = false;
        message = "";
    }

    private void originalSelection() {
        cell = null;
        candidate = facing = option = -1;
        channel = 0;
        hatchTab = false;
        pendingPick = null;
        pendingHatch = null;
        selection = null;
        sample.clear();
        sampleOffsets = null;
        replaySample = null;
        pendingAdd = pendingSame = openingChannels = false;
    }

    private static String tr(String key, String fallback, Object... args) {
        return HologramUiText.projectorOr("native.iso.structure." + key, fallback, args);
    }

    private static String reason(Throwable e) {
        return e.getMessage() == null || e.getMessage()
            .isEmpty() ? tr("invalid", "当前选择不能用于这份原生结构。") : HologramNativeUiText.reason(e.getMessage());
    }

    private void step() {
        if (installing) return;
        try {
            if (replay != null) {
                replay.step();
                if (replay.state == null) return;
                if (replaySample != null && !sampleReplayed()) throw HologramIsoDeclaration.invalidChoice();
                if (channelDirty() && !HologramIsoDeclaration.channelReplayed(replay.state.data, capability(), option))
                    throw HologramIsoDeclaration.invalidChoice();
                if (candidateDirty() && selection.multi()) {
                    for (int index : selection.cells.indices()) {
                        var old = plan.state.cells.get(index);
                        var after = replay.at(old.dx, old.dy, old.dz);
                        int direction = HologramHatchBatch.preservedFacing(old);
                        if (after == null || !HologramLocalControllerEdits.matchesCandidate(after.targetStack, model())
                            || direction >= 0 && after.targetFacing != direction)
                            throw HologramIsoDeclaration.invalidChoice();
                    }
                } else if (candidateDirty()) {
                    var result = replay.at(cell.dx, cell.dy, cell.dz);
                    if (result == null || !HologramLocalControllerEdits.matchesCandidate(result.targetStack, model())
                        || facing >= 0 && result.targetFacing != facing) throw HologramIsoDeclaration.invalidChoice();
                }
                long ticket = epoch;
                if (!current(ticket)) {
                    finish();
                    return;
                }
                var spot = local.spot();
                var prior = original;
                var direction = traveling;
                revised.selectedOffsets = sampleOffsets == null ? selection.offsets() : sampleOffsets;
                revised.history = prior.history;
                boolean channels = !hatchTab;
                installing = true;
                HologramLibraryClient.INSTANCE.prepareCarriedPlacement(
                    replay.state,
                    revised.controller,
                    revised,
                    new HologramIsoDeclaration.Replacement(frozen, spot, () -> epoch == ticket, () -> current(ticket)),
                    () -> {
                        if (ticket != epoch) return;
                        if (direction == null) prior.history.record(prior.settings);
                        else prior.history.travel(direction, prior.settings);
                        boolean reopen = !direct();
                        finish();
                        if (reopen) {
                            toggle();
                            openingChannels = channels;
                        }
                        HologramClient.selectionNotice(tr("updated", "投影已更新。"));
                    },
                    error -> { if (ticket == epoch) rejected(HologramNativeUiText.reason(error)); });
                return;
            }
            if (plan.state == null) {
                plan.step();
                if (plan.state != null) {
                    var caps = state().data.getTagList("capabilities", 10);
                    for (int i = 0; i < caps.tagCount(); i++) if (allowed(caps.getCompoundTagAt(i))) {
                        channel = i;
                        break;
                    }
                    resetOption();
                    message = tr("pick", "左键选格；拖动仓室可改变朝向。");
                    selection = new HologramControllerSelection(
                        state(),
                        new HologramSelection(),
                        original.selectedOffsets);
                    if (pendingPick != null) {
                        var hit = pendingPick;
                        var hatch = pendingHatch;
                        pendingPick = null;
                        pendingHatch = null;
                        selectCell(hit.x, hit.y, hit.z, pendingSame, pendingAdd);
                        if (clearing) {
                            ItemStack casing = plan.casing(cell);
                            int index = casing == null ? -1 : cell.candidateIndex(casing);
                            if (index < 0) throw HologramIsoDeclaration.invalidChoice();
                            choose(false, index);
                        } else if (hatch != null) offer(hatch);
                        if (direct()) {
                            if (!candidateDirty()) {
                                finish();
                                HologramClient.selectionNotice(
                                    HologramUiText.projectorOr("native.selection.batch_same", "所选 %s 格已是此型号。", 1));
                                return;
                            }
                            apply();
                        }
                    } else if (selection.primary() != null) {
                        selectionChanged();
                        openTool(openingChannels);
                    }
                }
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            String notice = reason(e);
            if (plan == null || plan.state == null) {
                finish();
                HologramClient.selectionNotice(notice);
            } else rejected(notice);
        }
    }

    private void rejected(String why) {
        if (direct()) {
            finish();
            HologramClient.selectionNotice(why);
            return;
        }
        if (replay != null) replay.close();
        replay = null;
        sampleOffsets = null;
        replaySample = null;
        traveling = null;
        revised = null;
        installing = false;
        message = why;
    }

    private ItemStack model() {
        return cell == null || candidate < 0 || candidate >= cell.candidates.size() ? null
            : cell.candidates.get(candidate);
    }

    private int initialFacing() {
        return cell == null || !HologramLocalControllerEdits.isNativeHatch(cell.targetStack) ? -1 : cell.hatchFacing;
    }

    private boolean candidateDirty() {
        var selected = model();
        if (selection != null && selection.multi()) return batchSelected && selected != null;
        return selected != null && (!HologramLocalControllerEdits.matchesCandidate(selected, cell.targetStack)
            || facing != initialFacing());
    }

    NBTTagCompound capability() {
        if (plan == null || plan.state == null) return null;
        var caps = plan.state.data.getTagList("capabilities", 10);
        return channel >= 0 && channel < caps.tagCount() ? caps.getCompoundTagAt(channel) : null;
    }

    private void resetOption() {
        var cap = capability();
        option = cap == null ? -1 : HologramChannelChoices.selected(cap);
    }

    private boolean channelDirty() {
        var cap = capability();
        return cap != null && option >= 0 && option != HologramChannelChoices.selected(cap);
    }

    void travel(boolean forward) {
        if (!ready() || dirty() || !current(epoch)) return;
        var settings = original.history.peek(forward);
        if (settings == null) return;
        try {
            var next = new HologramIsoDeclaration(original.controller, settings);
            replay = new HologramIsoDeclaration.Plan(next, local.draftProjector());
            revised = next;
            traveling = forward;
        } catch (IOException | RuntimeException e) {
            rejected(reason(e));
        }
    }

    private void apply() throws IOException {
        if (!current(epoch) || !candidateDirty() && !channelDirty()) return;
        var next = new HologramIsoDeclaration(original.controller, original.settings);
        if (candidateDirty() && selection.multi()) plan.batch(next.settings, selection.cells, model());
        else if (candidateDirty()) plan.choose(next.settings, cell, model(), facing);
        if (channelDirty() && !HologramIsoDeclaration.setChannel(next.settings, capability(), option))
            throw HologramIsoDeclaration.invalidChoice();
        replay = new HologramIsoDeclaration.Plan(next, local.draftProjector());
        revised = next;
        message = tr("checking", "正在更新投影…");
    }

    private void offer(ItemStack hatch) throws IOException {
        int index = cell == null ? -1 : cell.candidateIndex(hatch);
        if (index < 0 || !HologramLocalControllerEdits.matchesCandidate(cell.candidates.get(index), hatch)
            || !HologramLocalControllerEdits.canPinNativeTarget(cell, hatch)
            || plan.facings(cell, hatch).length == 0) throw HologramIsoDeclaration.invalidChoice();
        choose(false, index);
    }

    HologramControllerSelection selection() {
        return selection;
    }

    void openTool(boolean channels) {
        if (!active()) toggle();
        if (!active()) return;
        openingChannels = channels;
        hatchTab = !channels;
        if (channels && selection != null && !channelDirty()) {
            int index = selection.uniqueChannel();
            if (index >= 0) choose(true, index);
        }
    }

    void pickFromIso(HologramAdjustPick.Pick pick) {
        pickFromWorld(pick, null);
        pendingAdd = HologramClient.controlHeld();
        pendingSame = HologramWorldTools.sameHeld();
    }

    private void selectCell(int x, int y, int z, boolean same, boolean additive) throws IOException {
        var picked = plan.at(x, y, z);
        if (picked == null) return;
        if (direct()) {
            selection.pick(picked.index, same, additive);
            selectionChanged();
        } else
            if (HologramWorldTools.point(selection, picked.index, same, additive) || cell == null) selectionChanged();
        hatchTab = true;
    }

    void selectionChanged() throws IOException {
        original.selectedOffsets = selection.offsets();
        var next = selection.primary();
        batchSelected = false;
        cell = null;
        candidate = facing = -1;
        if (next != null) cell = plan.details(next.dx, next.dy, next.dz, original.settings);
        candidate = cell == null ? -1 : cell.candidateIndex(cell.targetStack);
        facing = initialFacing();
        message = cell == null ? tr("pick", "左键选格；拖动仓室可改变朝向。")
            : tr("cell", "位置 %1$s, %2$s, %3$s", cell.dx, cell.dy, cell.dz);
    }

    @Override
    public boolean contains(int x, int y) {
        return active();
    }

    @Override
    public void press(int x, int y, int button) {
        if (button != 0 || !active() || replay != null || installing) return;
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (frame == null) return;
        var hit = HologramWorldTools.hit(frame, x, y, null);
        if (hit == null || !dirty() && HologramProjectionInput.moveGesture(frame.ownerEpoch(), x, y)
            || plan.state == null) return;
        pressX = x;
        pressY = y;
        frameRevision = frame.transformRevision();
        try {
            selectCell(hit.x, hit.y, hit.z, HologramWorldTools.sameHeld(), HologramClient.controlHeld());
            startFacing = facing;
            capturing = !selection.multi() && model() != null && HologramLocalControllerEdits.isNativeHatch(model());
        } catch (IOException | RuntimeException e) {
            message = reason(e);
        }
    }

    @Override
    public void release(int x, int y, int button) {
        if (button != 0 || !active()) {
            cancel();
            return;
        }
        if (capturing) drag(x, y);
        capturing = false;
        cancel();
    }

    @Override
    public void cancel() {
        if (capturing) facing = startFacing;
        capturing = false;
    }

    @Override
    public void drag(int x, int y) {
        if (!capturing || !active() || cell == null || model() == null) return;
        var f = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (f == null || f.transformRevision() != frameRevision) {
            cancel();
            return;
        }
        try {
            int[] legal = plan.facings(cell, model());
            int[] at = local.anchor();
            var viewport = new ViewportCoordinates(0, 0, f.scaledWidth(), f.scaledHeight());
            var center = f.project(at[0] + .5, at[1] + .5, at[2] + .5);
            double[] sx = new double[6], sy = new double[6];
            for (int direction : legal) {
                if (direction < 0 || direction >= 6) continue;
                var face = ForgeDirection.getOrientation(direction);
                int[] v = local.previewPose()
                    .apply(face.offsetX, face.offsetY, face.offsetZ);
                var end = f.project(at[0] + .5 + v[0], at[1] + .5 + v[1], at[2] + .5 + v[2]);
                sx[direction] = viewport.screenX(end.ndcX()) - viewport.screenX(center.ndcX());
                sy[direction] = viewport.screenY(end.ndcY()) - viewport.screenY(center.ndcY());
            }
            int choice = dragFacing(x - pressX, y - pressY, legal, sx, sy);
            if (choice >= 0) facing = choice;
        } catch (IOException | RuntimeException e) {
            message = reason(e);
        }
    }

    // Only a deliberate gesture near a visible projected axis can select a declared direction.
    static int dragFacing(int dx, int dy, int[] legal, double[] sx, double[] sy) {
        double length = Math.hypot(dx, dy);
        if (length < 6) return -1;
        int chosen = -1;
        double best = .72;
        for (int f : legal) {
            if (f < 0 || f >= 6) continue;
            double magnitude = Math.hypot(sx[f], sy[f]);
            if (magnitude < .5) continue;
            double dot = (dx * sx[f] + dy * sy[f]) / (length * magnitude);
            if (dot > best + .0001) {
                chosen = f;
                best = dot;
            }
        }
        return chosen;
    }

    HologramState state() {
        return plan == null ? null : plan.state;
    }

    HologramState.Cell selectedCell() {
        return cell;
    }

    int facing() {
        return facing;
    }

    String message() {
        return message;
    }

    boolean ready() {
        return active() && state() != null && replay == null && !installing;
    }

    boolean dirty() {
        return candidateDirty() || channelDirty();
    }

    boolean allowed(NBTTagCompound cap) {
        return cap != null && cap.getBoolean("editable")
            && !"hatchCandidate".equals(cap.getString("kind"))
            && cap.getTagList("options", 10)
                .tagCount() > 0;
    }

    int selected(boolean groups) {
        return groups ? channel : hatchTab ? candidate : option;
    }

    void choose(boolean groups, int index) {
        if (!ready()) return;
        if (groups) {
            channel = index;
            resetOption();
        } else if (hatchTab) {
            if (cell == null || index < 0 || index >= cell.candidates.size()) return;
            batchSelected = selection.multi();
            candidate = index;
            facing = HologramLocalControllerEdits.matchesCandidate(model(), cell.targetStack) ? initialFacing() : -1;
        } else if (allowed(capability())) option = index;
        message = "";
    }

    void control(boolean applyChoice) {
        if (!ready()) return;
        try {
            if (applyChoice) {
                apply();
                return;
            }
            if (cell == null || model() == null || selection.multi()) return;
            int[] legal = plan.facings(cell, model());
            if (legal.length == 0) return;
            int index = -1;
            for (int i = 0; i < legal.length; i++) if (legal[i] == facing) index = i;
            facing = index + 1 < legal.length ? legal[index + 1] : -1;
        } catch (IOException | RuntimeException | LinkageError e) {
            message = reason(e);
        }
    }

    void draw() {
        if (!active()) return;
        step();
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (frame != null && cell != null) marker(frame);
    }

    private void marker(CameraFrame frame) {
        int[] pivot = local.pivot(), anchor = local.anchor();
        int[] offset = local.previewPose()
            .apply(cell.dx - pivot[0], cell.dy - pivot[1], cell.dz - pivot[2]);
        var p = frame.project(anchor[0] + offset[0] + .5, anchor[1] + offset[1] + .5, anchor[2] + offset[2] + .5);
        var v = new ViewportCoordinates(0, 0, frame.scaledWidth(), frame.scaledHeight());
        int x = (int) Math.round(v.screenX(p.ndcX())), y = (int) Math.round(v.screenY(p.ndcY()));
        Gui.drawRect(x - 4, y - 1, x + 5, y + 1, 0xff77ffcb);
        Gui.drawRect(x - 1, y - 4, x + 1, y + 5, 0xff77ffcb);
    }

    static String faceName(int side) {
        return switch (side) {
            case 0 -> tr("down", "下");
            case 1 -> tr("up", "上");
            case 2 -> tr("north", "北");
            case 3 -> tr("south", "南");
            case 4 -> tr("west", "西");
            case 5 -> tr("east", "东");
            default -> tr("auto", "自动朝向");
        };
    }

    Object paletteOwner() {
        return original;
    }

    boolean palettePresets() {
        return ready() && !state().data.getBoolean("virtual");
    }

    void paletteDiscard() {
        if (!ready()) return;
        batchSelected = false;
        candidate = cell == null ? -1 : cell.candidateIndex(cell.targetStack);
        facing = initialFacing();
    }

    /** Check before picking the next point. Busy calls never change selection or enqueue a stale rank. */
    boolean sampleReady() {
        return ready() && !direct() && current(epoch) && !channelDirty();
    }

    int[] sampleFacings(HologramState.Cell target, ItemStack model, int requested) throws IOException {
        int face = requested == -1 ? HologramHatchBatch.preservedFacing(target) : requested;
        int[] legal = plan.facings(target, model);
        if (HologramHatchBatch.compatible(legal, face)) {
            // Keep the carried declaration's exact model admission (not only its displayed offers and facing mask).
            try {
                plan.choose(new NBTTagCompound(), target, model, face);
            } catch (IOException denied) {
                return new int[0];
            }
        }
        return legal;
    }

    boolean sampleReplayed() {
        for (int i = 0; i < sampleOffsets.length; i += 3) {
            int x = sampleOffsets[i], y = sampleOffsets[i + 1], z = sampleOffsets[i + 2];
            var before = plan.at(x, y, z);
            var after = replay.at(x, y, z);
            if (before == null || after == null
                || !HologramLocalControllerEdits.matchesCandidate(after.targetStack, replaySample)) return false;
            if (HologramLocalControllerEdits.isNativeHatch(replaySample)) {
                int face = replayFacing == -1 ? HologramHatchBatch.preservedFacing(before) : replayFacing;
                if (face >= 0 && after.targetFacing != face) return false;
            }
        }
        return true;
    }

    BitSet incompatibleSampleIndices() {
        return sample.incompatible(state(), selection == null ? null : selection.cells);
    }

    void clearSampleConflicts() {
        sample.clear();
    }

    boolean replaceSample(ItemStack stack, int facing) {
        return sampleReady() && applyPalette(null, stack, facing);
    }

    boolean paletteApply(HologramPaletteDetail detail) {
        return applyPalette(detail, null, -1);
    }

    private boolean applyPalette(HologramPaletteDetail detail, ItemStack stack, int requestedFacing) {
        if (!ready() || !current(epoch)) return false;
        try {
            var next = new HologramIsoDeclaration(original.controller, original.settings);
            var state = state();
            if (detail == null || detail.kind == HologramPaletteDetail.Kind.SAMPLE) {
                if (detail != null) stack = detail.verifiedSample(state);
                if (selection == null || !sample.merge(
                    next.settings,
                    state,
                    selection.cells,
                    stack,
                    requestedFacing,
                    c -> plan.details(c.dx, c.dy, c.dz, original.settings),
                    (c, model) -> sampleFacings(c, model, requestedFacing))) {
                    if (detail == null) return false;
                    throw HologramIsoDeclaration.invalidChoice();
                }
            } else switch (detail.kind) {
                case BASIC, CUSTOM, CLEAR -> detail.writePreset(next.settings, state, palettePresets());
                case RESTORE -> {
                    if (selection == null) return false;
                    HologramPaletteChoices.restore(
                        next.settings,
                        state,
                        selection.cells,
                        c -> plan.details(c.dx, c.dy, c.dz, original.settings),
                        plan::paletteDefaultCasing);
                }

                default -> {
                    return false;
                }
            }
            if (channelDirty() && !HologramIsoDeclaration.setChannel(next.settings, capability(), option))
                throw HologramIsoDeclaration.invalidChoice();
            if (HologramScreen.sameControllerTargetInput(original.settings, next.settings)) return true;
            var pending = new HologramIsoDeclaration.Plan(next, local.draftProjector());
            paletteDiscard();
            if (stack != null) {
                replaySample = stack.copy();
                sampleOffsets = selection.cells.controllerOffsets(state);
                replayFacing = requestedFacing;
            }
            revised = next;
            replay = pending;
            return true;
        } catch (IOException | RuntimeException | LinkageError rejected) {
            message = reason(rejected);
            return false;
        }
    }
}
