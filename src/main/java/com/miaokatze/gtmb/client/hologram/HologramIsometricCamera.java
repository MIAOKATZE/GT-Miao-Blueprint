// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.MovingObjectPosition;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.miaokatze.gtmb.hologram.HologramAnimationConfig;
import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.CardinalHeading;
import com.miaokatze.miaokatzecore.api.camera.Cutaway;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.OrthographicMove;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.api.camera.VoxelRay;
import com.miaokatze.miaokatzecore.api.camera.ZoomMotion;
import com.miaokatze.miaokatzecore.client.camera.CameraBlockPick;
import com.miaokatze.miaokatzecore.client.camera.CameraControl;
import com.miaokatze.miaokatzecore.client.camera.CameraControls;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraSettings;
import com.miaokatze.miaokatzecore.client.camera.CameraSettings.Automatic;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.WorldCameras;

import cpw.mods.fml.client.registry.ClientRegistry;

/** Blueprint display policy only; Core owns projection, camera hooks and input restoration. */
final class HologramIsometricCamera implements WorldCameras.Source {

    static final String OWNER = "gtmb:blueprint";
    private static final double DEFAULT_YAW = 45, DEFAULT_PITCH = 35.264389682754654;
    // GTSWN engineering uses 16 * ZoomMotion(.025..8): the same .4..128 pixels per world block.
    private static final double DEFAULT_SCALE = 12, MIN_SCALE = .4, MAX_SCALE = 128;
    private static final double MIN_PITCH = 15, MAX_PITCH = 90;
    private static final CameraSettings.Render RENDER = CameraSettings.Render.builder()
        .renderPlayerBody(true)
        .hideHand(true)
        .disableFog(true)
        .disableCull(true)
        .disableVanillaFrustum(true)
        .build();

    private static final CameraSettings.Input INPUT = CameraSettings.Input.builder()
        .consumeHotbarScroll(false)
        .blockDebugReloads(true)
        .exclusiveKeyboard(true)
        .freeCursor(true)
        .movement(WorldCameras.MovementPolicy.ALL)
        .build();
    private static final CameraSettings.Hud HUD = CameraSettings.Hud.builder()
        .crosshair(CameraSettings.Hud.Crosshair.HIDDEN)
        .panelVisible(false)
        .sliceBarVisible(true)
        .sliceDirectionVisible(true)
        .sliceLabelVisible(true)
        .panelPosition(12, 12)
        .build();
    private static final CameraSettings.Navigation NAVIGATION = navigation();

    private static CameraSettings.Navigation navigation() {
        return CameraSettings.Navigation.builder()
            .pan(true)
            .yaw(true)
            .pitch(true)
            .zoom(true)
            .reset(true)
            .panButton(2)
            .panExcludesControl(true)
            .rotateDrag(1, 0)
            .rotationClickThreshold(4)
            .rotateExcludesControl(true)
            .wheelZoom(CameraSettings.Navigation.WheelZoom.DIRECT_EXCEPT_ALT)
            .wheelSensitivity(50)
            .wheelDeltaUnit(CameraSettings.Navigation.WheelDeltaUnit.AUTO)
            .wheelZoomLimit(1.25)
            .pitchRange(MIN_PITCH, MAX_PITCH)
            .scaleRange(MIN_SCALE, MAX_SCALE)
            .basePixelsPerWorldUnit(DEFAULT_SCALE)
            .sliceRange(0, 256)
            .build();
    }

    static final HologramIsometricCamera INSTANCE = new HologramIsometricCamera();
    private final KeyBinding toggle = binding("toggle", Keyboard.KEY_V);
    private WorldCameras.Lease lease;
    private Object world;
    private double x, y, z, yaw = DEFAULT_YAW, pitch = DEFAULT_PITCH;
    private final ZoomMotion zoom = new ZoomMotion(DEFAULT_SCALE, MIN_SCALE, MAX_SCALE);
    private final CardinalHeading heading = new CardinalHeading(7);
    private OrthographicMove move;
    private boolean wheelMove;
    private int tracedPlane = -1;
    private HologramWorldTarget.Target planeHit;
    private HeightSlice slice = HeightSlice.disabled();
    private HeightSlice lastSlice;
    private Automatic automatic = Automatic.TERRAIN_AND_ROOFS;
    private long lastDisplayed = -1;
    private CameraSettings settings = settingsFor(slice, WorldCameras.GuiPolicy.RELEASE);
    private double[] entryBounds, framedBounds;
    private double framingLimit;
    private CameraSettings modalSettings = settingsFor(slice, WorldCameras.GuiPolicy.KEEP);
    private boolean closing, displaced, toggleKeyDown, escapeKeyDown, previousContext, previousFocus;
    private Object inputWorld;
    private CameraFrame tracedFrame;
    private int tracedPixelX, tracedPixelY;
    private long tracedTick = Long.MIN_VALUE;
    private MovingObjectPosition hit;
    private boolean traceAvailable;
    private boolean clickPosition;
    private int clickPixelX, clickPixelY;
    private final HologramPlacementPointer placementPointer = new HologramPlacementPointer();

