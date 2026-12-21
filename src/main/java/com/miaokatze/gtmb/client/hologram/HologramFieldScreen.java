// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;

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

    private HologramFieldScreen(Minecraft client) {
        context = HologramClientStockNative.context(client);
        slot = client.thePlayer.inventory.currentItem;
        ItemStack held = client.thePlayer.getHeldItem();
        toolId = HologramScreen.toolId(held);
        initialTool = toolId.isEmpty() ? held.copy() : null;
    }

    private boolean sameTool(Minecraft client) {
        if (context == null || !context.same(HologramClientStockNative.context(client))
            || slot != client.thePlayer.inventory.currentItem) return false;
        ItemStack held = client.thePlayer.getHeldItem();
        if (!ItemNekoHologramProjector.isProjector(held)) return false;
        String next = HologramScreen.toolId(held);
        if (!toolId.isEmpty()) return toolId.equals(next);
        if (next.isEmpty()) return ItemStack.areItemStacksEqual(initialTool, held);
        if (!HologramScreen.sameToolWithFirstIdentity(initialTool, held)) return false;
        toolId = next;
        initialTool = null;
        return true;
    }

    private final HologramMiniature mini = new HologramMiniature();
    private boolean transferring, returning;

    static boolean open() {
        return owner != null && Minecraft.getMinecraft().currentScreen == owner;
    }

    static boolean retainsSite() {
        return owner != null;
    }

    static void begin() {
        Minecraft client = Minecraft.getMinecraft();
        if (owner != null || !HologramClient.worldInputFocused()
            || !HologramClient.cameraEligible()
            || client.gameSettings.hideGUI
            || client.gameSettings.thirdPersonView != 0
            || HologramCutClient.INSTANCE.active()
            || HologramClient.areaProjectorWorld()) return;
        var hit = client.objectMouseOver;
        var screen = new HologramFieldScreen(client);
        client.displayGuiScreen(screen);
        if (client.currentScreen != screen) return;
        owner = screen;
        if (hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK)
            HologramIsoSite.selectTarget(hit);
    }

    @Override
    protected boolean pointerFocused() {
        return Display.isActive();
    }

    static void tickOwner() {
        var screen = owner;
        if (screen == null) return;
        var mc = Minecraft.getMinecraft();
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

    static void backFromCamera() {
        if (owner != null) owner.returning = true;
    }

    private void finish() {
        if (owner != this) return;
        owner = null;
        mini.close();
        if (!HologramIsometricCamera.INSTANCE.active()) HologramIsoSite.clear(false);
        if (mc.currentScreen == this) mc.displayGuiScreen(null);
    }

    @Override
    public void onGuiClosed() {
        super.onGuiClosed();
        HologramDock.INSTANCE.close();
        if (!transferring && owner == this) {
            owner = null;
            mini.close();
            HologramIsoSite.clear(false);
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
        if (!open() || Keyboard.isRepeatEvent()) return;
        var camera = HologramIsometricCamera.INSTANCE;
        if (camera.toggleKey(key) && HologramKeyBindings.modifiers() == 0) {
            enterIso();
        } else if (key == Keyboard.KEY_ESCAPE || camera.fieldKey(key)) {
            if (HologramAdjust.INSTANCE.escape()) return;
            var site = HologramIsoSite.get();
            if (site != null && site.page != HologramIsoSite.Page.OVERVIEW) {
                site.page = HologramIsoSite.Page.OVERVIEW;
                return;
            }
            finish();
        } else if (key == Keyboard.KEY_R) {
            HologramDockActions.rotate(HologramDockActions.context(), HologramClient.controlHeld());
        } else mini.key(key);
    }

    @Override
    protected CameraOverlay overlayAt(int x, int y) {
        if (!open()) return null;
        if (HologramDock.INSTANCE.contains(x, y)) return HologramDock.INSTANCE;
        return mini.contains(x, y) ? mini : null;
    }

    static boolean action(HologramDockFace.Action action) {
        if (!open()) return false;
        if (action == HologramDockFace.Action.ISO || action == HologramDockFace.Action.STRUCTURE) {
            owner.enterIso();
            return true;
        }
        return owner.mini.action(action);
    }

    @Override
    public void drawScreen(int x, int y, float partialTicks) {
        if (!open()) return;
        var resolution = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        long now = System.nanoTime();
        mini.draw(width, height, x, y, now, partialTicks);
        HologramDock.INSTANCE.draw(resolution, now);
        String keys = HologramClient.text("field.keys", "%s  ISO    Esc  Return")
            .replace("%s", HologramIsometricCamera.INSTANCE.toggleLabel());
        drawCenteredString(fontRendererObj, keys, width / 2, 9, 0xfff3da);
    }
}
