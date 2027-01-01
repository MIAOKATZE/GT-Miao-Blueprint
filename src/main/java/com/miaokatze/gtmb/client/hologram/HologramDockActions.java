// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;

import com.miaokatze.gtmb.hologram.HologramWorldFlow;

/** The dock can edit a preview or open the existing review screens. Those screens own submission. */
final class HologramDockActions {

    enum Context {

        NONE,
        WORKSPACE,
        SITE,
        REPEAT,
        AREA,
        POLYGON,
        CUT_SELECTION,
        DEMOLITION,
        MOVING,
        LOCKED,
        CUT_MOVING,
        CUT_LOCKED;

        boolean canRotate() {
            return this == MOVING || this == CUT_MOVING || canUnlock();
        }

        boolean canUnlock() {
            return this == LOCKED || this == CUT_LOCKED;
        }
    }

    private HologramDockActions() {}

    static Context context() {
        var camera = HologramIsometricCamera.INSTANCE;
        boolean field = HologramFieldScreen.open();
        if (HologramFieldScreen.emptyDraft()) {
            if (HologramIsoSite.get() != null) return Context.SITE;
            return HologramLocalPlacement.INSTANCE.draftProjector() != null ? Context.LOCKED : Context.NONE;
        }
        if (!field && (!camera.active() || !HologramClient.worldInputFocused()) || camera.transitioning()
            || Minecraft.getMinecraft().gameSettings.hideGUI
            || !HologramClient.cameraEligible()
            || HologramBackgroundTasks.ownedPlacementTask()) return Context.NONE;
        var local = HologramLocalPlacement.INSTANCE;
        if (local.activeHeld()) {
            if (local.submitting()) return Context.NONE;
            return local.locked() ? Context.LOCKED : Context.MOVING;
        }
        var cut = HologramCutClient.INSTANCE;
        if (cut.active()) {
            if (cut.busy() || !cut.cameraContext() || HologramClient.blueprintInputBusy()) return Context.NONE;
            if (cut.continuousActive()) return Context.POLYGON;
            if (cut.selecting())
                return cut.mode() == HologramCutInput.Mode.DEMOLITION ? Context.DEMOLITION : Context.CUT_SELECTION;
            return cut.aiming() ? Context.CUT_MOVING : Context.CUT_LOCKED;
        }
        if (HologramClient.areaProjectorWorld() && HologramClient.localAreaRenderSelection() != null)
            return HologramClient.continuousActive() ? Context.POLYGON : Context.AREA;
        if (HologramIsoSite.ownsGuide()) return HologramIsoSite.get() != null ? Context.SITE : Context.NONE;
        // Legacy remote placement snapshots are display-only. Their position commands are retired.
        if (HologramClient.worldStage() == HologramWorldFlow.Stage.WORKSPACE
            && cut.mode() == HologramCutInput.Mode.BLUEPRINT
            && !HologramClient.blueprintInputBusy()) return Context.WORKSPACE;
        return !HologramClient.blueprintInputBusy() && local.canRepeat() ? Context.REPEAT : Context.NONE;
    }

    /** Real user input only. Reading a frame or hovering must never extend a projection lease. */
    static void interacted() {
        var local = HologramLocalPlacement.INSTANCE;
        if (local.locked() && local.activeHeld()) local.interacted(local.dockIdentity());
        else {
            var site = HologramIsoSite.get();
            if (site != null) HologramIsoSite.interacted(site.displayed());
        }
    }

    /** Stable press/release identity. Never use a freshly copied selection, bounds or anchor here. */
    static Object identity(Context expected) {
        if (expected == Context.NONE || context() != expected) return null;
        if (expected == Context.SITE) return HologramIsoSite.get();
        if (expected == Context.REPEAT || expected == Context.WORKSPACE)
            return Minecraft.getMinecraft().thePlayer.getHeldItem();
        if (expected == Context.MOVING || expected == Context.LOCKED)
            return HologramLocalPlacement.INSTANCE.dockIdentity();
        if (HologramCutClient.INSTANCE.active()) return HologramCutClient.INSTANCE.dockIdentity();
        return HologramClient.localAreaRenderSelection();
    }

