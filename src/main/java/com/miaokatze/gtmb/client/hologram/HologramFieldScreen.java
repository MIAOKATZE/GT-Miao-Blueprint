// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.hud.HudPointerScreen;

/** First-person companion. No second placement, declaration or camera lease. */
final class HologramFieldScreen extends HudPointerScreen {

    private static HologramFieldScreen owner;
    private final HologramClientStockNative.Context context;
    private final int slot;
    private ItemStack initialTool;
    private String toolId;
    private final boolean empty;
    private final java.util.List<String> guidance = new java.util.ArrayList<>(4);
    private final HologramFieldCursor cursor = new HologramFieldCursor();

    static boolean emptyDraft() {
        return open() && owner.empty;
    }

    private static boolean emptyEligible(Minecraft mc) {
        return mc.thePlayer != null && mc.thePlayer.getHeldItem() == null
            && (HologramIsoSite.canEditEmpty() || HologramLocalPlacement.INSTANCE.hatchShortcut(mc));
    }

    static void beginEmpty() {
        Minecraft mc = Minecraft.getMinecraft();
        if (owner != null || !emptyEligible(mc)
            || !HologramClient.worldInputFocused()
            || mc.gameSettings.hideGUI
            || mc.gameSettings.thirdPersonView != 0
            || HologramIsometricCamera.INSTANCE.active()) return;
        var screen = new HologramFieldScreen(mc);
        mc.displayGuiScreen(screen);
        if (mc.currentScreen == screen) owner = screen;
    }

    private HologramFieldScreen(Minecraft client) {
        context = HologramClientStockNative.context(client);
        slot = client.thePlayer.inventory.currentItem;
        ItemStack held = client.thePlayer.getHeldItem();
        empty = held == null;
        if (empty) return;
        toolId = HologramScreen.toolId(held);
        initialTool = toolId.isEmpty() ? held.copy() : null;
    }

    private boolean sameTool(Minecraft client) {
        if (context == null || !context.same(HologramClientStockNative.context(client))
            || slot != client.thePlayer.inventory.currentItem) return false;
        ItemStack held = client.thePlayer.getHeldItem();
        if (empty) return emptyEligible(client);
        if (!ItemNekoHologramProjector.isProjector(held)) return false;
        String next = HologramScreen.toolId(held);
        if (!toolId.isEmpty()) return toolId.equals(next);
        if (next.isEmpty()) return ItemStack.areItemStacksEqual(initialTool, held);
        if (!HologramScreen.sameToolWithFirstIdentity(initialTool, held)) return false;
        toolId = next;
        initialTool = null;
        return true;
    }

    private boolean transferring, returning;
    private static HologramMiniature mini;
    private static net.minecraft.client.multiplayer.WorldClient insetWorld;

    private static HologramState insetSource(Minecraft client, long now) {
        if (client.theWorld == null || client.thePlayer == null || client.thePlayer.isDead) return null;
        var local = HologramLocalPlacement.INSTANCE;
        var carried = local.worldDisplay(client, now);
        if (carried == null) return HologramIsoSite.retainedDisplay();
        return local.presentedAnchor() == null ? null : carried;
    }

    // A field panel can outlive the construction it controlled. Never present the previous target's texture.
    static void drawInset(HologramState state, int w, int h, int x, int y, long now, float partial) {
        if (state == null) {
            retireInset();
            return;
        }
        var world = Minecraft.getMinecraft().theWorld;
        if (insetWorld != world) retireInset();
        if (mini == null) {
            insetWorld = world;
            mini = new HologramMiniature();
        }
        mini.draw(state, w, h, x, y, now, partial);
    }

    static HologramProjectionLayers layerControls() {
        return open() && mini != null ? mini.layers : HologramProjectionLayers.WORLD;
    }

    private static void retireInset() {
        if (mini != null) mini.close();
        mini = null;
        insetWorld = null;
    }

    static void passive(ScaledResolution screen, long now, float partial) {
        var mc = Minecraft.getMinecraft();
        if (owner != null || mc.currentScreen != null || mc.gameSettings.thirdPersonView != 0) return;
        int w = screen.getScaledWidth(), h = screen.getScaledHeight();
        drawInset(insetSource(mc, now), w, h, -1, -1, now, partial);
    }

    static boolean open() {
        return owner != null && Minecraft.getMinecraft().currentScreen == owner;
    }

    static int insetRight() {
        return mini == null ? 0 : mini.right();
    }

    static String dimensions() {
        return mini == null ? "" : mini.dimensions();
    }

    static int panelTop() {
        return open() && mini != null ? mini.panelTop() : 0;
    }

    static boolean hasInset() {
        return mini != null;
    }

    static boolean retainsSite() {
        return owner != null;
    }

