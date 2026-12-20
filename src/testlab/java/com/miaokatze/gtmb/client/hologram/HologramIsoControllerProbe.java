// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

import net.minecraft.client.Minecraft;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.widget.WidgetTree;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.util.ServerTaskScheduler;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** Ninth ISO chapter. All observations use the existing integrated host, its real inventory and exact world cells. */
final class HologramIsoControllerProbe implements AutoCloseable {

    private enum Step {
        START,
        FRAME,
        SETUP,
        STOCK,
        OPEN,
        REVIEW,
        CANCEL_QUOTE,
        SAME_TARGET,
        PAY,
        WAIT_FIRST,
        VERIFY_FIRST,
        REPEAT,
        AIM,
        LOCK,
        OPEN_AGAIN,
        REVIEW_AGAIN,
        PAY_AGAIN,
        WAIT_SECOND,
        VERIFY_SECOND,
        RESTORE,
        QUICK_OPEN,
        QUICK_PREPARE,
        QUICK_SITE,
        QUICK_STOCK,
        QUICK,
        CONFIRM_QUICK,
        QUICK_WAIT,
        QUICK_CHECK,
        QUICK_RESTORE,
        END
    }

    private static HologramIsoControllerProbe live;
    private HologramState armedSource;
    private int[] armedAt;
    private com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Attempt attempt;
    private final java.util.Set<java.util.UUID> requests = new java.util.HashSet<>();
    private String observationError;

    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramDock dock = HologramDock.INSTANCE;
    private final JsonObject log = new JsonObject();
    private final HologramIsoPointer pointer;
    private final HologramState source;
    private HologramIsoControllerSite site;
    private HologramLibraryMaterialReviewScreen review, firstReview;
    private HologramQuickControllerScreen quick;
    private HologramScreen quickEditor;
    private final HologramIsoDeclaration original;
    private HologramIsoControllerSite quickSite;
    private HologramLocalPlacement.Submission first, second;
    private CompletableFuture<JsonObject> request;
    private Step step = Step.START;
    private long started = System.nanoTime();
    private int sampleFrames, reviewFrames, firstFrames, secondFrames;
    private CameraFrame baseline, modalPose;
    private boolean cancelledQuote;
    private double maxDistance, maxAngle, maxZoom;
    private boolean observed, closed;
    private final JsonArray clicks = new JsonArray();

    HologramIsoControllerProbe(JsonObject editor) throws Exception {
        var result = editor.getAsJsonObject("worldEdit");
        require(
            result.get("replayedInPlace")
                .getAsBoolean() && local.carried()
                && local.activeHeld()
                && local.locked()
                && !local.submitting()
                && local.queue()
                    .others()
                    .isEmpty()
                && camera.active()
                && mc.isIntegratedServerRunning()
                && HologramIsoProjectionProbe.rendering(),
            "Expected the actual replayed carried EBF, in its original ISO camera");
        source = local.display();
        original = (HologramIsoDeclaration) read(HologramIsoStructure.INSTANCE, "original");
        require(
            original != null
                && original.controller.isItemEqual(gregtech.api.enums.ItemList.Machine_Multi_BlastFurnace.get(1)),
            "The edited real EBF declaration is missing");
        log.add("clicks", clicks);
        editor.add("controllerBuild", log);
        pointer = new HologramIsoPointer(log);
        require(live == null, "Another native controller probe is active");
        live = this;
    }

    private void arm(int[] target) {
        require(
            armedSource == null && local.carried() && local.locked() && Arrays.equals(local.anchor(), target),
            "Cannot arm observer for this source");
        armedAt = target.clone();
        armedSource = local.display();
        attempt = null;
    }

