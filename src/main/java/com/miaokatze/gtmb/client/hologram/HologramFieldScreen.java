// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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
        if (mc.currentScreen == screen) {
            inset(mc);
            owner = screen;
        }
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

    private static HologramMiniature inset(Minecraft client) {
        if (insetWorld != client.theWorld) retireInset();
        if (mini == null) {
            insetWorld = client.theWorld;
            mini = new HologramMiniature();
        }
        return mini;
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
        inset(mc).draw(w, h, -1, -1, now, partial);
        if (HologramIsoSite.retainedDisplay() == null && !HologramLocalPlacement.INSTANCE.activeHeld()
            && !emptyEligible(mc)) return;
        HologramDockPainter.withTheme(() -> {
            String key = "Shift+" + HologramIsometricCamera.INSTANCE.toggleLabel();
            int size = Math.min(98, Math.max(68, mc.fontRenderer.getStringWidth(key) + 32));
            int x = w - size - 4, y = h / 2 - 12;
            HologramEditorTheme.PANEL.draw((float) x, y, size, 24);
            HologramEditorIcons.draw("structure", x + 6, y + 6, 12, false, true, false, false);
            HologramDockPainter.label(key, x + 21, y + 3, size - 25, 18, HologramEditorTheme.TITLE);
        });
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
        if (client.currentScreen != screen) return;
        inset(client);
        owner = screen;
    }

    @Override
    protected boolean pointerFocused() {
        return Display.isActive();
    }

    static void tickOwner() {
        var screen = owner;
        var mc = Minecraft.getMinecraft();
        if (screen == null) {
            if (mini != null && (insetWorld != mc.theWorld || mc.thePlayer == null
                || mc.thePlayer.isDead
                || HologramLocalPlacement.INSTANCE.worldDisplay(System.nanoTime()) == null
                    && HologramIsoSite.retainedDisplay() == null))
                retireInset();
            return;
        }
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
            inset(mc);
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
        return mini.contains(x, y) ? mini : cursor;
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
        inset(mc).draw(width, height, x, y, now, partialTicks);
        HologramDock.INSTANCE.draw(resolution, now);
        cursor.stroke.draw();
        String keys = HologramClient.text("field.keys", "%s: ISO · Esc/%2$s: close panel")
            .replace(
                "%2$s",
                net.minecraft.client.settings.GameSettings
                    .getKeyDisplayString(mc.gameSettings.keyBindInventory.getKeyCode()))
            .replace("%s", HologramIsometricCamera.INSTANCE.toggleLabel());
        int left = insetRight() + 6;
        int room = width - left - 8;
        if (fontRendererObj.getStringWidth(keys) > room)
            keys = HologramIsometricCamera.INSTANCE.toggleLabel() + "  ISO · Esc";
        hint(keys, left, room, 8);
        if (mini.overImage()) {
            hint(
                HologramClient.text("field.camera", "Wheel zoom · RMB orbit · MMB pan · X slice · Alt+wheel depth"),
                left,
                room,
                21);
        } else if (HologramHatchTrayModel.WORLD.armed()) {
            hint(HologramClient.text("field.paint", "Click to replace · Ctrl repeat"), left, room, 21);
        } else if (HologramIsoSite.hasTarget() || HologramLocalPlacement.INSTANCE.carried()) {
            hint(
                HologramClient.text("field.points", "%s + click same type · Ctrl select · Shift range")
                    .replace(
                        "%s",
                        HologramEditorBindings.shared()
                            .shortcut("sameType")),
                left,
                room,
                21);
        }
    }

    private void hint(String line, int left, int room, int y) {
        int length = fontRendererObj.getStringWidth(line);
        if (length > room) return;
        int center = Math.max(width / 2, left + length / 2);
        int half = (length + 1) / 2 + 5;
        drawRect(center - half, y - 2, center + half, y + 11, 0xa8191715);
        drawCenteredString(fontRendererObj, line, center, y, 0xfff3da);
    }
}