    static void begin() {
        Minecraft client = Minecraft.getMinecraft();
        if (emptyEligible(client)) {
            beginEmpty();
            return;
        }
        if (owner != null || !HologramClient.worldInputFocused()
            || !HologramClient.cameraEligible()
            || client.gameSettings.hideGUI
            || client.gameSettings.thirdPersonView != 0
            || HologramCutClient.INSTANCE.active()
            || HologramClient.areaProjectorWorld()) return;
        // Preserve the last presented aim. A view switch must never cast through a new crosshair target.
        var screen = new HologramFieldScreen(client);
        client.displayGuiScreen(screen);
        if (client.currentScreen == screen) owner = screen;
    }

    @Override
    protected boolean pointerFocused() {
        return Display.isActive();
    }

    static void tickOwner() {
        var screen = owner;
        var mc = Minecraft.getMinecraft();
        if (mini != null && (insetWorld != mc.theWorld || insetSource(mc, System.nanoTime()) == null)) retireInset();
        if (screen == null) return;
        var camera = HologramIsometricCamera.INSTANCE;
        if (mc.thePlayer == null || mc.thePlayer.isDead
            || mc.theWorld == null
            || !screen.sameTool(mc)
            || mc.gameSettings.thirdPersonView != 0
            || mc.gameSettings.hideGUI
            || !screen.pointerFocused()) {
            screen.finish();
            return;
        }
        if (open()) return;
        if (mc.currentScreen instanceof HologramIsoMaterialReviewScreen
            || mc.currentScreen instanceof HologramLibraryMaterialReviewScreen) return;
        if (mc.currentScreen != null) {
            screen.finish();
            return;
        }
        if (camera.active() || camera.transitioning()) return;
        if (screen.returning && HologramClient.worldInputFocused() && HologramClient.cameraEligible()) {
            screen.returning = false;
            mc.displayGuiScreen(screen);
            if (open()) return;
        }
        screen.finish();
    }

    static void returnAfterIso(Minecraft mc) {
        if (owner == null && mc.gameSettings.thirdPersonView == 0
            && !mc.gameSettings.hideGUI
            && HologramClient.cameraEligible()
            && !HologramCutClient.INSTANCE.active()
            && !HologramClient.areaProjectorWorld()) owner = new HologramFieldScreen(mc);
    }

    static void backFromCamera() {
        if (owner != null) owner.returning = true;
    }

    private void finish() {
        if (owner != this) return;
        owner = null;
        if (mini != null) mini.cancel();
        // A return requested from full ISO can be invalidated before setWorldAndResolution.
        var client = Minecraft.getMinecraft();
        if (client.currentScreen == this) client.displayGuiScreen(null);
    }

    @Override
    public void onGuiClosed() {
        cursor.reset();
        super.onGuiClosed();
        HologramDock.INSTANCE.close();
        if (!transferring && owner == this) {
            owner = null;
            if (mini != null) mini.cancel();
        }
    }

    static void review(Runnable openDialog) {
        var screen = owner;
        if (!open()) {
            openDialog.run();
            return;
        }
        screen.transferring = true;
        try {
            openDialog.run();
            screen.returning = !open();
        } finally {
            screen.transferring = false;
        }
    }

    private void enterIso() {
        if (empty) return;
        transferring = true;
        try {
            mc.displayGuiScreen(null);
            if (mc.currentScreen == null) HologramIsometricCamera.INSTANCE.openFromKey();
            returning = !HologramIsometricCamera.INSTANCE.active();
        } finally {
            transferring = false;
        }
    }

    @Override
    protected void keyTyped(char character, int key) {
        if (!open() || HologramChoicePanel.INSTANCE.key(character, key) || Keyboard.isRepeatEvent()) return;
        if (key == mc.gameSettings.keyBindInventory.getKeyCode()) {
            finish();
            return;
        }
        if (key == Keyboard.KEY_DELETE && HologramProjectionInput.restoreHatch(null)) return;
        if (key == Keyboard.KEY_ESCAPE && HologramHatchTrayModel.WORLD.armed()) {
            HologramHatchTrayModel.WORLD.cancel();
            return;
        }
        if (mini != null && mini.key(key)) return;
        var camera = HologramIsometricCamera.INSTANCE;
        if (camera.toggleKey(key) && HologramKeyBindings.modifiers() == 0) {
            enterIso();
        } else if (camera.fieldKey(key)) {
            finish();
        } else if (key == Keyboard.KEY_ESCAPE) {
            if (HologramAdjust.INSTANCE.escape()) return;
            finish();
        } else if (HologramWorldTools.key(key)) return;
        else if (key == Keyboard.KEY_R) {
            HologramDockActions.rotate(HologramDockActions.context(), HologramClient.controlHeld());
        } else if (HologramLocalPlacement.INSTANCE.locked() && !HologramIsoStructure.INSTANCE.active()
            && HologramIsoSite.get() == null) {
                var adjust = HologramAdjust.INSTANCE;
                switch (key) {
                    case Keyboard.KEY_UP -> adjust.moveMini(0, 0, -1);
                    case Keyboard.KEY_DOWN -> adjust.moveMini(0, 0, 1);
                    case Keyboard.KEY_LEFT -> adjust.moveMini(-1, 0, 0);
                    case Keyboard.KEY_RIGHT -> adjust.moveMini(1, 0, 0);
                    default -> {}
                }
            }
    }

