// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

import gregtech.api.interfaces.IHeatingCoil;
import gregtech.common.blocks.ItemMachines;

/** Drive the real site reader and miniature, then compare two complete native declarations without paying. */
final class HologramFieldSite {

    private final HologramFieldInput input;
    private final HologramFieldReadback read;
    private final HologramIsoSite site;
    private final HologramFieldScreen field;
    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final JsonObject receipt, rebuilds = new JsonObject();
    private final JsonArray modes;
    private final ItemStack tool;
    private final int hotbar, isoKey;
    private static final long DWELL_NS = 500_000_000L;

    private enum Step {

        OPEN_CHANNEL,
        CHOOSE_COIL,
        APPLY_COIL,
        WAIT_COIL,
        OPEN_HATCH,
        CHECK_MONITOR,
        PICK_ISO,
        RETURN_PANEL,
        VERIFY_PICK,
        CHOOSE_HATCH,
        APPLY_HATCH,
        WAIT_HATCH,
        OPEN_OVERVIEW,
        EDITED,
        DONE;

        boolean rebuilding() {
            return this == WAIT_COIL || this == WAIT_HATCH;
        }
    }

    private enum ModeStep {
        LEAVE_FIELD,
        WORLD,
        REENTER,
        FIELD_AGAIN,
        ENTER_ISO,
        ISO_READY,
        LEAVE_ISO,
        FROM_ISO,
        FIELD_ESC,
        WORLD_AFTER_ESC,
        WORLD_ESC,
        CLEARED,
        DONE
    }

    private final HologramIsoSiteRig.HatchIntent intent = HologramIsoSiteRig.INTENDED_HATCH;
    private final Method capability = watch("capability"), candidate = watch("model");
    private final Field option = HologramFieldReadback.field(HologramIsoSiteEditor.class, "option"),
        facing = HologramFieldReadback.field(HologramIsoSiteEditor.class, "facing");
    private HologramState start, coils;
    private Step stage = Step.OPEN_CHANNEL;
    private int options, groups, models, facings, rank;
    private long since = System.nanoTime(), earliest;
    private JsonObject pending, modeInput;
    private HologramState draft;
    private long draftRevision;
    private ModeStep modeStep;
    private HologramFieldScreen reopened;
    private long pickRevision;
    private JsonObject pickReturn;
    private HologramState readyDraft;

    HologramFieldSite(HologramFieldInput input, HologramFieldReadback read, HologramIsoSite site, JsonObject receipt,
        JsonArray modes, ItemStack tool, int hotbar, int isoKey) throws ReflectiveOperationException {
        this.input = input;
        this.read = read;
        this.site = site;
        this.field = read.owner();
        this.receipt = receipt;
        this.modes = modes;
        this.tool = tool;
        this.hotbar = hotbar;
        this.isoKey = isoKey;
        receipt.add("nativeRebuilds", rebuilds);
    }

    private static Method watch(String name) throws ReflectiveOperationException {
        var method = HologramIsoSiteEditor.class.getDeclaredMethod(name);
        method.setAccessible(true);
        return method;
    }

    static boolean dock(HologramFieldInput input, Action action) throws Exception {
        var dock = HologramDock.INSTANCE;
        var face = dock.face();
        if (!dock.visible() || !face.field || !face.enabled(action)) return false;
        int x = dock.x() + face.left(action) + face.width(action) / 2;
        int y = dock.y() + face.top(action) + face.height(action) / 2;
        if (face.width(action) <= 0 || face.height(action) <= 0
            || face.hit(x - dock.x(), y - dock.y()) != action
            || !dock.contains(x, y)) return false;
        input.click(x, y);
        return true;
    }

    String stepName() {
        return modeStep == null ? stage.name() : modeStep.name();
    }

    private String go(Step next, long dwell, String shot) {
        stage = next;
        since = System.nanoTime();
        earliest = since + dwell;
        receipt.addProperty("siteStep", next.name());
        return shot;
    }

    private void guardOwner() throws IllegalAccessException {
        require(read.foreground() && read.owner() == field, "5D " + stage + ": original Field is not foreground");
        require(HologramIsoSite.get() == site, "5D " + stage + ": original physical site was lost or replaced");
    }

    private boolean selectedCoil(NBTTagCompound cap) throws IllegalAccessException {
        if (cap == null || !"coil".equals(cap.getString("id"))) return false;
        int index = option.getInt(site.editor);
        var choices = cap.getTagList("options", 10);
        if (index < 0 || index >= choices.tagCount()) return false;
        var choice = choices.getCompoundTagAt(index);
        return choice.getBoolean("present") && choice.getInteger("value") == 3 && cap.getInteger("current") != 3;
    }

