// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.lwjgl.input.Keyboard;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.util.ServerTaskScheduler;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;

/** Extra chapter on the two real EBFs. All gestures go through Core's raw mouse route, not editor setters. */
final class HologramIsoHatchTrayProbe implements AutoCloseable {

    private final Minecraft mc = Minecraft.getMinecraft();
    private HologramIsoSite site;
    private final HologramIsoSiteRig rig;
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final JsonObject physical = new JsonObject();
    private final HologramChoicePanel panel = HologramChoicePanel.INSTANCE;
    private final HologramHatchTrayModel tray = HologramHatchTrayModel.WORLD;
    private final HologramIsoPointer pointer;
    private final HologramTestLabKey ctrl, shift;
    private final HologramConfigurationPresets store;
    private final Path file;
    private final boolean hadDirectory;
    private final byte[] savedFile;
    private final NBTTagCompound savedBar;
    private final int marker;
    private final JsonObject out;
    private final JsonArray trace = new JsonArray();
    private final ItemStack[] models = Arrays.copyOf(HologramIsoHatchBatchProbe.sampleModels(), 2);
    private final int[] slots = { -1, -1 };
    private EntityPlayerMP actor;
    private NBTTagList stock, stockBefore;
    private HologramState.Cell a, b, third, bad;
    private Map<String, NBTTagCompound> before;
    private NBTTagCompound rejectSettings;
    private long hoverUntil;
    private long rejectRevision, started = System.nanoTime();
    private int step = -3;
    private String shot;
    private boolean touchedMarker, lent, closed, mounted, cameraOwned;