    /** Read-only observation of the real integrated_submit on the client thread. Never block or alter production. */
    static void nativeSubmit(java.util.UUID id) {
        var probe = live;
        if (probe == null || probe.armedSource == null) return;
        try {
            var active = HologramClientNativePlacement.class.getDeclaredField("active");
            active.setAccessible(true);
            var job = active.get(null);
            var intent = (HologramLocalPlacement.Submission) read(job, "source");
            var at = intent.intent();
            if (intent.display() != probe.armedSource || !at.getBoolean("strictPayment")
                || at.getInteger("x") != probe.armedAt[0]
                || at.getInteger("y") != probe.armedAt[1]
                || at.getInteger("z") != probe.armedAt[2]) return;
            var own = (com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Attempt) read(job, "attempt");
            if (own == null || !id.equals(own.id) || probe.attempt != null || !probe.requests.add(id))
                throw new IllegalStateException("Duplicate or mismatched native submit");
            probe.attempt = own;
        } catch (Exception ex) {
            probe.observationError = ex.toString();
        }
    }

    private void nativeComplete(String key, boolean remaining) {
        require(observationError == null && attempt != null, "No matching native attempt: " + observationError);
        var r = attempt.result();
        require(
            r.phase == com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Phase.COMPLETE && r.placed == 34
                && r.placed + r.satisfied == r.total
                && r.controllerRemaining == remaining,
            "Native EBF result mismatched: " + r.phase + " " + r.placed + "/" + r.satisfied + "/" + r.total);
        var row = new JsonObject();
        row.add("anchor", coordinates(armedAt));
        row.addProperty("phase", r.phase.name());
        row.addProperty("placed", r.placed);
        row.addProperty("satisfied", r.satisfied);
        row.addProperty("total", r.total);
        row.addProperty("controllerRemaining", r.controllerRemaining);
        log.add(key, row);
        armedSource = null;
    }

    private static <T> CompletableFuture<T> onServer(Callable<T> op) {
        var pending = new CompletableFuture<T>();
        ServerTaskScheduler.scheduleServerTask(() -> {
            try {
                pending.complete(op.call());
            } catch (Throwable ex) {
                pending.completeExceptionally(ex);
            }
        });
        return pending;
    }

    private static JsonArray coordinates(int[] at) {
        var result = new JsonArray();
        for (int n : at) result.add(new com.google.gson.JsonPrimitive(n));
        return result;
    }

    boolean captureEveryFrame() {
        return step == Step.PAY || step == Step.PAY_AGAIN || step == Step.CONFIRM_QUICK || armedSource != null;
    }

