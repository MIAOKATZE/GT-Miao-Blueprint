// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;

import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import com.miaokatze.gtmb.client.hologram.HologramDockActions.Context;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.hologram.HologramAnimationConfig;
import com.miaokatze.miaokatzecore.api.camera.ViewportCoordinates;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.hud.CameraHudLayout;
import com.miaokatze.miaokatzecore.client.camera.hud.CameraPointerCapture;
import com.miaokatze.miaokatzecore.client.camera.hud.FloatingDock;
import com.miaokatze.miaokatzecore.client.camera.hud.MinimapBounds;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Non-modal companion for the projector. Rendering and raw input use the same last-presented hit boxes. */
public final class HologramDock implements CameraOverlay {

    static final HologramDock INSTANCE = new HologramDock();
    private static final long FOLD_NS = 150_000_000L, TIP_NS = 420_000_000L;
    private final HologramDockFace face = new HologramDockFace();
    private final FloatingDock dock = new FloatingDock();
    private final MinimapBounds minimap = new MinimapBounds();
    private ViewportCoordinates sliceBar;
    private Context context = Context.NONE;
    private Object identity, pressedIdentity;
    private int screenW, screenH, left, top, startX, startY;
    private boolean initialized, narrow, manual, grabbed, dragged, folded, animating, watchingVisibility;
    private boolean showingTip, dockedLeft;
    private long hoverSince, foldStart, contextStart;
    private int reveal = HologramDockFace.HEIGHT;

    private HologramDock() {}

    int x() {
        return left;
    }

    int y() {
        return top;
    }

    HologramDockFace face() {
        return face;
    }

    ViewportCoordinates sliceBar() {
        return sliceBar;
    }

    ViewportCoordinates minimapBounds() {
        return minimap.sample(screenW, screenH);
    }

    int shownHeight() {
        return reveal;
    }

    boolean showingTip() {
        return showingTip;
    }

    boolean visible() {
        Minecraft mc = Minecraft.getMinecraft();
        return context != Context.NONE && mc.theWorld != null
            && mc.thePlayer != null
            && !mc.gameSettings.hideGUI
            && (HologramFieldScreen.open()
                || mc.currentScreen == null && mc.inGameHasFocus && HologramIsometricCamera.INSTANCE.active());
    }

    @Override
    public boolean contains(int x, int y) {
        return visible() && (onDock(x, y) || HologramChoicePanel.INSTANCE.contains(x, y));
    }

    private Action hitPresented(int x, int y) {
        Action action = face.hit(x - left, y - top);
        if (!HologramDockFace.sitePaletteAction(action)) return action;
        var site = HologramIsoSite.get();
        return site != null && face.sitePage.equals(site.page.name()) ? action : Action.NONE;
    }

    private boolean onDock(int x, int y) {
        return x >= left && x < left + face.width() && y >= top && y < top + reveal;
    }

    boolean overPointer() {
        if (!visible()) return false;
        int x = mouseX(), y = mouseY();
        if (grabbed || contains(x, y) || sliceBar != null && sliceBar.contains(x, y)) return true;
        if (face.field) return false;
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        return frame != null && com.miaokatze.miaokatzecore.client.camera.hud.CameraHud
            .settingsButton(frame, HologramIsometricCamera.INSTANCE.controls(), x, y) != null;
    }

    private int mouseX() {
        return (int) CameraPointerCapture.guiX(Mouse.getX(), Minecraft.getMinecraft().displayWidth, screenW);
    }

    private int mouseY() {
        return (int) CameraPointerCapture.guiY(Mouse.getY(), Minecraft.getMinecraft().displayHeight, screenH);
    }

    @Override
    public CameraOverlay worldGesture(int button) {
        if (button != 0 || !visible()) return null;
        var site = HologramIsoSite.get();
        if (HologramHatchTrayModel.WORLD.armed() || HologramClient.shiftHeld()
            && (HologramIsoStructure.INSTANCE.ready() || site != null && site.page == HologramIsoSite.Page.HATCH))
            return HologramWorldTools.BOX;
        if (HologramIsoStructure.INSTANCE.active()) return HologramIsoStructure.INSTANCE;
        if (site != null && site.page == HologramIsoSite.Page.HATCH) return site.editor;
        return HologramAdjust.INSTANCE.active() ? HologramAdjust.INSTANCE : null;
    }

    // F1 can suppress the HUD render entirely, so cleanup cannot depend on the next draw().
    private void watchVisibility() {
        if (watchingVisibility) return;
        FMLCommonHandler.instance()
            .bus()
            .register(this);
        watchingVisibility = true;
    }

