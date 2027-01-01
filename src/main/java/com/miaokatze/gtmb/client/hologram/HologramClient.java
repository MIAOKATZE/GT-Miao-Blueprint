// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.LinkedHashSet;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.StatCollector;
import net.minecraft.util.Vec3;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.hologram.HologramService;
import com.miaokatze.gtmb.hologram.HologramSnapshotAssembly;
import com.miaokatze.gtmb.hologram.HologramSnapshotCodec;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Registered only by ClientProxy; the common network receiver never links client classes. */
public final class HologramClient {

    private static boolean installed;
    private static com.miaokatze.gtmb.hologram.HologramAreaSelection localArea;
    private static NBTTagCompound localAreaView;
    private static Object localAreaWorld, localAreaItem;
    private static int localAreaSlot, localAreaDimension, localAreaDamage;
    private static String localAreaTool = "", localAreaSession = "";
    private static long localAreaEpoch;
    private static boolean localAreaFinishing;
    private static com.miaokatze.gtmb.hologram.HologramLocalAreaCapture localAreaCapture;
    private static com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument localWorkspaceDraft;
    private static Object localDraftWorld, localDraftConnection, localDraftPlayer;
    private static HologramLocalPresentation localDraftPresentation;
    private static int localDraftDimension;

    static volatile HologramState state;

    /** Direct world gestures carry the same revision evidence as window commands. */
    static void stampSemanticRevision(NBTTagCompound request) {
        HologramState current = state;
        if (current == null || !current.session.equals(request.getString("session"))
            || !current.data.hasKey("sourceRevision", 4)) return;
        if (!request.hasKey("sourceRevision", 4))
            request.setLong("sourceRevision", current.data.getLong("sourceRevision"));
        if (!request.hasKey("semanticPlanRevision", 4)) request.setLong(
            "semanticPlanRevision",
            request.hasKey("planRevision", 4) ? request.getLong("planRevision") : current.data.getLong("planRevision"));
    }

    private static long editorWorkspaceEpoch;
    private static long editorSequence;
    private static String cutWorkspaceRequestId = "";
    private static Object cutWorkspaceWorld, cutWorkspaceConnection;
    private static long cutWorkspaceDeadline;

    static long editorWorkspaceSequence() {
        return editorSequence;
    }

    private static void clearCutWorkspaceOpening() {
        cutWorkspaceRequestId = "";
        cutWorkspaceWorld = cutWorkspaceConnection = null;
        cutWorkspaceDeadline = 0;
    }

    private static boolean acceptsCutWorkspaceOpening(NBTTagCompound snapshot) {
        Minecraft mc = Minecraft.getMinecraft();
        ItemStack held = mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        return !cutWorkspaceRequestId.isEmpty()
            && cutWorkspaceRequestId.equals(snapshot.getString("cutWorkspaceRequestId"))
            && cutWorkspaceWorld == mc.theWorld
            && cutWorkspaceConnection == mc.getNetHandler()
            && System.nanoTime() < cutWorkspaceDeadline
            && mc.thePlayer != null
            && mc.thePlayer.dimension == snapshot.getInteger("dimension")
            && com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector.isProjector(held)
            && held.hasTagCompound()
            && held.getTagCompound()
                .getString("gtitHologramToolId")
                .equals(snapshot.getString("toolId"));
    }

    private static net.minecraft.world.World snapshotWorld;

    static boolean currentSnapshotWorld(net.minecraft.world.World world) {
        return world != null && snapshotWorld == world;
    }

    static boolean worldPreview = true;
    private static long receivedAt;
    private static final HologramProjectionLifetime projectionLifetime = new HologramProjectionLifetime();
    private static long acceptedBatch = -1;
    private static final Set<String> retiredSessions = new LinkedHashSet<>();
    private static HologramSnapshotAssembly assembly = new HologramSnapshotAssembly();
    private static net.minecraft.world.World assemblyWorld;
    private static Object assemblyConnection;
    private static final HologramSnapshotInbox<NBTTagCompound> snapshotInbox = new HologramSnapshotInbox<>(
        2,
        HologramSnapshotAssembly.MAX_BYTES,
        HologramSnapshotCodec::decode);
    private static long lastDecodeNotice;
    private static final HologramRootCloseFence rootCloseFence = new HologramRootCloseFence();
    static final HologramControllerOpenIntent controllerOpen = new HologramControllerOpenIntent();
    private static final HologramPendingPositionLock pendingPositionLock = new HologramPendingPositionLock();
    private static HologramState.Preparation preparingSnapshot;
    private static HologramSnapshotInbox.Result<NBTTagCompound> preparingResult;
    private static final java.util.Deque<HologramSnapshotInbox.Result<NBTTagCompound>> deferredSnapshots = new java.util.ArrayDeque<>();
    private static int deferredCellRows;
    private static final int DEFERRED_SNAPSHOT_LIMIT = 8, DEFERRED_CELL_LIMIT = 16384;
    static final long SNAPSHOT_PREPARE_NANOS = 2_000_000L;
    private static long firstTraceFragment = -1;
    private static long snapshotFlowGeneration = -1, snapshotFlowReceiving = -1, snapshotFlowRetiring = -1;
    private static long snapshotFlowConsumed = -1, snapshotFlowSentAt;
    private static boolean snapshotFlowReady, snapshotFlowAccepted, snapshotFlowSuccess;
    private static boolean snapshotFlowLegacy;
    private static final long SNAPSHOT_CONTROL_RETRY_NS = 1_000_000_000L;

    /** Only an accepted incoming baseline in the current world can temporarily hide the old display. */
    static boolean snapshotPreparing() {
        return preparingSnapshot != null && preparingResult != null
            && Minecraft.getMinecraft().theWorld == assemblyWorld
            && validSnapshotIdentity(preparingResult.value);
    }

    /** Explicit root exit only: an already queued opening snapshot must not reopen the editor. */
    static void dismissRootView(String session, long sequence) {
        rootCloseFence.close(session, sequence);
    }

    private static HologramPrivateEditPerformance.Preset privateEditPreset = HologramPrivateEditPerformance.Preset.REGULAR;

    static HologramPrivateEditPerformance.Preset privateEditPreset() {
        return privateEditPreset;
    }

    private HologramClient() {}

    static boolean hatchRecords = true;

    public static void install() {
        if (installed) return;
        installed = true;
        // This client-only initialization precedes opening any editor; no file lookup in an action or frame.
        var directory = Minecraft.getMinecraft().mcDataDir;
        if (directory != null) {
            var config = new net.minecraftforge.common.config.Configuration(
                new java.io.File(directory, "config/gtmb/client-blueprint.cfg"));
            config.load();
            hatchRecords = config.get("editor", "hatchRecords", true, "Show saved hatches above the inventory.")
                .getBoolean(true);
            if (config.hasChanged()) config.save();
        }
        privateEditPreset = HologramPrivateEditPerformance.load(directory == null ? null : directory.toPath());
        net.minecraft.client.resources.IResourceManager resources = Minecraft.getMinecraft()
            .getResourceManager();
        HologramPreviewAssets.install(resources);
        if (resources instanceof net.minecraft.client.resources.IReloadableResourceManager manager) {
            manager.registerReloadListener(ignored -> {
                HologramAreaOverlay.discardSurface();
                hudLanguageGeneration++;
                invalidateHudCache();
            });
        }
        HologramSelectionInput.install();
        HologramIsometricCamera.INSTANCE.install();
        HologramLibraryClient.INSTANCE.install();
        HologramCutClient.INSTANCE.install();
        HologramControllerPicker.install();

        HologramNetwork.setProgressReceiver(nbt -> {
            Minecraft minecraft = Minecraft.getMinecraft();
            Object world = minecraft.theWorld, connection = minecraft.getNetHandler();
            if (world == null || connection == null) return;
            minecraft.func_152344_a(() -> {
                if (world != minecraft.theWorld || connection != minecraft.getNetHandler()) return;
                if (receiveSnapshotFlow(nbt)) return;
                if ("rejected".equals(nbt.getString("outcome")))
                    dismissControllerOpening(nbt.getLong("controllerOpenId"));
                if (retiredSessions.contains(nbt.getString("session"))) return;
                HologramLibraryClient.INSTANCE.preparationProgress(nbt);
                if (nbt.getBoolean("materialQuoteOnly")) {
                    HologramState quoted = HologramMaterialQuoteUpdates.apply(state, nbt);
                    if (quoted != null) {
                        quoted = HologramBackgroundTasks.materialQuoteReceipt(quoted, nbt, world, connection);
                        state = quoted;
                        receivedAt = System.nanoTime();
                        projectionLifetime.observe(state);
                        if (minecraft.currentScreen instanceof HologramScreen) {
                            HologramScreen screen = (HologramScreen) minecraft.currentScreen;
                            screen.ui.session.materialQuoteMetadata(quoted, nbt.getLong("uiSequence"));
                        }
                    }
                    return;
                }
                if (nbt.getBoolean("materialOrderOnly")) {
                    HologramState ordered = HologramBackgroundTasks
                        .materialOrderProgress(state, nbt, world, connection);
                    if (ordered != null) {
                        state = ordered;
                        receivedAt = System.nanoTime();
                        projectionLifetime.observe(state);
                        if (minecraft.currentScreen instanceof HologramScreen) {
                            HologramScreen screen = (HologramScreen) minecraft.currentScreen;
                            screen.ui.session.materialOrderMetadata(ordered, nbt.getLong("uiSequence"));
                        }
                    }
                    return;
                }
                if (nbt.getBoolean("areaSelectionOnly")) {
                    syncSnapshotWorld();
                    if (validSnapshotIdentity(nbt)) {
                        HologramState previous = state;
                        installSnapshot(nbt);
                        if (state == previous) return;
                        if (nbt.getBoolean("workspaceUiOnly") && nbt.getBoolean("open")
                            && state != null
                            && state.session.equals(nbt.getString("session"))
                            && (state.data.getBoolean("snapshotPending")
                                || controllerOpen.answers(nbt, nbt.getLong("controllerOpenId")))) {
                            boolean controller = "controllerStructure".equals(nbt.getString("openPurpose"));
                            if (!controller || !nbt.getBoolean("workspaceCapturePending"))
                                requestFullSnapshot(state.session, controller ? nbt.getLong("controllerOpenId") : 0);
                        }
                    }
                    return;
                }
                if ("projectedPlacement".equals(nbt.getString("scope"))) {
                    return;
                }
                // The modern native short command has its own typed receipts. No legacy progress owns a local view.
                if ("nativePlacement".equals(nbt.getString("scope"))) return;
                HologramClientProgress.receive(nbt);
                if ("rejected".equals(nbt.getString("outcome")) && pendingPositionLock.rejected(nbt))
                    positionLockNotice(
                        nbt.getString("status")
                            .isEmpty() ? nbt.getString("message") : nbt.getString("status"));
                if (state != null && state.session.equals(nbt.getString("session"))
                    && HologramClientProgress.matches(nbt)
                    && !"rejected".equals(nbt.getString("outcome"))) receivedAt = System.nanoTime();
                if ("rejected".equals(nbt.getString("outcome")) || HologramClientProgress.matches(nbt))
                    HologramBackgroundTasks.progress(nbt);
                if (nbt.getBoolean("jobDelta") && HologramClientProgress.matches(nbt)) {
                    HologramRenderer.jobVisualChanged(state, HologramJobVisuals.accept(state, nbt));
                    state = HologramJobVisuals.metadata(state);
                }
                projectionLifetime.observe(state);
                if ("rejected".equals(nbt.getString("outcome"))) {
                    HologramLibraryClient.INSTANCE.transportRejectedSave(nbt);
                    if ("cut".equals(nbt.getString("scope"))) {
                        HologramCutClient.INSTANCE.transportRejected(nbt);
                        return;
                    }
                    if (minecraft.currentScreen instanceof HologramScreen)
                        ((HologramScreen) minecraft.currentScreen).ui.session.transportRejected(nbt);
                    else if (minecraft.currentScreen instanceof HologramSettingsScreen)
                        ((HologramSettingsScreen) minecraft.currentScreen).transportRejected(nbt);
                }
            });
        });
        HologramNetwork.setClientReceiver(nbt -> {
            Minecraft minecraft = Minecraft.getMinecraft();
            Object world = minecraft.theWorld, connection = minecraft.getNetHandler();
            if (connection == null) return;
            minecraft.func_152344_a(() -> {
                if (connection != minecraft.getNetHandler()) return;
                if (world == null || world != minecraft.theWorld) return;
                receive(nbt);
            });
        });
        HologramNetwork.setClientInteractionSender(HologramClient::use);
        HologramClient listener = new HologramClient();
        MinecraftForge.EVENT_BUS.register(listener);
        FMLCommonHandler.instance()
            .bus()
            .register(listener);
    }

    private static long lastUseTick = Long.MIN_VALUE;
    private static net.minecraft.world.World lastUseWorld;
    private static final HologramWorldFlow.PreviewDistance previewDistance = new HologramWorldFlow.PreviewDistance();
    private static int cameraOffset;
    private static int planeY = -1;
    private static HologramInputContext planeTool;

    static void resetCameraOffset() {
        cameraOffset = 0;
        planeY = -1;
        planeTool = null;
    }

    private static boolean observeInput(HologramInputContext context, Object screen, boolean screenEvent) {
        Minecraft mc = Minecraft.getMinecraft();
        ItemStack tool = mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        return context.observe(
            mc.theWorld,
            screen,
            tool == null ? null : tool.getItem(),
            tool == null ? 0 : tool.getItemDamage(),
            mc.thePlayer == null ? -1 : mc.thePlayer.inventory.currentItem,
            tool == null || !tool.hasTagCompound() ? ""
                : tool.getTagCompound()
                    .getString("gtitHologramToolId"),
            tool,
            screenEvent);
    }

    static int cameraPlaneY() {
        return planeY;
    }

    static void toggleCameraPlane() {
        var frame = HologramIsometricCamera.INSTANCE.pickFrame();
        if (frame == null || !projectorWorld()) return;
        if (cameraPlaneY() >= 0) {
            planeTool = null;
            planeY = -1;
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        int[] target = worldTarget(cameraPositioning()).anchor;
        int requested = target == null ? playerAnchor(mc)[1] : target[1];
        planeY = HologramWorldTarget.planeLevel(requested, frame.displayedSlice(), mc.theWorld.getHeight());
        if (planeY < 0) {
            invalidCameraTarget();
            return;
        }
        planeTool = new HologramInputContext();
        observeInput(planeTool, null, false);
    }

    static void scrollCameraPlane(int wheel) {
        if (wheel == 0 || cameraPlaneY() < 0) return;
        var frame = HologramIsometricCamera.INSTANCE.pickFrame();
        if (frame == null) return;
        int y = HologramWorldTarget.planeLevel(
            planeY + Integer.signum(wheel),
            frame.displayedSlice(),
            Minecraft.getMinecraft().theWorld.getHeight());
        if (y >= 0) planeY = y;
    }

    private static final HologramWorldFlow.UsePressFence usePressFence = new HologramWorldFlow.UsePressFence();

    private static void syncPreviewDistance() {
        Minecraft mc = Minecraft.getMinecraft();
        ItemStack tool = mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        previewDistance.syncHeldTool(
            tool == null ? null : tool.getItem(),
            tool == null ? 0 : tool.getItemDamage(),
            mc.thePlayer == null ? -1 : mc.thePlayer.inventory.currentItem,
            tool == null || !tool.hasTagCompound() ? ""
                : tool.getTagCompound()
                    .getString("gtitHologramToolId"),
            tool);
        previewDistance.sync(
            HologramCutClient.INSTANCE.aiming() ? projectorWorld()
                : worldStage() == HologramWorldFlow.Stage.AREA ? areaProjectorWorld()
                    : projectorWorld() && worldStage() == HologramWorldFlow.Stage.MOVING,
            mc.theWorld,
            state == null ? "" : state.session);
    }

    /** Local geometry owns its gestures throughout selection and placement. */
    static boolean blueprintInputBusy() {
        return localArea != null || HologramLocalPlacement.INSTANCE.activeHeld()
            || state != null
                && (!pendingPositionLock.dismissed(state.data) || state.data.getBoolean("capturePending")
                    || state.data.getInteger("job") == 1
                    || state.data.getInteger("job") == 2)
                && HologramCutInput.blueprintBusy(state.data);
    }

    static boolean cameraEligible() {
        boolean automaticPause = com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks.isAutomaticPauseScreen();
        if (!projectorWorld(automaticPause || HologramFieldScreen.open()) || HologramBackgroundTasks.busy()
            || localAreaFinishing
            || state != null && state.data.getBoolean("areaImporting")) return false;
        HologramWorldFlow.Stage stage = worldStage();
        return areaProjectorWorld(automaticPause) || HologramCutClient.INSTANCE.cameraContext()
            || stage == HologramWorldFlow.Stage.MOVING
            || stage == HologramWorldFlow.Stage.LOCKED
            || stage == HologramWorldFlow.Stage.WORKSPACE;
    }

    static boolean cameraContext() {
        // Input eligibility and an already-owned camera lease are separate: construction blocks input,
        // but closing the review or receiving progress must not reset the player's view.
        if (cameraEligible()) return true;
        if (!HologramIsometricCamera.INSTANCE.active()) return false;
        var local = HologramLocalPlacement.INSTANCE;
        return local.locked() && local.worldDisplay(System.nanoTime()) != null
            || HologramIsoSite.retainedDisplay() != null
            || local.activeHeld() && local.submitting();
    }

    static boolean continuousActive() {
        return areaProjectorWorld() && localArea != null && localArea.continuousActive()
            || HologramCutClient.INSTANCE.continuousActive();
    }

    /** Explicit local polygon confirmation; the camera toggle remains independent. */
    static boolean confirmContinuous() {
        if (!continuousActive()) return false;
        if (HologramCutClient.INSTANCE.continuousActive()) return HologramCutClient.INSTANCE.confirmContinuous();
        int rejectedBefore = localArea.polygonCloseRejections();
        try {
            localArea.confirmContinuous();
            localAreaView = null;
        } catch (java.io.IOException invalid) {
            if (localArea.polygonCloseRejections() != rejectedBefore) HologramAreaOverlay.flashPolygonStart();
            selectionNotice(invalid.getMessage());
        }
        return true;
    }

    static void selectionNotice(String message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText(message));
    }