    /** Called for every presented render tick, before film sampling. Never writes focus, pose or camera state. */
    void observeFrame() {
        if (!observed) return;
        sampleFrames++;
        if (mc.currentScreen == review && review != null) reviewFrames++;
        if (step == Step.REPEAT || step == Step.VERIFY_FIRST) firstFrames++;
        if (step == Step.RESTORE || step == Step.VERIFY_SECOND) secondFrames++;
        var f = WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld);
        require(
            camera.active() && !camera.transitioning() && f != null && f.ownerEpoch() == baseline.ownerEpoch(),
            "ISO disappeared or reacquired on presented frame " + sampleFrames + " at " + step);
        var a = baseline.pose();
        var b = f.pose();
        double dx = a.anchorX() - b.anchorX(), dy = a.anchorY() - b.anchorY(), dz = a.anchorZ() - b.anchorZ();
        maxDistance = Math.max(maxDistance, Math.sqrt(dx * dx + dy * dy + dz * dz));
        maxAngle = Math.max(maxAngle, Math.abs(Math.IEEEremainder(b.yawDegrees() - a.yawDegrees(), 360)));
        maxAngle = Math.max(maxAngle, Math.abs(b.pitchDegrees() - a.pitchDegrees()));
        maxZoom = Math.max(
            maxZoom,
            Math.abs(
                f.projection()
                    .halfWidth()
                    / baseline.projection()
                        .halfWidth()
                    - 1));
        require(
            maxDistance < .25 && maxAngle < .4 && maxZoom < .015,
            "Unexpected ISO jump at " + step + ": " + maxDistance + " blocks / " + maxAngle + " deg / " + maxZoom);
    }

    String advance() throws Exception {
        long ms = (System.nanoTime() - started) / 1_000_000L;
        if (armedSource != null && ms >= 9000) {
            var result = attempt == null ? null : attempt.result();
            throw new IllegalStateException(
                "EBF " + step
                    + " "
                    + observationError
                    + " screen="
                    + mc.currentScreen
                    + " submitting="
                    + local.submitting()
                    + " locked="
                    + local.locked()
                    + " repeat="
                    + local.canRepeat()
                    + (result == null ? " no attempt"
                        : " " + result.phase + " " + result.placed + " " + result.detail));
        }
        if (ms >= 35000) throw new IllegalStateException(
            "Actual EBF stalled at " + step
                + (review == null || mc.currentScreen != review ? "" : ": " + review.localSubmitBlocker()));
        if (ms < 460) return null; // leave intact, identifiable frames both sides of every interaction
        var frame = camera.navigationFrame();
        switch (step) {
            case START -> {
                if (HologramIsoStructure.INSTANCE.active() && !dock(frame, Action.STRUCTURE)) return null;
                return next(Step.FRAME, "controllerBuild");
            }
            case FRAME -> {
                require(!HologramIsoStructure.INSTANCE.active() && local.display() == source, "Lost the edited EBF");
                if (frame == null) return null;
                // Fixture setup only. The repeat must aim and lock through the real player controls.
                local.lock(HologramIsoControllerSite.FIRST);
                camera.focusTarget();
                return next(Step.SETUP, null);
            }
            case SETUP -> {
                if (frame == null || ms < 1200) return null;
                int[] pos = secondVisible(frame);
                site = new HologramIsoControllerSite(
                    mc.getIntegratedServer(),
                    mc.thePlayer.getUniqueID(),
                    source,
                    local.pivot(),
                    local.previewPose(),
                    pos);
                log.add("firstAnchor", coordinates(HologramIsoControllerSite.FIRST));
                log.add("secondAnchor", coordinates(pos));
                log.addProperty("mode", "survival-real-carried-ebf");
                request = onServer(() -> {
                    site.prepare(2);
                    return site.snapshot(0, 2);
                });
                return next(Step.STOCK, null);
            }
            case STOCK -> {
                if (!request.isDone()) return null;
                log.add("before", request.get());
                if (!site.inventoryMatches(mc.thePlayer.inventory.mainInventory, 2) || frame == null) return null;
                first = capture(HologramIsoControllerSite.FIRST);
                baseline = frame;
                observed = true;
                return next(Step.OPEN, "ebf-before");
            }
            case OPEN, OPEN_AGAIN -> {
                if (frame != null) modalPose = frame;
                if (!dock(frame, Action.PRIMARY)) return null;
                return next(step == Step.OPEN ? Step.REVIEW : Step.REVIEW_AGAIN, null);
            }
            case REVIEW, REVIEW_AGAIN -> {
                if (!(mc.currentScreen instanceof HologramLibraryMaterialReviewScreen modal)) return null;
                review = modal;
                var model = review.localFrame();
                if (model == null || !model.ready() || !review.localSubmitAvailable() || widget(review, 55) == null)
                    return null;
                int rows = model.rows()
                    .getTagList("rows", 10)
                    .tagCount();
                require(rows > 1 && camera.pickFrame() == null, "Missing EBF material rows or world input leaked");
                HologramMuiProbeInput.isoReviewOnly(modal, modalPose);
                log.addProperty("materialOnlyWorld", true);
                if (step == Step.REVIEW && !cancelledQuote) return next(Step.CANCEL_QUOTE, "ebf-review-before-cancel");
                if (step == Step.REVIEW) {
                    require(first.current(), "First lock retired before review");
                    firstReview = review;
                    log.addProperty("firstReviewRows", rows);
                    return next(Step.PAY, "ebf-review");
                }
                require(firstReview != review && second.current() && !first.current(), "Repeat reused first review");
                log.addProperty("secondReviewRows", rows);
                return next(Step.PAY_AGAIN, "ebf-review-again");
            }
            case CANCEL_QUOTE -> {
                mui(review, widget(review, 54), "material-cancel");
                return next(Step.SAME_TARGET, null);
            }
            case SAME_TARGET -> {
                if (frame == null || mc.currentScreen != null) return null;
                require(
                    first.current() && HologramMuiProbeInput.sameIsoGeometry(modalPose, frame) && !local.submitting(),
                    "Cancel changed the carried EBF lock or camera");
                log.addProperty("cancelKeptLockedTargetAndCamera", true);
                cancelledQuote = true;
                return next(Step.OPEN, "ebf-modal-cancelled");
            }
            case PAY, PAY_AGAIN -> {
                boolean again = step == Step.PAY_AGAIN;
                require(
                    mc.currentScreen == review && (again ? second.current() : first.current())
                        && review.localSubmitAvailable(),
                    "Reviewed target changed; refusing to submit");
                arm(again ? site.second : HologramIsoControllerSite.FIRST);
                mui(review, widget(review, 55), again ? "material-confirm-again" : "material-confirm");
                if (!again && mc.currentScreen == review) {
                    mui(review, widget(review, 55), "material-confirm-duplicate");
                    log.addProperty("twoConfirmationClicks", true);
                }
                return next(again ? Step.WAIT_SECOND : Step.WAIT_FIRST, null);
            }
            case WAIT_FIRST -> {
                if (mc.currentScreen != null || local.submitting() || !local.canRepeat()) return null;
                retired();
                require(local.completed() == 1 && !first.current(), "Stale first lock");
                if (!site.complete(mc.theWorld, HologramIsoControllerSite.FIRST)
                    || !site.inventoryMatches(mc.thePlayer.inventory.mainInventory, 1)) return null;
                request = onServer(() -> site.snapshot(1, 2));
                return next(Step.VERIFY_FIRST, null);
            }
            case VERIFY_FIRST -> {
                if (!request.isDone()) return null;
                log.add("afterFirst", request.get());
                nativeComplete("nativeFirst", true);
                retired();
                require(local.canRepeat(), "First EBF should leave exactly one repeat");
                return next(Step.REPEAT, "ebf-completed");
            }
            case REPEAT -> {
                retired();
                if (frame == null || !dock.visible()) return null;
                Action action = "REPEAT".equals(dock.face().context) ? Action.PRIMARY : Action.REPEAT;
                if (!dock(frame, action)) return null;
                return next(Step.AIM, "ebf-repeat");
            }
            case AIM -> {
                require(
                    local.display() == source && local.carried()
                        && !local.locked()
                        && !local.submitting()
                        && local.freeze(HologramLocalPlacement.reviewOptions()) == null,
                    "Old lock survived manual repeat");
                if (frame == null) return null;
                point(frame, site.second);
                if (HologramClient.cameraPlaneY() < 0) HologramClient.toggleCameraPlane();
                int level = HologramClient.cameraPlaneY();
                require(level >= 0, "No ISO working plane");
                for (int i = 0; i < 256 && HologramClient.cameraPlaneY() != site.second[1]; i++) {
                    int before = HologramClient.cameraPlaneY();
                    HologramClient.scrollCameraPlane(Integer.compare(site.second[1], before));
                    require(HologramClient.cameraPlaneY() != before, "Second position not on a pickable plane");
                }
                return next(Step.LOCK, null);
            }
            case LOCK -> {
                if (frame == null) return null;
                point(frame, site.second);
                var drawn = MiaoVisonLiteRenderer.lastWorldRenderWitness();
                if (drawn == null || drawn.state != source || !Arrays.equals(drawn.anchor(), site.second)) return null;
                if (!dock(frame, Action.PRIMARY)) return null;
                second = capture(site.second);
                require(!first.current() && first.lockGeneration() != second.lockGeneration(), "Old lock reused");
                return next(Step.OPEN_AGAIN, "ebf-new-lock");
            }
            case QUICK_OPEN -> {
                // Production Alt+right is explicitly first-person only. The complete ISO film has already closed.
                camera.close();
                require(
                    !camera.active() && !local.active() && !local.canRepeat() && mc.currentScreen == null,
                    "Quick must be a fresh first-person control, not an ISO fallback");
                quickEditor = HologramScreen.localWorkspace(mc.thePlayer.getHeldItem(), mc.thePlayer.dimension);
                quickEditor.openFrom(null);
                quickEditor.openCarriedController(original.controller, original.settings);
                return next(Step.QUICK_PREPARE, null);
            }
            case QUICK_PREPARE -> {
                if (mc.currentScreen != quickEditor || !quickEditor.canPrepareCarriedPlacement()) return null;
                if (quickEditor.ui.tutorial.active()) {
                    HologramMuiProbeInput.key(quickEditor, (char) 0, org.lwjgl.input.Keyboard.KEY_ESCAPE);
                    return null;
                }
                require(quickEditor.prepareCarriedPlacement(), "Cannot reopen the real EBF for first-person quick");
                return next(Step.QUICK_SITE, null);
            }
            case QUICK_SITE -> {
                if (mc.currentScreen != null || !local.activeHeld()) return null;
                require(!camera.active() && local.carried() && !local.locked(), "Wrong fresh quick declaration");
                quickSite = new HologramIsoControllerSite(
                    mc.getIntegratedServer(),
                    mc.thePlayer.getUniqueID(),
                    local.display(),
                    local.pivot(),
                    local.previewPose(),
                    site.second);
                request = onServer(() -> {
                    quickSite.prepare(1);
                    return quickSite.snapshot(0, 1);
                });
                return next(Step.QUICK_STOCK, null);
            }
            case QUICK_STOCK -> {
                if (!request.isDone()) return null;
                log.add("quickBefore", request.get());
                if (!quickSite.inventoryMatches(mc.thePlayer.inventory.mainInventory, 1)) return null;
                local.lock(HologramIsoControllerSite.FIRST); // independently restored empty footprint, fixture
                                                             // positioning only
                return next(Step.QUICK, "ebf-quick-before");
            }
            case QUICK -> {
                require(
                    !camera.active() && mc.currentScreen == null
                        && local.activeHeld()
                        && local.locked()
                        && Arrays.equals(local.anchor(), HologramIsoControllerSite.FIRST)
                        && !local.submitting()
                        && !HologramEditorPreferences.get(mc.mcDataDir)
                            .quickControllerPlacementSuppressed(),
                    "Quick requires a fresh first-person lock and explicit unsuppressed confirmation");
                try (var alt = HologramTestLabKey.bind(HologramTestLabKey.Key.ALT)) {
                    alt.set(true);
                    require(HologramColdOpenTiming.nativeRightMouse(false), "Native Alt+right was not consumed");
                }
                require(
                    mc.currentScreen instanceof HologramQuickControllerScreen,
                    "Expected actual quick confirmation");
                quick = (HologramQuickControllerScreen) mc.currentScreen;
                return next(Step.CONFIRM_QUICK, null);
            }
            case CONFIRM_QUICK -> {
                require(mc.currentScreen == quick && !camera.active() && !local.submitting(), "Quick intent changed");
                var ok = WidgetTree.findFirstWithName(quick.panel(), "cut_confirm", IWidget.class);
                if (ok == null || !ok.isValid()) return null;
                arm(HologramIsoControllerSite.FIRST);
                mui(quick, ok, "quick-confirm"); // no permanent skip preference
                return next(Step.QUICK_WAIT, "ebf-quick");
            }
            case WAIT_SECOND -> {
                if (mc.currentScreen != null || local.active()
                    || local.submitting()
                    || local.canRepeat()
                    || !site.complete(mc.theWorld, site.second)
                    || !site.inventoryMatches(mc.thePlayer.inventory.mainInventory, 0)) return null;
                retired();
                require(!second.current(), "Second review remained usable after stock exhaustion");
                request = onServer(() -> site.snapshot(2, 2));
                return next(Step.VERIFY_SECOND, null);
            }
            case VERIFY_SECOND -> {
                if (!request.isDone()) return null;
                log.add("afterSecond", request.get());
                nativeComplete("nativeSecond", false);
                retired();
                require(
                    !local.canRepeat() && firstFrames > 0 && secondFrames > 0 && reviewFrames > 0,
                    "Exhausted controller rearmed or missing settlement/review frames");
                log.addProperty("renderFrames", sampleFrames);
                log.addProperty("reviewFrames", reviewFrames);
                log.addProperty("afterFirstFrames", firstFrames);
                log.addProperty("afterSecondFrames", secondFrames);
                log.addProperty("sameOwnerEpoch", true);
                log.addProperty("maxPositionDelta", maxDistance);
                log.addProperty("maxAngleDegrees", maxAngle);
                log.addProperty("maxRelativeZoomDelta", maxZoom);
                observed = false;
                request = onServer(() -> {
                    site.restore(2);
                    return new JsonObject();
                });
                return next(Step.RESTORE, "ebf-exhausted");
            }
            case RESTORE -> {
                if (!request.isDone()) return null;
                request.get();
                log.addProperty("restoredServerAir", true);
                return next(Step.QUICK_OPEN, "controllerDone");
            }
            case QUICK_WAIT -> {
                if (mc.currentScreen != null || local.active()
                    || local.submitting()
                    || local.canRepeat()
                    || !quickSite.complete(mc.theWorld, HologramIsoControllerSite.FIRST)
                    || !quickSite.inventoryMatches(mc.thePlayer.inventory.mainInventory, 0)) return null;
                request = onServer(() -> quickSite.snapshot(1, 1));
                return next(Step.QUICK_CHECK, null);
            }
            case QUICK_CHECK -> {
                if (!request.isDone()) return null;
                log.add("quickAfter", request.get());
                nativeComplete("nativeQuick", false);
                require(!camera.active() && !local.canRepeat(), "First-person quick spuriously rearmed");
                request = onServer(() -> {
                    quickSite.restore(1);
                    return new JsonObject();
                });
                return next(Step.QUICK_RESTORE, "ebf-quick-paid");
            }
            case QUICK_RESTORE -> {
                if (!request.isDone()) return null;
                request.get();
                log.addProperty("restoredQuickAir", true);
                return next(Step.END, "controllerQuickDone");
            }
            case END -> throw new IllegalStateException("Controller fixture already complete");
        }
        throw new AssertionError(step);
    }

    private void retired() {
        require(
            !local.active() && !local.locked()
                && local.anchor() == null
                && local.display() == null
                && !local.submitting()
                && local.heldPreview(mc) == null
                && local.worldDisplay(System.currentTimeMillis()) == null,
            "Old EBF ghost or lock still active");
        var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        require(shown == null || shown.state != source, "Old EBF still rendering after settlement");
    }

    private HologramLocalPlacement.Submission capture(int[] target) {
        var frozen = local.freeze(HologramLocalPlacement.reviewOptions());
        require(
            frozen != null && frozen.current()
                && local.carried()
                && local.display() == source
                && frozen.intent()
                    .getBoolean("strictPayment")
                && Arrays.equals(local.anchor(), target),
            "Wrong source, position or payment at review");
        return frozen;
    }

    private int[] secondVisible(CameraFrame frame) {
        int[] a = HologramIsoControllerSite.FIRST;
        for (int[] d : new int[][] { { 5, 0 }, { -5, 0 }, { 0, 5 }, { 0, -5 } }) {
            int[] p = { a[0] + d[0], a[1], a[2] + d[1] };
            int[] xy = projected(frame, p);
            if (xy[0] >= 8 && xy[1] >= 8
                && xy[0] + 8 < frame.scaledWidth()
                && xy[1] + 8 < frame.scaledHeight()
                && !dock.contains(xy[0], xy[1])) return p;
        }
        throw new IllegalStateException("No distinct empty repeat site visible without moving the camera");
    }

    private static int[] projected(CameraFrame frame, int[] p) {
        var q = frame.project(p[0] + .5, p[1] + .5, p[2] + .5);
        return new int[] { (int) ((1 + q.ndcX()) * frame.scaledWidth() / 2),
            (int) ((1 - q.ndcY()) * frame.scaledHeight() / 2) };
    }

    private void point(CameraFrame frame, int[] pos) throws Exception {
        int[] xy = projected(frame, pos);
        require(!dock.contains(xy[0], xy[1]), "Repeat target hidden behind dock");
        pointer.gui(frame, xy[0], xy[1]);
    }

    private boolean dock(CameraFrame frame, Action action) throws Exception {
        if (frame == null || !dock.visible()
            || !dock.face()
                .enabled(action))
            return false;
        pointer.dockPoint(frame, action);
        pointer.event(0, true, 0);
        require(WorldCameraHooks.pointerCaptured(), "Dock missed " + action);
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured(), "Dock did not release " + action);
        return true;
    }

    private static Object read(Object owner, String name) throws Exception {
        var field = owner.getClass()
            .getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static IWidget widget(HologramLibraryMaterialReviewScreen screen, int id) throws Exception {
        var dialog = read(screen, "dialog");
        if (dialog == null) return null;
        return (IWidget) ((Map<?, ?>) read(dialog, "controlWidgets")).get(id);
    }

    private void mui(HologramMuiScreen screen, IWidget widget, String name) throws Exception {
        require(widget != null && widget.isValid() && mc.currentScreen == screen, "Missing visible " + name);
        var area = widget.getArea();
        // Both confirmation panels translate and scale their children to fit the current GUI scale.
        var matrix = com.cleanroommc.modularui.screen.viewport.LocatedWidget.of(widget)
            .getTransformationMatrix();
        int x = Math.round(matrix.transformX(area.width / 2, area.height / 2));
        int y = Math.round(matrix.transformY(area.width / 2, area.height / 2));
        require(x >= 0 && y >= 0 && x < screen.width && y < screen.height, "Control is offscreen: " + name);
        int px = (int) ((x + .5) * mc.displayWidth / screen.width);
        int py = mc.displayHeight - 1 - (int) ((y + .5) * mc.displayHeight / screen.height);
        pointer.at(px, py);
        var hit = new JsonObject();
        hit.addProperty("target", name);
        hit.addProperty("ns", System.nanoTime());
        hit.addProperty("x", px);
        hit.addProperty("y", py);
        clicks.add(hit);
        HologramMuiProbeInput.click(screen, x, y, 0);
    }

    private String next(Step next, String shot) {
        step = next;
        started = System.nanoTime();
        log.addProperty("step", step.name());
        System.out.println("GTMB_ISO controller " + step);
        return shot;
    }

    @Override
    public void close() throws Exception {
        if (closed) return;
        closed = true;
        if (live == this) live = null;
        observed = false;
        if (mc.currentScreen != null
            && (mc.currentScreen == review || mc.currentScreen == quick || mc.currentScreen == quickEditor))
            mc.displayGuiScreen(null);
        pointer.close();
        // Failed/in-flight builds remain confined to the uniquely owned, discarded save. Never clear unknown blocks.
    }
}