    @Override
    protected boolean walkWithPointer() {
        return open();
    }

    @Override
    protected boolean extendedMovement() {
        return open();
    }

    static void follow(HologramState state, boolean site, HologramAdjustPick.Pick hit) {
        if (open()) owner.cursor.follow(state, site, hit);
    }

    static void capture(HologramState state, float partial) {
        if (!open()) return;
        var mc = Minecraft.getMinecraft();
        var eye = mc.thePlayer.getPosition(partial);
        int x = org.lwjgl.input.Mouse.getX() * owner.width / mc.displayWidth;
        int y = owner.height - 1 - org.lwjgl.input.Mouse.getY() * owner.height / mc.displayHeight;
        owner.cursor.update(
            mc,
            state,
            x,
            y,
            owner.overlayAt(x, y) == owner.cursor ? owner.pointerRay(eye.xCoord, eye.yCoord, eye.zCoord) : null);
    }

    static HologramAdjustPick.Pick insetHover(HologramState state) {
        return open() && mini != null ? mini.hover(state) : null;
    }

    static HologramAdjustPick.Pick hover(HologramState state) {
        return open() ? owner.cursor.hover(state) : null;
    }

    @Override
    protected CameraOverlay overlayAt(int x, int y) {
        if (!open()) return null;
        if (HologramDock.INSTANCE.contains(x, y)) return HologramDock.INSTANCE;
        return mini != null && mini.contains(x, y) ? mini : cursor;
    }

    static boolean action(HologramDockFace.Action action) {
        if (!open()) return false;
        if (action == HologramDockFace.Action.ISO) {
            owner.enterIso();
            return true;
        }
        if (action == HologramDockFace.Action.LOWER || action == HologramDockFace.Action.RAISE) {
            HologramAdjust.INSTANCE.moveMini(0, action == HologramDockFace.Action.LOWER ? -1 : 1, 0);
            return true;
        }
        return false;
    }

    @Override
    public void drawScreen(int x, int y, float partialTicks) {
        if (!open()) return;
        var resolution = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        long now = System.nanoTime();
        if (pointerFocused()) cursor.track(mc, partialTicks);
        drawInset(insetSource(mc, now), width, height, x, y, now, partialTicks);
        HologramDock.INSTANCE.draw(resolution, now);
        cursor.stroke.draw();
        var stock = HologramClientStockNative.OWNER;
        var context = HologramClient.stockContext(mc);
        String status = context == null ? "" : stock.worldStatus(context, now);
        var phase = status.isEmpty() ? HologramIsoSite.resultPhase() : stock.hudPhase();
        if (status.isEmpty()) status = HologramIsoSite.result();
        guidance.clear();
        if (context != null && !stock.pendingHere(context)) HologramIsoSite.guide(guidance, true);
        boolean armed = HologramHatchTrayModel.WORLD.armed();
        if (armed) guidance.add(HologramClient.text("field.paint", "Click to replace · Ctrl repeat"));
        else if (mini != null && mini.overImage()) guidance
            .add(HologramClient.text("field.camera", "Wheel zoom · RMB orbit · MMB pan · X slice · Alt+wheel depth"));
        else if (HologramIsoSite.get() != null || HologramLocalPlacement.INSTANCE.carried()) guidance.add(
            HologramClient.text("field.points", "%s + click same type · Ctrl select · Shift range")
                .replace(
                    "%s",
                    HologramEditorBindings.shared()
                        .shortcut("sameType")));
        if (armed) guidance.add(HologramClient.text("field.cancelPaint", "Esc: stop replacing"));
        else if (mini != null && mini.enlarged())
            guidance.add(HologramClient.text("field.shrink", "Esc: shrink preview"));
        else {
            String key = HologramIsometricCamera.INSTANCE.toggleLabel();
            int inventory = mc.gameSettings.keyBindInventory.getKeyCode();
            if (empty || !HologramClient.isoKeyBound(key) || inventory == Keyboard.KEY_NONE)
                guidance.add(HologramClient.text("field.close", "Esc: close panel"));
            else guidance.add(
                HologramClient.text("field.keys", "%s: ISO · Esc/%2$s: close panel")
                    .replace("%2$s", net.minecraft.client.settings.GameSettings.getKeyDisplayString(inventory))
                    .replace("%s", key));
        }
        HologramWorldGuide.offer(
            guidance,
            status,
            HologramWorldGuide.tone(phase),
            com.miaokatze.miaokatzecore.api.ui.hud.MiaoTopHUD.Priority.ACTIVE);
    }
}