    static double[] lockedProjectionBounds() {
        if (worldStage() != HologramWorldFlow.Stage.LOCKED) return null;
        HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
        if (local.activeHeld()) return HologramWorldMesh.projectionBounds(local.display(), local.anchor());
        return HologramWorldMesh
            .projectionBounds(state, positionLockPending(state) ? pendingPositionLock.anchor() : null);
    }

    static double[] focusBounds() {
        var display = HologramIsoSite.retainedDisplay();
        if (display != null) {
            var b = display.worldBounds();
            return new double[] { b[0], b[1], b[2], b[3], b[4], b[5] };
        }
        var retained = HologramLocalPlacement.INSTANCE;
        if (retained.locked() && retained.worldDisplay(System.nanoTime()) != null)
            return HologramWorldMesh.projectionBounds(retained.display(), retained.anchor());
        var stage = worldStage();
        if (stage == HologramWorldFlow.Stage.LOCKED) return lockedProjectionBounds();
        if (stage == HologramWorldFlow.Stage.MOVING) {
            var local = HologramLocalPlacement.INSTANCE;
            boolean localPreview = local.activeHeld();
            HologramState projection = localPreview ? local.display() : state;
            if (projection == null) return null;
            int[] at = localPreview ? local.anchor() : movingAnchor(projection);
            return at == null ? null : HologramWorldMesh.projectionBounds(projection, at);
        }
        if (HologramCutClient.INSTANCE.cameraContext()) return HologramCutClient.INSTANCE.focusBounds();
        if (!areaProjectorWorld()) return null;
        var area = localAreaRenderSelection();
        return HologramCameraFocus.selection(area == null && state != null ? state.data : area);
    }

    static HologramWorldFlow.Stage worldStage() {
        if (HologramLocalPlacement.INSTANCE.activeHeld())
            return HologramLocalPlacement.INSTANCE.locked() ? HologramWorldFlow.Stage.LOCKED
                : HologramWorldFlow.Stage.MOVING;
        if (localArea != null) return HologramWorldFlow.Stage.AREA;
        if (state != null && pendingPositionLock.dismissed(state.data))
            return HologramWorldFlow.stage(false, false, false, false, state.data.getInteger("job"));
        if (positionLockPending(state)) return HologramWorldFlow.Stage.LOCKED;
        return state == null ? HologramWorldFlow.Stage.WORKSPACE
            : HologramWorldFlow.stage(
                state.data.getBoolean("areaSelecting") || state.data.getBoolean("areaImporting"),
                state.data.getBoolean("virtual"),
                state.data.getBoolean("virtualPlacement"),
                state.data.getBoolean("virtualLocked"),
                state.data.getInteger("job"));
    }

    static boolean projectorWorld() {
        return projectorWorld(false);
    }

    private static boolean projectorWorld(boolean automaticPause) {
        Minecraft mc = Minecraft.getMinecraft();
        return (mc.currentScreen == null || automaticPause) && mc.thePlayer != null
            && mc.theWorld != null
            && com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector
                .isProjector(mc.thePlayer.getHeldItem());
    }