    private final CameraControls controls = new CameraControls() {

        @Override
        public boolean supports(CameraControl control) {
            return !transitioning() && (!HologramClient.controlHeld()
                || control != CameraControl.PAN && control != CameraControl.YAW && control != CameraControl.PITCH);
        }

        @Override
        public boolean supportsSettings() {
            return active() && !transitioning() && Minecraft.getMinecraft().currentScreen == null;
        }

        @Override
        public void openSettings() {
            if (supportsSettings()) new HologramSettingsScreen(null).openFrom(null);
        }

        @Override
        public void panWorld(double dx, double dy, double dz) {
            if (HologramClient.controlHeld()) return;
            if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) return;
            move = null;
            framedBounds = null;
            placementPointer.resume();
            if (dx != 0 || dy != 0 || dz != 0) HologramDockActions.interacted();
            x += dx;
            y += dy;
            z += dz;
        }

        @Override
        public void rotate(double yawDelta, double pitchDelta) {
            if (HologramClient.controlHeld()) return;
            if (!Double.isFinite(yawDelta) || !Double.isFinite(pitchDelta)) return;
            move = null;
            placementPointer.resume();
            if (yawDelta != 0 || pitchDelta != 0) HologramDockActions.interacted();
            yaw += yawDelta;
            pitch = Math.max(MIN_PITCH, Math.min(MAX_PITCH, pitch + pitchDelta));
        }

        @Override
        public void zoom(double factor) {
            move = null;
            framedBounds = null;
            placementPointer.resume();
            if (factor != 1) HologramDockActions.interacted();
            zoom.multiply(factor, 0);
            zoom.advance(1, 0);
        }

        @Override
        public void zoomAt(double factor, CameraFrame frame, int pixelX, int pixelY) {
            if (!Double.isFinite(factor) || factor <= 0) return;
            framedBounds = null;
            placementPointer.resume();
            double initial = frame.scaledWidth() / (2 * frame.projection()
                .halfWidth());
            double base = wheelMove && move != null ? move.targetScale() : initial;
            double target = Math.max(MIN_SCALE, Math.min(MAX_SCALE, base * factor));
            if (target != base) HologramDockActions.interacted();
            move = OrthographicMove.zoom(
                frame.basis(),
                frame.projection(),
                2 * (pixelX + .5) / frame.displayWidth() - 1,
                2 * (pixelY + .5) / frame.displayHeight() - 1,
                initial,
                target,
                System.nanoTime(),
                140_000_000L);
            wheelMove = true;
        }

        @Override
        public void resetView() {
            resetCamera();
        }

