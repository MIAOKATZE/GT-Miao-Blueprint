// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.lang.ref.WeakReference;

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
    private int candidate = -1, facing = -1, channel, option = -1, pressX, pressY;
    private int left, top, width, startFacing, pressedButton = -1;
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
            && local.activeHeld()
            && !local.submitting()
            && local.completed() == 0
            && local.queue()
                .others()
                .isEmpty();
    }

    boolean active() {
        if (frozen != null && (!available() || !frozen.current())) finish();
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
            && mc.currentScreen == null
            && mc.inGameHasFocus
            && !mc.gameSettings.hideGUI
            && HologramIsometricCamera.INSTANCE.active();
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
        if (receipt == null || receipt.source() != source.get() || !receipt.current()) {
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
            plan = new HologramIsoDeclaration.Plan(original, Minecraft.getMinecraft().thePlayer.getHeldItem());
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
        frozen = null;
        originalSelection();
        plan = replay = null;
        revised = null;
        installing = false;
        message = "";
    }

    private void originalSelection() {
        cell = null;
        candidate = facing = option = -1;
        channel = 0;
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
                if (channelDirty() && !HologramIsoDeclaration.channelReplayed(replay.state.data, capability(), option))
                    throw HologramIsoDeclaration.invalidChoice();
                if (candidateDirty()) {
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
                installing = true;
                HologramLibraryClient.INSTANCE.prepareCarriedPlacement(
                    replay.state,
                    revised.controller,
                    revised,
                    new HologramIsoDeclaration.Replacement(frozen, spot, () -> epoch == ticket, () -> current(ticket)),
                    () -> {
                        if (ticket != epoch) return;
                        finish();
                        toggle();
                        HologramClient.selectionNotice(tr("updated", "已在原位更新投影，施工前仍需核对材料。"));
                    },
                    error -> { if (ticket == epoch) rejected(HologramNativeUiText.reason(error)); });
                return;
            }
            if (plan.state == null) {
                plan.step();
                if (plan.state != null) {
                    resetOption();
                    message = tr("pick", "左键选格；拖动仓室可改变朝向。");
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
        if (replay != null) replay.close();
        replay = null;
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
        return selected != null && (!HologramLocalControllerEdits.matchesCandidate(selected, cell.targetStack)
            || facing != initialFacing());
    }

    private NBTTagCompound capability() {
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

    private void apply() throws IOException {
        if (!current(epoch) || !candidateDirty() && !channelDirty()) return;
        var next = new HologramIsoDeclaration(original.controller, original.settings);
        if (candidateDirty()) plan.choose(next.settings, cell, model(), facing);
        if (channelDirty() && !HologramIsoDeclaration.setChannel(next.settings, capability(), option))
            throw HologramIsoDeclaration.invalidChoice();
        replay = new HologramIsoDeclaration.Plan(next, Minecraft.getMinecraft().thePlayer.getHeldItem());
        revised = next;
        message = tr("checking", "正在核对新目标，原投影保持不变。");
    }

    private void select(CameraFrame frame, int x, int y) throws IOException {
        var ray = HologramAdjust.interval(frame, x, y);
        var hit = HologramAdjustPick
            .pick(local.display(), local.anchor(), local.previewPose(), ray, frame.displayedSlice());
        if (hit != null && cell != null && hit.x == cell.dx && hit.y == cell.dy && hit.z == cell.dz) return;
        cell = hit == null ? null : plan.details(hit.x, hit.y, hit.z, original.settings);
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
        if (button != 0 || !active() || replay != null || installing || plan.state == null) return;
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (frame == null) return;
        pressX = x;
        pressY = y;
        frameRevision = frame.transformRevision();
        pressedButton = buttonAt(x, y);
        if (inside(x, y)) return;
        try {
            select(frame, x, y);
            startFacing = facing;
            capturing = model() != null && HologramLocalControllerEdits.isNativeHatch(model());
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
        int clicked = pressedButton;
        if (capturing) drag(x, y);
        capturing = false;
        cancel();
        if (clicked >= 0 && clicked == buttonAt(x, y) && replay == null && !installing && plan.state != null) {
            try {
                action(clicked);
            } catch (IOException | RuntimeException | LinkageError e) {
                message = reason(e);
            }
        }
    }

    @Override
    public void cancel() {
        if (capturing) facing = startFacing;
        capturing = false;
        pressedButton = -1;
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

    private void action(int id) throws IOException {
        switch (id) {
            case 0, 1 -> {
                if (cell == null || cell.candidates.isEmpty()) return;
                candidate = Math.floorMod(
                    candidate < 0 ? id == 0 ? -1 : 0 : candidate + (id == 0 ? -1 : 1),
                    cell.candidates.size());
                facing = HologramLocalControllerEdits.matchesCandidate(model(), cell.targetStack) ? initialFacing()
                    : -1;
            }
            case 2 -> {
                if (cell == null || model() == null) return;
                int[] legal = plan.facings(cell, model());
                if (legal.length == 0) return;
                int index = -1;
                for (int i = 0; i < legal.length; i++) if (legal[i] == facing) index = i;
                facing = index + 1 < legal.length ? legal[index + 1] : -1;
            }
            case 3 -> {
                var caps = plan.state.data.getTagList("capabilities", 10);
                if (caps.tagCount() > 0) {
                    channel = (channel + 1) % caps.tagCount();
                    resetOption();
                }
            }
            case 4, 5 -> {
                var cap = capability();
                if (cap == null || !cap.getBoolean("editable")) return;
                int size = cap.getTagList("options", 10)
                    .tagCount();
                if (size > 0) option = Math.max(0, Math.min(size - 1, option + (id == 4 ? -1 : 1)));
            }
            case 6 -> apply();
            default -> {}
        }
    }

    private boolean inside(int x, int y) {
        return x >= left && x < left + width && y >= top && y < top + 100;
    }

    private int buttonAt(int x, int y) {
        if (!inside(x, y)) return -1;
        int row = y - top, col = x - left;
        if (row >= 30 && row < 44) return col < width / 3 ? 0 : col < width * 2 / 3 ? 1 : 2;
        if (row >= 57 && row < 71) return col < width / 3 ? 3 : col < width * 2 / 3 ? 4 : 5;
        if (row >= 81 && row < 97) return 6;
        return -1;
    }

    void draw(int x, int y) {
        if (!active()) return;
        step();
        if (!active()) return;
        var f = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (f == null) return;
        width = Math.min(210, Math.max(75, f.scaledWidth() - 10));
        var dock = HologramDock.INSTANCE;
        left = dock.x() < f.scaledWidth() / 2 ? Math.max(5, f.scaledWidth() - width - 5) : 5;
        top = dock.x() < left + width && dock.x() + dock.face()
            .width() > left && dock.y() < 103 ? Math.min(
                Math.max(4, f.scaledHeight() - 103),
                dock.y() + dock.face()
                    .height() + 3)
                : 5;
        if (cell != null) marker(f);
        HologramDockPainter.withTheme(() -> paint(x, y));
    }

    private void paint(int x, int y) {
        HologramEditorTheme.PANEL.draw((float) left, top, width, 100);
        line(
            tr("title", "结构目标") + (cell == null ? "" : "  " + cell.dx + ", " + cell.dy + ", " + cell.dz),
            3,
            HologramEditorTheme.TITLE);
        var shown = model();
        String name = shown != null ? shown.getDisplayName()
            : cell != null && cell.targetStack != null ? cell.targetStack.getDisplayName()
                : tr("pick_short", "点选投影中的结构格");
        String counts = cell == null ? "" : "  " + (candidate + 1) + "/" + cell.candidates.size();
        line(name + counts, 17, HologramEditorTheme.TEXT);
        boolean ready = plan.state != null && replay == null && !installing;
        boolean choices = ready && cell != null && !cell.candidates.isEmpty();
        int chosen = buttonAt(x, y);
        button(0, 30, 0, "<", choices, chosen);
        button(1, 30, 1, ">", choices, chosen);
        button(2, 30, 2, faceName(facing), ready && HologramLocalControllerEdits.isNativeHatch(shown), chosen);
        var cap = capability();
        String label = cap == null ? tr("tier", "结构等级") : HologramNativeUiText.capabilityLabel(cap);
        if (cap != null && option >= 0
            && option < cap.getTagList("options", 10)
                .tagCount())
            label = HologramNativeUiText.optionLabel(
                cap.getTagList("options", 10)
                    .getCompoundTagAt(option))
                + " · "
                + label;
        line(label, 46, HologramEditorTheme.TEXT);
        button(3, 57, 0, tr("channel", "换信道"), ready && cap != null, chosen);
        button(4, 57, 1, "−", ready && cap != null && option > 0, chosen);
        button(
            5,
            57,
            2,
            "+",
            ready && cap != null
                && option + 1 < cap.getTagList("options", 10)
                    .tagCount(),
            chosen);
        line(message, 72, HologramEditorTheme.MUTED);
        boolean dirty = ready && (candidateDirty() || channelDirty());
        control(left + 2, top + 82, width - 4, 15, tr("apply", "应用到此投影"), dirty, chosen == 6, true);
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

    private void line(String text, int row, int color) {
        var font = Minecraft.getMinecraft().fontRenderer;
        font.drawString(font.trimStringToWidth(text, width - 12), left + 6, top + row, color);
    }

    private void button(int id, int y, int col, String text, boolean enabled, int hovered) {
        int x1 = left + col * width / 3, x2 = left + (col + 1) * width / 3;
        control(x1 + 2, top + y, x2 - x1 - 4, 14, text, enabled, hovered == id, false);
    }

    private void control(int x, int y, int w, int h, String title, boolean enabled, boolean hovered, boolean primary) {
        org.lwjgl.opengl.GL11.glColor4f(1, 1, 1, 1);
        HologramEditorNativeTheme.background(enabled, false, enabled && hovered, enabled && primary)
            .draw((float) x, y, w, h);
        var palette = HologramEditorTheme.PALETTE;
        int ink = !enabled ? palette.textDisabled() : primary ? palette.textOnPrimary() : palette.textOnButton();
        HologramDockPainter.label(title, x + 2, y, w - 4, h, ink);

    }

    private static String faceName(int side) {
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
}
