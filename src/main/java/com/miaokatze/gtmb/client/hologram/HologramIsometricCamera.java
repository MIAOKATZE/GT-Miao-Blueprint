// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.miaokatze.gtmb.hologram.HologramAnimationConfig;
import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.api.camera.ZoomMotion;
import com.miaokatze.miaokatzecore.client.camera.CameraControl;
import com.miaokatze.miaokatzecore.client.camera.CameraControls;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraSettings;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.WorldCameras;

import cpw.mods.fml.client.registry.ClientRegistry;

/** Blueprint display policy only; Core owns projection, camera hooks and input restoration. */
final class HologramIsometricCamera implements WorldCameras.Source {

    private static final String OWNER = "gtmb:blueprint";
    private static final double DEFAULT_YAW = 45, DEFAULT_PITCH = 35.264389682754654;
    // GTSWN engineering uses 16 * ZoomMotion(.025..8): the same .4..128 pixels per world block.
    private static final double DEFAULT_SCALE = 12, MIN_SCALE = .4, MAX_SCALE = 128;
    private static final double MIN_PITCH = 15, MAX_PITCH = 85;
    private static final CameraSettings.Render RENDER = render(true);
    private static final CameraSettings.Render EYE = render(false);

    private static CameraSettings.Render render(boolean body) {
        return CameraSettings.Render.builder()
            .renderPlayerBody(body)
            .hideHand(true)
            .disableFog(true)
            .disableCull(true)
            .disableVanillaFrustum(true)
            .build();
    }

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
            .wheelZoomLimit(1.5)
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
    private HeightSlice slice = HeightSlice.disabled();
    private HeightSlice lastSlice;
    private CameraSettings settings = settingsFor(slice, RENDER, WorldCameras.GuiPolicy.RELEASE);
    private CameraSettings eyeSettings = settingsFor(slice, EYE, WorldCameras.GuiPolicy.RELEASE);
    private HologramCameraRise rise;
    private double[] entryBounds;
    private CameraSettings modalSettings = settingsFor(slice, RENDER, WorldCameras.GuiPolicy.KEEP);
    private boolean closing, displaced, sliceKeyDown, toggleKeyDown, escapeKeyDown, previousContext, previousFocus;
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
            return !entering() && (!HologramClient.controlHeld()
                || control != CameraControl.PAN && control != CameraControl.YAW && control != CameraControl.PITCH);
        }

        @Override
        public void panWorld(double dx, double dy, double dz) {
            if (HologramClient.controlHeld()) return;
            if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) return;
            x += dx;
            y += dy;
            z += dz;
        }

        @Override
        public void rotate(double yawDelta, double pitchDelta) {
            if (HologramClient.controlHeld()) return;
            if (!Double.isFinite(yawDelta) || !Double.isFinite(pitchDelta)) return;
            yaw += yawDelta;
            pitch = Math.max(MIN_PITCH, Math.min(MAX_PITCH, pitch + pitchDelta));
        }

        @Override
        public void zoom(double factor) {
            zoom.multiply(factor, 0);
            zoom.advance(1, 0);
        }

        @Override
        public void resetView() {
            resetCamera();
        }

        @Override
        public void requestSlice(HeightSlice requested) {
            if (requested == null || slice.equals(requested)) return;
            slice = requested;
            if (slice.enabled()) lastSlice = slice;
            settings = settingsFor(slice, RENDER, WorldCameras.GuiPolicy.RELEASE);
            eyeSettings = settingsFor(slice, EYE, WorldCameras.GuiPolicy.RELEASE);
            modalSettings = settingsFor(slice, RENDER, WorldCameras.GuiPolicy.KEEP);
        }
    };

    private HologramIsometricCamera() {}

    private static KeyBinding binding(String name, int key) {
        return new KeyBinding("gtmb.hologram.camera." + name, key, "gtmb.hologram.camera.category");
    }

    void install() {
        ClientRegistry.registerKeyBinding(toggle);
    }

    boolean active() {
        return lease != null && lease.active();
    }

    boolean blocksVanillaTarget() {
        return !active() && WorldCameraHooks.orthographicActive();
    }

    boolean blocksWorldInput() {
        return active() ? pickFrame() == null : blocksVanillaTarget();
    }

    void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        boolean context = HologramClient.cameraContext() || keepsGui(mc.currentScreen);
        boolean focused = HologramClient.worldInputFocused();
        boolean contextChanged = inputWorld != mc.theWorld || previousContext != context || previousFocus != focused;
        inputWorld = mc.theWorld;
        previousContext = context;
        previousFocus = focused;
        boolean toggleDown = Keyboard.isCreated() && GameSettings.isKeyDown(toggle);
        boolean escapeDown = Keyboard.isCreated() && Keyboard.isKeyDown(Keyboard.KEY_ESCAPE);
        boolean togglePressed = focused && toggleDown && !toggleKeyDown && !contextChanged;
        boolean escapePressed = focused && escapeDown && !escapeKeyDown && !contextChanged;
        toggleKeyDown = toggleDown;
        escapeKeyDown = escapeDown;
        if (active() && (mc.theWorld != world || mc.thePlayer == null
            || mc.thePlayer.isDead
            || mc.currentScreen != null && !keepsGui(mc.currentScreen) && !WorldCameraHooks.isAutomaticPauseScreen()
            || !context)) close();
        if (active() && escapePressed) close();
        else if (context && togglePressed && HologramClient.cameraToggleRequested()) {
            if (active()) close();
            else if (mc.thePlayer != null && !mc.thePlayer.isDead) open();
        }
        boolean pressed = Keyboard.isCreated() && Keyboard.isKeyDown(Keyboard.KEY_X);
        if (focused && !contextChanged && active() && !entering() && pressed && !sliceKeyDown) toggleSlice();
        sliceKeyDown = pressed;
    }

    void toggleSlice() {
        if (slice.enabled()) controls.requestSlice(HeightSlice.disabled());
        else controls.requestSlice(
            lastSlice == null ? HeightSlice.below(Math.max(1, Math.min(256, (int) Math.floor(y) + 1)), 1)
                .withFeatheredCaps(true)
                .withLightCompensation(true) : lastSlice);
    }

    String toggleLabel() {
        return GameSettings.getKeyDisplayString(toggle.getKeyCode());
    }

    void open() {
        Minecraft mc = Minecraft.getMinecraft();
        resetCamera();
        yaw = HologramCameraRise.nearestYaw(mc.thePlayer.rotationYaw + 180.0);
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
        if (lease != null) entryBounds = HologramClient.lockedProjectionBounds();
        if (lease != null && HologramAnimationConfig.isometricEntry()
            && mc.renderViewEntity == mc.thePlayer
            && mc.gameSettings.thirdPersonView == 0) {
            rise = new HologramCameraRise(
                new CameraPose(x, y, z, mc.thePlayer.rotationYaw + 180.0, mc.thePlayer.rotationPitch),
                mc.gameSettings.fovSetting);
        }
        if (lease == null) {
            world = null;
            displaced = true;
            HologramClient.localPlacementNotice(
                HologramClient.text("camera.busy", "Another camera is active; try again after it closes"));
        }
    }

    void close() {
        closing = true;
        try {
            if (lease != null) lease.close();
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
        rise = null;
        entryBounds = null;
        tracedFrame = null;
        tracedTick = Long.MIN_VALUE;
        hit = null;
        traceAvailable = false;
        placementPointer.clear();
    }

    /** Passive preview follows the displayed target; a captured camera drag preserves its last position. */
    HologramWorldTarget.Target placementTarget(boolean floating, int distance, int[] feet) {
        Minecraft mc = Minecraft.getMinecraft();
        int[] at = placementPointer
            .preview(WorldCameraHooks.pointerCaptured(), () -> target(floating, true, distance, feet).anchor);
        if (at == null || mc.theWorld == null
            || at[1] < 0
            || at[1] >= mc.theWorld.getHeight()
            || !mc.theWorld.blockExists(at[0], at[1], at[2])) return new HologramWorldTarget.Target(null, false);
        return new HologramWorldTarget.Target(at.clone(), false);
    }

    private void resetCamera() {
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

    boolean entering() {
        return rise != null;
    }

    CameraFrame pickFrame() {
        Minecraft mc = Minecraft.getMinecraft();
        if (!active() || entering()
            || !Mouse.isCreated()
            || mc.currentScreen != null
            || !mc.inGameHasFocus
            || WorldCameraHooks.pointerCaptured()) return null;
        CameraFrame frame = WorldCameraHooks.frame(OWNER, mc.theWorld);
        return frame != null && frame.pickReady()
            && frame.requestedSlice()
                .equals(slice) ? frame : null;
    }

    HologramWorldTarget.Target target(boolean floating, boolean adjacent, int distance, int[] feet) {
        Minecraft mc = Minecraft.getMinecraft();
        CameraFrame frame = pickFrame();
        if (frame == null) return new HologramWorldTarget.Target(null, false);
        int pixelX = clickPosition ? clickPixelX : Mouse.getX(), pixelY = clickPosition ? clickPixelY : Mouse.getY();
        RayInterval interval = WorldCameraHooks.pixelRayInterval(OWNER, mc.theWorld, pixelX, pixelY);
        if (interval == null) return new HologramWorldTarget.Target(null, false);
        CameraRay ray = interval.ray();
        long tick = mc.theWorld.getTotalWorldTime();
        if (!sameFrame(frame, tracedFrame) || pixelX != tracedPixelX || pixelY != tracedPixelY || tick != tracedTick) {
            tracedFrame = frame;
            tracedPixelX = pixelX;
            tracedPixelY = pixelY;
            tracedTick = tick;
            hit = null;
            traceAvailable = trace(interval, frame.displayedSlice(), pixelX, pixelY);
        }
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
            if (!HologramLoadedRayTrace.trace(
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
        interval = interval.clip(HeightSlice.between(0, level.getHeight(), 0));
        if (interval == null) return false;
        CameraRay ray = interval.ray();
        HologramLoadedRayTrace.Result<MovingObjectPosition> result = HologramLoadedRayTrace
            .trace(ray, interval.minDistance(), interval.maxDistance(), level::blockExists, (bx, by, bz, from, to) -> {
                // Match vanilla's non-liquid block collision policy, without reading an unverified voxel.
                if (!displayedSlice.containsBlockY(by)) return null;
                net.minecraft.block.Block block = level.getBlock(bx, by, bz);
                if (!block.canCollideCheck(level.getBlockMetadata(bx, by, bz), false)) return null;
                return HologramWorldTarget.firstVisibleNativeSurface(
                    ray,
                    from,
                    to,
                    displayedSlice,
                    pixelX,
                    pixelY,
                    (a, b) -> block.collisionRayTrace(level, bx, by, bz, along(ray, a), along(ray, b)));
            });
        hit = result.hit;
        return result.available;
    }

    private static Vec3 along(CameraRay ray, double distance) {
        return Vec3.createVectorHelper(
            ray.originX() + ray.directionX() * distance,
            ray.originY() + ray.directionY() * distance,
            ray.originZ() + ray.directionZ() * distance);
    }

    MovingObjectPosition hit() {
        Minecraft mc = Minecraft.getMinecraft();
        if (pickFrame() == null) return null;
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
        lines.add(
            String.format(
                HologramClient.text(displaced ? "camera.displaced" : "camera.off", "%s: isometric camera"),
                key));
    }

    @Override
    public WorldCameras.View sample(float partialTicks, int scaledWidth, int scaledHeight) {
        if (entryBounds != null) {
            double[] b = entryBounds;
            entryBounds = null;
            x = (b[0] + b[3]) * .5;
            y = (b[1] + b[4]) * .5;
            z = (b[2] + b[5]) * .5;
            zoom.snap(entryScale(new CameraPose(x, y, z, yaw, pitch), b, scaledWidth, scaledHeight));
        }
        CameraPose target = new CameraPose(x, y, z, yaw, pitch);
        OrthographicProjection projection = OrthographicProjection
            .scaled(scaledWidth, scaledHeight, zoom.actual(), 256);
        if (rise != null) {
            var view = rise.sample(System.nanoTime(), target, projection);
            if (view != null) return view;
            rise = null;
        }
        return new WorldCameras.View(target, projection, true);
    }

    static double entryScale(CameraPose pose, double[] b, int width, int height) {
        CameraBasis basis = new CameraBasis(pose);
        double dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
        double w = Math.abs(basis.rightX()) * dx + Math.abs(basis.rightZ()) * dz;
        double h = Math.abs(basis.upX()) * dx + Math.abs(basis.upY()) * dy + Math.abs(basis.upZ()) * dz;
        // Keep room for the top guide and hotbar. Never magnify a small machine on entry.
        return Math.max(MIN_SCALE, Math.min(DEFAULT_SCALE, Math.min(.82 * width / w, .60 * height / h)));
    }

    void applyEntryLens() {
        if (rise != null && active() && WorldCameraHooks.orthographicActive()) rise.applyLens();
    }

    @Override
    public CameraSettings settings() {
        if (active() && keepsGui(Minecraft.getMinecraft().currentScreen)) return modalSettings;
        return rise != null && !rise.clearOfPlayer() ? eyeSettings : settings;
    }

    boolean keepsGui(GuiScreen screen) {
        return screen instanceof HologramLibraryMaterialReviewScreen || screen instanceof HologramQuickControllerScreen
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
        if (keyCode == Keyboard.KEY_ESCAPE && active()
            && HologramClient.worldInputFocused()
            && Keyboard.isCreated()
            && Keyboard.getEventKeyState()
            && !Keyboard.isRepeatEvent()) {
            // A real new Escape must exit even on the first tick after focus returns.
            escapeKeyDown = true;
            close();
        }
        return false;
    }

    private static CameraSettings settingsFor(HeightSlice slice, CameraSettings.Render render,
        WorldCameras.GuiPolicy guiPolicy) {
        return CameraSettings.builder()
            .render(render)
            .input(INPUT)
            .hud(HUD)
            .navigation(NAVIGATION)
            .guiPolicy(guiPolicy)
            .slice(slice)
            .build();
    }

    @Override
    public WorldCameras.GuiPolicy guiPolicy() {
        return active() && keepsGui(Minecraft.getMinecraft().currentScreen) ? WorldCameras.GuiPolicy.KEEP
            : WorldCameras.GuiPolicy.RELEASE;
    }
}