    @SubscribeEvent
    public void hiddenTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (context != Context.NONE && !visible()) hide();
        else HologramChoicePanel.INSTANCE.tick();
    }

    void hide() {
        HologramChoicePanel.INSTANCE.hide();
        face.presentSitePalette(false);
        if (!HologramIsoStructure.INSTANCE.direct() && HologramIsoStructure.INSTANCE.active())
            HologramIsoStructure.INSTANCE.finish();
        HologramAdjust.INSTANCE.finish();
        if (context == Context.NONE) return;
        cancel();
        identity = null;
        context = Context.NONE;
        face.hover = Action.NONE;
        showingTip = false;
        face.anchor = null;
    }

    void close() {
        hide();
        initialized = manual = animating = false;
    }

    private void fold(boolean value, long now) {
        folded = value;
        foldStart = now;
        animating = HologramAnimationConfig.enabled();
    }

    boolean draw(ScaledResolution screen, long now) {
        Context next = HologramDockActions.context();
        if (next == Context.NONE) {
            hide();
            return false;
        }
        int w = screen.getScaledWidth(), h = screen.getScaledHeight();
        boolean compact = !HologramFieldScreen.open() && (w < 460 || h < 270);
        face.context = next.name();
        face.field = HologramFieldScreen.open();
        face.emptyDraft = HologramFieldScreen.emptyDraft();
        face.canRotate = next.canRotate();
        face.adjustable = next == Context.LOCKED;
        face.repeatable = next == Context.WORKSPACE && HologramLocalPlacement.INSTANCE.canRepeat();
        // On short screens swap the camera presets for layout tools while editing.
        face.compactEdit = h < HologramDockFace.HEIGHT + 42;
        face.editing = face.adjustable && HologramAdjust.INSTANCE.active();
        var layers = HologramFieldScreen.layerControls();
        face.layers = (next == Context.MOVING || next == Context.LOCKED || next == Context.SITE) && layers.bindCurrent()
            && h >= face.baseHeight() + (face.field ? 56 : 34);
        if (face.layers) {
            face.mode = layers.mode()
                .name();
            face.layer = layers.selected();
            face.fraction = layers.fraction();
        }
        int expanded = face.expandedHeight();
        boolean changed = context != next;
        boolean resized = w != screenW || h != screenH;
        if (changed || resized) {
            cancel();
            if (changed) contextStart = now;
            context = next;
            screenW = w;
            screenH = h;
        }
        if (!initialized || !manual && compact != narrow || h < expanded) {
            folded = compact;
            animating = false;
        }
        narrow = compact;
        initialized = true;
        Object nextIdentity = HologramDockActions.identity(context);
        boolean siteTargetChanged = context == Context.SITE && identity != nextIdentity;
        identity = nextIdentity;
        String previousSitePage = face.sitePage;
        var structure = HologramIsoStructure.INSTANCE;
        face.structureAvailable = face.adjustable && structure.available();
        if (structure.active() && !face.structureAvailable) structure.finish();
        face.structureActive = face.adjustable && structure.active();
        if (face.structureActive && HologramAdjust.INSTANCE.active()) HologramAdjust.INSTANCE.finish();
        HologramAdjust.INSTANCE.draw(face, mouseX(), mouseY(), now);
        if (face.editing) face.step = HologramAdjust.INSTANCE.stepLabel();
        face.groupSize = face.editing ? HologramAdjust.INSTANCE.groupSize() : 0;
        face.context = context.name();
        var site = HologramIsoSite.get();
        if (context == Context.SITE && site != null) site.editor.populate(face);
        face.canUnlock = context.canUnlock();
        if (!grabbed) face.canPrimary = HologramDockActions.canPrimary(context);
        face.anchor = HologramDockActions.anchor(context);
        face.planeY = HologramClient.cameraPlaneY();
        var camera = HologramIsometricCamera.INSTANCE;
        face.slice = camera.sliceEnabled();
        face.toggleKey = camera.toggleLabel();
        face.planeKey = camera.planeLabel();

        // Fold towards the title bar. The handle stays under the pointer even when docked on the right.
        // Core dispatches to the overlay first. Leave its default height strip reachable on a left-docked HUD.
        if (!face.field && face.slice && (sliceBar == null || resized)) {
            var policy = camera.settings()
                .hud();
            var bar = new CameraHudLayout(
                w,
                h,
                policy.panelX(),
                policy.panelY(),
                policy.panelWidth(),
                false,
                true,
                true);
            sliceBar = new ViewportCoordinates(bar.x, bar.y, bar.width, bar.height);
        } else if (!face.slice || face.field) sliceBar = null;
        var avoid = sliceBar != null && dockedLeft ? sliceBar : minimap.sample(w, h);
        dock.layout(w, h, HologramDockFace.WIDTH, Math.min(h, expanded), avoid, now);
        double eased = animating ? FloatingDock.ease(now - foldStart, FOLD_NS) : 1;
        if (eased >= 1) animating = false;
        face.collapsed = folded && !animating;
        reveal = HologramDockFace.COLLAPSED_HEIGHT
            + (int) Math.round((expanded - HologramDockFace.COLLAPSED_HEIGHT) * (folded ? 1 - eased : eased));
        left = (face.field ? w - HologramDockFace.WIDTH - 8 : dock.x())
            + (face.collapsed ? HologramDockFace.WIDTH - HologramDockFace.COLLAPSED_WIDTH : 0);
        top = face.field ? Math.max(22, (h - expanded) / 2) : dock.y();
        if (!grabbed && HologramAnimationConfig.enabled() && now - contextStart < FOLD_NS)
            top += (int) Math.round(4 * (1 - FloatingDock.ease(now - contextStart, FOLD_NS)));
        // The structure panel chooses the free side using this frame's presented bounds.
        HologramWorldTools.BOX.drawBox();
        if (site != null) site.editor.drawDrag();
        else structure.drawDrag();
        if (face.structureActive) structure.draw();
        var palette = HologramChoicePanel.INSTANCE;
        if (face.collapsed) palette.hide();
        face.presentSitePalette(!face.collapsed && palette.draw(w, h, mouseX(), mouseY()));
        if (HologramDockFace.sitePaletteAction(face.pressed) && !face.enabled(face.pressed)) cancel();
        Action hovered = animating ? Action.NONE : face.hit(mouseX() - left, mouseY() - top);
        if (hovered != face.hover || changed
            || grabbed
            || siteTargetChanged
            || context == Context.SITE && !previousSitePage.equals(face.sitePage)) hoverSince = now;
        face.hover = hovered;
        if (animating) {
            Minecraft mc = Minecraft.getMinecraft();
            var rect = new ViewportCoordinates(left, top, face.width(), reveal)
                .framebufferRect(w, h, mc.displayWidth, mc.displayHeight);
            GL11.glPushAttrib(GL11.GL_SCISSOR_BIT);
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(rect.left(), rect.bottom(), rect.width(), rect.height());
        }
        try {
            showingTip = !grabbed && !animating && hovered != Action.NONE && now - hoverSince >= TIP_NS;
            HologramDockPainter.draw(face, left, top, w, h, showingTip);
            HologramWorldGuide.reserve(left, top, face.width(), reveal);
        } finally {
            if (animating) GL11.glPopAttrib();
        }
        return true;
    }

    @Override
    public void press(int x, int y, int button) {
        cancel();
        if (!onDock(x, y) && HologramChoicePanel.INSTANCE.contains(x, y)) {
            HologramChoicePanel.INSTANCE.press(x, y, button);
            return;
        }
        grabbed = true;
        if (button != 0 || animating || !contains(x, y)) return;
        Action action = hitPresented(x, y);
        if (action == Action.NONE || !face.enabled(action)) return;
        HologramDockActions.interacted();
        hoverSince = System.nanoTime();
        face.pressed = action;
        pressedIdentity = identity;
        startX = x;
        startY = y;
        if (action == Action.LAYER_RULER) seekLayer(x);
        if (!face.field && (action == Action.HEADER || face.collapsed)) dock.begin(x, y);
    }

    @Override
    public void drag(int x, int y) {
        if (!grabbed) {
            HologramChoicePanel.INSTANCE.drag(x, y);
            return;
        }
        if (face.pressed == Action.NONE) return;
        if (face.pressed == Action.LAYER_RULER) seekLayer(x);
        if (Math.abs(startX - x) + Math.abs(startY - y) > 3) dragged = true;
        if (!face.field && dragged && (face.pressed == Action.HEADER || face.collapsed)) dock.drag(x, y);
    }

    @Override
    public void release(int x, int y, int button) {
        if (!grabbed) {
            HologramChoicePanel.INSTANCE.release(x, y, button);
            return;
        }
        drag(x, y);
        Action action = face.pressed;
        boolean commit = button == 0 && contains(x, y)
            && face.consumeClick(hitPresented(x, y), pressedIdentity, HologramDockActions.identity(context));
        boolean moved = dragged;
        if (!face.field && moved && (action == Action.HEADER || face.collapsed)) {
            dock.release(x, y, System.nanoTime());
            dockedLeft = dock.x() + HologramDockFace.WIDTH / 2 < screenW / 2;
        }
        cancel();
        if (!commit || moved && face.collapsed) return;
        var camera = HologramIsometricCamera.INSTANCE;
        if (HologramFieldScreen.action(action)) return;
        switch (action) {
            case LAYER_MODE -> HologramFieldScreen.layerControls()
                .cycle();
            case LAYER_ALL -> HologramFieldScreen.layerControls()
                .showAll();
            case LAYER_RULER -> {}
            case FOLD -> {
                if (screenH >= face.expandedHeight()) {
                    manual = true;
                    fold(!folded, System.nanoTime());
                }
            }
            case SITE_OVERVIEW, SITE_CHANNEL, SITE_HATCH, SITE_DIFFERENCE, SITE_GROUP, SITE_NEXT, SITE_BACK, SITE_STEP, SITE_APPLY, SITE_REVIEW, SITE_LEAVE -> {
                var site = HologramIsoSite.get();
                if (site != null) {
                    var page = site.page;
                    site.editor.action(action);
                    if (site.page != page || action == Action.SITE_CHANNEL || action == Action.SITE_HATCH)
                        sitePalettePageChanged();
                }
            }
            case PLANE -> HologramClient.toggleCameraPlane();
            case LOWER -> HologramClient.scrollCameraPlane(-1);
            case RAISE -> HologramClient.scrollCameraPlane(1);
            case FOCUS -> camera.focusTarget();
            case ISO -> camera.standardView();
            case TOP -> camera.overheadView();
            case SLICE -> camera.toggleSlice();
            case STRUCTURE -> {
                var structure = HologramIsoStructure.INSTANCE;
                if (structure.active()) structure.finish();
                else if (context == Context.LOCKED && structure.available()) {
                    HologramAdjust.INSTANCE.finish();
                    structure.toggle();
                    if (structure.active()) watchVisibility();
                }
            }
            case CENTER, CROSSING, STEP -> {
                var adjust = HologramAdjust.INSTANCE;
                if (!adjust.active() || HologramIsoStructure.INSTANCE.active()) return;
                if (action == Action.STEP) adjust.cycleStep();
                else adjust.align(action == Action.CROSSING);
            }
            case GROUP, UNGROUP -> {
                if (!HologramIsoStructure.INSTANCE.active() && HologramAdjust.INSTANCE.active())
                    HologramAdjust.INSTANCE.group(action == Action.UNGROUP);
            }
            case REPEAT -> {
                if (context == Context.WORKSPACE && HologramLocalPlacement.INSTANCE.canRepeat())
                    HologramLocalPlacement.INSTANCE.repeat();
            }
            case ADJUST, SNAP, UNDO, REDO, COPY, PASTE, REMOVE -> {
                if (HologramIsoStructure.INSTANCE.active()) return;
                HologramAdjust.INSTANCE.action(action);
                hoverSince = System.nanoTime() + 600_000_000L;
            }
            case ROTATE, SPIN -> HologramDockActions.rotate(context, HologramClient.controlHeld());
            case PRIMARY -> HologramDockActions.primary(context);
            case PREVIEW_MATERIALS -> HologramDockActions.previewMaterials(context);
            case UNLOCK -> HologramDockActions.unlock(context);
            default -> {}
        }
    }

    void sitePalettePageChanged() {
        face.siteToolsStale();
        HologramChoicePanel.INSTANCE.suspendInput();
    }

    private void seekLayer(int x) {
        if (face.layers && pressedIdentity != null && pressedIdentity == HologramDockActions.identity(context))
            HologramFieldScreen.layerControls()
                .seek((x - left - 10) / 124.0);
    }

    @Override
    public void scroll(int x, int y, int delta) {
        if (!animating && delta != 0
            && face.layers
            && identity == HologramDockActions.identity(context)
            && hitPresented(x, y) == Action.LAYER_RULER) {
            HologramFieldScreen.layerControls()
                .command(delta > 0 ? "layerUp" : "layerDown", null);
            return;
        }
        if (!onDock(x, y) && HologramChoicePanel.INSTANCE.contains(x, y)) {
            HologramChoicePanel.INSTANCE.scroll(x, y, delta);
            return;
        }
        if (!face.field && !animating && face.planeY >= 0 && face.hit(x - left, y - top) == Action.PLANE)
            HologramClient.scrollCameraPlane(delta);
    }

    @Override
    public void cancel() {
        HologramChoicePanel.INSTANCE.cancel();
        grabbed = dragged = false;
        pressedIdentity = null;
        face.pressed = Action.NONE;
        dock.cancel();
    }
}