        @Override
        public void requestSlice(HeightSlice requested) {
            if (requested == null || requested.automatic()) return;
            if (requested.enabled()) lastSlice = requested;
            if (slice.equals(requested)) return;
            placementPointer.resume();
            HologramDockActions.interacted();
            publishSlice(requested);
        }
    };

    private HologramIsometricCamera() {}

    private static KeyBinding binding(String name, int key) {
        return new KeyBinding("gtmb.hologram.camera." + name, key, "gtmb.hologram.camera.category");
    }

    boolean toggleKey(int key) {
        return key > 0 && key == toggle.getKeyCode();
    }

    boolean fieldKey(int key) {
        return toggleKey(key) && HologramKeyBindings.modifiers() == 2;
    }

    void install() {
        ClientRegistry.registerKeyBinding(toggle);
    }

    boolean active() {
        return lease != null && lease.active();
    }

    boolean blocksVanillaTarget() {
        // The render candidate has already been retired by the time Forge draws the HUD.
        return !active()
            && (transitioning() || WorldCameraHooks.orthographicActive() || WorldCameraHooks.frame() != null);
    }

    boolean blocksWorldInput() {
        return active() ? pickFrame() == null : blocksVanillaTarget();
    }

    void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        boolean context = HologramClient.cameraContext() || keepsGui(mc.currentScreen);
        boolean focused = HologramClient.worldInputFocused();
        if (mc.gameSettings.hideGUI) HologramAdjust.INSTANCE.finish();
        else if (!focused) HologramAdjust.INSTANCE.cancel();
        if (placementPointer.held() && (!focused || !HologramClient.cameraPositioning())) placementPointer.resume();
        boolean contextChanged = inputWorld != mc.theWorld || previousContext != context || previousFocus != focused;
        inputWorld = mc.theWorld;
        previousContext = context;
        previousFocus = focused;
        boolean toggleDown = Keyboard.isCreated() && GameSettings.isKeyDown(toggle);
        boolean escapeDown = Keyboard.isCreated() && Keyboard.isKeyDown(Keyboard.KEY_ESCAPE);
        boolean togglePressed = focused && toggleDown
            && HologramKeyBindings.modifiers() == 0
            && !toggleKeyDown
            && !contextChanged;
        // The exclusive keyboard may consume both edges before the next client tick.
        boolean rawExit = (queuedToggle || queuedField) && focused && active() && !transitioning();
        boolean toField = rawExit && queuedField;
        queuedToggle = queuedField = false;
        boolean escapePressed = focused && escapeDown && !escapeKeyDown && !contextChanged;
        toggleKeyDown = toggleDown;
        escapeKeyDown = escapeDown;
        if (active() && (mc.theWorld != world || mc.thePlayer == null
            || mc.thePlayer.isDead
            || mc.currentScreen != null && !keepsGui(mc.currentScreen) && !WorldCameraHooks.isAutomaticPauseScreen()
            || !context)) close();
        else if (active() && escapePressed) escapeFromKey();
        else if (active() && (togglePressed || rawExit)) {
            if (toField) HologramFieldScreen.returnAfterIso(mc);
            closeFromKey();
        } else if (context && togglePressed && mc.thePlayer != null && !mc.thePlayer.isDead) openFromKey();
        if (active() && focused && !transitioning()) {
            CameraFrame frame = WorldCameraHooks.frame(OWNER, world);
            if (frame == null || !frame.requestedSlice()
                .equals(slice)) return;
            if (!frame.sliceSupported()) {
                if (slice.enabled()) {
                    unavailable(frame);
                    publishSlice(HeightSlice.disabled());
                }
            } else if (frame.displayedRevision() != lastDisplayed) {
                // Preserve the last placement when the aperture changes under a stationary cursor.
                if (lastDisplayed >= 0 && HologramClient.cameraPositioning() && Mouse.isCreated())
                    placementPointer.hold(Mouse.getX(), Mouse.getY(), HologramClient.cameraPlaneY());
                lastDisplayed = frame.displayedRevision();
            }
        }
    }

    boolean automaticSlice() {
        return !slice.enabled() && automatic != Automatic.OFF;
    }

    static Automatic nextAutomatic(Automatic mode) {
        return switch (mode) {
            case TERRAIN_AND_ROOFS -> Automatic.TERRAIN;
            case TERRAIN -> Automatic.OFF;
            case OFF -> Automatic.TERRAIN_AND_ROOFS;
        };
    }

    void applyVisibility(Automatic mode, boolean manual) {
        automatic = mode;
        if (manual != slice.enabled()) toggleSlice();
        publishSlice(slice);
    }

    void resumeAutomatic() {
        if (automatic == Automatic.OFF) {
            automatic = Automatic.TERRAIN_AND_ROOFS;
            if (active()) HologramEditorPreferences.get(Minecraft.getMinecraft().mcDataDir)
                .automatic(automatic);
        }
        publishSlice(HeightSlice.disabled());
    }

    @Override
    public boolean holdCutaway() {
        return move != null || HologramClient.altHeld() || Minecraft.getMinecraft().currentScreen != null;
    }

    @Override
    public Cutaway.Focus cutawayFocus() {
        return HologramWorldTools.workFocus();
    }

    private static void unavailable(CameraFrame frame) {
        String reason = frame.sliceUnavailableReason();
        String message = reason.contains("Iris")
            ? HologramClient.text("camera.sliceShaders", "Turn off the Iris shader pack to use X-ray")
            : reason.contains("SDL") ? HologramClient.text("camera.sliceSdl", "X-ray is unavailable with SDL GPU")
                : HologramClient.text("camera.sliceRenderer", "X-ray is unavailable. Check the Angelica renderer");
        HologramClient.localPlacementNotice(message);
    }

    private void publishSlice(HeightSlice requested) {
        if (slice.equals(requested) && settings.automatic() == automatic) return;
        slice = requested;
        settings = settingsFor(slice, WorldCameras.GuiPolicy.RELEASE);
        modalSettings = settingsFor(slice, WorldCameras.GuiPolicy.KEEP);
    }

    void toggleSlice() {
        if (slice.enabled()) {
            controls.requestSlice(HeightSlice.disabled());
            return;
        }
        CameraFrame frame = active() ? WorldCameraHooks.frame(OWNER, world) : null;
        if (frame != null && !frame.sliceSupported()) {
            unavailable(frame);
            return;
        }
        controls.requestSlice(
            lastSlice == null ? HeightSlice.below(Math.max(1, Math.min(256, (int) Math.floor(y) + 1)), 1)
                .withFeatheredCaps(true)
                .withLightCompensation(true) : lastSlice);
    }

    String toggleLabel() {
        return GameSettings.getKeyDisplayString(toggle.getKeyCode());
    }

    void openFromKey() {
        if (active() || transitioning()) return;
        open();
        if (lease == null) return;
        HologramDockActions.interacted();
        // Keep the target seen before entry. The new ray may otherwise land on the roof we need to cut.
        int[] shown = HologramDockActions.anchor(HologramDockActions.Context.MOVING);
        if (shown != null && Mouse.isCreated()) holdPlacement(shown);
        if (HologramAnimationConfig.isometricEntry()) WorldCameraHooks.enterFromKey(lease);
    }

    void open() {
        Minecraft mc = Minecraft.getMinecraft();
        resetCamera();
        yaw = entryYaw(mc.thePlayer.rotationYaw);
        HologramClient.resetCameraOffset();
        displaced = false;
        world = mc.theWorld;
        lease = WorldCameras.tryAcquire(OWNER, world, 30, this, () -> {
            lease = null;
            world = null;
            clearTrace();
            HologramClient.resetCameraOffset();
            displaced = !closing;
        });
        if (lease != null) {
            automatic = HologramEditorPreferences.get(mc.mcDataDir)
                .automatic();
            publishSlice(HeightSlice.disabled());
            entryBounds = HologramIsoSite.get() == null ? HologramClient.lockedProjectionBounds()
                : HologramClient.focusBounds();
        } else {
            world = null;
            displaced = true;
            HologramClient.localPlacementNotice(
                HologramClient.text("camera.busy", "Another camera is active; try again after it closes"));
        }
    }

    void close() {
        close(false);
    }

    // Core raw input and Forge GUI/key hooks can both report one physical Escape.
    private boolean queuedToggle, queuedField;
    private long consumedEscapeNanos = Long.MIN_VALUE;

    void escapeFromKey() {
        long event = Keyboard.isCreated() ? Keyboard.getEventNanoseconds() : 0L;
        if (event > 0 && escapeKeyDown && event == consumedEscapeNanos) return;
        escapeKeyDown = true;
        consumedEscapeNanos = event;
        if (HologramChoicePanel.INSTANCE.key((char) 0, Keyboard.KEY_ESCAPE)) return;
        if (HologramHatchTrayModel.WORLD.armed()) {
            HologramHatchTrayModel.WORLD.cancel();
            return;
        }
        if (HologramIsoStructure.INSTANCE.escape()) return;
        if (HologramAdjust.INSTANCE.escape()) return;
        if (!HologramFieldScreen.retainsSite() && HologramIsoSite.dismiss()) return;
        closeFromKey();
    }

    void closeFromKey() {
        HologramFieldScreen.backFromCamera();
        close(HologramAnimationConfig.isometricEntry());
    }

    private void close(boolean animate) {
        closing = true;
        try {
            if (lease != null) {
                if (animate) WorldCameraHooks.exitFromKey(lease);
                else lease.close();
            }
        } finally {
            lease = null;
            world = null;
            clearTrace();
            HologramClient.resetCameraOffset();
            closing = false;
            displaced = false;
        }
    }

    private void clearTrace() {
        HologramProjectionLayers.WORLD.bind(null, 0, 0);
        lastDisplayed = -1;
        automatic = Automatic.OFF;
        publishSlice(HeightSlice.disabled());
        lastSlice = null;
        HologramDock.INSTANCE.close();
        queuedToggle = queuedField = false;
        planeHit = null;
        move = null;
        heading.reset();
        entryBounds = framedBounds = null;
        tracedFrame = null;
        tracedTick = Long.MIN_VALUE;
        hit = null;
        traceAvailable = false;
        placementPointer.clear();
    }

    /** Passive preview follows the displayed target; a captured camera drag preserves its last position. */
    HologramWorldTarget.Target placementTarget(boolean floating, int distance, int[] feet) {
        Minecraft mc = Minecraft.getMinecraft();
        boolean overPanel = HologramDock.INSTANCE.overPointer() || mc.currentScreen instanceof HologramSettingsScreen;
        boolean holding = placementPointer.held()
            && placementPointer.holding(Mouse.getX(), Mouse.getY(), HologramClient.cameraPlaneY(), floating);
        int[] at = placementPointer.preview(
            holding || overPanel || WorldCameraHooks.pointerCaptured(),
            () -> target(floating, true, distance, feet).anchor);
        // Never raycast through a control. A height change moves only the frozen anchor's Y.
        int plane = HologramClient.cameraPlaneY();
        if (overPanel && at != null && plane >= 0 && at[1] != plane) {
            at[1] = plane;
            int[] adjusted = at;
            placementPointer.preview(false, () -> adjusted);
        }
        CameraFrame frame = holding || overPanel ? navigationFrame() : null;
        if (at == null || mc.theWorld == null
            || at[1] < 0
            || at[1] >= mc.theWorld.getHeight()
            || !mc.theWorld.blockExists(at[0], at[1], at[2])
            || (holding || overPanel) && !(mc.currentScreen instanceof HologramSettingsScreen)
                && (frame == null || !frame.displayedSlice()
                    .containsBlockY(at[1])))
            return new HologramWorldTarget.Target(null, false);
        return new HologramWorldTarget.Target(at.clone(), false);
    }

    private void resetCamera() {
        framedBounds = null;
        placementPointer.clear();
        move = null;
        heading.reset();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null) {
            x = mc.thePlayer.posX;
            // Match 1.7.10 EntityRenderer.orientCamera. The local player's posY already includes yOffset.
            y = mc.thePlayer.posY - (mc.thePlayer.yOffset - 1.62F);
            z = mc.thePlayer.posZ;
        }
        yaw = DEFAULT_YAW;
        pitch = DEFAULT_PITCH;
        zoom.snap(DEFAULT_SCALE);
    }

    String planeLabel() {
        return GameSettings.getKeyDisplayString(Keyboard.KEY_G);
    }

    double nudgeYaw(CameraFrame frame) {
        return heading.update(HologramPlacementPointer.nudgeYaw(frame.pose()));
    }

    void focusTarget() {
        CameraFrame frame = pickFrame();
        if (frame == null) return;
        double[] b = HologramClient.focusBounds();
        framedBounds = b;
        framingLimit = 32;
        if (b != null && HologramClient.cameraPositioning())
            placementPointer.hold(Mouse.getX(), Mouse.getY(), HologramClient.cameraPlaneY());
        var player = Minecraft.getMinecraft().thePlayer;
        CameraPose to = b == null
            ? new CameraPose(player.posX, player.posY - (player.yOffset - 1.62F), player.posZ, yaw, pitch)
            : new CameraPose((b[0] + b[3]) * .5, (b[1] + b[4]) * .5, (b[2] + b[5]) * .5, yaw, pitch);
        reframe(
            frame,
            to,
            b == null ? DEFAULT_SCALE : fitScale(to, b, frame.scaledWidth(), frame.scaledHeight(), framingLimit));
    }

    void standardView() {
        preset(nearestYaw(yaw), DEFAULT_PITCH);
    }

    void overheadView() {
        preset(90 * Math.floor((yaw + 45) / 90), MAX_PITCH);
    }

    private void preset(double nextYaw, double nextPitch) {
        CameraFrame frame = pickFrame();
        if (frame == null) return;
        // A manual pan or wheel command owns the composition. Only refit the same explicitly framed subject.
        double[] b = framedBounds;
        if (b != null && java.util.Arrays.equals(b, HologramClient.focusBounds())) {
            CameraPose to = new CameraPose(
                (b[0] + b[3]) * .5,
                (b[1] + b[4]) * .5,
                (b[2] + b[5]) * .5,
                nextYaw,
                nextPitch);
            reframe(frame, to, fitScale(to, b, frame.scaledWidth(), frame.scaledHeight(), framingLimit));
        } else {
            framedBounds = null;
            reframe(frame, new CameraPose(x, y, z, nextYaw, nextPitch), zoom.actual());
        }
    }

    private void reframe(CameraFrame frame, CameraPose to, double scale) {
        wheelMove = false;
        move = OrthographicMove.frame(frame.pose(), zoom.actual(), to, scale, System.nanoTime(), 220_000_000L);
    }

    boolean transitioning() {
        return WorldCameraHooks.transitioning(OWNER);
    }

    @Override
    public com.miaokatze.miaokatzecore.client.camera.CameraOverlay overlay() {
        return HologramDock.INSTANCE;
    }

    boolean sliceEnabled() {
        return slice.enabled();
    }

    void holdPlacement(int[] anchor) {
        placementPointer.preview(false, () -> anchor);
        placementPointer.hold(Mouse.getX(), Mouse.getY(), HologramClient.cameraPlaneY());
    }

    boolean siteCellClick() {
        var site = HologramIsoSite.get();
        var frame = pickFrame();
        if (site == null || frame == null || !site.editable()) return false;
        int px = clickPosition ? clickPixelX : Mouse.getX(), py = clickPosition ? clickPixelY : Mouse.getY();
        int sx = (int) ((px + .5) * frame.scaledWidth() / frame.displayWidth());
        int sy = (int) ((frame.displayHeight() - py - .5) * frame.scaledHeight() / frame.displayHeight());
        var pick = HologramWorldTools.hit(frame, sx, sy, site);
        if (pick == null) return false;
        int rank = new HologramRenderGeometry(site.displayed()).ordinalAt(pick.x, pick.y, pick.z);
        if (rank < 0) return false;
        site.editor.action(HologramDockFace.Action.SITE_HATCH);
        site.editor.pickRank(rank, sx, sy, frame.transformRevision());
        site.editor.release(sx, sy, 0);
        return true;
    }

    boolean projectionClick() {
        return HologramProjectionInput
            .isoPress(clickPosition ? clickPixelX : Mouse.getX(), clickPosition ? clickPixelY : Mouse.getY());
    }

    CameraFrame pickFrame() {
        return WorldCameraHooks.pointerCaptured() ? null : navigationFrame();
    }

    CameraFrame navigationFrame() {
        Minecraft mc = Minecraft.getMinecraft();
        if (!active() || transitioning() || !Mouse.isCreated() || mc.currentScreen != null || !mc.inGameHasFocus)
            return null;
        CameraFrame frame = WorldCameraHooks.frame(OWNER, mc.theWorld);
        return frame != null && frame.pickReady()
            && frame.requestedSlice()
                .equals(slice) ? frame : null;
    }

    HologramWorldTarget.Target target(boolean floating, boolean adjacent, int distance, int[] feet) {
        Minecraft mc = Minecraft.getMinecraft();
        CameraFrame frame = pickFrame();
        if (frame == null) return new HologramWorldTarget.Target(null, false);
        if (HologramDock.INSTANCE.overPointer()) return new HologramWorldTarget.Target(null, false);
        int pixelX = clickPosition ? clickPixelX : Mouse.getX(), pixelY = clickPosition ? clickPixelY : Mouse.getY();
        RayInterval interval = WorldCameraHooks.pixelRayInterval(OWNER, mc.theWorld, pixelX, pixelY);
        if (interval == null) return new HologramWorldTarget.Target(null, false);
        CameraRay ray = interval.ray();
        long tick = mc.theWorld.getTotalWorldTime();
        int workY = HologramClient.cameraPlaneY();
        if (workY != tracedPlane || !sameFrame(frame, tracedFrame)
            || pixelX != tracedPixelX
            || pixelY != tracedPixelY
            || tick != tracedTick) {
            tracedFrame = frame;
            tracedPixelX = pixelX;
            tracedPixelY = pixelY;
            tracedTick = tick;
            hit = null;
            tracedPlane = workY;
            planeHit = workY < 0 ? null
                : HologramWorldTarget.horizontal(
                    interval,
                    frame.displayedSlice(),
                    workY,
                    mc.theWorld.getHeight(),
                    mc.theWorld::blockExists);
            traceAvailable = workY < 0 && trace(interval, frame.displayedSlice(), pixelX, pixelY);
        }
        if (planeHit != null)
            return new HologramWorldTarget.Target(planeHit.anchor == null ? null : planeHit.anchor.clone(), false);
        if (!traceAvailable || hit == null) return new HologramWorldTarget.Target(null, false);
        HologramWorldTarget.Target target = HologramWorldTarget.orthographic(
            hit,
            floating,
            adjacent,
            distance,
            feet,
            mc.thePlayer.boundingBox.minY + mc.thePlayer.getEyeHeight(),
            ray);
        int[] at = target.anchor;
        if (floating && distance != 0 && at != null) {
            double base = HologramWorldTarget.hitDistance(ray, hit);
            // Alt may ignore solid blocks, but it cannot jump an unloaded gap on its way to the floating point.
            double targetDistance = base - distance;
            if (targetDistance < interval.minDistance() || targetDistance > interval.maxDistance())
                return new HologramWorldTarget.Target(null, false);
            if (!VoxelRay.trace(
                ray,
                Math.min(base, targetDistance),
                Math.max(base, targetDistance),
                mc.theWorld::blockExists,
                (bx, by, bz, from, to) -> null).available) return new HologramWorldTarget.Target(null, false);
        }
        if (at != null && at[1] >= 0
            && at[1] < mc.theWorld.getHeight()
            && frame.displayedSlice()
                .containsBlockY(at[1])
            && mc.theWorld.blockExists(at[0], at[1], at[2])) return target;
        return new HologramWorldTarget.Target(null, false);
    }

    private static boolean sameFrame(CameraFrame a, CameraFrame b) {
        return b != null && a.ownerEpoch() == b.ownerEpoch()
            && a.transformRevision() == b.transformRevision()
            && a.sliceRevision() == b.sliceRevision()
            && a.geometryRevision() == b.geometryRevision();
    }

    /** Skip near-plane void, then trace only the first continuous loaded region of the displayed ray. */
    private boolean trace(RayInterval interval, HeightSlice displayedSlice, int pixelX, int pixelY) {
        net.minecraft.world.World level = Minecraft.getMinecraft().theWorld;
        var result = CameraBlockPick.trace(level, interval, displayedSlice, pixelX, pixelY);
        hit = result == null ? null : result.hit;
        return result != null && result.available;
    }

    boolean visibleSiteCell(CameraFrame frame, RayInterval interval, HologramAdjustPick.Pick pick, int x, int y) {
        if (frame == null || interval == null || pick == null || !sameFrame(frame, navigationFrame())) return false;
        int pixelX = (int) Math.floor((x + .5) * frame.displayWidth() / frame.scaledWidth());
        int pixelY = frame.displayHeight() - 1
            - (int) Math.floor((y + .5) * frame.displayHeight() / frame.scaledHeight());
        return visibleSiteCell(interval, pick, frame.displayedSlice(), pixelX, pixelY);
    }

    boolean visibleSiteCell(RayInterval interval, HologramAdjustPick.Pick pick, HeightSlice slice, int pixelX,
        int pixelY) {
        double end = Math.min(interval.maxDistance(), pick.distance + .002);
        if (end <= interval.minDistance()) return false;
        RayInterval foreground = new RayInterval(interval.ray(), interval.minDistance(), end);
        // A projection above a manual ceiling has no visible terrain in front of it.
        if (foreground.clip(slice) == null) return true;
        var previous = hit;
        try {
            boolean visible = trace(foreground, slice, pixelX, pixelY);
            return visible && (hit == null || hit.blockX == pick.x && hit.blockY == pick.y && hit.blockZ == pick.z);
        } finally {
            hit = previous;
        }
    }

    MovingObjectPosition hit() {
        Minecraft mc = Minecraft.getMinecraft();
        if (HologramDock.INSTANCE.overPointer() || HologramClient.cameraPlaneY() >= 0 || pickFrame() == null)
            return null;
        target(false, false, 0, new int[] { 0, 0, 0 });
        return traceAvailable && mc.theWorld == world
            && hit != null
            && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK ? hit : null;
    }

    void guide(List<String> lines) {
        if (!HologramClient.cameraContext()) return;
        String key = toggleLabel();
        if (active()) {
            lines.add(
                String.format(
                    HologramClient.text(
                        "camera.on",
                        "%s / Esc: normal view | Middle drag: pan | Right drag: rotate | Wheel: zoom | X: X-ray"),
                    key));
            return;
        }
        if (!HologramClient.isoKeyBound(key)) return;
        lines.add(
            String.format(
                HologramClient.text(
                    displaced ? "camera.displaced" : "camera.off",
                    "%1$s: isometric view · Shift+%1$s: action panel"),
                key));
    }

    @Override
    public WorldCameras.View sample(float partialTicks, int scaledWidth, int scaledHeight) {
        if (entryBounds != null) {
            double[] b = entryBounds;
            framedBounds = b;
            framingLimit = DEFAULT_SCALE;
            entryBounds = null;
            x = (b[0] + b[3]) * .5;
            y = (b[1] + b[4]) * .5;
            z = (b[2] + b[5]) * .5;
            zoom.snap(entryScale(new CameraPose(x, y, z, yaw, pitch), b, scaledWidth, scaledHeight));
        }
        if (move != null) {
            long now = System.nanoTime();
            CameraPose pose = move.pose(now);
            x = pose.anchorX();
            y = pose.anchorY();
            z = pose.anchorZ();
            yaw = pose.yawDegrees();
            pitch = pose.pitchDegrees();
            zoom.snap(move.scale(now));
            if (move.complete(now)) move = null;
        }
        CameraPose target = new CameraPose(x, y, z, yaw, pitch);
        OrthographicProjection projection = OrthographicProjection
            .scaled(scaledWidth, scaledHeight, zoom.actual(), 256);
        return new WorldCameras.View(target, projection, true);
    }

    private static double entryYaw(float playerYaw) {
        return nearestYaw(playerYaw + 180.0);
    }

    static CameraPose entryPose(float playerYaw, double[] b) {
        return new CameraPose(
            (b[0] + b[3]) * .5,
            (b[1] + b[4]) * .5,
            (b[2] + b[5]) * .5,
            entryYaw(playerYaw),
            DEFAULT_PITCH);
    }

    static double nearestYaw(double degrees) {
        return 90 * Math.floor(degrees / 90) + 45;
    }

    static double entryScale(CameraPose pose, double[] b, int width, int height) {
        return fitScale(pose, b, width, height, DEFAULT_SCALE);
    }

    static double fitScale(CameraPose pose, double[] b, int width, int height, double limit) {
        CameraBasis basis = new CameraBasis(pose);
        double dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
        double w = Math.abs(basis.rightX()) * dx + Math.abs(basis.rightZ()) * dz;
        double h = Math.abs(basis.upX()) * dx + Math.abs(basis.upY()) * dy + Math.abs(basis.upZ()) * dz;
        // Keep room for the top guide and hotbar. Never magnify a small machine on entry.
        return Math.max(MIN_SCALE, Math.min(limit, Math.min(.82 * width / w, .60 * height / h)));
    }

    @Override
    public CameraSettings settings() {
        if (active() && keepsGui(Minecraft.getMinecraft().currentScreen)) return modalSettings;
        return settings;
    }

    boolean keepsGui(GuiScreen screen) {
        return screen instanceof HologramSettingsScreen || screen instanceof HologramIsoMaterialReviewScreen
            || screen instanceof HologramLibraryMaterialReviewScreen
            || screen instanceof HologramConflictDialog
            || screen instanceof HologramQuickControllerScreen
            || screen instanceof HologramPlacementLoadingScreen
            || screen instanceof HologramScreen
            || HologramCutClient.INSTANCE.keepsCamera(screen);
    }

    @Override
    public CameraControls controls() {
        return controls;
    }

    @Override
    public void rotationClick(int button, int displayX, int displayY) {
        clickPosition = true;
        clickPixelX = displayX;
        clickPixelY = displayY;
        try {
            HologramClient.cameraRotationClick(button);
        } finally {
            clickPosition = false;
        }
    }

    @Override
    public boolean allowKey(int keyCode) {
        // Blueprint commands poll physical state; forwarding a matching KeyBinding would also activate other mods.
        return false;
    }

    @Override
    public boolean allowRawKey(int keyCode) {
        if (!active() || !HologramClient.worldInputFocused()
            || !Keyboard.isCreated()
            || !Keyboard.getEventKeyState()
            || Keyboard.isRepeatEvent()) return false;
        if (keyCode == Keyboard.KEY_ESCAPE) {
            escapeFromKey();
            return false;
        }
        if (HologramChoicePanel.INSTANCE.key(Keyboard.getEventCharacter(), keyCode)) return false;
        if (transitioning()) return false;
        int modifiers = HologramKeyBindings.modifiers();
        if (fieldKey(keyCode)) queuedField = true;
        else if (toggleKey(keyCode) && modifiers == 0) queuedToggle = true;
        else if (!WorldCameraHooks.pointerCaptured() && !HologramWorldTools.key(keyCode)
            && !HologramAdjust.INSTANCE.key(keyCode)
            && keyCode != toggle.getKeyCode()) {
                // Handle press edges here only. A tap can start and end between two client ticks.
                if (keyCode == Keyboard.KEY_X && modifiers == 2) {
                    if (!automaticSlice()) resumeAutomatic();
                    HologramClient
                        .localPlacementNotice(HologramClient.text("camera.sliceAuto", "Automatic X-ray enabled"));
                } else if (modifiers == 0) {
                    if (keyCode == Keyboard.KEY_X) toggleSlice();
                    else if (keyCode == Keyboard.KEY_F) focusTarget();
                    else if (keyCode == Keyboard.KEY_G) HologramClient.toggleCameraPlane();
                    else if (keyCode == Keyboard.KEY_HOME) standardView();
                    else if (keyCode == Keyboard.KEY_END) overheadView();
                }
            }
        return false;
    }

    private CameraSettings settingsFor(HeightSlice slice, WorldCameras.GuiPolicy guiPolicy) {
        return CameraSettings.builder()
            .render(RENDER)
            .input(INPUT)
            .hud(HUD)
            .navigation(NAVIGATION)
            .guiPolicy(guiPolicy)
            .automatic(automatic)
            .slice(slice)
            .build();
    }

    @Override
    public WorldCameras.GuiPolicy guiPolicy() {
        return active() && keepsGui(Minecraft.getMinecraft().currentScreen) ? WorldCameras.GuiPolicy.KEEP
            : WorldCameras.GuiPolicy.RELEASE;
    }
}
