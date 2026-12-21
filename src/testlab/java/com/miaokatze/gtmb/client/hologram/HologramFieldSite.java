// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;

import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;

import gregtech.api.interfaces.IHeatingCoil;
import gregtech.common.blocks.ItemMachines;

/** Drive the real site reader and miniature, then compare two complete native declarations without paying. */
final class HologramFieldSite {

    private final HologramFieldInput input;
    private final HologramFieldReadback read;
    private final HologramIsoSite site;
    private final HologramFieldScreen field;
    private final JsonObject receipt, rebuilds = new JsonObject();
    private static final long DWELL_NS = 500_000_000L;

    private enum Step {

        OPEN_CHANNEL,
        CHOOSE_COIL,
        APPLY_COIL,
        WAIT_COIL,
        OPEN_HATCH,
        PICK_HATCH,
        VERIFY_PICK,
        CHOOSE_HATCH,
        APPLY_HATCH,
        WAIT_HATCH,
        OPEN_OVERVIEW,
        EXIT,
        DONE;

        boolean rebuilding() {
            return this == WAIT_COIL || this == WAIT_HATCH;
        }
    }

    private final HologramIsoSiteRig.HatchIntent intent = HologramIsoSiteRig.INTENDED_HATCH;
    private final Method capability = watch("capability"), candidate = watch("model");
    private final Field option = HologramFieldReadback.field(HologramIsoSiteEditor.class, "option"),
        facing = HologramFieldReadback.field(HologramIsoSiteEditor.class, "facing");
    private HologramState start, coils;
    private Step stage = Step.OPEN_CHANNEL;
    private int options, groups, models, facings, rank;
    private long since = System.nanoTime(), earliest;
    private JsonObject pending;

    HologramFieldSite(HologramFieldInput input, HologramFieldReadback read, HologramIsoSite site, JsonObject receipt)
        throws ReflectiveOperationException {
        this.input = input;
        this.read = read;
        this.site = site;
        this.field = read.owner();
        this.receipt = receipt;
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
        return stage.name();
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

    private boolean requestRebuild(String name, HologramState before) throws Exception {
        long revision = site.screen.nativeControllerState()
            .targetRevision();
        long sent = System.nanoTime();
        if (!dock(input, Action.SITE_APPLY)) return false;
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
        guardOwner();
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
                    if (dock(input, Action.SITE_GROUP)) require(++groups <= 40, "No real coil channel");
                    return null;
                }
                int i = option.getInt(editor);
                var choices = cap.getTagList("options", 10);
                if (i < 0 || i >= choices.tagCount()) return null;
                if (!selectedCoil(cap)) {
                    if (dock(input, Action.SITE_STEP))
                        require(++options <= choices.tagCount(), "No different tier-3 coil");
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
                input.key(Keyboard.KEY_END, false);
                return go(Step.PICK_HATCH, 0, null);
            }
            case PICK_HATCH -> {
                if (site.page != HologramIsoSite.Page.HATCH || !read.presented(coils)) return null;
                Object mini = read.mini();
                require(Math.abs(read.pitch(mini) - Math.PI / 2) < 1e-9, "Top view shortcut not presented");
                rank = new HologramRenderGeometry(coils).ordinalAt(intent.x(), intent.y(), intent.z());
                require(
                    rank >= 0 && rank < coils.cells.size() && !coils.cells.get(rank).anchor,
                    "Declared native hatch slot missing");
                var pixel = read.visibleRank(mini, read.bounds(mini), rank);
                require(
                    pixel != null && !HologramDock.INSTANCE.contains(pixel[0], pixel[1]),
                    "Expected fixed top slot absent from the presented mini ISO pick buffer");
                input.click(pixel[0], pixel[1]);
                var row = intent.evidence();
                row.addProperty("bufferRank", rank);
                row.addProperty("xPixel", pixel[0]);
                row.addProperty("yPixel", pixel[1]);
                receipt.add("pick", row);
                return go(Step.VERIFY_PICK, 0, null);
            }
            case VERIFY_PICK -> {
                var selected = editor.selectedCell();
                Object mini = read.mini();
                if (selected == null || !read.presented(coils) || read.selected(mini) != selected.index) return null;
                require(
                    selected.index == rank && selected.x == intent.x()
                        && selected.y == intent.y()
                        && selected.z == intent.z(),
                    "Click selected a different native cell than the independently fixed position");
                receipt.getAsJsonObject("pick")
                    .addProperty("selectedRank", selected.index);
                return go(Step.CHOOSE_HATCH, DWELL_NS, "field-pick");
            }
            case CHOOSE_HATCH -> {
                var selected = editor.selectedCell();
                var stack = (ItemStack) candidate.invoke(editor);
                require(selected != null && selected.index == rank, "Lost the physically picked hatch slot");
                if (!selectedHatch(stack)) {
                    if (dock(input, Action.SITE_STEP))
                        require(++models <= selected.candidates.size(), "No fixed real GT hatch candidate 12737");
                    return null;
                }
                if (facing.getInt(editor) != intent.facing()) {
                    if (dock(input, Action.SITE_GROUP))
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
                return go(Step.OPEN_OVERVIEW, DWELL_NS, "field-hatch");
            }
            case OPEN_OVERVIEW -> {
                if (!dock(input, Action.SITE_OVERVIEW)) return null;
                return go(Step.EXIT, 0, null);
            }
            case EXIT -> {
                if (site.page != HologramIsoSite.Page.OVERVIEW) return null;
                input.key(Keyboard.KEY_ESCAPE, false);
                require(!HologramFieldScreen.open() && HologramIsoSite.get() == null, "Esc left the unpaid site live");
                return go(Step.DONE, 0, "site-done");
            }
            default -> throw new IllegalStateException("Physical site work was already completed");
        }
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