    private boolean selectedHatch(ItemStack stack) {
        return stack != null && stack.getItem() instanceof ItemMachines && stack.getItemDamage() == intent.id();
    }

    private boolean paletteClick(int index) throws Exception {
        var palette = HologramChoicePanel.INSTANCE;
        int x = palette.centerX(), y = palette.rowY(index);
        if (y == 0) return false;
        if (y < 0) {
            x = palette.pageX(y == -2);
            y = palette.applyY();
        }
        require(palette.contains(x, y), "Choice list did not own the requested row");
        input.click(x, y);
        return true;
    }

    private boolean requestRebuild(String name, HologramState before) throws Exception {
        long revision = site.screen.nativeControllerState()
            .targetRevision();
        long sent = System.nanoTime();
        var palette = HologramChoicePanel.INSTANCE;
        if (!palette.contains(palette.centerX(), palette.applyY())) return false;
        input.click(palette.centerX(), palette.applyY());
        guardOwner();
        long updated = site.screen.nativeControllerState()
            .targetRevision();
        var displayed = site.displayed();
        require(
            updated != revision || displayed != null && displayed != before,
            "5D " + stage + ": Apply did not start a native revision or replace the displayed plan");
        pending = new JsonObject();
        pending.addProperty("requestNs", sent);
        pending.addProperty("beforeRevision", revision);
        pending.addProperty("admittedRevision", updated);
        pending.addProperty("sawUnready", !site.screen.siteReady());
        rebuilds.add(name, pending);
        return true;
    }

    private void finishRebuild() {
        require(pending != null, "5D " + stage + ": missing rebuild request");
        pending.addProperty("readyNs", System.nanoTime());
        pending.addProperty("editable", true); // latch only after guard + native content validation
        pending = null;
    }