    /** Use the last drawn position. Casting a fresh ray through the button would move the blueprint. */
    static int[] anchor(Context expected) {
        if (expected == Context.SITE) {
            var s = HologramIsoSite.get();
            return s == null ? null : new int[] { s.x, s.y, s.z };
        }
        if (!expected.canRotate() || context() != expected) return null;
        if (expected == Context.CUT_MOVING || expected == Context.CUT_LOCKED)
            return HologramCutClient.INSTANCE.dockAnchor();
        var local = HologramLocalPlacement.INSTANCE;
        if (expected == Context.LOCKED) return local.anchor();
        var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        return shown != null && shown.state == local.display() ? shown.anchor() : null;
    }

    private static boolean available(Context expected) {
        return expected != Context.NONE && context() == expected
            && (HologramFieldScreen.open() || HologramIsometricCamera.INSTANCE.pickFrame() != null);
    }

    static boolean canPrimary(Context expected) {
        if (HologramFieldScreen.emptyDraft()) return false;
        if (!available(expected) || HologramIsoStructure.INSTANCE.active()) return false;
        if (expected == Context.SITE) {
            var s = HologramIsoSite.get();
            return s != null && s.editable();
        }
        if (expected == Context.REPEAT) return HologramLocalPlacement.INSTANCE.canRepeat();
        var cut = HologramCutClient.INSTANCE;
        switch (expected) {
            case AREA:
                return HologramClient.localAreaRenderSelection()
                    .getIntArray("areaPoints").length == 6;
            case POLYGON:
                if (cut.active()) return cut.dockSelectionReady();
                var area = HologramClient.localAreaRenderSelection();
                return area != null && area.getBoolean("areaPolygonClosed")
                    && area.getBoolean("areaPolygonHeightChosen");
            case CUT_SELECTION:
            case DEMOLITION:
                return cut.dockSelectionReady();
            case CUT_MOVING:
            case MOVING:
                int[] at = anchor(expected);
                var world = Minecraft.getMinecraft().theWorld;
                var frame = HologramIsometricCamera.INSTANCE.pickFrame();
                return at != null && (HologramFieldScreen.open() || frame != null && frame.displayedSlice()
                    .containsBlockY(at[1])) && world.blockExists(at[0], at[1], at[2]);
            default:
                return true;
        }
    }

    /** A material preview needs the displayed source, even when the pointer has no valid landing position. */
    static boolean previewMaterials(Context expected) {
        return (expected == Context.MOVING || expected == Context.LOCKED) && context() == expected
            && !HologramFieldScreen.emptyDraft()
            && !HologramIsoStructure.INSTANCE.active()
            && !HologramAdjust.INSTANCE.active()
            && HologramLocalPlacement.INSTANCE.previewMaterials();
    }

    static boolean primary(Context expected) {
        if (!canPrimary(expected)) return false;
        switch (expected) {
            case SITE:
                var s = HologramIsoSite.get();
                if (s == null) return false;
                s.openReview();
                return true;
            case REPEAT:
                HologramLocalPlacement.INSTANCE.repeat();
                return true;
            case WORKSPACE:
                HologramClient.controllerOpen.forgetTarget();
                HologramClient.openCachedWorkspace();
                return true;
            case AREA:
                HologramClient.worldAction("finishAreaSelection");
                return true;
            case POLYGON:
                return HologramClient.confirmContinuous();
            case MOVING:
                int[] at = anchor(expected);
                if (at == null) return false;
                HologramLocalPlacement.INSTANCE.lock(at);
                return true;
            case LOCKED:
                HologramLocalPlacement.INSTANCE.use(false);
                return true;
            case CUT_MOVING:
            case CUT_LOCKED:
            case CUT_SELECTION:
            case DEMOLITION:
                return HologramCutClient.INSTANCE.dockPrimary(anchor(expected));
            default:
                return false;
        }
    }

    static boolean unlock(Context expected) {
        if (HologramIsoStructure.INSTANCE.active() || !expected.canUnlock() || !available(expected)) return false;
        int[] at = anchor(expected);
        if (at == null) return false;
        if (expected == Context.LOCKED) HologramLocalPlacement.INSTANCE.use(true);
        else if (!HologramCutClient.INSTANCE.dockUnlock()) return false;
        HologramIsometricCamera.INSTANCE.holdPlacement(at);
        return true;
    }

    static boolean rotate(Context expected, boolean vertical) {
        if (HologramIsoStructure.INSTANCE.active() || !expected.canRotate() || !available(expected)) return false;
        if (expected == Context.CUT_MOVING || expected == Context.CUT_LOCKED)
            HologramCutClient.INSTANCE.rotate(vertical ? 0 : 1, 1);
        else HologramLocalPlacement.INSTANCE.turn(vertical);
        return true;
    }
}