    static boolean worldInputFocused() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.currentScreen == null && mc.inGameHasFocus
            && org.lwjgl.opengl.Display.isCreated()
            && org.lwjgl.opengl.Display.isActive();
    }

    static boolean areaProjectorWorld() {
        return areaProjectorWorld(false);
    }

    private static boolean areaProjectorWorld(boolean automaticPause) {
        if (localArea != null) return projectorWorld(automaticPause) && localAreaContext();
        if (!projectorWorld(automaticPause) || !areaWorldContext(automaticPause)) return false;
        ItemStack held = Minecraft.getMinecraft().thePlayer.getHeldItem();
        return HologramInputContext.selectionTool(
            state.data.getString("areaToolId"),
            held.hasTagCompound() ? held.getTagCompound()
                .getString("gtitHologramToolId") : "");
    }

    private static boolean areaWorldContext() {
        return areaWorldContext(false);
    }

    private static boolean areaWorldContext(boolean automaticPause) {
        Minecraft mc = Minecraft.getMinecraft();
        return (mc.currentScreen == null || automaticPause) && mc.thePlayer != null
            && mc.theWorld != null
            && mc.theWorld == snapshotWorld
            && state != null
            && mc.thePlayer.dimension == state.data.getInteger("dimension")
            && !pendingPositionLock.dismissed(state.data)
            && (state.data.getBoolean("areaSelecting") || state.data.getBoolean("areaImporting"));
    }

    private static void use(NBTTagCompound input) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!projectorWorld() || !worldInputFocused() || HologramIsometricCamera.INSTANCE.transitioning()) return;
        // In the idle camera only an explicit Ctrl+left opens the workspace, never a vanilla use.
        if (HologramIsometricCamera.INSTANCE.active() && (worldStage() == HologramWorldFlow.Stage.WORKSPACE
            || HologramIsometricCamera.INSTANCE.blocksWorldInput())) return;
        if (handlePlacementUse(mc)) return;
        if (!cameraPlacementClickAllowed()) return;
        if (HologramIsometricCamera.INSTANCE.blocksWorldInput()) {
            invalidCameraTarget();
            return;
        }
        if (HologramLocalPlacement.INSTANCE.activeHeld() && !HologramLocalPlacement.INSTANCE.submitting()) {
            if (usePressFence.consume()) {
                var local = HologramLocalPlacement.INSTANCE;
                boolean wasLocked = local.locked();
                if (!wasLocked || shiftHeld()) local.use(false);
                if (!wasLocked && local.locked()) offerIsoAfterLock(mc, local.display());
            }
            return;
        }
        if (HologramBackgroundTasks.busy()) {
            if (!controllerOpen.canOpenWhileScanning() || !controllerClick(input)) {
                if (usePressFence.consume()) HologramBackgroundTasks.reopen();
                return;
            }
        } else if (HologramBackgroundTasks.reopen()) return;
        var onsite = HologramIsoSite.get();
        if (onsite != null && !HologramIsometricCamera.INSTANCE.active() && HologramIsoSite.idleInput()) {
            if (usePressFence.consume() && shiftHeld()) onsite.openReview();
            return;
        }
        if (shiftHeld() && !input.getBoolean("air")) {
            int x = input.getInteger("x"), y = input.getInteger("y"), z = input.getInteger("z");
            if (trySiteUse(
                mc,
                new MovingObjectPosition(
                    x,
                    y,
                    z,
                    input.getInteger("side"),
                    Vec3.createVectorHelper(x + .5, y + .5, z + .5))))
                return;
        }
        if (HologramCutClient.INSTANCE.interceptsUse()) return;
        if (worldStage() == HologramWorldFlow.Stage.AREA && !areaProjectorWorld()) return;
        if (HologramIsometricCamera.INSTANCE.blocksVanillaTarget()) {
            invalidCameraTarget();
            return;
        }
        boolean air = input.getBoolean("air");
        if (HologramIsometricCamera.INSTANCE.active() && worldStage() != HologramWorldFlow.Stage.LOCKED) {
            HologramWorldTarget.Target target = worldTarget(false);
            if (target.anchor == null) {
                invalidCameraTarget();
                return;
            }
            MovingObjectPosition hit = HologramIsometricCamera.INSTANCE.hit();
            air = hit == null;
            input.setBoolean("air", air);
            input.setInteger("x", air ? target.anchor[0] : hit.blockX);
            input.setInteger("y", air ? target.anchor[1] : hit.blockY);
            input.setInteger("z", air ? target.anchor[2] : hit.blockZ);
            input.setInteger("side", air ? ForgeDirection.UP.ordinal() : hit.sideHit);
        }
        long tick = mc.theWorld.getTotalWorldTime();
        if (mc.theWorld == lastUseWorld && tick == lastUseTick) return;
        if (!HologramIsometricCamera.INSTANCE.active() && air
            && mc.objectMouseOver != null
            && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) return;
        lastUseWorld = mc.theWorld;
        lastUseTick = tick;
        boolean shift = shiftHeld() && (worldStage() != HologramWorldFlow.Stage.AREA || !controlHeld());
        boolean alt = (Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU))
            && !(HologramIsometricCamera.INSTANCE.active() && worldStage() == HologramWorldFlow.Stage.LOCKED);
        if (worldStage() == HologramWorldFlow.Stage.LOCKED && HologramIsometricCamera.INSTANCE.active()) {
            // Map the ISO Ctrl+click and Ctrl+Shift+click gestures to review and unlock.
            alt = shift;
            shift = !alt;
        }
        HologramWorldFlow.Intent intent = HologramWorldFlow.intent(
            worldStage(),
            shift ? HologramWorldFlow.Gesture.SHIFT_RIGHT
                : alt ? HologramWorldFlow.Gesture.ALT_RIGHT : HologramWorldFlow.Gesture.RIGHT);
        if (intent == HologramWorldFlow.Intent.NONE) return;
        if (!usePressFence.consume()) return;
        if (positionLockPending(state)) {
            positionLockNotice(text("worldGuideLockPending", "Position locked; checking with the server… Esc cancels"));
            return;
        }
        if (intent == HologramWorldFlow.Intent.BEGIN_AREA) {
            beginLocalAreaSelection();
            return;
        } else
            if (intent == HologramWorldFlow.Intent.FINISH_AREA || intent == HologramWorldFlow.Intent.UNLOCK_POSITION) {
                worldAction(
                    intent == HologramWorldFlow.Intent.FINISH_AREA ? "finishAreaSelection" : "unlockVirtualPosition");
                return;
            } else if (intent == HologramWorldFlow.Intent.QUICK_PLACE) {
                int[] anchor = movingAnchor(state);
                if (anchor == null) {
                    invalidCameraTarget();
                    return;
                }
                input.setString("action", "quickPlaceLastBlueprint");
                input.setInteger("x", anchor[0]);
                input.setInteger("y", anchor[1]);
                input.setInteger("z", anchor[2]);
                if (air) input.setInteger("side", ForgeDirection.UP.ordinal());
                if (!HologramLibraryClient.INSTANCE.quickPlaceLast(input)) selectionNotice(
                    text("worldGuideChooseFirst", "Choose a blueprint in the workspace to prepare quick placement"));
                return;
            } else if (intent == HologramWorldFlow.Intent.CONFIRM_POSITION) {
                int[] anchor = movingAnchor(state);
                if (anchor == null) {
                    invalidCameraTarget();
                    return;
                }
                if (!pendingPositionLock
                    .begin(state.data, anchor, HologramBackgroundTasks.commandSequence(state.session), input)) return;
            } else {
                if (intent == HologramWorldFlow.Intent.OPEN) {
                    if (worldStage() == HologramWorldFlow.Stage.LOCKED && state != null
                        && mc.theWorld == snapshotWorld
                        && !state.session.isEmpty()) {
                        // Modern local placements already opened their frozen material window above.
                        // Ask the old locked server session for its own fresh quote, not a workspace tab.
                        input.setString("action", "useAir");
                        input.setString("session", state.session);
                        HologramNetwork.sendAction(input);
                        return;
                    }
                    TileEntity tile = air ? null
                        : mc.theWorld
                            .getTileEntity(input.getInteger("x"), input.getInteger("y"), input.getInteger("z"));
                    if (worldStage() == HologramWorldFlow.Stage.WORKSPACE
                        && com.miaokatze.gtmb.hologram.HologramLocalControllerCapture.supports(tile)) {
                        HologramScreen.localController(tile, mc.thePlayer.dimension, input.getInteger("side"))
                            .openFrom(mc.currentScreen);
                    } else {
                        controllerOpen.forgetTarget();
                        openCachedWorkspace();
                    }
                    return;
                }
                return;
            }
        try {
            HologramClient.stampSemanticRevision(input);
            HologramNetwork.sendAction(input);
        } catch (RuntimeException failure) {
            dismissControllerOpening(input.getLong("controllerOpenId"));
            if (pendingPositionLock.rejected(input)) {
                positionLockNotice(
                    text("worldGuideLockFailed", "Position could not be locked; adjust the preview and try again"));
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Position lock request failed", failure);
            } else throw failure;
        }
    }

    // The idle cut tool also owns Shift+use. A real controller takes precedence only on a fresh press.
    private static boolean trySiteUse(Minecraft mc, MovingObjectPosition hit) {
        if (!shiftHeld() || controlHeld()
            || altHeld()
            || !projectorWorld()
            || HologramIsometricCamera.INSTANCE.active()
            || mc.gameSettings.thirdPersonView != 0
            || mc.gameSettings.hideGUI
            || HologramLocalPlacement.INSTANCE.activeHeld()
            || HologramIsoSite.hasTarget()
            || !HologramIsoSite.idleInput()) return false;
        if (hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
            && mc.theWorld.blockExists(hit.blockX, hit.blockY, hit.blockZ)
            && com.miaokatze.gtmb.hologram.HologramLocalControllerCapture
                .supports(mc.theWorld.getTileEntity(hit.blockX, hit.blockY, hit.blockZ))) {
            if (usePressFence.consume() && HologramIsoSite.selectTarget(hit)) HologramFieldScreen.begin();
            return true;
        }
        return false;
    }

    private static boolean controllerClick(NBTTagCompound input) {
        if (input.getBoolean("air") || shiftHeld()
            || Keyboard.isKeyDown(Keyboard.KEY_LMENU)
            || Keyboard.isKeyDown(Keyboard.KEY_RMENU)
            || HologramIsometricCamera.INSTANCE.active()
            || worldStage() != HologramWorldFlow.Stage.WORKSPACE) return false;
        return com.miaokatze.gtmb.hologram.HologramLocalControllerCapture.supports(
            Minecraft.getMinecraft().theWorld
                .getTileEntity(input.getInteger("x"), input.getInteger("y"), input.getInteger("z")));
    }

    private final HologramWorldFlow.KeyEdge rotationKey = new HologramWorldFlow.KeyEdge();
    private final HologramSelectionInput areaSelectionInput = new HologramSelectionInput();
    private final HologramWorldFlow.KeyRepeat[] nudgeKeys = { new HologramWorldFlow.KeyRepeat(),
        new HologramWorldFlow.KeyRepeat(), new HologramWorldFlow.KeyRepeat(), new HologramWorldFlow.KeyRepeat() };
    private final HologramWorldFlow.NudgeDispatch nudgeDispatch = new HologramWorldFlow.NudgeDispatch();
    private int queuedRepeatKey = -1;
    private String nudgeInputSession = "";
    private final HologramInputContext inputContext = new HologramInputContext();
    private boolean inputScreenChanged;
    private long worldEscapeKeyTime = Long.MIN_VALUE;

    /** Area/cut handlers run first. The remaining world clicks use the same orthographic target. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void cameraWorldMouse(MouseEvent event) {
        if (!HologramIsometricCamera.INSTANCE.active() || !projectorWorld() || event.button != 0 && event.button != 1)
            return;
        event.setCanceled(true);
        if (event.button != 0 || !event.buttonstate) return;
        cameraRotationClick(event.button);
    }

    /** Only left presses own world actions. Core consumes navigation before Forge sees the event. */
    static void cameraRotationClick(int button) {
        if (HologramAdjust.INSTANCE.active() || HologramIsoStructure.INSTANCE.active()) return;
        if (button != 0 || !HologramIsometricCamera.INSTANCE.active() || HologramBackgroundTasks.busy()) return;
        if (!worldInputFocused() || HologramIsometricCamera.INSTANCE.blocksWorldInput()) return;
        // Select on first click. A second click on this same projection enters placement adjustment.
        if (HologramLocalPlacement.INSTANCE.activeHeld() && !HologramLocalPlacement.INSTANCE.submitting()
            && HologramIsometricCamera.INSTANCE.projectionClick()) return;
        if (!controlHeld() && !altHeld()
            && !shiftHeld()
            && HologramIsoSite.get() != null
            && HologramIsometricCamera.INSTANCE.siteCellClick()) return;
        if (!cameraPlacementClickAllowed()) return;
        usePressFence.observe(false, false);
        if (HologramCutClient.INSTANCE.cameraClick(button)) return;
        if (!projectorWorld()) return;
        if (HologramLocalPlacement.INSTANCE.activeHeld() && !HologramLocalPlacement.INSTANCE.submitting()) {
            if (usePressFence.consume()) HologramLocalPlacement.INSTANCE.use(shiftHeld());
            return;
        }
        if (areaProjectorWorld()) {
            cameraAreaClick(button, controlHeld(), shiftHeld());
            return;
        }
        if (worldStage() == HologramWorldFlow.Stage.LOCKED) {
            HologramNetwork.clientUse(0, 0, 0, ForgeDirection.UP.ordinal(), true);
            return;
        }
        if (worldStage() != HologramWorldFlow.Stage.MOVING) {
            if (!controlHeld() && !shiftHeld() && !altHeld() && HologramIsoSite.idleInput()) {
                if (usePressFence.consume()) HologramIsoSite.select();
                return;
            }
            if (worldStage() == HologramWorldFlow.Stage.WORKSPACE
                && HologramCutClient.INSTANCE.mode() == HologramCutInput.Mode.BLUEPRINT
                && controlHeld()
                && !shiftHeld()
                && !altHeld()
                && usePressFence.consume()) {
                controllerOpen.forgetTarget();
                openCachedWorkspace();
            }
            return;
        }
        HologramWorldTarget.Target target = worldTarget(false);
        if (target.anchor == null) {
            invalidCameraTarget();
            return;
        }
        MovingObjectPosition hit = HologramIsometricCamera.INSTANCE.hit();
        HologramNetwork.clientUse(
            hit == null ? target.anchor[0] : hit.blockX,
            hit == null ? target.anchor[1] : hit.blockY,
            hit == null ? target.anchor[2] : hit.blockZ,
            hit == null ? ForgeDirection.UP.ordinal() : hit.sideHit,
            hit == null);
    }

    private static void cameraAreaClick(int button, boolean control, boolean shift) {
        HologramSelectionInput.CameraAction action = HologramSelectionInput
            .cameraAction(button, control, shift, altHeld(), false, localArea != null && localArea.continuousActive());
        if (action == HologramSelectionInput.CameraAction.NONE) return;
        if (action == HologramSelectionInput.CameraAction.SUBMIT) {
            if (usePressFence.consume()) worldAction("finishAreaSelection");
            return;
        }
        int[] point = areaSelectionAnchor();
        if (point == null) {
            invalidCameraTarget();
            return;
        }
        if (action == HologramSelectionInput.CameraAction.CONTINUOUS_POINT) {
            continuousPoint(point);
        } else localAreaPoint(
            action == HologramSelectionInput.CameraAction.CORNER_ONE ? 1 : 2,
            point[0],
            point[1],
            point[2],
            areaSelectionMode(control, shift));
    }

    private static void continuousPoint(int[] point) {
        int closeRejections = localArea.polygonCloseRejections();
        try {
            localArea.continuousPoint(point[0], point[1], point[2]);
            localAreaView = null;
        } catch (java.io.IOException invalid) {
            if (localArea.polygonCloseRejections() != closeRejections) HologramAreaOverlay.flashPolygonStart();
            selectionNotice(invalid.getMessage());
        }
    }

    static boolean cameraPositioning() {
        return HologramLocalPlacement.INSTANCE.activeHeld() ? !HologramLocalPlacement.INSTANCE.locked()
            : HologramCutClient.INSTANCE.cameraContext()
                ? HologramCutClient.INSTANCE.aiming() && !HologramCutClient.INSTANCE.selecting()
                : worldStage() == HologramWorldFlow.Stage.MOVING;
    }

    static boolean cameraPlacementClickAllowed() {
        boolean placement = HologramLocalPlacement.INSTANCE.activeHeld()
            || HologramCutClient.INSTANCE.cameraContext() && !HologramCutClient.INSTANCE.selecting()
            || worldStage() == HologramWorldFlow.Stage.MOVING
            || worldStage() == HologramWorldFlow.Stage.LOCKED;
        return HologramPlacementPointer
            .allowsClick(HologramIsometricCamera.INSTANCE.active(), placement, controlHeld());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void cutMouse(MouseEvent event) {
        if (event.button == 0 && (HologramAdjust.INSTANCE.active() || HologramIsoStructure.INSTANCE.active())) {
            event.setCanceled(true);
            return;
        }
        if (!worldInputFocused()) return;
        if (HologramIsometricCamera.INSTANCE.transitioning()) {
            if (event.button >= 0 || event.dwheel != 0) event.setCanceled(true);
            return;
        }
        if (event.buttonstate && (event.button == 0 || event.button == 1)
            && HologramProjectionInput.firstPerson(Minecraft.getMinecraft(), event.button)) {
            event.setCanceled(true);
            return;
        }
        int useButton = HologramIsometricCamera.INSTANCE.active() ? 0
            : Minecraft.getMinecraft().gameSettings.keyBindUseItem.getKeyCode() + 100;
        if (event.buttonstate && event.button == useButton) {
            // A fresh native press proves an external release occurred even when no release event reached Minecraft.
            usePressFence.observe(false, false);
        }
        if (event.button == 1 && event.buttonstate
            && projectorWorld()
            && !HologramIsometricCamera.INSTANCE.active()
            && altHeld()
            && !shiftHeld()
            && HologramLocalPlacement.INSTANCE.activeHeld()
            && HologramLocalPlacement.INSTANCE.carried()
            && !HologramIsometricCamera.INSTANCE.blocksWorldInput()) {
            if (usePressFence.consume()) HologramLocalPlacement.INSTANCE.quick();
            event.setCanceled(true);
            return;
        }
        // Core has already consumed drags. A stray Ctrl+middle must not replace the projector via pick-block.
        if (HologramIsometricCamera.INSTANCE.active() && (event.button == 2 || event.button == 1
            && !(controlHeld() && (areaProjectorWorld() || HologramCutClient.INSTANCE.selecting())))) {
            event.setCanceled(true);
            return;
        }
        if ((event.button == 0 || event.button == 1) && HologramIsometricCamera.INSTANCE.blocksWorldInput()) {
            event.setCanceled(true);
            if (event.buttonstate && !HologramIsometricCamera.INSTANCE.active()) invalidCameraTarget();
            return;
        }
        if (projectorWorld() && event.buttonstate
            && event.button == 1
            && handlePlacementUse(Minecraft.getMinecraft())) {
            event.setCanceled(true);
            return;
        }
        if (projectorWorld() && HologramBackgroundTasks.busy()
            && !HologramBackgroundTasks.ownedPlacementTask()
            && event.button >= 0) {
            event.setCanceled(true);
            if (event.buttonstate && event.button == 1 && usePressFence.consume()) HologramBackgroundTasks.reopen();
            return;
        }
        if (event.buttonstate && event.button == useButton
            && projectorWorld()
            && !HologramIsometricCamera.INSTANCE.active()
            && !altHeld()
            && !controlHeld()) {
            var local = HologramLocalPlacement.INSTANCE;
            var site = HologramIsoSite.get();
            if (local.activeHeld() && local.locked() || site != null && HologramIsoSite.idleInput()) {
                if (usePressFence.consume() && shiftHeld()) {
                    if (site != null) site.openReview();
                    else local.use(false);
                }
                event.setCanceled(true);
                return;
            }
        }
        if (event.buttonstate && event.button == useButton && shiftHeld()) {
            var mc = Minecraft.getMinecraft();
            if (trySiteUse(mc, mc.objectMouseOver)) {
                event.setCanceled(true);
                return;
            }
        }
        HologramCutClient.INSTANCE.mouse(event);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void movingWheel(MouseEvent event) {
        if (!worldInputFocused()) return;
        if (HologramIsometricCamera.INSTANCE.blocksWorldInput()) {
            if (event.dwheel != 0 && altHeld()) event.setCanceled(true);
            return;
        }
        if (HologramBackgroundTasks.busy()) return;
        if (event.dwheel != 0 && projectorWorld() && HologramIsometricCamera.INSTANCE.active() && altHeld()) {
            if (cameraPlaneY() >= 0) scrollCameraPlane(event.dwheel);
            else if (cameraPositioning() || areaProjectorWorld() || HologramCutClient.INSTANCE.selecting())
                cameraOffset = Math.max(-64, Math.min(64, cameraOffset + Integer.signum(event.dwheel)));
            event.setCanceled(true);
            return;
        }
        // Plain wheel retains the vanilla hotbar; only Alt-distance adjustment owns a wheel event.
        if (event.dwheel == 0 || !projectorWorld()
            || !HologramCutClient.INSTANCE.aiming()
                && (worldStage() != HologramWorldFlow.Stage.MOVING && worldStage() != HologramWorldFlow.Stage.AREA
                    || worldStage() == HologramWorldFlow.Stage.AREA && !areaProjectorWorld())
            || !altHeld()) return;
        syncPreviewDistance();
        previewDistance.scroll(event.dwheel);
        event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void areaMouse(MouseEvent event) {
        if (!worldInputFocused()) return;
        if (HologramBackgroundTasks.busy()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (!event.buttonstate || (event.button != 0 && event.button != 1)
            || !areaProjectorWorld()
            || localArea == null && (state == null || !state.data.getBoolean("areaSelecting"))) return;
        boolean control = controlHeld(), shift = shiftHeld();
        if (HologramIsometricCamera.INSTANCE.active()) {
            event.setCanceled(true);
            cameraAreaClick(event.button, control, shift);
            return;
        }
        if (localArea != null && localArea.continuousActive()) {
            event.setCanceled(true);
            if (event.button == 0) {
                int[] point = areaSelectionAnchor();
                if (point == null) invalidCameraTarget();
                else continuousPoint(point);
            }
            return;
        }
        if (event.button == 1 && shift && !control && !altHeld()) {
            event.setCanceled(true);
            if (!usePressFence.consume()) return;
            lastUseWorld = mc.theWorld;
            lastUseTick = mc.theWorld.getTotalWorldTime();
            worldAction("finishAreaSelection");
            return;
        }
        if (event.button == 1 && !usePressFence.consume()) {
            event.setCanceled(true);
            return;
        }
        syncPreviewDistance();
        int[] anchor = worldTarget(false).anchor;
        event.setCanceled(true);
        if (anchor == null) {
            invalidCameraTarget();
            return;
        }
        lastUseWorld = mc.theWorld;
        lastUseTick = mc.theWorld.getTotalWorldTime();
        localAreaPoint(event.button == 0 ? 1 : 2, anchor[0], anchor[1], anchor[2], areaSelectionMode(control, shift));
    }

    private static final int[] NUDGE_KEYS = { Keyboard.KEY_UP, Keyboard.KEY_DOWN, Keyboard.KEY_LEFT,
        Keyboard.KEY_RIGHT };
    private static HologramClientStockNative.Context cachedStockContext;
    private static boolean wasActiveClientWork;
    private static boolean progressFrameWasActive;
    private static final java.util.ArrayList<String> hudLines = new java.util.ArrayList<>(8);
    private static boolean hudCacheValid;
    private static int hudScaledWidth, hudScaledHeight, hudScaleFactor;
    private static long hudResourceGeneration, hudLanguageGeneration, hudCachedLanguageGeneration;
    private static long hudStateDigest, hudProgressRevision;
    private static String hudLanguageCode = "";
    private static Object hudStateRef, hudLocalAreaViewRef, hudScreenRef;
    private static String hudPlacementStatus = "";
    private static final HologramProjectionHud.FirstLockHint isoOffer = new HologramProjectionHud.FirstLockHint();

    static boolean isoKeyBound(String key) {
        return key != null && !key.isEmpty()
            && !key.equals(net.minecraft.client.settings.GameSettings.getKeyDisplayString(Keyboard.KEY_NONE));
    }

    static String lessonIsoKey() {
        if (!installed) return null;
        String key = HologramIsometricCamera.INSTANCE.toggleLabel();
        return isoKeyBound(key) ? key : null;
    }

    private static void offerIsoAfterLock(Minecraft mc, Object projection) {
        var camera = HologramIsometricCamera.INSTANCE;
        isoOffer.confirmed(
            projection,
            mc.gameSettings.thirdPersonView == 0,
            camera.active() || camera.transitioning(),
            System.nanoTime());
    }

    private static void addIsoOffer(java.util.List<String> lines, Minecraft mc, Object projection, long now) {
        if (mc.gameSettings.thirdPersonView != 0 || !isoOffer.visible(projection, now)) return;
        String key = HologramIsometricCamera.INSTANCE.toggleLabel();
        lines.add(
            isoKeyBound(key)
                ? text("guide.tryIso", "Try %s for an overhead view of this projection.").replace("%s", key)
                : text("guide.bindIso", "Bind the isometric camera in Controls to see this projection from above."));
    }

    static void invalidateHudCache() {
        hudCacheValid = false;
        hudLines.clear();
        hudStateRef = null;
        hudLocalAreaViewRef = null;
        hudScreenRef = null;
        hudPlacementStatus = "";
        HologramWorldGuide.clearPlacementGuide();
    }

    static HologramClientStockNative.Context stockContext(Minecraft mc) {
        if (mc == null || mc.thePlayer == null || mc.theWorld == null || mc.getNetHandler() == null) {
            cachedStockContext = null;
            return null;
        }
        HologramClientStockNative.Context cached = cachedStockContext;
        if (cached != null && cached.handler() == mc.getNetHandler()
            && cached.world() == mc.theWorld
            && cached.player() == mc.thePlayer
            && cached.dimension() == mc.thePlayer.dimension) return cached;
        cached = HologramClientStockNative.context(mc);
        cachedStockContext = cached;
        return cached;
    }

    private static boolean stockNativeActive(Minecraft mc) {
        HologramClientStockNative.Context ctx = stockContext(mc);
        if (ctx == null) return false;
        return HologramClientStockNative.OWNER.pendingHere(ctx)
            || !HologramClientStockNative.OWNER.worldStatus(ctx, System.nanoTime())
                .isEmpty();
    }

    static boolean hasActiveClientWork(Minecraft mc) {
        return hasActiveClientWork(mc, null);
    }

    private static boolean hasActiveClientWork(Minecraft mc, Boolean stockActiveOverride) {
        if (state != null || localArea != null
            || localAreaCapture != null
            || HologramFieldScreen.retainsSite()
            || HologramFieldScreen.hasInset()
            || HologramIsoSite.hasTarget()) return true;
        if (HologramBackgroundTasks.busy() || HologramBackgroundTasks.ownedPlacementTask()
            || HologramBackgroundTasks.ownedPlacementVisible()) return true;
        if (HologramIsometricCamera.INSTANCE.active() || HologramIsometricCamera.INSTANCE.blocksWorldInput())
            return true;
        if (HologramCutClient.INSTANCE.active() || HologramCutClient.INSTANCE.busy()) return true;
        if (HologramLocalPlacement.INSTANCE.active()) return true;
        if (HologramLibraryClient.INSTANCE.quickInProgress()
            || HologramLibraryClient.INSTANCE.hasActiveBackgroundWork(mc)) return true;
        if (!snapshotInbox.idle() || preparingSnapshot != null
            || !deferredSnapshots.isEmpty()
            || snapshotFlowReceiving >= 0
            || snapshotFlowConsumed >= 0
            || snapshotFlowRetiring >= 0) return true;
        if (mc != null) {
            if (mc.thePlayer != null && com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector
                .isProjector(mc.thePlayer.getHeldItem())) return true;
            if (mc.currentScreen instanceof HologramScreen || mc.currentScreen instanceof HologramSettingsScreen)
                return true;
            if (HologramLocalControllerGhost.retainedPreview(mc) != null) return true;
            if (stockActiveOverride != null ? stockActiveOverride : stockNativeActive(mc)) return true;
        }
        return false;
    }

    private static long mixProgress(long hash, HologramProgress p, long now) {
        if (p == null) return hash * 31L;
        hash = hash * 31L + p.phase.hashCode();
        hash = hash * 31L + p.detail.hashCode();
        hash = hash * 31L + p.done;
        hash = hash * 31L + p.total;
        hash = hash * 31L + (p.complete ? 1L : 0L);
        hash = hash * 31L + p.elapsedSeconds(now);
        return hash;
    }

    private static long computeHudProgressRevision(HologramProgress worldProgress, HologramProgress snapshotProgress,
        HologramProgress libraryProgress, long now) {
        long h = 17L;
        h = h * 31L + (isoOffer.active(now) ? 1L : 0L);
        h = mixProgress(h, worldProgress, now);
        h = mixProgress(h, snapshotProgress, now);
        h = mixProgress(h, libraryProgress, now);
        h = h * 31L + (HologramJobVisuals.waitingForFull() ? 1L : 0L);
        boolean quick = HologramLibraryClient.INSTANCE.quickInProgress();
        h = h * 31L + (quick ? 1L : 0L);
        if (quick) {
            h = h * 31L + HologramLibraryClient.INSTANCE.progressBytes();
            h = h * 31L + HologramLibraryClient.INSTANCE.totalBytes();
            h = h * 31L + HologramLibraryClient.INSTANCE.status()
                .hashCode();
        }
        if (localAreaCapture != null) h = h * 31L + localAreaCapture.progress();
        return h;
    }

    private static long computeHudStateDigest(Minecraft mc, HologramClientStockNative.Context stockCtx,
        boolean projector, boolean isometric, boolean localPlacementActive, boolean bgBusy,
        HologramWorldFlow.Stage stage, NBTTagCompound areaSelection, int[] targetAnchor) {
        long h = 17L;
        h = h * 31L + (projector ? 1L : 0L);
        h = h * 31L + (isometric ? 1L : 0L);
        h = h * 31L + (cameraContext() ? 1L : 0L);
        h = h * 31L + (HologramIsometricCamera.INSTANCE.blocksWorldInput() ? 1L : 0L);
        h = h * 31L + (HologramIsometricCamera.INSTANCE.blocksVanillaTarget() ? 1L : 0L);
        h = h * 31L + HologramCutClient.INSTANCE.mode()
            .ordinal();
        h = h * 31L + (isometric && cameraPositioning() ? 1L : 0L);
        if (isometric) {
            h = h * 31L + cameraPlaneY();
            var shown = localPlacementActive ? null : visibleSnapshot(stage);
            h = h * 31L + (shown == null ? 0L : 1L);
            if (shown != null) {
                h = h * 31L + shown.anchorX;
                h = h * 31L + shown.anchorY;
                h = h * 31L + shown.anchorZ;
            }
        }
        h = h * 31L + (localPlacementActive ? 1L : 0L);
        h = h * 31L + (hasPreview() ? 1L : 0L);
        h = h * 31L + HologramIsoSite.guideState()
            .ordinal();
        h = h * 31L + (controlHeld() ? 1 : 0);
        h = h * 31L + (shiftHeld() ? 1 : 0);
        h = h * 31L + (altHeld() ? 1 : 0);
        h = h * 31L + HologramIsometricCamera.INSTANCE.toggleLabel()
            .hashCode();
        h = h * 31L + (HologramClientStockNative.OWNER.stopping() ? 1 : 0);
        h = h * 31L + (bgBusy ? 1L : 0L);
        h = h * 31L + stage.ordinal();
        h = h * 31L + (areaSelection != null ? areaSelection.getLong("areaSelectionSequence") : Long.MIN_VALUE);
        h = h * 31L + (stockCtx != null && HologramClientStockNative.OWNER.pendingHere(stockCtx) ? 1L : 0L);
        h = h * 31L + (HologramBackgroundTasks.ownedPlacementTask() ? 1L : 0L);
        h = h * 31L + (areaWorldContext() ? 1L : 0L);
        h = h * 31L + (areaProjectorWorld() ? 1L : 0L);
        h = h * 31L + (mc.theWorld == snapshotWorld ? 1L : 0L);
        h = h * 31L + mc.thePlayer.dimension;
        h = h * 31L + mc.thePlayer.inventory.currentItem;
        ItemStack held = mc.thePlayer.getHeldItem();
        if (held != null) {
            h = h * 31L + System.identityHashCode(held.getItem());
            h = h * 31L + held.getItemDamage();
            if (held.hasTagCompound()) {
                NBTTagCompound tag = held.getTagCompound();
                h = h * 31L + tag.getString("gtitHologramToolId")
                    .hashCode();
                h = h * 31L + tag.getString("gtitHologramPreset")
                    .hashCode();
            }
        }
        h = h * 31L + HologramLibraryClient.INSTANCE.knownQuickSource();
        if (localPlacementActive) {
            h = h * 31L + (HologramLocalPlacement.INSTANCE.display() != null ? 1L : 0L);
            h = h * 31L + (HologramLocalPlacement.INSTANCE.locked() ? 1L : 0L);
            h = h * 31L + (HologramLocalPlacement.INSTANCE.carried() ? 1L : 0L);
            h = h * 31L + HologramLocalPlacement.INSTANCE.completed();
            h = h * 31L + System.identityHashCode(HologramLocalPlacement.INSTANCE.previewPose());
        }
        h = h * 31L + mc.gameSettings.thirdPersonView;
        if (bgBusy) h = h * 31L + HologramBackgroundTasks.status()
            .hashCode();
        if (state != null) {
            h = h * 31L + state.data.getLong("planRevision");
            h = h * 31L + state.data.getLong("uiSequence");
            h = h * 31L + state.data.getLong("areaSelectionSequence");
            h = h * 31L + state.data.getInteger("job");
            h = h * 31L + (state.data.getBoolean("areaImporting") ? 1L : 0L);
            h = h * 31L + (state.data.getBoolean("areaSelecting") ? 1L : 0L);
            h = h * 31L + (state.data.getBoolean("capturePending") ? 1L : 0L);
            h = h * 31L + (state.data.getBoolean("editCanUndo") ? 1L : 0L);
            h = h * 31L + (state.data.getBoolean("draftAvailable") ? 1L : 0L);
            h = h * 31L + state.data.getString("status")
                .hashCode();
            h = h * 31L + state.data.getString("selectedPresetId")
                .hashCode();
            h = h * 31L + (positionLockPending(state) ? 1L : 0L);
            h = h * 31L + (pendingPositionLock.dismissed(state.data) ? 1L : 0L);
            if (stage == HologramWorldFlow.Stage.LOCKED) {
                int[] locked = positionLockPending(state) ? pendingPositionLock.anchor() : null;
                if (locked != null) {
                    h = h * 31L + locked[0];
                    h = h * 31L + locked[1];
                    h = h * 31L + locked[2];
                } else {
                    h = h * 31L + state.data.getInteger("x");
                    h = h * 31L + state.data.getInteger("y");
                    h = h * 31L + state.data.getInteger("z");
                }
            }
        }
        if (isometric || stage == HologramWorldFlow.Stage.MOVING
            || stage == HologramWorldFlow.Stage.AREA
            || localPlacementActive && targetAnchor != null) {
            h = h * 31L + (isometric ? displayedDepth() : previewDistance.distance());
            if (targetAnchor != null) {
                h = h * 31L + targetAnchor[0];
                h = h * 31L + targetAnchor[1];
                h = h * 31L + targetAnchor[2];
            } else {
                h = h * 31L + Long.MIN_VALUE;
            }
        }
        return h;
    }

    private static boolean handlePlacementUse(Minecraft mc) {
        var context = stockContext(mc);
        var structure = HologramClientStockNative.OWNER;
        boolean structurePending = context != null && structure.pendingHere(context);
        if (!structurePending && !HologramBackgroundTasks.ownedPlacementTask()) return false;
        if (usePressFence.consume() && shiftHeld()) {
            if (structurePending) structure.cancelHere(context, System.nanoTime());
            else HologramBackgroundTasks.cancel();
        }
        return true;
    }

    // Finish above item labels and other text HUDs, including while dragging the dock across them.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void areaGuide(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null || mc.gameSettings.hideGUI || mc.currentScreen != null) return;
        long now = System.nanoTime();
        var stockContext = stockContext(mc);
        var stock = HologramClientStockNative.OWNER;
        String placement = stockContext == null ? "" : stock.worldStatus(stockContext, now);
        boolean stockActive = (stockContext != null && stock.pendingHere(stockContext)) || !placement.isEmpty();
        if (!hasActiveClientWork(mc, stockActive)) {
            invalidateHudCache();
            return;
        }
        var phase = placement.isEmpty() ? null : stock.hudPhase();
        if (placement.isEmpty() && HologramBackgroundTasks.ownedPlacementVisible())
            placement = HologramBackgroundTasks.ownedPlacementStatus();
        boolean pending = stockContext != null && stock.pendingHere(stockContext)
            || HologramBackgroundTasks.ownedPlacementTask();
        if (placement.isEmpty() && (mc.currentScreen != null || HologramIsometricCamera.INSTANCE.transitioning()
            || HologramIsometricCamera.INSTANCE.blocksVanillaTarget())) {
            invalidateHudCache();
            return;
        }
        boolean projector = projectorWorld();
        boolean isometric = HologramIsometricCamera.INSTANCE.active();
        if (isometric && placement.isEmpty() && HologramDock.INSTANCE.draw(event.resolution, now)) {
            if (hudCacheValid) invalidateHudCache();
            HologramWorldGuide.dockGuide(event.resolution, now);
            return;
        }
        HologramWorldGuide.clearPlacementGuide();
        if (isometric) HologramDock.INSTANCE.hide();
        boolean localPlacementActive = projector && HologramLocalPlacement.INSTANCE.activeHeld()
            && !HologramLocalPlacement.INSTANCE.submitting();
        boolean onsite = projector && HologramIsoSite.ownsGuide();
        if (!isometric && !pending && (localPlacementActive || onsite && HologramIsoSite.retainedDisplay() != null))
            HologramFieldScreen.passive(event.resolution, now, event.partialTicks);
        if (onsite && placement.isEmpty()) {
            placement = HologramIsoSite.result();
            phase = HologramIsoSite.resultPhase();
        }
        if (!pending && (localPlacementActive || HologramCutClient.INSTANCE.active()
            || worldStage() == HologramWorldFlow.Stage.AREA)) {
            placement = "";
            phase = null;
        }
        boolean bgBusy = projector && HologramBackgroundTasks.busy() && !HologramBackgroundTasks.ownedPlacementTask();
        NBTTagCompound areaSelection = localAreaRenderSelection();
        if (placement.isEmpty() && !isometric && !localPlacementActive && !bgBusy) {
            NBTTagCompound cursorSelection = HologramCutClient.INSTANCE.selectionSnapshot();
            if (cursorSelection == null && areaProjectorWorld()) cursorSelection = areaSelection;
            if (cursorSelection != null) HologramWorldGuide.drawSelectionCursor(cursorSelection, event.resolution);
        }
        HologramWorldFlow.Stage stage = worldStage();
        HologramProgress worldProgress = projector ? HologramClientProgress.view("server", "") : null;
        HologramProgress snapshotProgress = projector ? HologramClientProgress.view("snapshot", "") : null;
        HologramProgress libraryProgress = projector ? HologramLibraryClient.INSTANCE.progress() : null;
        int[] targetAnchor = null;
        if (localPlacementActive && placement.isEmpty() && !bgBusy) {
            targetAnchor = HologramLocalPlacement.INSTANCE.presentedAnchor();
        } else if (placement.isEmpty() && !localPlacementActive && !bgBusy) {
            if (isometric && !HologramCutClient.INSTANCE.cameraContext()
                && areaSelection == null
                && !areaProjectorWorld()
                && stage == HologramWorldFlow.Stage.MOVING) {
                targetAnchor = cameraPositioning() ? movingAnchor(state) : worldTarget(false).anchor;
            } else if (!isometric && areaSelection == null
                && projector
                && state != null
                && mc.theWorld == snapshotWorld
                && (stage == HologramWorldFlow.Stage.MOVING || stage == HologramWorldFlow.Stage.AREA)) {
                    targetAnchor = stage == HologramWorldFlow.Stage.AREA ? areaSelectionAnchor() : movingAnchor(state);
                }
        }
        boolean cacheable = !HologramCutClient.INSTANCE.active() && !HologramCutClient.INSTANCE.busy();
        int scaledW = event.resolution.getScaledWidth();
        int scaledH = event.resolution.getScaledHeight();
        int scaleF = event.resolution.getScaleFactor();
        long resGen = HologramPreviewAssets.resourceGeneration();
        long langGen = hudLanguageGeneration;
        String lang = mc.gameSettings != null && mc.gameSettings.language != null ? mc.gameSettings.language : "";
        long progressRev = cacheable ? computeHudProgressRevision(worldProgress, snapshotProgress, libraryProgress, now)
            : 0L;
        long stateDigest = cacheable
            ? computeHudStateDigest(
                mc,
                stockContext,
                projector,
                isometric,
                localPlacementActive,
                bgBusy,
                stage,
                areaSelection,
                targetAnchor)
            : 0L;
        if (cacheable && hudCacheValid
            && hudScaledWidth == scaledW
            && hudScaledHeight == scaledH
            && hudScaleFactor == scaleF
            && hudResourceGeneration == resGen
            && hudCachedLanguageGeneration == langGen
            && hudLanguageCode.equals(lang)
            && hudStateRef == state
            && hudLocalAreaViewRef == areaSelection
            && hudScreenRef == mc.currentScreen
            && hudStateDigest == stateDigest
            && hudProgressRevision == progressRev
            && hudPlacementStatus.equals(placement)) {
            HologramWorldGuide.draw(hudLines, event.resolution, placement, phase);
            return;
        }
        hudLines.clear();
        populateAreaGuide(
            mc,
            event.resolution,
            stockContext,
            stock,
            pending,
            now,
            projector,
            isometric,
            localPlacementActive,
            bgBusy,
            stage,
            areaSelection,
            worldProgress,
            snapshotProgress,
            libraryProgress,
            targetAnchor);
        if (projector && !pending && !bgBusy && !HologramCutClient.INSTANCE.active())
            hudLines.add(HologramOrderClient.hint());
        if (cacheable) {
            hudCacheValid = true;
            hudScaledWidth = scaledW;
            hudScaledHeight = scaledH;
            hudScaleFactor = scaleF;
            hudResourceGeneration = resGen;
            hudCachedLanguageGeneration = langGen;
            hudLanguageCode = lang;
            hudStateRef = state;
            hudLocalAreaViewRef = areaSelection;
            hudScreenRef = mc.currentScreen;
            hudStateDigest = stateDigest;
            hudProgressRevision = progressRev;
            hudPlacementStatus = placement;
        } else {
            hudCacheValid = false;
        }
        HologramWorldGuide.draw(hudLines, event.resolution, placement, phase);
    }

    private static boolean hasPreview() {
        return HologramIsoSite.hasTarget() || HologramLocalPlacement.INSTANCE.active()
            || HologramLocalControllerGhost.retained();
    }

    private static void populateAreaGuide(Minecraft mc, net.minecraft.client.gui.ScaledResolution resolution,
        HologramClientStockNative.Context stockContext, HologramClientStockNative.Flow stock, boolean pending, long now,
        boolean projector, boolean isometric, boolean localPlacementActive, boolean bgBusy,
        HologramWorldFlow.Stage stage, NBTTagCompound areaSelection, HologramProgress worldProgress,
        HologramProgress snapshotProgress, HologramProgress libraryProgress, int[] targetAnchor) {
        java.util.List<String> lines = hudLines;
        if (pending) {
            if (projector && !stock.stopping()
                && ((stockContext != null && stock.pendingHere(stockContext))
                    || HologramBackgroundTasks.ownedPlacementTask()))
                lines.add(text("worldGuideStopPlacement", "Shift + right-click: stop placement"));
            if (projector && !isometric && hasPreview()) lines.add(text("guide.hidePreview", "Esc: hide preview"));
            return;
        }
        if (mc.currentScreen != null) return;
        if (projector && HologramIsoSite.ownsGuide() && isometric) {
            HologramIsoSite.guide(lines, true);
            lines.add(text(HologramFieldScreen.retainsSite() ? "guide.backPanel" : "guide.siteExit", "Esc: back"));
            return;
        }
        if (isometric) {
            HologramIsometricCamera.INSTANCE.guide(lines);
            cameraGuide(lines, targetAnchor, now);
            String key = HologramIsometricCamera.INSTANCE.planeLabel();
            if (cameraPlaneY() >= 0) lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    text("camera.planeOn", "Y %d · Alt+scroll: change Y · %s: release"),
                    planeY,
                    key));
            else if (cameraPositioning() || areaProjectorWorld() || HologramCutClient.INSTANCE.selecting())
                lines.add(String.format(text("camera.planeOff", "%s: fix Y · Alt+scroll: depth"), key));
            return;
        }
        if (projector && HologramIsoSite.ownsGuide()) {
            HologramIsoSite.guide(lines, false);
            return;
        }
        if (localPlacementActive) {
            var local = HologramLocalPlacement.INSTANCE;
            lines.add(
                local.display() == null ? text("guide.preparing", "Preparing preview…")
                    : local.locked() ? text("guide.fpsLocked", "Shift+right-click: check materials · Unlock in sidebar")
                        : text("guide.fpsMoving", "Aim to move · Right-click to lock"));
            lines.add(text("guide.fpsRotate", "R: rotate · Ctrl+R: tilt · Esc: cancel"));
            if (targetAnchor != null && local.display() != null) {
                var size = HologramProjectionHud
                    .measure(HologramAdjustPick.bounds(local.display(), targetAnchor, local.previewPose()));
                if (size != null) lines.add(
                    String.format(java.util.Locale.ROOT, text("guide.size", "%d×%d×%d"), size.x, size.y, size.z) + " · "
                        + HologramWorldGuide.targetLine(local.completed(), targetAnchor));
            }
            if (local.locked()) {
                lines.add(text("guide.fpsNudge", "Arrows: nudge · Alt+Up/Down: height"));
                if (!shiftHeld() && !altHeld() && HologramIsoStructure.INSTANCE.available())
                    lines.add(text("guide.pickCell", "Right-click: swap, clear or choose a hatch"));
                if (!altHeld()) addIsoOffer(lines, mc, local.display(), now);
            }
            if (altHeld() && HologramLocalPlacement.INSTANCE.carried())
                lines.add(HologramControllerPicker.word("quick_help"));
            return;
        }
        if (bgBusy) {
            lines.add(HologramBackgroundTasks.status());
            lines.add(text("worldGuideBackground", "Right-click: return to the current task"));
            return;
        }
        if (projector && worldProgress != null) lines.add(HologramProgressView.summary(worldProgress, now));
        if (projector && snapshotProgress != null && (worldProgress == null || !snapshotProgress.complete))
            lines.add(HologramProgressView.summary(snapshotProgress, now));
        if (projector && HologramJobVisuals.waitingForFull()) lines.add(HologramProgressView.phase("job.visualLag"));
        if (projector && libraryProgress != null) lines.add(HologramProgressView.summary(libraryProgress, now));
        if (HologramCutClient.INSTANCE.guide(lines)) return;
        if (projector && HologramLibraryClient.INSTANCE.quickInProgress()) lines.add(
            HologramLibraryClient.INSTANCE.status() + " · "
                + HologramLibraryClient.bytes(HologramLibraryClient.INSTANCE.progressBytes())
                + " / "
                + HologramLibraryClient.bytes(HologramLibraryClient.INSTANCE.totalBytes()));
        if (stage == HologramWorldFlow.Stage.WORKSPACE) {
            if (projector && !HologramLibraryClient.INSTANCE.quickInProgress()) idleGuide(lines);
            return;
        }
        if (stage == HologramWorldFlow.Stage.AREA && (localArea != null || areaWorldContext())
            && !areaProjectorWorld()) {
            lines.add(text("worldGuideAreaPaused", "Selection paused · Hold the same projector"));
            return;
        }
        if (areaSelection != null) {
            if (localAreaCapture != null) {
                lines.add(
                    text("worldGuideAreaImport", "Importing selected area") + " " + localAreaCapture.progress() + "%");
                return;
            }
            lines.add(
                text(
                    isometric ? "worldGuideArea.camera" : "worldGuideArea",
                    "Select corners locally; Shift + right-click imports; Esc cancels"));
            HologramWorldGuide.selectionGuide(lines, areaSelection);
            return;
        }
        if (!projector || state == null || mc.theWorld != snapshotWorld) {
            lines.clear();
            return;
        }
        areaSelection = state.data;
        String key = state.data.getBoolean("areaImporting") ? "worldGuideAreaImport"
            : stage == HologramWorldFlow.Stage.AREA ? "worldGuideArea"
                : stage == HologramWorldFlow.Stage.MOVING ? "worldGuideMoving"
                    : stage == HologramWorldFlow.Stage.LOCKED ? "worldGuideLocked"
                        : stage == HologramWorldFlow.Stage.JOB ? "worldGuideJob" : "worldGuideIdle";
        lines.add(
            positionLockPending(state)
                ? text("worldGuideLockPending", "Position locked; checking with the server… Esc cancels")
                : text(isometric ? key + ".camera" : key, "Left-click: select / lock / confirm"));
        if (stage == HologramWorldFlow.Stage.AREA && !state.data.getBoolean("areaImporting")) {
            net.minecraft.nbt.NBTTagList regions = areaSelection.getTagList("areaRegions", 10);
            int subtracted = 0;
            for (int i = 0; i < regions.tagCount(); i++) if ("subtract".equals(
                regions.getCompoundTagAt(i)
                    .getString("mode")))
                subtracted++;
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    text("worldGuideAreaRegions", "Regions %d, subtract %d"),
                    regions.tagCount() - subtracted,
                    subtracted));
            HologramWorldGuide.selectionGuide(lines, areaSelection);
        }
        if (stage == HologramWorldFlow.Stage.MOVING || stage == HologramWorldFlow.Stage.AREA) {
            int[] anchor = targetAnchor != null ? targetAnchor
                : stage == HologramWorldFlow.Stage.AREA ? areaSelectionAnchor() : movingAnchor(state);
            if (anchor == null)
                lines.add(text("camera.noTarget", "No valid displayed target / target chunk is not loaded"));
            else lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    text("worldGuideTarget", "Distance %d | Target %d, %d, %d | Alt + scroll: distance"),
                    isometric ? cameraOffset : previewDistance.distance(),
                    anchor[0],
                    anchor[1],
                    anchor[2]));
            String status = HologramUiText.reason(state.data.getString("status"));
            if (!status.isEmpty()) lines.add(status);
        } else if (stage == HologramWorldFlow.Stage.LOCKED) {
            int[] anchor = positionLockPending(state) ? pendingPositionLock.anchor()
                : new int[] { state.data.getInteger("x"), state.data.getInteger("y"), state.data.getInteger("z") };
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    text("worldGuideLockedTarget", "Locked target %d, %d, %d"),
                    anchor[0],
                    anchor[1],
                    anchor[2]));
            String status = HologramUiText.reason(state.data.getString("status"));
            if (!positionLockPending(state) && !status.isEmpty()) lines.add(status);
            if (!isometric && !positionLockPending(state)) addIsoOffer(lines, mc, state.session, now);
        }
    }

    private static MiaoVisonLiteRenderer.WorldRenderWitness visibleSnapshot(HologramWorldFlow.Stage stage) {
        if (stage != HologramWorldFlow.Stage.MOVING && stage != HologramWorldFlow.Stage.LOCKED) return null;
        var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        return shown != null && shown.state == state && !HologramCutClient.INSTANCE.cameraContext() ? shown : null;
    }

    /** The active camera shows its own gestures, without ordinary-view or unrelated tool guidance. */
    private static void cameraGuide(java.util.List<String> lines, int[] cachedTarget, long now) {
        var shown = visibleSnapshot(worldStage());
        NBTTagCompound selection = HologramCutClient.INSTANCE.selectionSnapshot();
        if (selection == null && areaProjectorWorld()) selection = localAreaRenderSelection();
        if (selection == null && areaProjectorWorld() && state != null) selection = state.data;
        if (selection != null) {
            lines.clear();
            HologramWorldGuide.selectionGuide(lines, selection);
            var cut = HologramCutClient.INSTANCE;
            if (cut.cutMode() && cut.selecting()) {
                String notice = cut.directoryNotice();
                if (!notice.isEmpty()) lines.add(notice + " · " + HologramCutClient.text("recoveryCamera"));
            }
            return;
        } else if (HologramCutClient.INSTANCE.cameraContext()) {
            HologramCutClient.INSTANCE.guide(lines);
        } else if (worldStage() == HologramWorldFlow.Stage.WORKSPACE) {
            if (HologramCutClient.INSTANCE.mode() == HologramCutInput.Mode.BLUEPRINT)
                lines.add(text("camera.workspace", "Ctrl+left: open workspace"));
            return;
        } else if (worldStage() == HologramWorldFlow.Stage.LOCKED) {
            lines.add(text("camera.placementLocked", "Ctrl+left: review materials · Ctrl+Shift+left: unlock"));
            if (cachedTarget != null && shown == null) lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    text("worldGuideLockedTarget", "Locked target %d, %d, %d"),
                    cachedTarget[0],
                    cachedTarget[1],
                    cachedTarget[2]));
        } else if (worldStage() == HologramWorldFlow.Stage.MOVING) {
            lines.add(text("camera.placementMoving", "Ctrl+left: lock · R: turn · Ctrl+R: tilt"));
        }
        HologramProgress progress = HologramClientProgress.view("server", "");
        String status = HologramCutClient.INSTANCE.cameraContext() ? HologramCutClient.INSTANCE.cameraStatus()
            : progress == null ? "" : HologramProgressView.summary(progress, now);
        if (!status.isEmpty()) lines.add(status);
        else if (cameraPositioning() && shown == null) {
            int[] target = HologramCutClient.INSTANCE.cameraContext() ? cutAnchor(true) : cachedTarget;
            lines.add(
                target == null ? text("camera.noTarget", "No visible loaded target / camera updating")
                    : String.format(
                        java.util.Locale.ROOT,
                        cameraPlaneY() >= 0 ? text("camera.planeTarget", "Target %d, %d, %d")
                            : text("camera.target", "Target %d, %d, %d | Depth %d"),
                        target[0],
                        target[1],
                        target[2],
                        displayedDepth()));
        }
        if (shown != null) HologramWorldGuide.snapshotReadout(lines, shown);
    }

    private static int displayedDepth() {
        return altHeld() ? cameraOffset : 0;
    }

    /** Only observed local metadata: no catalog requests, file access, or snapshot/preview preparation. */
    private static void idleGuide(java.util.List<String> lines) {
        Minecraft mc = Minecraft.getMinecraft();
        ItemStack held = mc.thePlayer.getHeldItem();
        NBTTagCompound tag = held.hasTagCompound() ? held.getTagCompound() : null;
        String toolId = tag == null ? "" : tag.getString("gtitHologramToolId");
        boolean sameTool = state != null && mc.theWorld == snapshotWorld
            && mc.thePlayer.dimension == state.data.getInteger("dimension")
            && !toolId.isEmpty()
            && toolId.equals(state.data.getString("toolId"));
        lines.add(
            com.miaokatze.miaokatzecore.api.ui.hud.MiaoTopHUD.Tone.TITLE.paint(HologramCutClient.text("blueprint")));
        if (state != null && state.data.getBoolean("capturePending")) return;
        if (controlHeld()) {
            lines.add(text("worldGuideCutStorage", "Ctrl+Shift+right-click: open stored cuts"));
            return;
        }
        if (!altHeld()) {
            lines.add(
                text(
                    "worldGuideOpen",
                    "Right-click: workspace · Shift+right-click: inspect controller or switch modes"));
            HologramIsometricCamera.INSTANCE.guide(lines);
            if (shiftHeld()) HologramCutClient.INSTANCE.idleGuide(lines);
            else if (sameTool && state.data.getBoolean("editCanUndo"))
                lines.add(text("worldGuideUndo", "Right-click: return to the editor to undo planning changes"));
            else if (sameTool && state.data.getBoolean("draftAvailable"))
                lines.add(text("worldGuideDraft", "Saved controller draft · Right-click: return to the workspace"));
            return;
        }
        boolean lastBlueprint = HologramLibraryClient.INSTANCE.knownQuickSource() == 1
            || tag != null && !tag.getString("gtitHologramPreset")
                .isEmpty();
        if (!lastBlueprint && sameTool) lastBlueprint = !state.data.getString("selectedPresetId")
            .isEmpty();
        lines.add(
            lastBlueprint ? text("worldGuideLast", "Alt+right-click: preview the last blueprint")
                : text("worldGuideChooseFirst", "Choose a blueprint in the workspace to prepare quick placement"));
        HologramCutClient.INSTANCE.idleGuide(lines);
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        syncSnapshotWorld();
        HologramOrderSnapshot.tick(mc);
        boolean active = hasActiveClientWork(mc);
        if (!active && !wasActiveClientWork && !inputScreenChanged) return;
        wasActiveClientWork = active;
        HologramIsometricCamera.INSTANCE.tick();
        HologramFieldScreen.tickOwner();
        HologramPlacementView.tick();
        HologramIsoSite.tick();
        HologramBackgroundTasks.tick();
        installDecoded(snapshotInbox.poll());
        prepareSnapshotStep();
        advanceSnapshotFlow();
        HologramLibraryClient.INSTANCE.tick();
        HologramLocalPlacement.INSTANCE.tick();
        HologramIsoStructure.INSTANCE.tickDirect();
        HologramWorldTools.releaseLayer();
        HologramCutClient.INSTANCE.tick();
        HologramLocalControllerGhost.tickHeld(mc);
        advanceLocalAreaCapture(mc);
        boolean changed = observeInput(inputContext, mc.currentScreen, inputScreenChanged);
        // Survive focus, screens and stack synchronization, but never carry a work plane to another projector.
        if (changed && planeTool != null && observeInput(planeTool, null, false)) resetCameraOffset();
        changed |= inputContext.observeFocus(worldInputFocused());
        inputScreenChanged = false;
        usePressFence.observe(
            HologramIsometricCamera.INSTANCE.active()
                ? org.lwjgl.input.Mouse.isCreated() && org.lwjgl.input.Mouse.isButtonDown(0)
                : mc.gameSettings.keyBindUseItem.getIsKeyPressed(),
            changed);
        syncPreviewDistance();
        if (HologramBackgroundTasks.busy()) return;
        if (HologramCutClient.INSTANCE.active()) return;
        boolean cameraBlocked = !worldInputFocused() || HologramIsometricCamera.INSTANCE.blocksWorldInput();
        boolean rotate = rotationKey
            .sample(Keyboard.isCreated() && Keyboard.isKeyDown(Keyboard.KEY_R), changed || cameraBlocked);
        if (cameraBlocked) {
            HologramLocalPlacement.INSTANCE.input(false, true);
            areaSelectionInput.tick(localArea, false);
            lockedNudge(mc, true);
            return;
        }
        if (HologramLocalPlacement.INSTANCE.activeHeld()) {
            HologramLocalPlacement.INSTANCE.input(projectorWorld(), changed);
            if (projectorWorld() && rotate) HologramLocalPlacement.INSTANCE.turn(controlHeld());
            return;
        }
        lockedNudge(mc, changed);
        if (areaSelectionInput.tick(localArea, areaProjectorWorld() && !localAreaFinishing)) localAreaView = null;
        if (!projectorWorld() || state == null || mc.theWorld != snapshotWorld) return;
        if (!rotate
            || HologramWorldFlow.intent(worldStage(), HologramWorldFlow.Gesture.ROTATE)
                != HologramWorldFlow.Intent.ROTATE
            || state.data.getBoolean("capturePending")
            || state.cells.isEmpty()) return;
        NBTTagCompound request = new NBTTagCompound();
        request.setString("session", state.session);
        request.setLong("planRevision", state.data.getLong("planRevision"));
        request.setString("op", "rotateVirtual");
        request.setBoolean(
            "vertical",
            Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL));
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void progressFrame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        Minecraft mc = Minecraft.getMinecraft();
        boolean screenOpen = mc != null && mc.currentScreen instanceof HologramScreen;
        boolean libraryFrameActive = HologramLibraryClient.INSTANCE.hasActiveDisplayFrame();
        boolean active = screenOpen || libraryFrameActive || hasActiveClientWork(mc);
        if (!active && !progressFrameWasActive) return;
        progressFrameWasActive = active;
        if (libraryFrameActive) HologramLibraryClient.INSTANCE.advanceFrame();
        if (screenOpen) {
            HologramScreen workbench = (HologramScreen) mc.currentScreen;
            workbench.ui.library.advanceLocalWorkspaceFrame();
            workbench.advanceLocalController();
        }
    }

    static double nudgeYaw(Minecraft mc) {
        if (HologramIsometricCamera.INSTANCE.active()) {
            var frame = HologramIsometricCamera.INSTANCE.pickFrame();
            return frame == null ? Double.NaN : HologramIsometricCamera.INSTANCE.nudgeYaw(frame);
        }
        var entity = mc.renderViewEntity == null ? mc.thePlayer : mc.renderViewEntity;
        return entity == null ? Double.NaN : entity.rotationYaw;
    }

    private void lockedNudge(Minecraft mc, boolean contextChanged) {
        boolean enabled = projectorWorld() && state != null
            && !HologramIsometricCamera.INSTANCE.blocksWorldInput()
            && mc.theWorld == snapshotWorld
            && worldStage() == HologramWorldFlow.Stage.LOCKED
            && !positionLockPending(state)
            && state.data.getInteger("job") == 0
            && !state.data.getBoolean("capturePending")
            && !state.cells.isEmpty();
        long tick = mc.theWorld == null ? 0 : mc.theWorld.getTotalWorldTime();
        String currentSession = enabled ? state.session : "";
        boolean changed = contextChanged || !nudgeInputSession.equals(currentSession);
        if (!enabled && !changed && queuedRepeatKey < 0) return;
        nudgeInputSession = currentSession;
        nudgeDispatch
            .sync(currentSession, state == null ? -1 : state.data.getLong("planRevision"), tick, changed || !enabled);
        if (changed || !enabled) queuedRepeatKey = -1;
        int fired = -1, pressed = 0;
        boolean repeat = false;
        boolean repeatHeld = queuedRepeatKey < 0;
        for (int i = 0; i < NUDGE_KEYS.length; i++) {
            boolean held = Keyboard.isCreated() && Keyboard.isKeyDown(NUDGE_KEYS[i]);
            if (i == queuedRepeatKey) repeatHeld = held;
            if (held) pressed++;
            if (nudgeKeys[i].sample(held, enabled, changed, tick)) {
                fired = i;
                repeat = nudgeKeys[i].repeated();
            }
        }
        if (pressed == 0 || !repeatHeld) nudgeDispatch.releaseRepeats();
        if (!enabled) return;
        if (fired >= 0 && pressed == 1) {
            double yaw = nudgeYaw(mc);
            if (!Double.isFinite(yaw)) return;
            HologramWorldFlow.Nudge direction = HologramCutInput.nudgeDirection(fired, altHeld());
            nudgeDispatch.queue(HologramWorldFlow.nudgeOffset(yaw, direction), repeat);
            queuedRepeatKey = repeat ? fired : -1;
        }
        int[] offset = nudgeDispatch.poll(state.data.getLong("planRevision"), tick);
        if (offset == null) return;
        queuedRepeatKey = -1;
        NBTTagCompound request = new NBTTagCompound();
        request.setString("action", "nudgeVirtualPosition");
        request.setString("session", state.session);
        request.setLong("planRevision", state.data.getLong("planRevision"));
        request.setInteger("dx", offset[0]);
        request.setInteger("dy", offset[1]);
        request.setInteger("dz", offset[2]);
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
    }

    @SubscribeEvent
    public void cutWorldKey(InputEvent.KeyInputEvent event) {
        if (!worldInputFocused()) return;
        if (HologramOrderClient.keyInput()) return;
        if (escapePressed()) {
            if (worldEscapeKeyTime == Keyboard.getEventNanoseconds()) return;
            if (HologramIsometricCamera.INSTANCE.active()) {
                HologramIsometricCamera.INSTANCE.escapeFromKey();
                return;
            }
        }
        if (HologramIsometricCamera.INSTANCE.transitioning()) return;
        var camera = HologramIsometricCamera.INSTANCE;
        if (Keyboard.isCreated() && Keyboard.getEventKeyState()
            && !Keyboard.isRepeatEvent()
            && camera.fieldKey(Keyboard.getEventKey())
            && !camera.active()) {
            HologramFieldScreen.begin();
            return;
        }
        if (Keyboard.isCreated() && Keyboard.getEventKey() == Keyboard.KEY_DELETE) {
            boolean enabled = areaProjectorWorld() && localArea != null
                && !localAreaFinishing
                && !HologramBackgroundTasks.busy()
                && !HologramCutClient.INSTANCE.active()
                && Minecraft.getMinecraft().inGameHasFocus;
            if (areaSelectionInput.deleteKey(localArea, enabled, Keyboard.getEventKeyState(), Keyboard.isRepeatEvent()))
                localAreaView = null;
        }
        HologramCutClient.INSTANCE.keyInput();
    }

    private static boolean escapePressed() {
        return Keyboard.isCreated() && Keyboard.getEventKey() == Keyboard.KEY_ESCAPE
            && Keyboard.getEventKeyState()
            && !Keyboard.isRepeatEvent();
    }

    /** Intercept only the world's pause menu; chat and other screens retain their own Escape behavior. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void worldEscape(GuiOpenEvent event) {
        // Only the renderer's automatic lost-focus menu is transient. Actual Esc/E and other GUIs keep their exits.
        if (event.gui instanceof GuiIngameMenu
            && com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks.isAutomaticPause()) {
            inputScreenChanged = true;
            return;
        }
        clearCutWorkspaceOpening();
        inputScreenChanged = true;
        var camera = HologramIsometricCamera.INSTANCE;
        if (event.gui instanceof GuiIngameMenu && (camera.active() || camera.transitioning())) {
            if (worldInputFocused() && escapePressed()) {
                // Forge publishes GuiOpenEvent before FML's non-cancelable KeyInputEvent for the same Escape.
                worldEscapeKeyTime = Keyboard.getEventNanoseconds();
                if (camera.active()) camera.escapeFromKey();
                event.setCanceled(true);
            } else if (camera.active()) camera.close();
            // Opening a menu from code must not also cancel a locked placement or a selection.
            return;
        }
        if (event.gui != null && camera.active() && !camera.keepsGui(event.gui)) camera.close();
        previewDistance.sync(false, null, "");
        // Only a physical world Escape owns a preview. Programmatic menus must never stop work.
        if (!(event.gui instanceof GuiIngameMenu) || !worldInputFocused() || !escapePressed()) return;
        worldEscapeKeyTime = Keyboard.getEventNanoseconds();
        if (HologramCutClient.INSTANCE.escape(event)) return;
        // Retained previews can outlive reach, the held slot and even the server response.
        // Consume one layer only. A second press must be able to reach the vanilla menu.
        if (HologramLibraryClient.INSTANCE.cancelQuickPlacement() || HologramIsoSite.dismiss()
            || HologramLocalPlacement.INSTANCE.dismissPreview()
            || HologramLocalControllerGhost.dismiss()) {
            invalidateHudCache();
            event.setCanceled(true);
            return;
        }
        if (localArea != null) {
            // A parked selection belongs to the original tool. Its discard dialog would be inoperable.
            if (localAreaContext() && !HologramBackgroundTasks.busy()) requestAreaDiscard(event);
            return;
        }
        if (state == null) return;
        HologramWorldFlow.Intent intent = HologramWorldFlow.intent(worldStage(), HologramWorldFlow.Gesture.ESCAPE);
        if (intent == HologramWorldFlow.Intent.CANCEL_AREA) {
            if (areaProjectorWorld() && !HologramBackgroundTasks.busy() && !state.data.getBoolean("areaImporting"))
                requestAreaDiscard(event);
        } else if (intent == HologramWorldFlow.Intent.CANCEL_PLACEMENT) {
            event.setCanceled(true);
            worldAction("cancelVirtualPlacement");
        }
    }

    /** This is reached only after camera/placement Escape layers have had their turn. */
    private static void requestAreaDiscard(GuiOpenEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        pauseUnsubmittedLocalAreaFinish();
        final com.miaokatze.gtmb.hologram.HologramAreaSelection selection = localArea;
        boolean content = selection != null ? selection.hasSelectionContent()
            : state != null && selectionHasContent(state.data);
        if (!content || HologramEditorPreferences.get(mc.mcDataDir)
            .selectionDiscardSuppressed()) {
            event.setCanceled(true);
            worldAction("cancelAreaSelection");
            return;
        }
        final Object world = mc.theWorld, connection = mc.getNetHandler();
        final long epoch = localAreaEpoch;
        final HologramState snapshot = state;
        final ItemStack held = mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        final Object item = held == null ? null : held.getItem();
        final int damage = held == null ? 0 : held.getItemDamage();
        final int slot = mc.thePlayer == null ? -1 : mc.thePlayer.inventory.currentItem;
        final int dimension = mc.thePlayer == null ? 0 : mc.thePlayer.dimension;
        final String tool = held == null || !held.hasTagCompound() ? ""
            : held.getTagCompound()
                .getString("gtitHologramToolId");
        event.gui = new HologramSelectionDiscardScreen(() -> {
            Minecraft current = Minecraft.getMinecraft();
            ItemStack currentHeld = current.thePlayer == null ? null : current.thePlayer.getHeldItem();
            if (current.theWorld != world || current.getNetHandler() != connection
                || current.thePlayer == null
                || current.thePlayer.dimension != dimension
                || current.thePlayer.inventory.currentItem != slot
                || currentHeld == null
                || currentHeld.getItem() != item
                || currentHeld.getItemDamage() != damage
                || !HologramInputContext.selectionTool(
                    tool,
                    currentHeld.hasTagCompound() ? currentHeld.getTagCompound()
                        .getString("gtitHologramToolId") : ""))
                return false;
            return selection != null
                ? localArea == selection && localAreaEpoch == epoch && localAreaContext() && !localAreaFinishing
                : localArea == null && selectionDiscardSnapshotMatches(snapshot, state)
                    && snapshotWorld == world
                    && state.data.getBoolean("areaSelecting");
        }, () -> worldAction("cancelAreaSelection"), () -> {
            if (selection != null) {
                selection.deleteLatest();
                localAreaView = null;
            } else {
                // Normally registration has already materialized the local selection. Preserve the
                // same bounded geometry path for a server-only selection captured before that point.
                com.miaokatze.gtmb.hologram.HologramAreaSelection restored = new com.miaokatze.gtmb.hologram.HologramAreaSelection();
                try {
                    restored.readSnapshot(snapshot.data);
                    beginLocalAreaSelection();
                    if (localArea == null) return;
                    localArea = restored;
                    localArea.deleteLatest();
                    localAreaView = null;
                } catch (java.io.IOException invalid) {
                    selectionNotice(invalid.getMessage());
                }
            }
        });
    }

    /** Escape can cancel capture without discarding the editable selection. */
    static void pauseUnsubmittedLocalAreaFinish() {
        if (localAreaCapture != null) localAreaCapture.close();
        localAreaCapture = null;
        localAreaFinishing = false;
    }

    /** Metadata publication may replace the DTO while the same authoritative selection is still current. */
    static boolean selectionDiscardSnapshotMatches(HologramState captured, HologramState current) {
        if (captured == null || current == null || !captured.session.equals(current.session)) return false;
        NBTTagCompound before = captured.data, now = current.data;
        return now.getBoolean("areaSelecting") && !now.getBoolean("areaImporting")
            && before.getInteger("dimension") == now.getInteger("dimension")
            && HologramInputContext.selectionTool(before.getString("toolId"), now.getString("toolId"))
            && before.getLong("planRevision") == now.getLong("planRevision")
            && before.getLong("uiSequence") == now.getLong("uiSequence")
            && before.getLong("areaSelectionSequence") == now.getLong("areaSelectionSequence");
    }

    static boolean selectionHasContent(NBTTagCompound selection) {
        return selection != null && (selection.getTagList("areaRegions", 10)
            .tagCount() > 0 || selection.getIntArray("areaPoints").length > 0
            || selection.getIntArray("areaPolygon").length > 0);
    }

    static void worldAction(String action) {
        boolean exitPlacement = "cancelVirtualPlacement".equals(action);
        if (!exitPlacement && HologramBackgroundTasks.busy()) return;
        if ("finishAreaSelection".equals(action)) {
            if (localArea == null || !localAreaContext() || localAreaFinishing || localArea.continuousActive()) return;
            Minecraft mc = Minecraft.getMinecraft();
            try {
                localAreaCapture = new com.miaokatze.gtmb.hologram.HologramLocalAreaCapture(
                    mc.theWorld,
                    mc.thePlayer.dimension,
                    localArea,
                    mc.thePlayer);
                localAreaFinishing = true;
            } catch (java.io.IOException invalid) {
                selectionNotice(invalid.getMessage());
            }
            return;
        }
        if ("cancelAreaSelection".equals(action) && localArea != null) {
            pauseUnsubmittedLocalAreaFinish();
            localArea = null;
            localAreaView = null;
            return;
        }
        NBTTagCompound request = new NBTTagCompound();
        request.setString("action", action);
        if (state != null) {
            request.setString("session", state.session);
            request.setLong("planRevision", state.data.getLong("planRevision"));
        }
        boolean dismiss = exitPlacement || "cancelAreaSelection".equals(action);
        if (dismiss) {
            if (state == null || state.session.isEmpty()) return;
            dismissRootView(state.session, state.data.getLong("uiSequence"));
            pendingPositionLock.cancel(request);
            HologramRenderer.releaseWorldFor(state);
            invalidateHudCache();
            if (!projectorWorld() || HologramBackgroundTasks.busy()
                || !state.data.getString("executionRequestId")
                    .isEmpty())
                return;
        }
        HologramClient.stampSemanticRevision(request);
        try {
            HologramNetwork.sendAction(request);
        } catch (RuntimeException failure) {
            if (!dismiss) throw failure;
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Preview closed locally while disconnected", failure);
        }
    }

    public static void beginAreaSelection() {
        if (HologramBackgroundTasks.busy()) return;
        Minecraft.getMinecraft()
            .displayGuiScreen(null);
        beginLocalAreaSelection();
    }

    private static void beginLocalAreaSelection() {
        if (localArea != null && localAreaContext()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null) return;
        ItemStack held = mc.thePlayer.getHeldItem();
        if (!com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector.isProjector(held)) return;
        HologramIsoSite.clear(false);
        localArea = new com.miaokatze.gtmb.hologram.HologramAreaSelection();
        localAreaEpoch++;
        localAreaView = null;
        localAreaWorld = mc.theWorld;
        localAreaItem = held.getItem();
        localAreaSlot = mc.thePlayer.inventory.currentItem;
        localAreaDamage = held.getItemDamage();
        localAreaDimension = mc.thePlayer.dimension;
        localAreaTool = held.hasTagCompound() ? held.getTagCompound()
            .getString("gtitHologramToolId") : "";
        localAreaSession = "local-area:" + localAreaEpoch;
        localAreaFinishing = false;
    }

    private static boolean localAreaContext() {
        Minecraft mc = Minecraft.getMinecraft();
        ItemStack held = mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        return mc.theWorld == localAreaWorld && mc.thePlayer != null
            && mc.thePlayer.dimension == localAreaDimension
            && held != null
            && held.getItem() == localAreaItem
            && held.getItemDamage() == localAreaDamage
            && mc.thePlayer.inventory.currentItem == localAreaSlot
            && HologramInputContext.selectionTool(
                localAreaTool,
                held.hasTagCompound() ? held.getTagCompound()
                    .getString("gtitHologramToolId") : "");
    }

    /** The production point path is pure geometry; it neither reads a world block nor sends a packet. */
    static boolean localAreaPoint(int point, int x, int y, int z, String mode) {
        if (localAreaFinishing || !localAreaContext()) return false;
        if (localArea == null) return false;
        try {
            localArea.worldPoint(point, x, y, z);
            localAreaView = null;
            return true;
        } catch (java.io.IOException invalid) {
            Minecraft.getMinecraft().thePlayer
                .addChatMessage(new net.minecraft.util.ChatComponentText(invalid.getMessage()));
            return false;
        }
    }

    static boolean undoLocalAreaSelection() {
        if (localArea == null || localAreaFinishing || !localAreaContext()) return false;
        localArea.undoRegion();
        localAreaView = null;
        return true;
    }

    /** Detached, bounded geometry for the overlay and diagnostics; never an editable/authoritative snapshot. */
    static NBTTagCompound localAreaSelection() {
        NBTTagCompound view = localAreaRenderSelection();
        return view == null ? null : (NBTTagCompound) view.copy();
    }

    static NBTTagCompound localAreaRenderSelection() {
        if (localArea == null || !localAreaContext()) return null;
        if (localAreaView == null) {
            localAreaView = localArea.snapshot();
            localAreaView.setBoolean("areaSelecting", true);
            localAreaView.setString("session", localAreaSession);
            localAreaView.setString("areaToolId", localAreaTool);
            localAreaView.setInteger("dimension", localAreaDimension);
        }
        return localAreaView;
    }

    private static void advanceLocalAreaCapture(Minecraft mc) {
        if (localAreaCapture == null) return;
        if (!localAreaContext()) {
            pauseUnsubmittedLocalAreaFinish();
            return;
        }
        if (mc.currentScreen != null) return;
        try {
            var finished = localAreaCapture.step(4096, 3_000_000L);
            if (finished == null) return;
            pauseUnsubmittedLocalAreaFinish();
            rememberLocalDocument(finished);
            localArea = null;
            localAreaView = null;
            openCachedWorkspace();
        } catch (java.io.IOException | RuntimeException failure) {
            pauseUnsubmittedLocalAreaFinish();
            selectionNotice(failure.getMessage() == null ? "无法导入当前客户端区域" : failure.getMessage());
        }
    }

    static void openCachedWorkspace() {
        rootCloseFence.clear();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null) return;
        ItemStack held = mc.thePlayer.getHeldItem();
        if (state != null && snapshotWorld == mc.theWorld
            && held != null
            && held.hasTagCompound()
            && state.data.getString("toolId")
                .equals(
                    held.getTagCompound()
                        .getString("gtitHologramToolId"))
            && mc.thePlayer.dimension == state.data.getInteger("dimension")
            && !state.data.getBoolean("areaSelectionShell")
            && (state.data.getInteger("job") == 1 || state.data.getInteger("job") == 2)) {
            new HologramScreen(state).openFrom(mc.currentScreen);
            return;
        }
        HologramScreen screen = HologramScreen.localWorkspace(held, mc.thePlayer.dimension);
        screen.openFrom(mc.currentScreen);
        if (mc.currentScreen == screen && localWorkspaceDraft != null
            && localDraftWorld == mc.theWorld
            && localDraftConnection == mc.getNetHandler()
            && localDraftPlayer == mc.thePlayer
            && localDraftDimension == mc.thePlayer.dimension) {
            HologramLocalPresentation remembered = localDraftPresentation;
            localDraftPresentation = null;
            screen.ui.library.resumeCapture(localWorkspaceDraft, remembered);
        }
    }

    static void rememberLocalDocument(com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument document) {
        rememberLocalDocument(document, null, false);
    }

    static void rememberLocalDocument(com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument document,
        HologramState accepted, boolean idle) {
        Minecraft mc = Minecraft.getMinecraft();
        if (localWorkspaceDraft != null && localWorkspaceDraft != document) localWorkspaceDraft.closeNative();
        localWorkspaceDraft = document;
        localDraftWorld = document == null ? null : mc.theWorld;
        localDraftConnection = document == null ? null : mc.getNetHandler();
        localDraftPlayer = document == null ? null : mc.thePlayer;
        localDraftDimension = localDraftPlayer == null ? Integer.MIN_VALUE : mc.thePlayer.dimension;
        localDraftPresentation = mc.thePlayer == null ? null
            : HologramLocalPresentation.capture(
                document,
                accepted,
                localDraftWorld,
                localDraftConnection,
                localDraftPlayer,
                mc.thePlayer.dimension,
                HologramPreviewAssets.resourceGeneration(),
                idle);
    }

    public static void openSettings() {
        if (!HologramBackgroundTasks.reopen()) openCachedWorkspace();
    }

    /** Only a render translation; no moving-preview world mutation packets are emitted. */
    static int[] movingAnchor(HologramState snapshot) {
        if (snapshot != null && snapshot.data.getBoolean("localPreview"))
            return HologramLocalPlacement.INSTANCE.anchor();
        if (positionLockPending(snapshot)) return pendingPositionLock.anchor();
        if (snapshot != null && snapshot.data.getBoolean("cutPreview")) return HologramCutClient.INSTANCE.anchor();
        return worldTarget(true).anchor;
    }

    static boolean positionLockPending(HologramState snapshot) {
        return snapshot != null && pendingPositionLock.pending(snapshot.data);
    }

    static boolean positionLocked(HologramState snapshot) {
        return snapshot != null && (snapshot.data.getBoolean("virtualLocked") || positionLockPending(snapshot));
    }

    private static void positionLockNotice(String message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText(message));
    }

    static int[] localPlacementAnchor() {
        return worldTarget(true).anchor;
    }

    static void localPlacementNotice(String message) {
        positionLockNotice(message);
    }

    static void invalidCameraTarget() {
        positionLockNotice(text("camera.noTarget", "No valid displayed target / target chunk is not loaded"));
    }

    static int[] cutAnchor(boolean adjacent) {
        return worldTarget(adjacent).anchor;
    }

    static boolean altHeld() {
        return Keyboard.isCreated()
            && (Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU));
    }

    static boolean controlHeld() {
        return Keyboard.isCreated()
            && (Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL));
    }

    static boolean shiftHeld() {
        return Keyboard.isCreated()
            && (Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT));
    }

    static String areaSelectionMode(boolean control, boolean shift) {
        return "replace";
    }

    private static int[] playerAnchor(Minecraft mc) {
        return new int[] { net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posX),
            net.minecraft.util.MathHelper.floor_double(mc.thePlayer.boundingBox.minY),
            net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posZ) };
    }

    private static HologramWorldTarget.Target worldTarget(boolean adjacent) {
        Minecraft mc = Minecraft.getMinecraft();
        syncPreviewDistance();
        if (HologramIsometricCamera.INSTANCE.active()) {
            if (adjacent)
                return HologramIsometricCamera.INSTANCE.placementTarget(altHeld(), cameraOffset, playerAnchor(mc));
            return HologramIsometricCamera.INSTANCE.target(altHeld(), false, cameraOffset, playerAnchor(mc));
        }
        if (HologramIsometricCamera.INSTANCE.blocksVanillaTarget()) return new HologramWorldTarget.Target(null, false);
        net.minecraft.entity.EntityLivingBase camera = mc.renderViewEntity == null ? mc.thePlayer : mc.renderViewEntity;
        return HologramWorldTarget.resolve(
            mc.objectMouseOver,
            altHeld(),
            adjacent,
            previewDistance.distance(),
            playerAnchor(mc),
            net.minecraft.util.Vec3.createVectorHelper(camera.posX, camera.posY + camera.getEyeHeight(), camera.posZ),
            camera.getLookVec());
    }

    /** The red cursor and point packets use the same block or floating target. */
    static int[] areaSelectionAnchor() {
        return worldTarget(false).anchor;
    }

    private static void receive(NBTTagCompound nbt) {
        syncSnapshotWorld();
        if (Minecraft.getMinecraft().theWorld == null) return;
        if (nbt.hasKey("controllerOpenUnavailable", 4)) {
            dismissControllerOpening(nbt.getLong("controllerOpenUnavailable"));
            return;
        }
        if (nbt.getBoolean("voucherEditor")) {
            HologramVoucherScreen.show(nbt);
            return;
        }
        if (nbt.getBoolean("cancelled")) {
            // A reset supersedes this session's outstanding edits even while its pure decoder is stalled.
            installSnapshot(nbt);
            return;
        }
        if (nbt.getBoolean("transportError")) {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc.currentScreen instanceof HologramScreen screen
                && screen.receiveNativePreparationTransportError(nbt.getString("session"), mc.getNetHandler())) return;
            dismissControllerOpening(nbt.getLong("controllerOpenId"));
            pendingPositionLock.rejected(nbt);
            boolean taskFailed = HologramLibraryClient.INSTANCE.transportFailed(nbt)
                || HologramBackgroundTasks.transportFailed(nbt);
            boolean presentationFailed = !taskFailed && mc.currentScreen instanceof HologramScreen screen
                && presentationTransportFailed(screen.ui.session, nbt);
            if (taskFailed) {
                HologramClientProgress.transportFailed(nbt);
                if (mc.currentScreen instanceof HologramScreen screen)
                    screen.ui.session.transportFailed(nbt, HologramBackgroundTasks.transportFailureMessage(nbt));
            }
            if (!taskFailed && !presentationFailed
                && !HologramBackgroundTasks.busy()
                && !HologramBackgroundTasks.retiredTransportFailure(nbt)
                && mc.thePlayer != null
                && (state == null || state.session.equals(nbt.getString("session"))))
                mc.thePlayer.addChatMessage(
                    new net.minecraft.util.ChatComponentText(HologramBackgroundTasks.transportFailureMessage(nbt)));
            return;
        }
        installDecoded(snapshotInbox.poll());
        if (nbt.getBoolean("transportFragment")) {
            if (nbt.getInteger("transportIndex") == 0 && snapshotFlowGeneration >= 0 && !snapshotFlowLegacy) {
                snapshotFlowReceiving = nbt.getLong("transportSequence");
                snapshotFlowReady = false;
            }
            if (HologramRuntimeMetrics.isEnabled() && nbt.getInteger("transportIndex") == 0
                && nbt.getLong("transportSequence") > firstTraceFragment) {
                firstTraceFragment = nbt.getLong("transportSequence");
                HologramRuntimeMetrics.loadStage(
                    HologramRuntimeMetrics.LoadStage.CLIENT_FRAGMENT_FIRST,
                    "",
                    -1,
                    -1,
                    firstTraceFragment,
                    nbt.getInteger("transportTotal"));
            }
            byte[] complete = assembly.accept(
                nbt.getLong("transportSequence"),
                nbt.getInteger("transportTotal"),
                nbt.getInteger("transportIndex"),
                nbt.getByteArray("transportBytes"),
                System.nanoTime());
            if (complete == null) return;
            long transportSequence = nbt.getLong("transportSequence");
            HologramRuntimeMetrics.loadStage(
                HologramRuntimeMetrics.LoadStage.CLIENT_FRAGMENT_LAST,
                "",
                -1,
                -1,
                transportSequence,
                complete.length);
            HologramClientProgress.decoding(transportSequence);
            if (!snapshotInbox.offer(complete, transportSequence)) snapshotOverloaded();
            return;
        }
        if (!snapshotInbox.offerValue(nbt)) {
            snapshotOverloaded();
            return;
        }
        installDecoded(snapshotInbox.poll());
    }

    private static void snapshotOverloaded() {
        String message = text(
            "decodeOverload",
            "Snapshot input exceeded this connection's limit; the connection was closed to preserve receipt ordering.");
        com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn(message);
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.getNetHandler() != null) mc.getNetHandler()
            .getNetworkManager()
            .closeChannel(new net.minecraft.util.ChatComponentText(message));
    }

    /** Older clients ignore these scope-less observations; old servers never advertise this extension. */
    private static boolean receiveSnapshotFlow(NBTTagCompound event) {
        if (!event.hasKey("snapshotFlowVersion", 3) || event.getInteger("snapshotFlowVersion") != 1) return false;
        syncSnapshotWorld();
        long generation = event.getLong("snapshotFlowGeneration");
        String status = event.getString("snapshotFlowStatus");
        if ("offer".equals(status)) {
            if (generation != snapshotFlowGeneration) {
                snapshotFlowGeneration = generation;
                snapshotFlowReceiving = snapshotFlowRetiring = snapshotFlowConsumed = -1;
                snapshotFlowReady = snapshotFlowAccepted = snapshotFlowLegacy = false;
                snapshotFlowSentAt = 0;
            }
            advanceSnapshotFlow();
        } else if (generation == snapshotFlowGeneration) {
            if ("legacy".equals(status)) {
                snapshotFlowLegacy = true;
                snapshotFlowConsumed = -1;
            } else if ("accepted".equals(status)) {
                snapshotFlowAccepted = true;
                snapshotFlowReady = event.getBoolean("ready");
            } else if ("consumed".equals(status) && snapshotFlowConsumed == event.getLong("transportSequence")) {
                snapshotFlowConsumed = snapshotFlowReceiving = snapshotFlowRetiring = -1;
                snapshotFlowReady = true;
                if (!event.getBoolean("success")) requestFullSnapshot(event.getString("session"));
            }
        }
        return true;
    }

    private static void advanceSnapshotFlow() {
        if (snapshotFlowGeneration < 0 || snapshotFlowLegacy) return;
        if (snapshotFlowRetiring >= 0 && snapshotInbox.idle()
            && preparingSnapshot == null
            && deferredSnapshots.isEmpty()) finishSnapshotTransport(snapshotFlowRetiring, true);
        boolean ready = snapshotFlowReceiving < 0 && snapshotInbox.idle()
            && preparingSnapshot == null
            && deferredSnapshots.isEmpty();
        if (snapshotFlowConsumed < 0 && (snapshotFlowReady || snapshotFlowAccepted && !ready)) return;
        long now = System.nanoTime();
        if (snapshotFlowSentAt != 0 && now - snapshotFlowSentAt < SNAPSHOT_CONTROL_RETRY_NS) return;
        NBTTagCompound request = new NBTTagCompound();
        request.setString("op", snapshotFlowConsumed >= 0 ? "snapshotConsumed" : "snapshotFlow");
        request.setLong("snapshotFlowGeneration", snapshotFlowGeneration);
        if (snapshotFlowConsumed >= 0) {
            request.setLong("transportSequence", snapshotFlowConsumed);
            request.setBoolean("success", snapshotFlowSuccess);
        } else {
            request.setBoolean("ready", ready);
        }
        snapshotFlowSentAt = now;
        HologramNetwork.sendAction(request);
    }

    private static void finishSnapshotTransport(long sequence, boolean success) {
        if (sequence < 0 || snapshotFlowLegacy || sequence != snapshotFlowReceiving) return;
        if (snapshotFlowConsumed == sequence) return;
        snapshotFlowConsumed = sequence;
        snapshotFlowSuccess = success;
        snapshotFlowSentAt = 0;
        advanceSnapshotFlow();
    }

    private static void snapshotHandled(HologramSnapshotInbox.Result<NBTTagCompound> result, boolean success) {
        HologramClientProgress.decoded(result.transportSequence, success);
        finishSnapshotTransport(result.transportSequence, success);
    }

    static boolean presentationTransportFailed(HologramUiSession session, NBTTagCompound failure) {
        if (!session.presentationTransportFailed(failure, HologramBackgroundTasks.transportFailureMessage(failure)))
            return false;
        HologramClientProgress.transportFailed(failure);
        return true;
    }

    private static void syncSnapshotWorld() {
        net.minecraft.world.World world = Minecraft.getMinecraft().theWorld;
        Object connection = Minecraft.getMinecraft()
            .getNetHandler();
        if (world == assemblyWorld && connection == assemblyConnection) return;
        HologramAreaOverlay.discardSurface();
        invalidateHudCache();
        isoOffer.clear();
        cachedStockContext = null;
        HologramLocalControllerGhost.clear();
        controllerOpen.forgetTarget();
        boolean connectionChanged = connection != assemblyConnection;
        if (connectionChanged) HologramOrderClient.disconnected();
        if (connectionChanged || world == null) HologramControllerPreferences.clear();
        previewDistance.sync(false, null, "");
        assembly = new HologramSnapshotAssembly();
        assemblyWorld = world;
        assemblyConnection = connection;
        snapshotFlowGeneration = snapshotFlowReceiving = snapshotFlowRetiring = snapshotFlowConsumed = -1;
        snapshotFlowReady = snapshotFlowAccepted = snapshotFlowLegacy = false;
        snapshotFlowSentAt = 0;
        firstTraceFragment = -1;
        if (localAreaWorld != world) {
            localArea = null;
            localAreaView = null;
            pauseUnsubmittedLocalAreaFinish();
        }
        if (localDraftWorld != world || localDraftConnection != connection) rememberLocalDocument(null);
        HologramClientMaterialStock.reset();
        HologramClientProgress.clear();
        pendingPositionLock.clear();
        snapshotInbox.clear();
        clearSnapshotPreparation();
        fullSnapshotRequested = false;
        if (state != null && (snapshotWorld != world || connectionChanged)) clearProjection();
    }

    private static void decodeNotice(String key, String fallback) {
        long now = System.nanoTime();
        if (lastDecodeNotice != 0 && now - lastDecodeNotice < 5_000_000_000L) return;
        lastDecodeNotice = now;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null)
            mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText(text(key, fallback)));
    }

    private static void installDecoded(HologramSnapshotInbox.Result<NBTTagCompound> result) {
        if (result == null) return;
        if (result.failure != null) {
            HologramScreen opening = openingControllerScreen();
            if (opening != null && result.transportSequence >= 0
                && HologramClientProgress.controllerSnapshotSequence(opening.controllerRequest())
                    == result.transportSequence)
                opening.closeControllerOpening();
            snapshotHandled(result, false);
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Hologram snapshot decoding failed", result.failure);
            decodeNotice("decodeError", "Hologram snapshot decoding failed; the previous preview was retained.");
            return;
        }
        NBTTagCompound nbt = result.value;
        if (nbt.hasKey(HologramNetwork.NATIVE_SITE_REPLY)) {
            try {
                Object connection = Minecraft.getMinecraft()
                    .getNetHandler();
                if (connection != null && connection == assemblyConnection)
                    HologramNetwork.dispatchStockNativeSiteSnapshot(nbt, connection);
            } finally {
                // This is a typed receipt, not a workspace baseline. Its receiver owns the decoded root even if
                // the request became stale; consumption still releases the existing FIFO transport.
                snapshotHandled(result, true);
            }
            return;
        }
        if (!validSnapshotIdentity(nbt)) {
            snapshotHandled(result, true);
            return;
        }
        if (hideControllerSnapshot(nbt)) {
            snapshotHandled(result, true);
            return;
        }
        editorWorkspaceEpoch = Math.max(editorWorkspaceEpoch, nbt.getLong("editorWorkspaceEpoch"));
        editorSequence = Math
            .max(editorSequence, Math.max(nbt.getLong("uiSequence"), nbt.getLong("editorWorkspaceSequenceFloor")));
        if (nbt.getBoolean("cancelled") || nbt.getBoolean("capturePending")) {
            if (preparingResult != null && preparingResult.value.getString("session")
                .equals(nbt.getString("session"))
                && (nbt.getBoolean("cancelled")
                    || nbt.getLong("planRevision") >= preparingResult.value.getLong("planRevision")))
                clearSnapshotPreparation();
            installSnapshot(nbt);
            snapshotHandled(result, true);
        } else if (!nbt.getBoolean("partial")) {
            HologramSnapshotInbox.Result<NBTTagCompound> deferred = deferredSnapshots.peekLast();
            if (deferred != null && deferred.value.getString("session")
                .equals(nbt.getString("session")) && olderSnapshot(nbt, deferred.value)) {
                snapshotHandled(result, true);
                return;
            }
            if (preparingResult != null) {
                NBTTagCompound previous = preparingResult.value;
                if (previous.getString("session")
                    .equals(nbt.getString("session"))) {
                    if (olderSnapshot(nbt, previous)) {
                        snapshotHandled(result, true);
                        return;
                    }
                } else if (previous.getLong("editorWorkspaceEpoch") == 0) retire(previous.getString("session"));
                snapshotHandled(preparingResult, true);
            }
            clearSnapshotPreparation();
            preparingResult = result;
            if (HologramRuntimeMetrics.isEnabled()) HologramRuntimeMetrics.loadStage(
                HologramRuntimeMetrics.LoadStage.CLIENT_PREPARE_BEGIN,
                nbt,
                result.transportSequence,
                nbt.getTagList("cells", 10)
                    .tagCount());
            preparingSnapshot = new HologramState.Preparation(nbt);
            snapshotPreparationProgress();
        } else if (preparingSnapshot != null || !deferredSnapshots.isEmpty()) {
            int rows = nbt.getTagList("cells", 10)
                .tagCount();
            if (deferredSnapshots.size() >= DEFERRED_SNAPSHOT_LIMIT || rows > DEFERRED_CELL_LIMIT - deferredCellRows) {
                snapshotOverloaded();
                return;
            }
            deferredSnapshots.addLast(result);
            deferredCellRows += rows;
        } else {
            installSnapshot(nbt);
            snapshotHandled(result, true);
        }
    }

    private static boolean validSnapshotIdentity(NBTTagCompound nbt) {
        String session = nbt.getString("session"), generation = nbt.getString("generation");
        return (generation.isEmpty() || generation.equals(session)) && !retiredSessions.contains(session)
            && (nbt.getLong("editorWorkspaceEpoch") == 0 || nbt.getLong("editorWorkspaceEpoch") >= editorWorkspaceEpoch)
            && (nbt.getBoolean("cancelled") || state == null
                || !state.session.equals(session)
                || !olderSnapshot(nbt, state.data));
    }

    private static boolean olderSnapshot(NBTTagCompound candidate, NBTTagCompound baseline) {
        long revision = candidate.getLong("planRevision"), previous = baseline.getLong("planRevision");
        return revision < previous || candidate.getLong("batchSeq") < baseline.getLong("batchSeq")
            || revision == previous && candidate.getLong("uiSequence") < baseline.getLong("uiSequence")
            || candidate.getLong("batchSeq") == baseline.getLong("batchSeq")
                && "ACK".equals(baseline.getString("phase"))
                && "PREPARE".equals(candidate.getString("phase"));
    }

    private static void prepareSnapshotStep() {
        if (preparingSnapshot == null) {
            installDeferredSnapshot();
            return;
        }
        if (!preparingSnapshot.step(Integer.MAX_VALUE, SNAPSHOT_PREPARE_NANOS)) {
            snapshotPreparationProgress();
            return;
        }
        HologramSnapshotInbox.Result<NBTTagCompound> complete = preparingResult;
        HologramState prepared = preparingSnapshot.result();
        HologramRuntimeMetrics.loadStage(
            HologramRuntimeMetrics.LoadStage.CLIENT_PREPARE_END,
            complete.value,
            complete.transportSequence,
            prepared.cells.size());
        preparingSnapshot = null;
        preparingResult = null;
        installSnapshot(complete.value, prepared, complete.transportSequence);
        snapshotHandled(complete, true);
        // Edit ACKs remain ordered behind the complete baseline. One small delta is installed per tick.
        installDeferredSnapshot();
    }

    private static void installDeferredSnapshot() {
        if (deferredSnapshots.isEmpty()) return;
        HologramSnapshotInbox.Result<NBTTagCompound> next = deferredSnapshots.removeFirst();
        deferredCellRows -= next.value.getTagList("cells", 10)
            .tagCount();
        installSnapshot(next.value);
        snapshotHandled(next, true);
    }

    private static void snapshotPreparationProgress() {
        NBTTagCompound event = new NBTTagCompound();
        event.setString("scope", "snapshot");
        event.setString("session", preparingResult.value.getString("session"));
        event.setLong("sequence", preparingResult.transportSequence);
        event.setLong("uiSequence", preparingResult.value.getLong("uiSequence"));
        event.setString("phase", preparingSnapshot.phase());
        event.setLong("done", preparingSnapshot.completed());
        event.setLong("total", preparingSnapshot.total());
        event.setString("unit", preparingSnapshot.unit());
        HologramClientProgress.receive(event);
    }

    private static void clearSnapshotPreparation() {
        if (preparingResult != null) snapshotHandled(preparingResult, true);
        for (HologramSnapshotInbox.Result<NBTTagCompound> result : deferredSnapshots) snapshotHandled(result, true);
        preparingSnapshot = null;
        preparingResult = null;
        deferredSnapshots.clear();
        deferredCellRows = 0;
    }

    /** Preserve an installed baseline at the exact source revision; a terminal receipt supplies no geometry. */
    static HologramState retainCancelledSaveSource(HologramState previous, NBTTagCompound event) {
        if (previous == null || !event.hasKey("planRevision", 4)
            || !event.hasKey("cellCount", 3)
            || !previous.session.equals(event.getString("session"))
            || previous.data.getLong("planRevision") != event.getLong("planRevision")
            || previous.data.getBoolean("areaSelectionShell")
            || !previous.data.hasKey("cellCount", 3)
            || previous.cells.size() != previous.data.getInteger("cellCount")
            || previous.cells.size() != event.getInteger("cellCount")) return null;
        NBTTagCompound metadata = new NBTTagCompound();
        metadata.setBoolean("snapshotPending", false);
        metadata.setBoolean("blueprintSavePending", false);
        return previous.withMetadata(metadata);
    }

    private static String cancelledSourceRecovery = "";

    static boolean saveSourceCancelled(NBTTagCompound event) {
        if (!event.hasKey("planRevision", 4) || !event.hasKey("cellCount", 3)) return false;
        if (state != null && (!state.session.equals(event.getString("session"))
            || state.data.getLong("planRevision") > event.getLong("planRevision"))) return false;
        HologramState retained = retainCancelledSaveSource(state, event);
        if (retained == null) {
            String recovery = event.getString("session") + ":"
                + event.getLong("clientTaskToken")
                + ":"
                + event.getLong("uiSequence")
                + ":"
                + event.getLong("planRevision");
            if (!recovery.equals(cancelledSourceRecovery)) {
                cancelledSourceRecovery = recovery;
                // The cancelled server source may have been the response to our previous recovery request.
                fullSnapshotRequested = false;
            }
            return requestFullSnapshot(event.getString("session"));
        }
        state = retained;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.currentScreen instanceof HologramScreen screen)
            screen.ui.session.saveSourceMetadata(retained);
        return false;
    }

    private static boolean requestFullSnapshot(String session) {
        return requestFullSnapshot(session, 0);
    }

    private static boolean requestFullSnapshot(String session, long controllerRequest) {
        if (fullSnapshotRequested) return false;
        fullSnapshotRequested = true;
        NBTTagCompound recovery = new NBTTagCompound();
        recovery.setString("op", "requestFullSnapshot");
        recovery.setString("session", session);
        if (controllerRequest > 0) recovery.setLong("controllerOpenId", controllerRequest);
        recovery.setLong("planRevision", state == null ? -1 : state.data.getLong("planRevision"));
        HologramClient.stampSemanticRevision(recovery);
        HologramNetwork.sendAction(recovery);
        return true;
    }

    /** Registry lookups, world access, GUI and rendering resources remain on the client thread. */
    private static boolean fullSnapshotRequested;

    static void leaveControllerProjection() {
        HologramIsoSite.clear(false);
        if (state == null || !state.data.getBoolean("target")
            || HologramEditorWorkspaces.domain(state) != HologramEditorWorkspaces.Mode.PROJECTION) return;
        NBTTagCompound action = new NBTTagCompound();
        action.setString("op", "leaveControllerProjection");
        action.setString("session", state.session);
        action.setLong("editorWorkspaceEpoch", state.data.getLong("editorWorkspaceEpoch"));
        HologramNetwork.sendAction(action);
    }

    private static void installSnapshot(NBTTagCompound nbt) {
        installSnapshot(nbt, null);
    }

    private static void installSnapshot(NBTTagCompound nbt, HologramState prepared) {
        installSnapshot(nbt, prepared, -1);
    }

    private static boolean hideControllerSnapshot(NBTTagCompound nbt) {
        if (nbt.getBoolean("cancelled")) return false;
        long request = nbt.getLong("controllerOpenId");
        boolean hidden = request > 0 ? !controllerOpen.accepts(request)
            : controllerOpen.hidesLegacyBaseline(nbt)
                || nbt.getBoolean("open") && "controllerStructure".equals(nbt.getString("openPurpose"))
                    && !controllerOpen.acceptsLegacy(
                        nbt.getInteger("dimension"),
                        nbt.getInteger("x"),
                        nbt.getInteger("y"),
                        nbt.getInteger("z"));
        // A discarded view can still carry the completion of the scan that produced it.
        if (hidden) HologramBackgroundTasks.hiddenControllerSnapshot(nbt);
        return hidden;
    }

    private static void installSnapshot(NBTTagCompound nbt, HologramState prepared, long transportSequence) {
        long controllerRequest = nbt.getLong("controllerOpenId");
        boolean openingCutWorkspace = "cutWorkspace".equals(nbt.getString("openPurpose"));
        if (openingCutWorkspace && !acceptsCutWorkspaceOpening(nbt)) return;
        if (nbt.getBoolean("cancelled")) {
            dismissControllerOpening(controllerRequest);
            String cancelled = nbt.getString("session");
            HologramScreen opening = openingControllerScreen();
            if (controllerRequest == 0 && opening != null
                && HologramClientProgress.controllerSession(opening.controllerRequest(), cancelled))
                opening.closeControllerOpening();
            boolean controllerRetired = nbt.getBoolean("controllerProjectionRetired");
            retire(cancelled);
            HologramBackgroundTasks.cancelled(cancelled);
            if (state != null && state.session.equals(cancelled)) {
                long epoch = editorWorkspaceEpoch, sequence = editorSequence;
                clearProjection(false);
                if (controllerRetired) {
                    editorWorkspaceEpoch = epoch;
                    editorSequence = sequence;
                    Minecraft mc = Minecraft.getMinecraft();
                    if (mc.currentScreen instanceof HologramScreen screen
                        && screen.ui.session.state().session.equals(cancelled)
                        || mc.currentScreen instanceof HologramSettingsScreen) mc.displayGuiScreen(null);
                    if (mc.thePlayer != null && !nbt.getString("status")
                        .isEmpty())
                        mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText(nbt.getString("status")));
                }
            }
            Minecraft mc = Minecraft.getMinecraft();
            if (mc.currentScreen instanceof HologramScreen screen && !screen.ui.tutorial.active()
                && HologramPlacementReviewContext.cancelledExecutionView(nbt, screen.ui.session.state())) {
                // The accepted ghost was handed off; this retired execution has no live editor to keep.
                mc.displayGuiScreen(null);
                HologramUiMemory.forget(cancelled);
            } else if (controllerRetired) HologramUiMemory.forget(cancelled);
            return;
        }
        if (hideControllerSnapshot(nbt)) return;
        HologramScreen opening = openingControllerScreen();
        boolean controllerAnswer = opening != null && controllerOpen.answers(nbt, opening.controllerRequest());
        boolean controllerComplete = controllerAnswer
            && controllerOpen.completedAnswer(nbt, opening.controllerRequest());
        boolean sourceSwitch = opening != null && controllerOpen.sourceSwitchRequired(nbt, opening.controllerRequest());
        if (opening != null && controllerRequest == opening.controllerRequest() && !controllerAnswer && !sourceSwitch)
            return;
        if ((controllerAnswer || sourceSwitch)
            && (!opening.controllerOpeningCurrent() || !opening.acceptsControllerTool(nbt.getString("toolId")))) {
            opening.closeControllerOpening();
            HologramBackgroundTasks.hiddenControllerSnapshot(nbt);
            return;
        }
        String session = nbt.getString("session");
        String generation = nbt.getString("generation");
        if ((!generation.isEmpty() && !generation.equals(session)) || retiredSessions.contains(session)) return;
        if (nbt.getLong("editorWorkspaceEpoch") > 0 && nbt.getLong("editorWorkspaceEpoch") < editorWorkspaceEpoch)
            return;
        editorWorkspaceEpoch = Math.max(editorWorkspaceEpoch, nbt.getLong("editorWorkspaceEpoch"));
        editorSequence = Math
            .max(editorSequence, Math.max(nbt.getLong("uiSequence"), nbt.getLong("editorWorkspaceSequenceFloor")));
        // Progress never replaces the last complete editable structure or consumes an ACK ticket.
        if (nbt.getBoolean("capturePending")) {
            HologramClientProgress.snapshot(nbt);
            if (nbt.hasKey("progress", 10)) HologramBackgroundTasks.progress(nbt.getCompoundTag("progress"));
            return;
        }
        boolean same = state != null && state.session.equals(session);
        if (same && nbt.getBoolean("areaSelectionOnly")
            && nbt.getLong("areaSelectionSequence") <= state.data.getLong("areaSelectionSequence")) return;
        if (same && nbt.getLong("planRevision") < state.data.getLong("planRevision")) return;
        if (same && nbt.getBoolean("partial")
            && nbt.getLong("baseRevision") < state.data.getLong("planRevision")
            && nbt.getLong("planRevision") == state.data.getLong("planRevision")) return;
        long batch = nbt.getLong("batchSeq");
        if (same && (batch < acceptedBatch || (batch == acceptedBatch && "ACK".equals(state.data.getString("phase"))
            && "PREPARE".equals(nbt.getString("phase"))))) return;
        // Reject stale packets before copying a large NBT tree or resolving thousands of block/item entries.
        HologramState next;
        try {
            next = prepared == null ? HologramState.apply(state, nbt) : prepared.retainAreaSelection(state);
        } catch (IllegalArgumentException incompatible) {
            if (!nbt.getBoolean("partial")) throw incompatible;
            requestFullSnapshot(session);
            return;
        }
        if (!nbt.getBoolean("partial") && !nbt.getBoolean("areaSelectionOnly")) fullSnapshotRequested = false;
        HologramState publication = next;
        next = HologramMaterialQuoteUpdates.retain(next, state);
        next = HologramBackgroundTasks.retainMaterialOrder(next);
        if (!same) {
            fullSnapshotRequested = false;
            rootCloseFence.clear();
            if (state != null && state.data.getLong("editorWorkspaceEpoch") == 0) retire(state.session);
            acceptedBatch = -1;
        }
        long now = System.nanoTime();
        receivedAt = now;
        HologramJobVisuals.bind(next);
        next = HologramJobVisuals.metadata(next);
        next = next.withPublication(publication);
        nbt = next.data;
        acceptedBatch = nbt.getLong("batchSeq");
        if (pendingPositionLock.pending(nbt) && nbt.getBoolean("virtualLocked"))
            offerIsoAfterLock(Minecraft.getMinecraft(), nbt.getString("session"));
        pendingPositionLock.snapshot(nbt);
        HologramClientProgress.snapshot(nbt);
        HologramState displayedBeforeInstall = HologramRuntimeMetrics.isEnabled()
            ? HologramRenderer.previewDisplayState()
            : null;
        HologramRenderer.snapshotChanged(state, next);
        if (state != null && state.data.getBoolean("areaImporting")
            && !nbt.getBoolean("areaImporting")
            && nbt.getBoolean("areaImported")
            && "area".equals(nbt.getString("blueprintSource"))) HologramLibraryClient.INSTANCE.clearSelection();
        if (HologramRuntimeMetrics.isEnabled() && !nbt.getBoolean("partial")) {
            HologramRuntimeMetrics.loadStage(
                HologramRuntimeMetrics.LoadStage.CLIENT_INSTALL,
                next.session,
                next.data.getLong("planRevision"),
                next.data.getLong("uiSequence"),
                transportSequence,
                next.cells.size(),
                state == null ? "" : state.session,
                state == null ? -1 : state.data.getLong("planRevision"));
            HologramRuntimeMetrics.loadStage(
                HologramRuntimeMetrics.LoadStage.CLIENT_DISPLAY_STATE,
                next.session,
                next.data.getLong("planRevision"),
                next.data.getLong("uiSequence"),
                transportSequence,
                next.cells.size(),
                displayedBeforeInstall == null ? "" : displayedBeforeInstall.session,
                displayedBeforeInstall == null ? -1 : displayedBeforeInstall.data.getLong("planRevision"));
        }
        boolean constructionStarted = next.data.getInteger("job") == 1
            && (state == null || !state.session.equals(next.session) || state.data.getInteger("job") != 1);
        state = next;
        projectionLifetime.observe(state);
        HologramBackgroundTasks.snapshot(next);
        Minecraft mc = Minecraft.getMinecraft();
        snapshotWorld = mc.theWorld;
        if (pendingPositionLock.dismissed(nbt)) return;
        if ("blueprintPlacement".equals(nbt.getString("openPurpose"))) HologramScreen.rememberBlueprintPlacement(next);
        if ((HologramIsometricCamera.INSTANCE.active() || HologramFieldScreen.retainsSite())
            && (mc.currentScreen instanceof HologramIsoMaterialReviewScreen
                || mc.currentScreen instanceof HologramLibraryMaterialReviewScreen))
            return;
        if (constructionStarted && mc.thePlayer != null) {
            mc.thePlayer.closeScreen();
            return;
        }
        if (HologramBackgroundTasks.detached()) return;
        if (mc.currentScreen instanceof HologramScreen screen && screen.localWorkspaceView() && opening != screen)
            return;
        if (rootCloseFence
            .suppress(next.session, nbt.getLong("uiSequence"), nbt.getBoolean("open"), nbt.getBoolean("areaImporting")))
            return;
        if (opening != null) {
            if (sourceSwitch) {
                // Show the previous workspace's discard confirmation; the explicit operation is not transferable.
                opening.controllerOpened(false);
                controllerOpen.dismiss(controllerRequest);
            } else {
                if (!controllerAnswer || nbt.getBoolean("partial")) return;
                if (next.data.getBoolean("snapshotPending")
                    && "controllerStructure".equals(nbt.getString("openPurpose"))) {
                    controllerOpen.expectLegacyBaseline(nbt);
                    return;
                }
                if (!controllerComplete) return;
                opening.controllerOpened(true);
            }
            controllerOpen.installed();

        }
        if (openingCutWorkspace) {
            clearCutWorkspaceOpening();
            if (mc.currentScreen instanceof HologramScreen editor) {
                editor.updateState(next);
                editor.ui.workspaces.tryActivateCut();
            } else {
                HologramScreen editor = new HologramScreen(next);
                if (editor.ui.workspaces.tryActivateCut()) mc.displayGuiScreen(editor);
            }
            return;
        }
        if (HologramIsometricCamera.INSTANCE.active() && mc.currentScreen == null
            && "placementReview".equals(nbt.getString("openPurpose"))) {
            if (HologramPlacementReviewContext.isoWorldQuote(nbt)) HologramScreen.isoServerMaterials(next)
                .openFrom(null);
            return; // An incomplete or retired world quote must not open the workbench instead.
        }
        restorePlacementDeidentification(next);
        if (!same && mc.currentScreen instanceof HologramScreen
            && ((HologramScreen) mc.currentScreen).hasPendingAeReviewNavigation()) {
            ((HologramScreen) mc.currentScreen).updateState(next);
            return;
        }
        if (nbt.getBoolean("areaImporting")
            && (mc.currentScreen == null || mc.currentScreen instanceof HologramScreen)) {
            if (mc.currentScreen instanceof HologramScreen && same)
                ((HologramScreen) mc.currentScreen).updateState(next);
            else mc.displayGuiScreen(new HologramScreen(next));
            return;
        }
        if (nbt.getBoolean("areaSelecting") && !nbt.getBoolean("open")) {
            if (mc.currentScreen instanceof HologramScreen || mc.currentScreen instanceof HologramSettingsScreen)
                mc.displayGuiScreen(null);
            return;
        }
        if (nbt.getBoolean("hints")) hints(next);
        if (nbt.getBoolean("settingsOnly")) {
            if (mc.currentScreen instanceof HologramSettingsScreen && same)
                ((HologramSettingsScreen) mc.currentScreen).updateState(next);
            else mc.displayGuiScreen(new HologramSettingsScreen(next));
        } else if (HologramPlacementReviewContext.returnToWorld(nbt)) {
            if (mc.currentScreen instanceof HologramScreen) {
                HologramScreen screen = (HologramScreen) mc.currentScreen;
                if (same && screen.retainsPlacementReview(next)
                    && (!screen.isoServerMaterialOnly() || HologramPlacementReviewContext.isoWorldStillLocked(nbt)))
                    screen.updateState(next);
                else mc.displayGuiScreen(null);
            }
        } else
            if (same && mc.currentScreen instanceof HologramMuiScreen editor && editor.retainAttachmentEditor(next)) {
                // Local text/picture drafts survive an unchanged workspace snapshot.
            } else if (HologramAeContainerScreen.activeForSession(next.session) != null && same) {
                // The MUI2 stack preserves this child while NEI temporarily owns the vanilla screen.
                HologramAeContainerScreen.activeForSession(next.session)
                    .updateState(next);
            } else if (mc.currentScreen instanceof HologramScreen && (opening != null || same
                || nbt.getLong("editorWorkspaceEpoch") > 0
                || ((HologramScreen) mc.currentScreen).acceptsLibraryNavigation(next))) {
                    ((HologramScreen) mc.currentScreen).updateState(next);
                } else if (!same || nbt.getBoolean("open")) {
                    mc.displayGuiScreen(new HologramScreen(next));
                }
    }

    private static final HologramPlacementDeidentificationSync placementIdentitySync = new HologramPlacementDeidentificationSync();

    static void placementDeidentificationRequested(HologramState snapshot, int level) {
        placementIdentitySync.requested(snapshot.data, level);
    }

    private static void restorePlacementDeidentification(HologramState snapshot) {
        if (!snapshot.data.getBoolean("virtualPlacement")) {
            placementIdentitySync.clear();
            return;
        }
        HologramDeidentificationMemory memory = HologramDeidentificationMemory.client();
        Integer remembered = memory.choice(HologramDeidentificationMemory.source(snapshot.data));
        if (remembered == null) return;
        int level = HologramDeidentificationMemory.level(snapshot.data, true, remembered);
        if (!placementIdentitySync.shouldRestore(snapshot.data, level)) return;
        NBTTagCompound request = new NBTTagCompound();
        request.setString("op", "configurePlacementDeidentification");
        request.setString("session", snapshot.session);
        request.setLong("planRevision", snapshot.data.getLong("planRevision"));
        request.setLong("placementReviewNonce", snapshot.data.getLong("placementReviewNonce"));
        request.setInteger("deidentificationLevel", level);
        request.setInteger("level", level);
        request.setBoolean("deidentificationChosen", true);
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
    }

    private static void hints(HologramState snapshot) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null
            || mc.thePlayer.dimension != snapshot.data.getInteger("dimension")) return;
        TileEntity tile = mc.theWorld
            .getTileEntity(snapshot.data.getInteger("x"), snapshot.data.getInteger("y"), snapshot.data.getInteger("z"));
        IConstructable target = HologramService.nativeConstructable(tile, snapshot.data.getInteger("side"));
        ItemStack held = mc.thePlayer.getHeldItem();
        if (target == null || held == null) return;
        ItemStack trigger = held.copy();
        trigger.stackSize = snapshot.data.getInteger("main");
        NBTTagCompound channels = snapshot.data.getCompoundTag("channels");
        for (Object key : channels.func_150296_c())
            ChannelDataAccessor.setChannelData(trigger, key.toString(), channels.getInteger(key.toString()));
        // hintsOnly=true is the native client hint path; this never requests a construction operation.
        StructureLibAPI.startHinting(mc.theWorld);
        try {
            target.construct(trigger, true);
        } catch (RuntimeException e) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Hologram native hints failed", e);
        } finally {
            StructureLibAPI.endHinting(mc.theWorld);
        }
    }

    private static void retire(String session) {
        retiredSessions.add(session);
        if (retiredSessions.size() > 32) retiredSessions.remove(
            retiredSessions.iterator()
                .next());
    }

    static void clearProjection() {
        clearProjection(true);
    }

    private static void clearProjection(boolean invalidatePending) {
        fullSnapshotRequested = false;
        clearSnapshotPreparation();
        placementIdentitySync.clear();
        pendingPositionLock.clear();
        rootCloseFence.clear();
        if (invalidatePending) {
            assembly.clear();
            snapshotFlowRetiring = snapshotFlowReceiving;
            snapshotInbox.clear();
        }
        // A decoded server cancellation can precede an already arriving new-session snapshot.
        if (state != null) retire(state.session);
        HologramAreaOverlay.discardSurface();
        invalidateHudCache();
        HologramRenderer.release();
        HologramJobVisuals.bind(null);
        state = null;
        editorWorkspaceEpoch = 0;
        editorSequence = 0;
        snapshotWorld = null;
        acceptedBatch = -1;
    }

    private static HologramScreen openingControllerScreen() {
        return Minecraft.getMinecraft().currentScreen instanceof HologramScreen screen && screen.controllerRequest() > 0
            ? screen
            : null;
    }

    private static void dismissControllerOpening(long request) {

        HologramScreen opening = openingControllerScreen();
        if (opening != null && request == opening.controllerRequest()) opening.closeControllerOpening();
    }

    static String text(String key, String fallback) {
        String full = "gtmb.hologram." + key;
        return StatCollector.canTranslate(full) ? StatCollector.translateToLocal(full) : fallback;
    }

    @SubscribeEvent
    public void renderWorld(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        syncSnapshotWorld();
        if (!hasActiveClientWork(mc)) {
            HologramAreaOverlay.clearRenderWitness();
            return;
        }
        // A virtual projection has its own layer ruler. World cutaways affect native terrain and tiles only.
        renderWorldPreview(event);
    }

    static boolean ownsNativeRenderSnapshot(HologramUiModules ui) {
        return ui.tutorial.active() || ui.library.browsePreviewActive();
    }

    private void renderWorldPreview(RenderWorldLastEvent event) {
        HologramAreaOverlay.clearRenderWitness();
        Minecraft mc = Minecraft.getMinecraft();
        assembly.expire(System.nanoTime());
        syncSnapshotWorld();
        HologramLocalControllerGhost.observe(mc, state);
        boolean serverVisible = state == null
            || projectionLifetime.visible(state.session, state.data.getInteger("job"), System.nanoTime());
        if (!serverVisible) HologramRenderer.releaseWorldFor(state);
        // Tutorial and read-only library scenes own a detached native render snapshot. A world projection,
        // local placement or Cut behind them would swap it twice per frame and restart cooperative preparation.
        if (mc.currentScreen instanceof HologramScreen
            && ownsNativeRenderSnapshot(((HologramScreen) mc.currentScreen).ui)) return;
        if (HologramCutClient.INSTANCE.render(event.partialTicks)) return;
        HologramState localPreview = HologramLocalPlacement.INSTANCE.worldDisplay(System.nanoTime());
        if (localPreview != null) {
            HologramRenderer.world(localPreview, event.partialTicks);
            return;
        }
        NBTTagCompound localSelection = localAreaRenderSelection();
        if (localSelection != null) {
            HologramAreaOverlay.renderSelection(
                state,
                localSelection,
                event.partialTicks,
                areaProjectorWorld() ? areaSelectionAnchor() : null);
            return;
        }
        if (HologramIsoSite.render(worldPreview, event.partialTicks)) return;
        if (HologramLocalControllerGhost.render(mc, worldPreview, event.partialTicks)) return;
        if (state == null) return;
        String workspaceSession = mc.currentScreen instanceof HologramScreen screen && !screen.ui.session.isTutorial()
            ? screen.ui.session.state().session
            : null;
        if (HologramProjectionLifetime.retireSnapshot(
            state.session,
            workspaceSession,
            mc.theWorld != null && mc.theWorld == snapshotWorld
                && mc.thePlayer != null
                && mc.thePlayer.dimension == state.data.getInteger("dimension"),
            System.nanoTime() - receivedAt,
            HologramBackgroundTasks.busy())) {
            clearProjection();
            return;
        }
        if (pendingPositionLock.dismissed(state.data)) return;
        if (localSelection == null && state.data.getBoolean("areaSelecting"))
            HologramAreaOverlay.render(state, event.partialTicks);
        if (!worldPreview || !serverVisible) return;
        if (state.data.getBoolean("virtual") && !state.data.getBoolean("virtualPlacement")) return;
        if (!HologramInputContext.worldProjection(
            state,
            com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector.isProjector(mc.thePlayer.getHeldItem()),
            mc.currentScreen instanceof HologramScreen || mc.currentScreen instanceof HologramSettingsScreen)) return;
        if (mc.currentScreen instanceof HologramScreen screen && screen.occludesWorldProjection(state)) return;
        HologramRenderer.world(state, event.partialTicks);
    }
}