    String advance() throws Exception {
        long now = System.nanoTime();
        if (stage == Step.PICK_ISO || stage == Step.RETURN_PANEL || stage == Step.VERIFY_PICK) {
            require(HologramIsoSite.get() == site && read.owner() == field, "ISO pick lost the shared panel or site");
        } else guardOwner();
        boolean ready = site.screen.siteReady();
        require(now - since < 45_000_000_000L, "5D site timed out at " + stage + " (native ready=" + ready + ")");
        if (!ready && stage.rebuilding()) {
            require(pending != null, "5D " + stage + ": not-ready without a dispatched native Apply");
            pending.addProperty("sawUnready", true);
            return null;
        }
        // Recompute is not a permission waiver. With ready back, the full production predicate is required again.
        require(ready, "5D " + stage + ": native target not ready outside a rebuild wait");
        require(site.editable(), "5D " + stage + ": native target ready but no longer editable");
        if (now < earliest) return null;
        var editor = site.editor;
        var state = site.displayed();
        switch (stage) {
            case OPEN_CHANNEL -> {
                if (state == null || !read.presented(state) || !dock(input, Action.SITE_CHANNEL)) return null;
                start = state;
                require(
                    coilCount(start, 1) == 16 && start.data.getTagList("nativeHatchChoices", 10)
                        .tagCount() == 0,
                    "Unexpected starting high furnace recipe");
                return go(Step.CHOOSE_COIL, 0, null);
            }
            case CHOOSE_COIL -> {
                if (site.page != HologramIsoSite.Page.CHANNEL) return null;
                var cap = (NBTTagCompound) capability.invoke(editor);
                if (cap == null || !"coil".equals(cap.getString("id"))) {
                    var palette = HologramChoicePanel.INSTANCE;
                    if (!palette.contains(palette.centerX(), palette.facingY())) return null;
                    require(++groups <= 40, "No real coil channel in the left panel");
                    if (!HologramFieldReadback.field(HologramChoicePanel.class, "groups")
                        .getBoolean(palette)) {
                        input.click(palette.centerX(), palette.facingY());
                        return null;
                    }
                    var caps = state.data.getTagList("capabilities", 10);
                    for (int row = 0; row < caps.tagCount(); row++) {
                        if ("coil".equals(
                            caps.getCompoundTagAt(row)
                                .getString("id"))) {
                            if (paletteClick(row)) break;
                        }
                    }
                    return null;
                }
                int i = option.getInt(editor);
                var choices = cap.getTagList("options", 10);
                if (i < 0 || i >= choices.tagCount()) return null;
                if (!selectedCoil(cap)) {
                    for (int row = 0; row < choices.tagCount(); row++) {
                        var choice = choices.getCompoundTagAt(row);
                        if (choice.getBoolean("present") && choice.getInteger("value") == 3 && paletteClick(row)) {
                            require(++options <= choices.tagCount(), "No different tier-3 coil");
                            break;
                        }
                    }
                    return null;
                }
                return go(Step.APPLY_COIL, DWELL_NS, "field-channel-choice");
            }
            case APPLY_COIL -> {
                require(
                    site.page == HologramIsoSite.Page.CHANNEL && state != null
                        && selectedCoil((NBTTagCompound) capability.invoke(editor)),
                    "Tier-3 coil changed before Apply");
                if (!requestRebuild("channel", state)) return null;
                return go(Step.WAIT_COIL, DWELL_NS, "field-channel-apply");
            }
            case WAIT_COIL -> {
                if (state == null || state == start
                    || state.data.getCompoundTag("channels")
                        .getInteger("coil") != 3
                    || !read.presented(state)) return null;
                require(
                    coilCount(state, 3) == 16 && changed(start, state) == 16,
                    "Coil choice did not replace exactly the two rings");
                coils = state;
                var row = new JsonObject();
                row.addProperty("beforeTier", 1);
                row.addProperty("appliedTier", 3);
                row.addProperty("changedCells", 16);
                receipt.add("channel", row);
                finishRebuild();
                return go(Step.OPEN_HATCH, DWELL_NS, "field-channel");
            }
            case OPEN_HATCH -> {
                if (!dock(input, Action.SITE_HATCH)) return null;
                return go(Step.CHECK_MONITOR, 0, null);
            }
            case CHECK_MONITOR -> {
                if (site.page != HologramIsoSite.Page.HATCH || !read.presented(coils)) return null;
                var b = read.bounds(read.mini());
                require(!HologramDock.INSTANCE.contains(b.cx(), b.cy()), "Dock obscures inset input");
                var before = editor.selectedCell();
                int preview = site.screen.ui.preview.selected;
                pickRevision = site.screen.nativeControllerState()
                    .targetRevision();
                boolean dirty = site.dirty, pending = editor.pending();
                input.click(b.cx(), b.cy());
                input.pointer(b.cx(), b.cy(), -1, false, 1);
                require(
                    before == editor.selectedCell() && preview == site.screen.ui.preview.selected
                        && site.displayed() == coils
                        && site.dirty == dirty
                        && editor.pending() == pending
                        && site.screen.nativeControllerState()
                            .targetRevision() == pickRevision,
                    "Read-only inset selected a hatch or altered the native draft");
                receipt.addProperty("monitorKeptSiteSelection", true);
                input.key(isoKey, false);
                return go(Step.PICK_ISO, 0, null);
            }
            case PICK_ISO -> {
                var frame = camera.navigationFrame();
                if (frame == null) return null;
                require(
                    state == coils && site.page == HologramIsoSite.Page.HATCH
                        && site.screen.nativeControllerState()
                            .targetRevision() == pickRevision,
                    "ISO replaced hatch draft");
                rank = new HologramRenderGeometry(coils).ordinalAt(intent.x(), intent.y(), intent.z());
                require(
                    rank >= 0 && rank < coils.cells.size() && !coils.cells.get(rank).anchor,
                    "Declared fixed hatch missing");
                // Aim at the fixed top block in the main viewport, not the read-only inset or a direct editor mutator.
                for (double dy : new double[] { .9, .5 }) {
                    var point = frame.project(intent.x() + .5, intent.y() + dy, intent.z() + .5);
                    int x = (int) ((1 + point.ndcX()) * frame.scaledWidth() / 2);
                    int y = (int) ((1 - point.ndcY()) * frame.scaledHeight() / 2);
                    if (x < 0 || y < 0
                        || x >= frame.scaledWidth()
                        || y >= frame.scaledHeight()
                        || HologramDock.INSTANCE.contains(x, y)) continue;
                    var ray = HologramAdjust.interval(frame, x, y);
                    var hit = HologramAdjustPick.pick(
                        coils,
                        new int[] { site.x, site.y, site.z },
                        new com.miaokatze.gtmb.hologram.HologramPreviewPose(),
                        ray,
                        frame.displayedSlice());
                    if (hit == null || hit.x != intent.x()
                        || hit.y != intent.y()
                        || hit.z != intent.z()
                        || !camera.visibleSiteCell(frame, ray, hit, x, y)) continue;
                    input.isoClick(frame, x, y);
                    var selected = editor.selectedCell();
                    require(
                        selected != null && selected.index == rank
                            && selected.x == intent.x()
                            && selected.y == intent.y()
                            && selected.z == intent.z(),
                        "Main ISO selected another cell");
                    var row = intent.evidence();
                    row.addProperty("viewport", frame.ownerId());
                    row.addProperty("expectedRank", rank);
                    row.addProperty("selectedRank", selected.index);
                    row.addProperty("xPixel", x);
                    row.addProperty("yPixel", y);
                    receipt.add("pick", row);
                    return go(Step.RETURN_PANEL, DWELL_NS, "field-pick");
                }
                return null;
            }
            case RETURN_PANEL -> {
                input.queueIsoReturn(tool, hotbar, site, isoKey);
                return go(Step.VERIFY_PICK, 0, null);
            }
            case VERIFY_PICK -> {
                if (pickReturn == null) pickReturn = input.takeWorldResult();
                if (pickReturn == null || !read.foreground() || !read.presented(coils)) return null;
                var selected = editor.selectedCell();
                require(
                    selected != null && selected.index == rank
                        && site.screen.ui.preview.selected == rank
                        && site.screen.nativeControllerState()
                            .targetRevision() == pickRevision,
                    "Panel did not retain the real ISO hatch selection on this draft");
                receipt.getAsJsonObject("pick")
                    .addProperty("panelRank", selected.index);
                receipt.getAsJsonObject("pick")
                    .add("panelReturn", pickReturn);
                return go(Step.CHOOSE_HATCH, 0, null);
            }
            case CHOOSE_HATCH -> {
                var selected = editor.selectedCell();
                var stack = (ItemStack) candidate.invoke(editor);
                require(
                    selected != null && selected.index == rank,
                    "Lost the hatch slot picked in the main ISO viewport");
                if (!selectedHatch(stack)) {
                    for (int row = 0; row < selected.candidates.size(); row++) {
                        if (selectedHatch(selected.candidates.get(row)) && paletteClick(row)) {
                            require(++models <= selected.candidates.size(), "No fixed real GT hatch candidate 12737");
                            break;
                        }
                    }
                    return null;
                }
                if (facing.getInt(editor) != intent.facing()) {
                    var palette = HologramChoicePanel.INSTANCE;
                    input.click(palette.centerX(), palette.facingY());
                    require(++facings <= 7, "Fixed hatch facing DOWN not selectable");
                    return null;
                }
                return go(Step.APPLY_HATCH, DWELL_NS, "field-hatch-choice");
            }
            case APPLY_HATCH -> {
                var selected = editor.selectedCell();
                require(
                    state != null && site.page == HologramIsoSite.Page.HATCH
                        && selected != null
                        && selected.index == rank
                        && selectedHatch((ItemStack) candidate.invoke(editor))
                        && facing.getInt(editor) == intent.facing(),
                    "The fixed hatch selection changed before Apply");
                if (!requestRebuild("hatch", state)) return null;
                return go(Step.WAIT_HATCH, DWELL_NS, "field-hatch-apply");
            }
            case WAIT_HATCH -> {
                if (state == null || state == coils || !read.presented(state)) return null;
                var actual = at(state, intent.x(), intent.y(), intent.z());
                if (actual == null || actual.targetStack == null) return null;
                require(
                    state.data.getTagList("nativeHatchChoices", 10)
                        .tagCount() == 1 && changed(coils, state) == 1
                        && actual.targetStack.getItem() instanceof ItemMachines
                        && intent.matches(
                            actual.x,
                            actual.y,
                            actual.z,
                            actual.targetStack.getItemDamage(),
                            actual.targetFacing),
                    "Applying hatch differed from fixed native model, location or facing");
                receipt.add(
                    "unpaidHatch",
                    new HologramIsoSiteRig.HatchIntent(
                        actual.x,
                        actual.y,
                        actual.z,
                        actual.targetStack.getItemDamage(),
                        actual.targetFacing).evidence());
                finishRebuild();
                readyDraft = state;
                return go(Step.OPEN_OVERVIEW, DWELL_NS, "field-hatch");
            }
            case OPEN_OVERVIEW -> {
                if (!dock(input, Action.SITE_OVERVIEW)) return null;
                return go(Step.EDITED, 0, null);
            }
            case EDITED -> {
                if (site.page != HologramIsoSite.Page.OVERVIEW || state == null || !read.presented(state)) return null;
                require(state == readyDraft && site.dirty, "Going to overview changed the applied unpaid draft");
                return go(Step.DONE, 0, "site-edits-done");
            }
            default -> throw new IllegalStateException("Physical site work was already completed");
        }
    }