    HologramIsoHatchTrayProbe(JsonObject out) throws Exception {
        this.out = out;
        out.add("actions", trace);
        out.add("physicalSite", physical);
        // Only the registered actor's free marker and two empty inventory slots may be borrowed.
        require(
            mc.isIntegratedServerRunning() && "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && mc.currentScreen == null
                && mc.thePlayer.getUniqueID()
                    .toString()
                    .equals(System.getProperty("miaotest.host.actorUuid"))
                && mc.thePlayer.getUniqueID()
                    .equals(
                        mc.getSession()
                            .func_148256_e()
                            .getId())
                && "MiaoHostQA".equals(
                    mc.getSession()
                        .getUsername()),
            "Not the registered disposable ISO save and original account");
        rig = new HologramIsoSiteRig(mc.thePlayer.getUniqueID());
        var directory = mc.mcDataDir.toPath()
            .resolve("config")
            .resolve("gtmb-hologram-presets");
        file = directory.resolve(mc.thePlayer.getUniqueID() + ".nbt");
        hadDirectory = Files.exists(directory);
        store = HologramConfigurationPresets.forClient(mc);
        require(
            store != null && (!Files.exists(file) || Files.isRegularFile(file) && Files.size(file) <= 1_048_576),
            "Unexpected private QA preset store");
        savedFile = Files.exists(file) ? Files.readAllBytes(file) : null;
        if (savedFile != null) CompressedStreamTools.readCompressed(new ByteArrayInputStream(savedFile));
        savedBar = store.hatchBar();
        int empty = 0;
        while (empty < 9 && savedBar.hasKey(Integer.toString(empty))) empty++;
        require(empty < 9 && !savedBar.getBoolean("disabled"), "Need an enabled tray and one unused visible marker");
        marker = empty;
        ctrl = HologramTestLabKey.bind(HologramTestLabKey.Key.CONTROL);
        shift = HologramTestLabKey.bind(HologramTestLabKey.Key.SHIFT);
        require(
            !Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) && !Keyboard.isKeyDown(Keyboard.KEY_LSHIFT)
                && !Keyboard.isKeyDown(Keyboard.KEY_RCONTROL)
                && !Keyboard.isKeyDown(Keyboard.KEY_RSHIFT),
            "Expected idle native modifiers");
        pointer = new HologramIsoPointer(out);
    }

    private String generation;
    private int pairs;
    private final JsonArray bursts = new JsonArray();

    private void pair(CameraFrame frame) throws Exception {
        int model = (pairs + 1) % 2;
        var first = pairs % 2 == 0 ? a : b;
        var second = first == a ? b : a;
        long begin = System.nanoTime();
        var previous = state();
        ctrl.set(true);
        item(frame, slots[model] - 9);
        long click = System.nanoTime();
        require(
            tray.armed() && present(first, models[model]) && state().follows(previous),
            "Inventory replacement must immediately patch its selection");
        if (pairs == 0) checkPlan("bag-first-repeat", a);
        var middle = state();
        pick(frame, second); // Same input turn, without waiting for a tick, a redraw or a ready flag.
        long end = System.nanoTime();
        require(
            present(first, models[model]) && present(second, models[model])
                && state().follows(middle)
                && state().changedIndices.length == 1
                && state().changedIndices[0] == second.index
                && middle.changedIndices.length == 1
                && middle.changedIndices[0] == first.index,
            "Ctrl pair lost a click or refreshed unrelated cells");
        JsonObject row = new JsonObject();
        row.addProperty("firstNs", click - begin);
        row.addProperty("secondNs", end - click);
        row.addProperty("generation", state().data.getString("generation"));
        row.add("plan", wire(plan()));
        bursts.add(row);
        ++pairs;
    }

    boolean advance() throws Exception {
        long limit = step <= 0 ? 12_000_000_000L : 3_000_000_000L;
        if (System.nanoTime() - started > limit) throw new AssertionError(
            "Tray step " + step
                + " stalled"
                + " live="
                + panelReady()
                + " armed="
                + tray.armed()
                + " choices="
                + (site == null ? null
                    : site.screen.isoSiteSettings()
                        .getTagList("nativeHatchChoices", 10)));
        require(mc.currentScreen == null, "Another screen opened during the physical tray case");
        CameraFrame frame = camera.navigationFrame();
        if (step < 0) {
            if (step == -3) {
                if (camera.active() || HologramIsoSite.get() != null) return false; // Original chapter has to retire.
                physical.add("initialWorld", onServer(() -> {
                    var first = rig.stage();
                    mounted = true;
                    return first;
                }));
            } else if (step == -2) {
                if (mc.theWorld.getTileEntity(HologramIsoSiteRig.X, HologramIsoSiteRig.Y, HologramIsoSiteRig.Z) == null
                    || mc.thePlayer
                        .getDistanceSq(HologramIsoSiteRig.X + .5, HologramIsoSiteRig.Y + .5, HologramIsoSiteRig.Z + .5)
                        > 23)
                    return false;
                cameraOwned = true;
                camera.openFromKey();
            } else {
                if (frame == null || camera.transitioning()) return false;
                var p = frame.project(HologramIsoSiteRig.X + .5, HologramIsoSiteRig.Y + .5, HologramIsoSiteRig.Z + .5);
                int x = (int) ((1 + p.ndcX()) * frame.scaledWidth() / 2),
                    y = (int) ((1 - p.ndcY()) * frame.scaledHeight() / 2);
                if (HologramDock.INSTANCE.contains(x, y)) return false;
                pointer.gui(frame, x, y);
                var hit = camera.hit();
                if (hit == null || hit.blockX != HologramIsoSiteRig.X
                    || hit.blockY != HologramIsoSiteRig.Y
                    || hit.blockZ != HologramIsoSiteRig.Z) return false;
                pointer.worldButton(true);
                pointer.worldButton(false);
            }
            ++step;
            started = System.nanoTime();
            return false;
        }
        if (site == null) {
            site = HologramIsoSite.get();
            if (site == null) return false;
            require(
                site.x == HologramIsoSiteRig.X && site.y == HologramIsoSiteRig.Y && site.z == HologramIsoSiteRig.Z,
                "Selected the wrong original controller");
        }
        require(site == HologramIsoSite.get(), "Physical EBF ownership changed");
        if (step >= 3) require(
            site.displayed() != null && generation.equals(state().data.getString("generation")),
            "An ordinary hatch edit hid the projection or recaptured the controller");
        if (step == 5 || step == 6) ctrl.set(true);
        if (frame == null || !site.editable() || !site.editor.sampleReady()) return false;
        // A native replay can complete before the new selection reaches the drawn palette.
        if (step >= 2 && (panel.inventoryVisible() != (step <= 13) || !panelReady())) return false;

        switch (step) {
            case 0 -> {
                if (!HologramDock.INSTANCE.face()
                    .enabled(Action.SITE_HATCH)) return false;
                pointer.dockPoint(frame, Action.SITE_HATCH);
                pointer.event(0, true, 0);
                pointer.event(0, false, 0);
            }
            case 1 -> {
                if (site.page != HologramIsoSite.Page.HATCH || !panel.contains(panel.centerX(), panel.facingY()))
                    return false;
                gesture(frame, panel.centerX(), panel.inventoryY(), 0);
            }
            case 2 -> {
                if (!panel.inventoryVisible()) return false;
                findTargets(frame);
                generation = state().data.getString("generation");
                out.addProperty("generation", generation);
                out.add("bursts", bursts);
                require(site.editor.selection().cells.size() == 0, "New site already had a selection");
                onServer(() -> {
                    loan();
                    return null;
                });
            }
            case 3 -> {
                if (!stock.equals(main(mc.thePlayer.inventory.mainInventory))) return false;
                require(HologramIsoProjectionProbe.inputFocused(), "Lost private ISO pointer ownership");
                out.addProperty("nativeWindowActive", org.lwjgl.opengl.Display.isActive());
                // Leave both native item tooltips visible in the film before the next click.
                if (System.nanoTime() < hoverUntil) return false;
                if (!touchedMarker) {
                    require(tray.records() && tray.item(36 + marker) == null, "Expected empty visible marker");
                    int[] from = slotPoint(slots[0] - 9), to = slotPoint(-1);
                    if (hoverUntil == 0) {
                        pointer.gui(frame, from[0], from[1]);
                        hoverUntil = System.nanoTime() + 550_000_000L;
                        return false;
                    }
                    touchedMarker = true;
                    pointer.gui(frame, from[0], from[1]);
                    pointer.event(0, true, 0);
                    pointer.gui(frame, to[0], to[1]);
                    pointer.event(-1, false, 0);
                    pointer.event(0, false, 0);
                    var persisted = HologramConfigurationPresets.forPlayer(mc.mcDataDir, mc.thePlayer.getUniqueID())
                        .hatchBar()
                        .getCompoundTag(Integer.toString(marker));
                    require(
                        same(models[0], HologramMaterialQuote.readItem(persisted)) && !tray.armed(),
                        "Drag did not record exact sample without applying");
                    checkPlan("drag-no-edit");
                    hoverUntil = System.nanoTime() + 550_000_000L;
                    return false;
                }
                item(frame, -1);
                require(tray.selected(36 + marker), "Click did not arm the persisted marker");
                pick(frame, a);
            }
            case 4 -> {
                if (!present(a, models[0])) return false;
                checkPlan("record-single", a);
                selection("record-selected", names(a));
                require(!tray.armed(), "Plain replacement unexpectedly kept the sample");
                pair(frame);
            }
            case 5 -> {
                require(tray.armed(), "Ctrl did not retain the inventory sample");
                pair(frame);
                if (pairs < 5) return false;
            }
            case 6 -> {
                if (!present(b, models[1])) return false;
                checkPlan("bag-second-repeat", b);
                selection("repeat-target", names(b));
                ctrl.set(true);
                require(tray.armed(), "Ctrl sample lost before release");
                ctrl.set(false);
            }
            case 7 -> {
                ctrl.set(false);
                pick(frame, third);
                require(!tray.armed(), "Releasing Ctrl did not disarm repeated replacement");
                selection("release-pick", names(third));
                checkPlan("release-no-edit");
            }
            case 8 -> {
                ctrl.set(false);
                pick(frame, a);
                ctrl.set(true);
                try {
                    pick(frame, b);
                } finally {
                    ctrl.set(false);
                }
                selection("ctrl-pair", names(a, b));
            }
            case 9 -> item(frame, slots[0] - 9);
            case 10 -> {
                if (!present(a, models[0]) || !present(b, models[0])) return false;
                checkPlan("selection-first-batch", a, b);
                site.editor.travel(false);
                require(present(a, models[1]) && present(b, models[1]), "Batch undo did not restore both hatches");
                site.editor.travel(true);
                require(present(a, models[0]) && present(b, models[0]), "Batch redo did not restore both hatches");
                require(!tray.armed(), "Plain batch unexpectedly armed");
                withT(() -> {
                    pick(frame, a);
                    return null;
                });
                selection("T-exact-type", names(a, b));
                pick(frame, bad);
                ctrl.set(true);
                try {
                    withT(() -> {
                        pick(frame, a);
                        return null;
                    });
                } finally {
                    ctrl.set(false);
                }
                selection("ctrl-T-union", names(a, b, bad));
                pick(frame, a);
                shift.set(true);
                try {
                    pick(frame, b);
                } finally {
                    shift.set(false);
                }
                Set<String> box = new TreeSet<>();
                for (var c : state().cells)
                    if (!c.anchor && inside(c.x, a.x, b.x) && inside(c.y, a.y, b.y) && inside(c.z, a.z, b.z))
                        box.add(pos(c));
                selection("shift-inclusive", box);
                pick(frame, bad);
                ctrl.set(true);
                try {
                    pick(frame, a);
                    shift.set(true);
                    try {
                        pick(frame, b);
                    } finally {
                        shift.set(false);
                    }
                } finally {
                    ctrl.set(false);
                }
                box.add(pos(bad));
                selection("ctrl-shift-union", box);
                pick(frame, a);
                ctrl.set(true);
                try {
                    pick(frame, bad);
                } finally {
                    ctrl.set(false);
                }
                selection("ctrl-mixed", names(a, bad));
            }
            case 11 -> {
                rejectSettings = (NBTTagCompound) site.screen.isoSiteSettings()
                    .copy();
                rejectRevision = site.screen.nativeControllerState()
                    .targetRevision();
                item(frame, slots[1] - 9);
            }
            case 12 -> {
                var conflicts = site.editor.incompatibleSampleIndices();
                require(
                    conflicts.cardinality() == 1 && conflicts.get(current(bad).index)
                        && rejectRevision == site.screen.nativeControllerState()
                            .targetRevision()
                        && rejectSettings.equals(site.screen.isoSiteSettings()),
                    "Mixed selection partially applied or misreported");
                selection("conflict-kept", names(a, bad));
                checkPlan("conflict-no-edit");
                require(
                    stock.equals(main(mc.thePlayer.inventory.mainInventory))
                        && onServer(() -> stock.equals(main(actor.inventory.mainInventory))),
                    "Inventory changed");
                for (int i = 0; i < 2; i++) {
                    final int slot = slots[i];
                    var row = out.getAsJsonArray("samples")
                        .get(i)
                        .getAsJsonObject();
                    var clientStack = mc.thePlayer.inventory.getStackInSlot(slot);
                    var serverStack = onServer(
                        () -> actor.inventory.getStackInSlot(slot)
                            .copy());
                    row.addProperty("clientAfter", clientStack.stackSize);
                    row.addProperty("serverAfter", serverStack.stackSize);
                    row.add("clientItemAfter", itemKey(clientStack));
                    row.add("serverItemAfter", itemKey(serverStack));
                }
                var p = slotPoint(-1);
                gesture(frame, p[0], p[1], 1);
                require(tray.item(36 + marker) == null && savedBar.equals(store.hatchBar()), "Marker removal failed");
                out.addProperty("stockUnchanged", true);
            }
            case 13 -> {
                gesture(frame, panel.centerX(), panel.inventoryY(), 0);
                pick(frame, a);
            }
            case 14 -> {
                if (site.editor.presented(state()).cells.size() != 1) return false;
                pointer.gui(frame, panel.pageX(false) + 8, panel.facingY());
                pointer.hold();
            }
            case 15 -> {
                if (System.nanoTime() - started < 550_000_000L) return false;
                pointer.gui(frame, panel.centerX(), panel.facingY() + 36);
                pointer.event(-1, false, 0);
            }
            case 16 -> {
                if (System.nanoTime() - started < 450_000_000L) return false;
                pointer.event(0, false, 0);
                var field = HologramChoicePanel.class.getDeclaredField("detail");
                field.setAccessible(true);
                var detail = (HologramPaletteDetail) field.get(panel);
                require(detail.role == 1, "Slide release did not select the second role");
                gesture(frame, panel.pageX(false) + 8, panel.facingY(), 1);
                require(detail.role == 0, "Reverse tap did not return to all types");
                out.addProperty("holdMenu", true);
                out.addProperty("verified", true);
                return true;
            }
            default -> throw new AssertionError(step);
        }
        out.addProperty("step", ++step);
        started = System.nanoTime();
        return false;
    }

    private boolean panelReady() throws ReflectiveOperationException {
        var method = HologramChoicePanel.class.getDeclaredMethod("live");
        method.setAccessible(true);
        return (boolean) method.invoke(panel);
    }

    private static boolean inside(int v, int a, int b) {
        return v >= Math.min(a, b) && v <= Math.max(a, b);
    }

    private int[] slotPoint(int slot) {
        require(panel.inventoryVisible() && slot >= -1 && slot < 9, "Tray or sample row unavailable");
        // Independent visible layout: 9 columns, first record row, then first main-inventory row. No tray.hit().
        int x = panel.centerX() - 81 + ((slot < 0 ? marker : slot) * 18 + 9);
        int y = panel.facingY() - 31 + 23 + 14 + 9 + (slot < 0 ? 0 : 39);
        require(panel.contains(x, y), "Visible tray clipped");
        return new int[] { x, y };
    }

    private void gesture(CameraFrame f, int x, int y, int button) throws Exception {
        require(panel.contains(x, y), "Not a visible palette control");
        pointer.gui(f, x, y);
        pointer.event(button, true, 0);
        pointer.event(button, false, 0);
    }

    private void item(CameraFrame f, int slot) throws Exception {
        var p = slotPoint(slot);
        gesture(f, p[0], p[1], 0);
    }

    private int[] point(CameraFrame f, HologramState.Cell c) {
        // A centre ray through a bottom casing can cross the coil above it. Aim inside each visible face.
        double[] side = { .5, .92, .08 };
        for (double dy : side) for (double dx : side) for (double dz : side) {
            var p = f.project(c.x + dx, c.y + dy, c.z + dz);
            int x = (int) ((1 + p.ndcX()) * f.scaledWidth() / 2), y = (int) ((1 - p.ndcY()) * f.scaledHeight() / 2);
            if (x <= 0 || x >= f.scaledWidth()
                || y <= 0
                || y >= f.scaledHeight()
                || HologramDock.INSTANCE.contains(x, y)) continue;
            var hit = HologramWorldTools.hit(f, x, y, site);
            if (hit != null && hit.x == c.x && hit.y == c.y && hit.z == c.z) return new int[] { x, y };
        }
        return null;
    }

    private void pick(CameraFrame f, HologramState.Cell c) throws Exception {
        int[] p = point(f, c);
        require(p != null, "Physically occluded target: " + pos(c));
        pointer.gui(f, p[0], p[1]);
        boolean gesture = tray.armed() || HologramClient.shiftHeld();
        pointer.worldButton(true);
        boolean captured = com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks.pointerCaptured();
        pointer.worldButton(false);
        require(!gesture || captured, "Unclaimed sample/range gesture at " + pos(c));
    }

    private static <T> T withT(Callable<T> action) throws Exception {
        // This same ISO fixture already requires LWJGL3ify. Restore its physical T byte even on a failed click.
        var loader = Keyboard.class.getClassLoader();
        var keys = (ByteBuffer) Class.forName("org.lwjglx.input.Keyboard", false, loader)
            .getField("sdlKeyPressedArray")
            .get(null);
        int i = (Integer) Class.forName("org.lwjglx.input.KeyCodes", false, loader)
            .getMethod("lwjglToSdlScancode", int.class)
            .invoke(null, Keyboard.KEY_T);
        byte old = keys.get(i);
        try {
            keys.put(i, (byte) 1);
            require(Keyboard.isKeyDown(Keyboard.KEY_T), "Native T not held");
            return action.call();
        } finally {
            keys.put(i, old);
        }
    }

    private HologramState state() {
        return site.displayed();
    }

    private static String pos(HologramState.Cell c) {
        return c.x + "/" + c.y + "/" + c.z;
    }

    private static boolean same(ItemStack a, ItemStack b) {
        return a != null && b != null && a.isItemEqual(b) && ItemStack.areItemStackTagsEqual(a, b);
    }

    private HologramState.Cell current(HologramState.Cell c) {
        for (var row : state().cells) if (row.x == c.x && row.y == c.y && row.z == c.z) return row;
        throw new AssertionError("Missing absolute position " + pos(c));
    }

    private boolean present(HologramState.Cell c, ItemStack model) {
        var actual = current(c);
        if (!same(actual.targetStack, model)) return false;
        var saved = site.screen.isoSiteSettings()
            .getTagList("nativeHatchChoices", 10);
        for (int i = 0; i < saved.tagCount(); i++) {
            var r = saved.getCompoundTagAt(i);
            if (r.getInteger("x") == actual.dx && r.getInteger("y") == actual.dy && r.getInteger("z") == actual.dz)
                return r.hasKey("id", 3) && r.getInteger("id") == model.getItemDamage();
        }
        return false;
    }

    private void findTargets(CameraFrame f) throws Exception {
        var legal = new ArrayList<HologramState.Cell>();
        var top = HologramIsoSiteRig.INTENDED_HATCH;
        var visible = new ArrayList<String>();
        for (var c : state().cells) {
            if (c.anchor || c.excluded || point(f, c) == null) continue;
            var row = site.screen.nativeDeclarationRow(c);
            if (row == null) continue;
            visible.add(pos(c) + "=" + row.candidateIndex(models[0]) + "/" + row.candidateIndex(models[1]));
            boolean ok = true;
            for (var model : models) if (same(c.targetStack, model) || row.candidateIndex(model) < 0
                || site.screen.siteFacings(row, model).length == 0) ok = false;
            // A faces EAST: the native 3x3 base extends two blocks WEST, width one to either side.
            // Use the fixed server site as well as the UI declaration; neither B nor A's controller is a slot.
            int dx = c.x - HologramIsoSiteRig.X, dz = c.z - HologramIsoSiteRig.Z;
            if (ok && c.y == HologramIsoSiteRig.Y && dx >= -2 && dx <= 0 && Math.abs(dz) <= 1 && (dx != 0 || dz != 0))
                legal.add(c);
            if (c.x == top.x() && c.y == top.y() && c.z == top.z() && row.candidateIndex(models[1]) < 0) bad = c;
        }
        require(
            legal.size() >= 3 && bad != null,
            "Hatch targets: legal=" + legal.size() + " conflict=" + (bad != null) + " visible=" + visible);
        legal.sort(
            java.util.Comparator.comparingInt((HologramState.Cell c) -> c.x)
                .thenComparingInt(c -> c.z));
        a = legal.get(0);
        b = java.util.Collections.max(
            legal,
            java.util.Comparator.comparingInt(c -> Math.abs(c.x - a.x) + Math.abs(c.y - a.y) + Math.abs(c.z - a.z)));
        third = legal.stream()
            .filter(c -> c != a && c != b)
            .findFirst()
            .get();
        before = plan();
        out.add("initialPlan", wire(before));
        out.addProperty("a", pos(a));
        out.addProperty("b", pos(b));
        out.addProperty("releaseTarget", pos(third));
        out.addProperty("conflict", pos(bad));
        for (var c : state().cells) require(
            !same(c.targetStack, models[0]) && !same(c.targetStack, models[1]),
            "Unseeded EBF already contains a sample; T oracle not independent");
    }

    private static Set<String> names(HologramState.Cell... cells) {
        var names = new TreeSet<String>();
        for (var c : cells) names.add(pos(c));
        return names;
    }

    private static JsonArray json(Set<String> names) {
        var result = new JsonArray();
        for (String name : names) result.add(new JsonPrimitive(name));
        return result;
    }

    private void selection(String label, Set<String> expected) {
        var actual = new TreeSet<String>();
        int[] xyz = site.editor.selection().cells.positions(state());
        for (int i = 0; i < xyz.length; i += 3) actual.add(xyz[i] + "/" + xyz[i + 1] + "/" + xyz[i + 2]);
        var row = entry(label);
        row.add("expected", json(expected));
        row.add("actual", json(actual));
        require(
            actual.size() * 3 == xyz.length && actual.equals(expected),
            label + " wrong absolute coordinates: " + actual);
    }

    private JsonObject entry(String label) {
        var r = new JsonObject();
        r.addProperty("action", label);
        r.addProperty("ns", System.nanoTime());
        trace.add(r);
        return r;
    }

    String takeShot() {
        String key = shot;
        shot = null;
        return key;
    }

    private Map<String, NBTTagCompound> plan() {
        var map = new LinkedHashMap<String, NBTTagCompound>();
        for (var c : state().cells) {
            var n = new NBTTagCompound();
            if (c.targetStack != null) {
                c.targetStack.writeToNBT(n);
                n.setInteger("meta", c.targetStack.getItemDamage());
            }
            n.setInteger("front", c.targetFacing);
            require(map.put(pos(c), n) == null, "Duplicate absolute cell");
        }
        return map;
    }

    private static JsonObject wire(Map<String, NBTTagCompound> values) {
        var all = new JsonObject();
        values.forEach((p, v) -> {
            var r = new JsonArray();
            all.add(p, r);
            r.add(new JsonPrimitive(v.getInteger("id")));
            r.add(new JsonPrimitive(v.getInteger("meta")));
            r.add(new JsonPrimitive(v.getInteger("front")));
        });
        return all;
    }

    private void checkPlan(String label, HologramState.Cell... changed) {
        var after = plan();
        var diff = new TreeSet<String>();
        require(
            before.keySet()
                .equals(after.keySet()),
            "Projected footprint changed");
        var row = entry(label);
        row.add("plan", wire(after));
        for (String xyz : before.keySet()) if (!before.get(xyz)
            .equals(after.get(xyz))) {
                diff.add(xyz);
            }
        row.add("expected", json(names(changed)));
        row.add("actual", json(diff));
        require(diff.equals(names(changed)), label + " changed unexpected absolute cells: " + diff);
        before = after;
        shot = "tray-" + label; // Original gallery records the natural frame index under this key.
    }

    private static NBTTagList main(ItemStack[] inv) {
        var n = new NBTTagList();
        for (int i = 0; i < inv.length; i++) if (inv[i] != null) {
            var row = inv[i].writeToNBT(new NBTTagCompound());
            row.setInteger("slot", i);
            n.appendTag(row);
        }
        return n;
    }

    private <T> T onServer(Callable<T> action) throws Exception {
        var result = new CompletableFuture<T>();
        ServerTaskScheduler.scheduleServerTask(() -> {
            synchronized (result) {
                if (result.isCancelled()) return;
                try {
                    var server = mc.getIntegratedServer();
                    require(
                        server != null && server.isSinglePlayer()
                            && server.getConfigurationManager().playerEntityList.size() == 1,
                        "Not the isolated integrated server");
                    var original = (EntityPlayerMP) server.getConfigurationManager().playerEntityList.get(0);
                    require(
                        (actor == null || actor == original) && original.getUniqueID()
                            .toString()
                            .equals(System.getProperty("miaotest.host.actorUuid"))
                            && LabWorldPolicy.owns(server.worldServerForDimension(0))
                            && original.worldObj == server.worldServerForDimension(0),
                        "Refusing another save or player");
                    actor = original;
                    result.complete(action.call());
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            }
        });
        try {
            return result.get(10, TimeUnit.SECONDS);
        } finally {
            synchronized (result) {
                if (!result.isDone()) result.cancel(false);
            }
        }
    }

    private void loan() {
        var inv = actor.inventory;
        stockBefore = main(inv.mainInventory);
        for (int i = 9, j = 0; i < 18 && j < 2; i++) if (inv.getStackInSlot(i) == null) slots[j++] = i;
        require(slots[1] >= 0, "Need two empty slots on the first main inventory row");
        lent = true;
        for (int i = 0; i < 2; i++) {
            var stack = models[i].copy();
            stack.stackSize = Math.min(3 + i, stack.getMaxStackSize());
            inv.setInventorySlotContents(slots[i], stack);
        }
        inv.markDirty();
        actor.inventoryContainer.detectAndSendChanges();
        stock = main(inv.mainInventory);
        var samples = new JsonArray();
        for (int i = 0; i < 2; i++) {
            var row = new JsonObject();
            // Sample the installed server inventory stack, not the template or the projection under test.
            var stack = inv.getStackInSlot(slots[i]);
            row.addProperty("slot", slots[i]);
            row.addProperty("itemId", Item.getIdFromItem(stack.getItem()));
            row.addProperty("meta", stack.getItemDamage());
            row.addProperty("count", stack.stackSize);
            samples.add(row);
        }
        out.add("samples", samples);
    }

    private static JsonArray itemKey(ItemStack stack) {
        var key = new JsonArray();
        key.add(new JsonPrimitive(Item.getIdFromItem(stack.getItem())));
        key.add(new JsonPrimitive(stack.getItemDamage()));
        return key;
    }

    private void restoreMarker() throws Exception {
        if (!touchedMarker) return;
        tray.close();
        if (!Files.exists(file)) {
            require(savedFile == null, "Original QA preset file is missing");
            return;
        }
        var old = savedFile == null ? new NBTTagCompound()
            : CompressedStreamTools.readCompressed(new ByteArrayInputStream(savedFile));
        var disk = CompressedStreamTools.readCompressed(new ByteArrayInputStream(Files.readAllBytes(file)));
        var bar = disk.getCompoundTag("hatchBar");
        require(
            store.hatchBar()
                .equals(bar),
            "QA marker store changed outside the fixture");
        String key = Integer.toString(marker);
        boolean stillMarked = bar.hasKey(key);
        if (stillMarked) {
            require(
                same(models[0], HologramMaterialQuote.readItem(bar.getCompoundTag(key))),
                "Unexpected marker owner");
            bar.removeTag(key);
        }
        if (!old.hasKey("hatchBar") && bar.hasNoTags()) disk.removeTag("hatchBar");
        require(old.equals(disk), "Refusing to overwrite another QA preset update");
        if (stillMarked) store.saveHatchBar(savedBar);
        if (savedFile == null) Files.deleteIfExists(file);
        else Files.write(file, savedFile);
        if (!hadDirectory) Files.deleteIfExists(file.getParent());
    }

    @Override
    public void close() throws Exception {
        if (closed) return;
        closed = true;
        try {
            if (lent) onServer(() -> {
                for (int i = 0; i < 2; i++) {
                    var s = actor.inventory.getStackInSlot(slots[i]);
                    require(s == null || same(s, models[i]), "Refusing to remove unrelated item");
                    actor.inventory.setInventorySlotContents(slots[i], null);
                }
                actor.inventory.markDirty();
                actor.inventoryContainer.detectAndSendChanges();
                require(stockBefore.equals(main(actor.inventory.mainInventory)), "Inventory restoration mismatch");
                out.addProperty("loanRestored", true);
                return null;
            });
        } finally {
            try {
                restoreMarker();
                require(
                    savedFile == null ? !Files.exists(file) : Arrays.equals(savedFile, Files.readAllBytes(file)),
                    "QA account marker file not restored byte-for-byte");
                out.addProperty("markerRestored", true);
            } finally {
                try {
                    if (cameraOwned && camera.active()) camera.close();
                } finally {
                    try {
                        if (mounted) physical.add("restoration", onServer(rig::restore));
                    } finally {
                        try {
                            ctrl.close();
                        } finally {
                            try {
                                shift.close();
                            } finally {
                                pointer.close();
                            }
                        }
                    }
                }
            }
        }
    }
}
