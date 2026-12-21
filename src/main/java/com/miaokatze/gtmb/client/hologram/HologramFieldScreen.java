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

    private static void retireInset() {
        if (mini != null) mini.close();
        mini = null;
        insetWorld = null;
    }

    static void passive(ScaledResolution screen, long now, float partial) {
        var mc = Minecraft.getMinecraft();
        if (owner != null || mc.currentScreen != null || mc.gameSettings.thirdPersonView != 0) return;
        inset(mc).draw(screen.getScaledWidth(), screen.getScaledHeight(), -1, -1, now, partial);
    }

    static boolean open() {
        return owner != null && Minecraft.getMinecraft().currentScreen == owner;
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
        } else if (camera.fieldKey(key)) {
            finish();
        } else if (key == Keyboard.KEY_ESCAPE) {
            if (HologramIsoStructure.INSTANCE.escape() || HologramAdjust.INSTANCE.escape()) return;
            var site = HologramIsoSite.get();
            if (site != null && site.page != HologramIsoSite.Page.OVERVIEW) {
                site.page = HologramIsoSite.Page.OVERVIEW;
                return;
            }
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
    protected CameraOverlay overlayAt(int x, int y) {
        if (!open()) return null;
        if (HologramDock.INSTANCE.contains(x, y)) return HologramDock.INSTANCE;
        return mini.contains(x, y) ? mini : null;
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
        inset(mc).draw(width, height, x, y, now, partialTicks);
        HologramDock.INSTANCE.draw(resolution, now);
        String keys = HologramClient.text("field.keys", "%s  ISO    Esc  Return")
            .replace("%s", HologramIsometricCamera.INSTANCE.toggleLabel());
        drawCenteredString(fontRendererObj, keys, width / 2, 9, 0xfff3da);
    }
}