    void beginModes() throws IllegalAccessException {
        guardOwner();
        require(
            stage == Step.DONE && modeStep == null && site.displayed() == readyDraft,
            "Panel/two-view regression needs the finished unpaid edits");
        draft = readyDraft;
        draftRevision = site.screen.nativeControllerState()
            .targetRevision();
        recordMode("edited-field", "field", true);
        move(ModeStep.LEAVE_FIELD, null);
    }

    private String move(ModeStep next, String shot) {
        modeStep = next;
        since = System.nanoTime();
        earliest = since + (shot == null ? 0 : DWELL_NS);
        receipt.addProperty("modeStep", next.name());
        return shot;
    }

    private boolean ordinary() throws IllegalAccessException {
        return input.ordinary() && read.owner() == null;
    }

    private void sameDraft() {
        require(
            HologramIsoSite.get() == site && site.editable()
                && site.dirty
                && !site.editor.pending()
                && site.displayed() == draft
                && site.screen.nativeControllerState()
                    .targetRevision() == draftRevision
                && mc.thePlayer.getHeldItem() == tool
                && mc.thePlayer.inventory.currentItem == hotbar,
            "Changed site, editable unpaid draft, revision or original projector during " + modeStep);
    }

    private void recordMode(String step, String mode, boolean retained) throws IllegalAccessException {
        if (retained) sameDraft();
        var row = read.modeEvidence(step, mode, retained ? site : null, modeInput);
        if (retained) {
            var observed = site.displayed();
            int tier = observed.data.getCompoundTag("channels")
                .getInteger("coil");
            var hatch = at(observed, intent.x(), intent.y(), intent.z());
            int coilsInDraft = coilCount(observed, tier);
            require(
                tier == 3 && coilsInDraft == 16
                    && hatch != null
                    && hatch.targetStack != null
                    && hatch.targetStack.getItem() instanceof ItemMachines
                    && observed.data.getTagList("nativeHatchChoices", 10)
                        .tagCount() == 1
                    && intent.matches(hatch.x, hatch.y, hatch.z, hatch.targetStack.getItemDamage(), hatch.targetFacing),
                "A retained draft no longer has the two applied native changes");
            var proof = new JsonObject();
            proof.addProperty("identity", System.identityHashCode(observed));
            proof.addProperty(
                "revision",
                site.screen.nativeControllerState()
                    .targetRevision());
            proof.addProperty("dirty", site.dirty);
            proof.addProperty("coilTier", tier);
            proof.addProperty("coilCells", coilsInDraft);
            proof.add(
                "hatch",
                new HologramIsoSiteRig.HatchIntent(
                    hatch.x,
                    hatch.y,
                    hatch.z,
                    hatch.targetStack.getItemDamage(),
                    hatch.targetFacing).evidence());
            row.add("draft", proof);
        }
        row.addProperty("ns", System.nanoTime());
        modes.add(row);
        modeInput = null;
    }

    String advanceModes() throws Exception {
        long now = System.nanoTime();
        require(now - since < 45_000_000_000L, "5D site mode transition timed out at " + modeStep);
        if (now < earliest) return null;
        switch (modeStep) {
            case LEAVE_FIELD -> {
                guardOwner();
                sameDraft();
                modeInput = input.key(isoKey, true);
                return move(ModeStep.WORLD, null);
            }
            case WORLD -> {
                if (!ordinary()) return null;
                recordMode("retain-ordinary", "ordinary", true);
                return move(ModeStep.REENTER, "field-site-kept-world");
            }
            case REENTER -> {
                require(ordinary(), "Expected the retained ordinary first-person view");
                sameDraft();
                modeInput = input.key(isoKey, true);
                return move(ModeStep.FIELD_AGAIN, null);
            }
            case FIELD_AGAIN -> {
                if (!read.presented(draft)) return null;
                reopened = read.owner();
                require(reopened != field, "Shift+V did not retire the former Field screen");
                recordMode("retain-field", "field", true);
                return move(ModeStep.ENTER_ISO, "field-site-reenter");
            }
            case ENTER_ISO -> {
                require(read.foreground() && read.owner() == reopened, "Lost the reopened Field before V");
                sameDraft();
                modeInput = input.key(isoKey, false);
                return move(ModeStep.ISO_READY, null);
            }
            case ISO_READY -> {
                var frame = WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld);
                var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
                if (mc.currentScreen != null || !camera.active()
                    || camera.transitioning()
                    || frame == null
                    || !frame.pickReady()
                    || shown == null
                    || shown.state != draft
                    || shown.lists <= 0
                    || shown.geometry < 33) return null;
                // Two air cells and the real installed controller are never ghost geometry.
                require(
                    shown.geometry == 33 && !draft.data.getBoolean("virtual"),
                    "Expected all 33 projected EBF shell blocks, got " + shown.geometry);
                receipt.addProperty("projectedShellCells", shown.geometry);
                require(
                    HologramIsometricCamera.OWNER.equals(frame.ownerId()) && read.owner() == reopened
                        && shown.anchorX == site.x
                        && shown.anchorY == site.y
                        && shown.anchorZ == site.z,
                    "Main ISO lost the physical draft or the returning Field screen");
                recordMode("retain-iso", "iso", true);
                return move(ModeStep.LEAVE_ISO, "field-site-iso");
            }
            case LEAVE_ISO -> {
                sameDraft();
                input.queueIsoReturn(tool, hotbar, site, isoKey);
                return move(ModeStep.FROM_ISO, null);
            }
            case FROM_ISO -> {
                if (modeInput == null) modeInput = input.takeWorldResult();
                if (modeInput == null || camera.active() || camera.transitioning() || !read.presented(draft))
                    return null;
                require(read.owner() == reopened, "Main ISO did not return directly to the same Field");
                recordMode("return-field", "field", true);
                return move(ModeStep.FIELD_ESC, "field-site-iso-return");
            }
            case FIELD_ESC -> {
                require(
                    read.foreground() && read.owner() == reopened && site.page == HologramIsoSite.Page.OVERVIEW,
                    "Field Esc must start at the edited overview");
                sameDraft();
                modeInput = input.key(Keyboard.KEY_ESCAPE, false);
                return move(ModeStep.WORLD_AFTER_ESC, null);
            }
            case WORLD_AFTER_ESC -> {
                if (!ordinary()) return null;
                recordMode("retain-after-field-esc", "ordinary", true);
                return move(ModeStep.WORLD_ESC, "field-site-first-esc");
            }
            case WORLD_ESC -> {
                require(ordinary(), "Second Esc must come from ordinary first person");
                sameDraft();
                input.queueSiteEscape(tool, hotbar, site);
                return move(ModeStep.CLEARED, null);
            }
            case CLEARED -> {
                if (modeInput == null) modeInput = input.takeWorldResult();
                if (modeInput == null || !ordinary()) return null;
                recordMode("clear-after-world-esc", "ordinary", false);
                return move(ModeStep.DONE, "field-site-cleared");
            }
            default -> throw new IllegalStateException("Physical site mode checks were already completed");
        }
    }

    boolean siteCleared() {
        return modeStep == ModeStep.DONE;
    }

    private static int coilCount(HologramState state, int tier) {
        int n = 0;
        for (var c : state.cells) if (c.block(false) instanceof IHeatingCoil coil) {
            var level = coil.getCoilHeat(c.wantMeta);
            if (level != null && level.getTier() + 1 == tier) n++;
        }
        return n;
    }

    private static HologramState.Cell at(HologramState state, int x, int y, int z) {
        int i = new HologramRenderGeometry(state).ordinalAt(x, y, z);
        return i < 0 || i >= state.cells.size() ? null : state.cells.get(i);
    }

    private static int changed(HologramState before, HologramState after) {
        require(before.cells.size() == after.cells.size(), "Unexpected native plan footprint change");
        var lookup = new HologramRenderGeometry(after);
        int n = 0;
        for (var c : before.cells) {
            int i = lookup.ordinalAt(c.x, c.y, c.z);
            require(i >= 0 && i < after.cells.size(), "Native plan lost a physical coordinate");
            var v = after.cells.get(i);
            if (c.block(false) != v.block(false) || c.wantMeta != v.wantMeta
                || c.excluded != v.excluded
                || c.targetFacing != v.targetFacing
                || !ItemStack.areItemStacksEqual(c.targetStack, v.targetStack)) n++;
        }
        return n;
    }
}
