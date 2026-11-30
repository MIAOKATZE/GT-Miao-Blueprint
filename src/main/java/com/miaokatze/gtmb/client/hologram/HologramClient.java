// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.LinkedHashSet;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S21PacketChunkData;
import net.minecraft.network.play.server.S26PacketMapChunkBulk;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.StatCollector;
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
import com.gtnewhorizon.structurelib.event.BlockChangeNotifier;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.hologram.HologramService;
import com.miaokatze.gtmb.hologram.HologramSnapshotAssembly;
import com.miaokatze.gtmb.hologram.HologramSnapshotCodec;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.miaokatzecore.client.camera.slice.SliceBackend;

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

    /** An opening intent belongs to one request and one uninterrupted screen/world context. */
    static void cutWorkspaceOpening(String requestId) {
        Minecraft mc = Minecraft.getMinecraft();
        rootCloseFence.clear();
        cutWorkspaceRequestId = requestId;
        cutWorkspaceWorld = mc.theWorld;
        cutWorkspaceConnection = mc.getNetHandler();
        cutWorkspaceDeadline = System.nanoTime() + HologramCutRequests.READ_TIMEOUT_NS;
    }

    static void cutWorkspaceOpeningRejected(String requestId) {
        if (cutWorkspaceRequestId.equals(requestId)) clearCutWorkspaceOpening();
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
    private static final long SNAPSHOT_PREPARE_NANOS = 2_000_000L;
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

    /** Native StructureLib notifications describe actual block/meta changes, never render-only refreshes. */
    static void nativeBlockChanged(net.minecraft.world.World world, int x, int y, int z) {
        Minecraft client = Minecraft.getMinecraft();
        if (client != null && client.theWorld == world) HologramRenderer.worldBlockChanged(x, y, z);
        HologramScreen screen = nativeUpdateScreen(world, null);
        if (screen != null) screen.nativeBlockChanged(x, y, z);
    }

    /** GT's own post-update callback changes machine identity/facing without replacing the block. */
    public static void nativeTileChanged(TileEntity tile) {
        if (tile != null && !tile.isInvalid())
            nativeTileChanged(tile.getWorldObj(), tile.xCoord, tile.yCoord, tile.zCoord);
    }

    public static void nativeTileChanged(net.minecraft.world.World world, int x, int y, int z) {
        Minecraft client = Minecraft.getMinecraft();
        if (client != null && world != null && client.theWorld == world) HologramRenderer.worldBlockChanged(x, y, z);
    }

    /** The controller's native stream has been applied before this notification. */
    public static void nativeTileChanged(NetHandlerPlayClient connection, WorldClient world, int x, int y, int z) {
        Minecraft client = Minecraft.getMinecraft();
        if (client == null || world == null
            || connection == null
            || client.theWorld != world
            || client.getNetHandler() != connection) return;
        HologramRenderer.worldBlockChanged(x, y, z);
        HologramScreen screen = nativeUpdateScreen(world, connection);
        if (screen != null) screen.nativeFormedSiteChanged(x, y, z);
    }

    /** Called only after vanilla has applied the S21 data, including its early-return unload form. */
    public static void nativeChunkReceived(NetHandlerPlayClient connection, WorldClient world,
        S21PacketChunkData packet) {
        if (connection == null) return;
        if (Minecraft.getMinecraft() != null && Minecraft.getMinecraft().theWorld == world
            && Minecraft.getMinecraft()
                .getNetHandler() == connection)
            HologramRenderer.worldChunkChanged(
                packet.func_149273_e(),
                packet.func_149271_f(),
                packet.func_149274_i() ? 0xffff : packet.func_149276_g());
        HologramScreen screen = nativeUpdateScreen(world, connection);
        if (screen != null) screen.nativeChunkChanged(
            packet.func_149273_e(),
            packet.func_149271_f(),
            packet.func_149274_i() ? 0xffff : packet.func_149276_g());
    }

    /** S26 has already filled every listed chunk. A single relevant chunk invalidates the one observation. */
    public static void nativeChunksReceived(NetHandlerPlayClient connection, WorldClient world,
        S26PacketMapChunkBulk packet) {
        if (connection == null) return;
        if (Minecraft.getMinecraft() != null && Minecraft.getMinecraft().theWorld == world
            && Minecraft.getMinecraft()
                .getNetHandler() == connection)
            for (int i = 0; i < packet.func_149254_d(); i++)
                HologramRenderer.worldChunkChanged(packet.func_149255_a(i), packet.func_149253_b(i), 0xffff);
        HologramScreen screen = nativeUpdateScreen(world, connection);
        if (screen == null) return;
        for (int i = 0; i < packet.func_149254_d(); i++)
            if (screen.nativeChunkChanged(packet.func_149255_a(i), packet.func_149253_b(i), 0xffff)) return;
    }

    private static HologramScreen nativeUpdateScreen(net.minecraft.world.World world, Object connection) {
        Minecraft client = Minecraft.getMinecraft();
        if (client == null || world == null
            || !world.isRemote
            || client.theWorld != world
            || connection != null && client.getNetHandler() != connection) return null;
        return client.currentScreen instanceof HologramScreen screen ? screen : null;
    }

    public static void install() {
        if (installed) return;
        installed = true;
        BlockChangeNotifier.addListener(
            (world, chunk, x, y, z, oldBlock, newBlock, oldMeta, newMeta) -> nativeBlockChanged(world, x, y, z));
        // This client-only initialization precedes opening any editor; no file lookup in an action or frame.
        var directory = Minecraft.getMinecraft().mcDataDir;
        privateEditPreset = HologramPrivateEditPerformance.load(directory == null ? null : directory.toPath());
        HologramSelectionInput.install();
        HologramIsometricCamera.INSTANCE.install();
        HologramLibraryClient.INSTANCE.install();
        HologramCutClient.INSTANCE.install();
        com.miaokatze.gtmb.hologram.HologramNativePresetStock.setReceiver((reply, handler) -> {
            Minecraft client = Minecraft.getMinecraft();
            client.func_152344_a(() -> {
                if (client.getNetHandler() == handler && client.currentScreen instanceof HologramScreen screen)
                    screen.receiveNativePreset(reply);
            });
        });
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
        com.miaokatze.gtmb.main.OptionalTestLab
            .call("com.miaokatze.gtmb.client.hologram.HologramClientSmoke", "install");
        com.miaokatze.gtmb.main.OptionalTestLab
            .call("com.miaokatze.gtmb.client.hologram.HologramCutNativeClientProbe", "install");
        com.miaokatze.gtmb.main.OptionalTestLab
            .call("com.miaokatze.gtmb.client.hologram.HologramBackgroundNativeProbe", "install");
    }

    private static long lastUseTick = Long.MIN_VALUE;
    private static net.minecraft.world.World lastUseWorld;
    private static final HologramWorldFlow.PreviewDistance previewDistance = new HologramWorldFlow.PreviewDistance();
    private static int cameraOffset;

    static void resetCameraOffset() {
        cameraOffset = 0;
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
        return localArea != null || HologramLocalPlacement.INSTANCE.active()
            || state != null && HologramCutInput.blueprintBusy(state.data);
    }

    static boolean cameraEligible() {
        boolean automaticPause = com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks.isAutomaticPauseScreen();
        if (!projectorWorld(automaticPause) || HologramBackgroundTasks.busy()
            || localAreaFinishing
            || state != null && state.data.getBoolean("areaImporting")) return false;
        return areaProjectorWorld(automaticPause) || HologramCutClient.INSTANCE.cameraContext()
            || HologramLocalPlacement.INSTANCE.active()
            || worldStage() == HologramWorldFlow.Stage.MOVING
            || worldStage() == HologramWorldFlow.Stage.LOCKED;
    }

    static boolean cameraContext() {
        return cameraEligible();
    }

    static boolean cameraToggleRequested() {
        return true;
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

    private static HologramWorldFlow.Stage worldStage() {
        if (HologramLocalPlacement.INSTANCE.active())
            return HologramLocalPlacement.INSTANCE.locked() ? HologramWorldFlow.Stage.LOCKED
                : HologramWorldFlow.Stage.MOVING;
        if (localArea != null) return HologramWorldFlow.Stage.AREA;
        if (state != null && pendingPositionLock.cancelling(state.data)) return HologramWorldFlow.Stage.WORKSPACE;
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
            && (state.data.getBoolean("areaSelecting") || state.data.getBoolean("areaImporting"));
    }

    private static void use(NBTTagCompound input) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!projectorWorld() || !worldInputFocused()) return;
        if (handlePlacementUse(mc)) return;
        if (!cameraPlacementClickAllowed()) return;
        if (HologramIsometricCamera.INSTANCE.blocksWorldInput()) {
            invalidCameraTarget();
            return;
        }
        if (HologramLocalPlacement.INSTANCE.active() && !HologramLocalPlacement.INSTANCE.submitting()) {
            if (usePressFence.consume()) HologramLocalPlacement.INSTANCE.use(shiftHeld());
            return;
        }
        if (HologramBackgroundTasks.busy()) {
            if (!controllerOpen.canOpenWhileScanning() || !controllerClick(input)) {
                if (usePressFence.consume()) HologramBackgroundTasks.reopen();
                return;
            }
        } else if (HologramBackgroundTasks.reopen()) return;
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
        HologramWorldFlow.Intent intent = HologramWorldFlow.intent(
            worldStage(),
            shift ? HologramWorldFlow.Gesture.SHIFT_RIGHT
                : alt ? HologramWorldFlow.Gesture.ALT_RIGHT : HologramWorldFlow.Gesture.RIGHT);
        if (intent == HologramWorldFlow.Intent.NONE) return;
        if (!usePressFence.consume()) return;
        if (state != null && pendingPositionLock.cancelling(state.data)) {
            positionLockNotice(text("worldGuideLockCancelling", "Cancelling placement…"));
            return;
        }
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
    private long cameraEscapeKeyTime = Long.MIN_VALUE;

    /** Area/cut handlers run first. The remaining world clicks use the same orthographic target. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void cameraWorldMouse(MouseEvent event) {
        if (!HologramIsometricCamera.INSTANCE.active() || !projectorWorld() || event.button != 0 && event.button != 1)
            return;
        event.setCanceled(true);
        if (event.button != 0 || !event.buttonstate) return;
        cameraRotationClick(event.button);
    }

    /** Core invokes this only for a short click after releasing its optional rotation capture. */
    static void cameraRotationClick(int button) {
        if (button != 0 || !HologramIsometricCamera.INSTANCE.active() || HologramBackgroundTasks.busy()) return;
        if (!worldInputFocused() || !cameraPlacementClickAllowed()) return;
        usePressFence.observe(false, false);
        if (HologramCutClient.INSTANCE.cameraClick(button)) return;
        if (!projectorWorld()) return;
        if (HologramLocalPlacement.INSTANCE.active() && !HologramLocalPlacement.INSTANCE.submitting()) {
            if (usePressFence.consume()) HologramLocalPlacement.INSTANCE.use(shiftHeld());
            return;
        }
        if (areaProjectorWorld()) {
            cameraAreaClick(button);
            return;
        }
        if (worldStage() == HologramWorldFlow.Stage.LOCKED) {
            HologramNetwork.clientUse(0, 0, 0, ForgeDirection.UP.ordinal(), true);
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

    private static void cameraAreaClick(int button) {
        HologramSelectionInput.CameraAction action = HologramSelectionInput.cameraAction(
            button,
            controlHeld(),
            shiftHeld(),
            altHeld(),
            false,
            localArea != null && localArea.continuousActive());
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
            int closeRejections = localArea.polygonCloseRejections();
            try {
                localArea.continuousPoint(point[0], point[1], point[2]);
                localAreaView = null;
            } catch (java.io.IOException invalid) {
                if (localArea.polygonCloseRejections() != closeRejections) HologramAreaOverlay.flashPolygonStart();
                selectionNotice(invalid.getMessage());
            }
        } else localAreaPoint(
            action == HologramSelectionInput.CameraAction.CORNER_ONE ? 1 : 2,
            point[0],
            point[1],
            point[2],
            areaSelectionMode(controlHeld(), shiftHeld()));
    }

    private static boolean cameraPositioning() {
        return HologramLocalPlacement.INSTANCE.active() ? !HologramLocalPlacement.INSTANCE.locked()
            : HologramCutClient.INSTANCE.cameraContext()
                ? HologramCutClient.INSTANCE.aiming() && !HologramCutClient.INSTANCE.selecting()
                : worldStage() == HologramWorldFlow.Stage.MOVING;
    }

    static boolean cameraPlacementClickAllowed() {
        boolean placement = HologramLocalPlacement.INSTANCE.active()
            || HologramCutClient.INSTANCE.cameraContext() && !HologramCutClient.INSTANCE.selecting()
            || worldStage() == HologramWorldFlow.Stage.MOVING
            || worldStage() == HologramWorldFlow.Stage.LOCKED;
        return HologramPlacementPointer
            .allowsClick(HologramIsometricCamera.INSTANCE.active(), placement, controlHeld());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void cutMouse(MouseEvent event) {
        if (!worldInputFocused()) return;
        int useButton = HologramIsometricCamera.INSTANCE.active() ? 0
            : Minecraft.getMinecraft().gameSettings.keyBindUseItem.getKeyCode() + 100;
        if (event.buttonstate && event.button == useButton) {
            // A fresh native press proves an external release occurred even when no release event reached Minecraft.
            usePressFence.observe(false, false);
        }
        if (HologramIsometricCamera.INSTANCE.active() && (event.button == 1
            && !(controlHeld() && (areaProjectorWorld() || HologramCutClient.INSTANCE.selecting()))
            || event.button == 0 && !controlHeld()
                && !(areaProjectorWorld() && !HologramCutClient.INSTANCE.cameraContext())
                && Keyboard.isCreated()
                && Keyboard.isKeyDown(Keyboard.KEY_R))) {
            event.setCanceled(true);
            return;
        }
        if ((event.button == 0 || event.button == 1) && HologramIsometricCamera.INSTANCE.blocksWorldInput()) {
            event.setCanceled(true);
            if (event.buttonstate) invalidCameraTarget();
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
            if (!cameraPositioning() || controlHeld())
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
            HologramSelectionInput.CameraAction action = HologramSelectionInput.cameraAction(
                event.button,
                control,
                shift,
                altHeld(),
                false,
                localArea != null && localArea.continuousActive());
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
                int closeRejections = localArea.polygonCloseRejections();
                try {
                    localArea.continuousPoint(point[0], point[1], point[2]);
                    localAreaView = null;
                } catch (java.io.IOException invalid) {
                    if (localArea.polygonCloseRejections() != closeRejections) HologramAreaOverlay.flashPolygonStart();
                    selectionNotice(invalid.getMessage());
                }
            } else localAreaPoint(
                action == HologramSelectionInput.CameraAction.CORNER_ONE ? 1 : 2,
                point[0],
                point[1],
                point[2],
                areaSelectionMode(control, shift));
            return;
        }
        if (localArea != null && localArea.continuousActive()) {
            event.setCanceled(true);
            if (event.button == 0) {
                int closeRejections = localArea.polygonCloseRejections();
                int[] point = areaSelectionAnchor();
                if (point == null) invalidCameraTarget();
                else try {
                    localArea.continuousPoint(point[0], point[1], point[2]);
                    localAreaView = null;
                } catch (java.io.IOException invalid) {
                    if (localArea.polygonCloseRejections() != closeRejections) HologramAreaOverlay.flashPolygonStart();
                    selectionNotice(invalid.getMessage());
                }
            }
            return;
        }
        if ((event.button == 1 || HologramIsometricCamera.INSTANCE.active() && event.button == 0) && shift
            && !control
            && !altHeld()) {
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

    private static boolean handlePlacementUse(Minecraft mc) {
        var context = HologramClientStockNative.context(mc);
        var structure = HologramClientStockNative.OWNER;
        boolean structurePending = structure.pendingHere(context);
        if (!structurePending && !HologramBackgroundTasks.ownedPlacementTask()) return false;
        if (usePressFence.consume() && shiftHeld()) {
            if (structurePending) structure.cancelHere(context, System.nanoTime());
            else HologramBackgroundTasks.cancel();
        }
        return true;
    }

    @SubscribeEvent
    public void areaGuide(RenderGameOverlayEvent.Text event) {
        HologramWorldGuide.clearRenderWitness();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null || mc.gameSettings.hideGUI) return;
        java.util.List<String> lines = new java.util.ArrayList<>();
        var stockContext = HologramClientStockNative.context(mc);
        var stock = HologramClientStockNative.OWNER;
        String placement = stock.worldStatus(stockContext, System.nanoTime());
        if (placement.isEmpty() && HologramBackgroundTasks.ownedPlacementVisible())
            placement = HologramBackgroundTasks.ownedPlacementStatus();
        if (!placement.isEmpty()) {
            lines.add(placement);
            if (mc.currentScreen == null && projectorWorld()
                && (stock.pendingHere(stockContext) || HologramBackgroundTasks.ownedPlacementTask()))
                lines.add(text("worldGuideStopPlacement", "Shift + right-click: stop placement"));
            HologramWorldGuide.draw(lines, event.resolution);
            return;
        }
        if (mc.currentScreen != null) return;
        HologramIsometricCamera.INSTANCE.guide(lines);
        if (HologramIsometricCamera.INSTANCE.active()) {
            cameraGuide(lines, event.resolution);
            return;
        }
        if (projectorWorld() && HologramLocalPlacement.INSTANCE.active()
            && !HologramLocalPlacement.INSTANCE.submitting()) {
            if (HologramIsometricCamera.INSTANCE.active()) {
                lines.add(
                    text(
                        HologramLocalPlacement.INSTANCE.locked() ? "camera.placementLocked" : "camera.placementMoving",
                        "Left: lock / confirm placement"));
                if (HologramLocalPlacement.INSTANCE.locked())
                    lines.add(text("worldGuideSelectionKeys", "Arrows: move"));
                HologramWorldGuide.draw(lines, event.resolution);
                return;
            }
            lines.add(
                HologramLocalPlacement.INSTANCE.display() == null ? "正在准备蓝图预览…"
                    : HologramLocalPlacement.INSTANCE.locked() ? "位置已锁定；右键核对材料，Shift + 右键解锁" : "移动鼠标预览位置；右键锁定位置");
            lines.add("R：水平旋转 · Ctrl + R：垂直旋转 · Esc：取消");
            if (HologramLocalPlacement.INSTANCE.locked()) lines.add("方向键：微调位置 · Alt + 上/下：高度");
            HologramWorldGuide.draw(lines, event.resolution);
            return;
        }
        if (projectorWorld() && HologramBackgroundTasks.busy() && !HologramBackgroundTasks.ownedPlacementTask()) {
            lines.add(HologramBackgroundTasks.status());
            lines.add(text("worldGuideBackground", "Right-click: return to the current task"));
            HologramWorldGuide.draw(lines, event.resolution);
            return;
        }
        HologramProgress worldProgress = HologramClientProgress.view("server", "");
        if (projectorWorld() && worldProgress != null)
            lines.add(HologramProgressView.summary(worldProgress, System.nanoTime()));
        HologramProgress snapshotProgress = HologramClientProgress.view("snapshot", "");
        if (projectorWorld() && snapshotProgress != null && (worldProgress == null || !snapshotProgress.complete))
            lines.add(HologramProgressView.summary(snapshotProgress, System.nanoTime()));
        if (projectorWorld() && HologramJobVisuals.waitingForFull())
            lines.add(HologramProgressView.phase("job.visualLag"));
        HologramProgress libraryProgress = HologramLibraryClient.INSTANCE.progress();
        if (projectorWorld() && libraryProgress != null)
            lines.add(HologramProgressView.summary(libraryProgress, System.nanoTime()));
        NBTTagCompound cursorSelection = HologramCutClient.INSTANCE.selectionSnapshot();
        if (cursorSelection == null && areaProjectorWorld()) cursorSelection = localAreaRenderSelection();
        if (cursorSelection != null) HologramWorldGuide.drawSelectionCursor(cursorSelection, event.resolution);
        if (HologramCutClient.INSTANCE.guide(lines)) {
            HologramWorldGuide.draw(lines, event.resolution);
            return;
        }
        if (projectorWorld() && HologramLibraryClient.INSTANCE.quickInProgress()) lines.add(
            HologramLibraryClient.INSTANCE.status() + " · "
                + HologramLibraryClient.bytes(HologramLibraryClient.INSTANCE.progressBytes())
                + " / "
                + HologramLibraryClient.bytes(HologramLibraryClient.INSTANCE.totalBytes()));
        HologramWorldFlow.Stage stage = worldStage();
        if (state != null && pendingPositionLock.cancelling(state.data) && projectorWorld())
            lines.add(text("worldGuideLockCancelling", "Cancelling placement…"));
        if (stage == HologramWorldFlow.Stage.WORKSPACE) {
            if (projectorWorld() && !HologramLibraryClient.INSTANCE.quickInProgress()
                && (state == null || !pendingPositionLock.cancelling(state.data))) idleGuide(lines);
            HologramWorldGuide.draw(lines, event.resolution);
            return;
        }
        if (stage == HologramWorldFlow.Stage.AREA && areaWorldContext() && !areaProjectorWorld()) {
            lines.add(
                text(
                    "worldGuideAreaPaused",
                    "Area selection paused · Hold the same projector to continue · Esc exits selection"));
            HologramWorldGuide.draw(lines, event.resolution);
            return;
        }
        NBTTagCompound areaSelection = localAreaRenderSelection();
        if (areaSelection != null) {
            if (localAreaCapture != null) {
                lines.add(
                    text("worldGuideAreaImport", "Importing selected area") + " " + localAreaCapture.progress() + "%");
                HologramWorldGuide.draw(lines, event.resolution);
                return;
            }
            lines.add(
                text(
                    HologramIsometricCamera.INSTANCE.active() ? "worldGuideArea.camera" : "worldGuideArea",
                    "Select corners locally; Shift + right-click imports; Esc cancels"));
            HologramWorldGuide.selectionGuide(lines, areaSelection);
            HologramWorldGuide.draw(lines, event.resolution);
            return;
        }
        if (!projectorWorld() || state == null || mc.theWorld != snapshotWorld) return;
        if (areaSelection == null) areaSelection = state.data;
        String key = state != null && state.data.getBoolean("areaImporting") ? "worldGuideAreaImport"
            : stage == HologramWorldFlow.Stage.AREA ? "worldGuideArea"
                : stage == HologramWorldFlow.Stage.MOVING ? "worldGuideMoving"
                    : stage == HologramWorldFlow.Stage.LOCKED ? "worldGuideLocked"
                        : stage == HologramWorldFlow.Stage.JOB ? "worldGuideJob" : "worldGuideIdle";
        lines.add(
            positionLockPending(state)
                ? text("worldGuideLockPending", "Position locked; checking with the server… Esc cancels")
                : text(
                    HologramIsometricCamera.INSTANCE.active() ? key + ".camera" : key,
                    "Left-click: select / lock / confirm"));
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
            int[] anchor = stage == HologramWorldFlow.Stage.AREA ? areaSelectionAnchor() : movingAnchor(state);
            if (anchor == null)
                lines.add(text("camera.noTarget", "No valid displayed target / target chunk is not loaded"));
            else lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    text("worldGuideTarget", "Distance %d | Target %d, %d, %d | Alt + scroll: distance"),
                    HologramIsometricCamera.INSTANCE.active() ? cameraOffset : previewDistance.distance(),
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
        }
        HologramWorldGuide.draw(lines, event.resolution);
    }

    /** The active camera shows its own gestures, without ordinary-view or unrelated tool guidance. */
    private static void cameraGuide(java.util.List<String> lines,
        net.minecraft.client.gui.ScaledResolution resolution) {
        NBTTagCompound selection = HologramCutClient.INSTANCE.selectionSnapshot();
        if (selection == null && areaProjectorWorld()) selection = localAreaRenderSelection();
        if (selection == null && areaProjectorWorld() && state != null) selection = state.data;
        if (selection != null) {
            lines.clear();
            HologramWorldGuide.selectionGuide(lines, selection);
            HologramWorldGuide.draw(lines, resolution);
            return;
        } else if (HologramCutClient.INSTANCE.cameraContext()) {
            HologramCutClient.INSTANCE.guide(lines);
        } else {
            boolean locked = HologramLocalPlacement.INSTANCE.active() ? HologramLocalPlacement.INSTANCE.locked()
                : worldStage() == HologramWorldFlow.Stage.LOCKED;
            lines.add(
                text(locked ? "camera.placementLocked" : "camera.placementMoving", "Left: lock / confirm placement"));
        }
        HologramProgress progress = HologramClientProgress.view("server", "");
        String status = HologramCutClient.INSTANCE.cameraContext() ? HologramCutClient.INSTANCE.cameraStatus()
            : progress == null ? "" : HologramProgressView.summary(progress, System.nanoTime());
        if (!status.isEmpty()) lines.add(status);
        else if (selection != null || worldStage() == HologramWorldFlow.Stage.MOVING) {
            int[] target = cameraPositioning() ? movingAnchor(state) : worldTarget(false).anchor;
            lines.add(
                target == null ? text("camera.noTarget", "No visible loaded target / camera updating")
                    : String.format(
                        java.util.Locale.ROOT,
                        text("camera.target", "Target %d, %d, %d | Depth %d"),
                        target[0],
                        target[1],
                        target[2],
                        cameraOffset));
        }
        HologramWorldGuide.draw(lines, resolution);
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
        lines.add(text("worldGuideHeld", "Neko Blueprint Hologram Projector · Blueprint mode"));
        lines.add(text("worldGuideOpen", "Right-click: workspace / import a constructable controller"));
        // Capture owns ordinary gestures until its authoritative result arrives.
        if (state != null && state.data.getBoolean("capturePending")) return;
        lines.add(text("worldGuideChoose", "Shift+right-click: choose Blueprint / Cut selection"));
        lines.add(text("worldGuideCutStorage", "Ctrl+Shift+right-click: open stored cuts"));
        boolean lastBlueprint = HologramLibraryClient.INSTANCE.knownQuickSource() == 1
            || tag != null && !tag.getString("gtitHologramPreset")
                .isEmpty();
        if (!lastBlueprint && sameTool) lastBlueprint = !state.data.getString("selectedPresetId")
            .isEmpty();
        lines.add(
            lastBlueprint ? text("worldGuideLast", "Alt+right-click: preview the last blueprint")
                : text("worldGuideChooseFirst", "Choose a blueprint in the workspace to prepare quick placement"));
        HologramCutClient.INSTANCE.idleGuide(lines);
        if (sameTool && state.data.getBoolean("editCanUndo"))
            lines.add(text("worldGuideUndo", "Right-click: return to the editor to undo planning changes"));
        else if (sameTool && state.data.getBoolean("draftAvailable"))
            lines.add(text("worldGuideDraft", "Saved controller draft · Right-click: return to the workspace"));
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        HologramIsometricCamera.INSTANCE.tick();
        syncSnapshotWorld();
        HologramBackgroundTasks.tick();
        installDecoded(snapshotInbox.poll());
        prepareSnapshotStep();
        advanceSnapshotFlow();
        HologramLibraryClient.INSTANCE.tick();
        HologramLocalPlacement.INSTANCE.tick();
        HologramCutClient.INSTANCE.tick();
        Minecraft mc = Minecraft.getMinecraft();
        HologramLocalControllerGhost.tickHeld(mc);
        advanceLocalAreaCapture(mc);
        ItemStack tool = mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        boolean changed = inputContext.observe(
            mc.theWorld,
            mc.currentScreen,
            tool == null ? null : tool.getItem(),
            tool == null ? 0 : tool.getItemDamage(),
            mc.thePlayer == null ? -1 : mc.thePlayer.inventory.currentItem,
            tool == null || !tool.hasTagCompound() ? ""
                : tool.getTagCompound()
                    .getString("gtitHologramToolId"),
            tool,
            inputScreenChanged);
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
        if (HologramLocalPlacement.INSTANCE.active()) {
            HologramLocalPlacement.INSTANCE.input(projectorWorld(), changed);
            if (projectorWorld() && rotate && !HologramIsometricCamera.INSTANCE.active())
                HologramLocalPlacement.INSTANCE.turn(controlHeld());
            return;
        }
        lockedNudge(mc, changed);
        if (areaSelectionInput.tick(localArea, areaProjectorWorld() && !localAreaFinishing)) localAreaView = null;
        if (!projectorWorld() || state == null || mc.theWorld != snapshotWorld) return;
        if (!rotate || HologramIsometricCamera.INSTANCE.active()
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
        HologramProgressView.beginFrame();
        HologramLibraryClient.INSTANCE.advanceFrame();
        if (Minecraft.getMinecraft().currentScreen instanceof HologramScreen workbench) {
            workbench.ui.library.advanceLocalWorkspaceFrame();
            workbench.advanceLocalController();
        }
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
        nudgeInputSession = currentSession;
        nudgeDispatch
            .sync(currentSession, state == null ? -1 : state.data.getLong("planRevision"), tick, changed || !enabled);
        if (changed || !enabled) queuedRepeatKey = -1;
        int[] keys = { Keyboard.KEY_UP, Keyboard.KEY_DOWN, Keyboard.KEY_LEFT, Keyboard.KEY_RIGHT };
        int fired = -1, pressed = 0;
        boolean repeat = false;
        boolean repeatHeld = queuedRepeatKey < 0;
        for (int i = 0; i < keys.length; i++) {
            boolean held = Keyboard.isCreated() && Keyboard.isKeyDown(keys[i]);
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
            boolean alt = Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU);
            HologramWorldFlow.Nudge direction = fired == 0
                ? alt ? HologramWorldFlow.Nudge.UP : HologramWorldFlow.Nudge.FORWARD
                : fired == 1 ? alt ? HologramWorldFlow.Nudge.DOWN : HologramWorldFlow.Nudge.BACKWARD
                    : fired == 2 ? HologramWorldFlow.Nudge.LEFT : HologramWorldFlow.Nudge.RIGHT;
            net.minecraft.entity.EntityLivingBase camera = mc.renderViewEntity == null ? mc.thePlayer
                : mc.renderViewEntity;
            nudgeDispatch.queue(HologramWorldFlow.nudgeOffset(camera.rotationYaw, direction), repeat);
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
        if (Keyboard.isCreated() && Keyboard.getEventKey() == Keyboard.KEY_DELETE) {
            boolean enabled = areaProjectorWorld() && localArea != null
                && !localAreaFinishing
                && !HologramBackgroundTasks.busy()
                && !HologramCutClient.INSTANCE.active()
                && Minecraft.getMinecraft().inGameHasFocus;
            if (areaSelectionInput.deleteKey(localArea, enabled, Keyboard.getEventKeyState(), Keyboard.isRepeatEvent()))
                localAreaView = null;
        }
        if (Keyboard.isCreated() && Keyboard.getEventKey() == Keyboard.KEY_ESCAPE && Keyboard.getEventKeyState()) {
            if (cameraEscapeKeyTime == Keyboard.getEventNanoseconds()) return;
            if (HologramIsometricCamera.INSTANCE.active()) {
                HologramIsometricCamera.INSTANCE.close();
                return;
            }
        }
        HologramCutClient.INSTANCE.keyInput();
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
        if (event.gui != null && HologramIsometricCamera.INSTANCE.active()
            && !HologramIsometricCamera.INSTANCE.keepsGui(event.gui)) {
            HologramIsometricCamera.INSTANCE.close();
            if (event.gui instanceof GuiIngameMenu) {
                // Forge publishes GuiOpenEvent before FML's non-cancelable KeyInputEvent for the same Escape.
                if (Keyboard.isCreated()) cameraEscapeKeyTime = Keyboard.getEventNanoseconds();
                event.setCanceled(true);
                return;
            }
        }
        previewDistance.sync(false, null, "");
        if (HologramCutClient.INSTANCE.escape(event)) return;
        if (event.gui instanceof GuiIngameMenu && projectorWorld()
            && HologramLocalPlacement.INSTANCE.active()
            && !HologramLocalPlacement.INSTANCE.submitting()) {
            HologramLocalPlacement.INSTANCE.clear();
            event.setCanceled(true);
            return;
        }
        if (HologramBackgroundTasks.busy()) return;
        if (event.gui instanceof GuiIngameMenu && projectorWorld()
            && HologramLibraryClient.INSTANCE.cancelQuickPlacement()) {
            HologramWorldFlow.Intent pendingIntent = HologramWorldFlow
                .intent(worldStage(), HologramWorldFlow.Gesture.ESCAPE);
            if (state == null || pendingIntent != HologramWorldFlow.Intent.CANCEL_AREA
                && pendingIntent != HologramWorldFlow.Intent.CANCEL_PLACEMENT) {
                event.setCanceled(true);
                return;
            }
        }
        if (event.gui instanceof GuiIngameMenu && localArea != null) {
            requestAreaDiscard(event);
            return;
        }
        if (!(event.gui instanceof GuiIngameMenu) || state == null || !areaWorldContext() && !projectorWorld()) return;
        HologramWorldFlow.Intent intent = HologramWorldFlow.intent(worldStage(), HologramWorldFlow.Gesture.ESCAPE);
        if (intent != HologramWorldFlow.Intent.CANCEL_AREA && intent != HologramWorldFlow.Intent.CANCEL_PLACEMENT)
            return;
        if (intent == HologramWorldFlow.Intent.CANCEL_AREA) {
            requestAreaDiscard(event);
            return;
        }
        event.setCanceled(true);
        if (intent == HologramWorldFlow.Intent.CANCEL_PLACEMENT)
            dismissRootView(state.session, state.data.getLong("uiSequence"));
        worldAction(intent == HologramWorldFlow.Intent.CANCEL_AREA ? "cancelAreaSelection" : "cancelVirtualPlacement");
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

    private static void worldAction(String action) {
        if (HologramBackgroundTasks.busy()) return;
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
        if ("cancelAreaSelection".equals(action)) {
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
        if ("cancelVirtualPlacement".equals(action)) pendingPositionLock.cancel(request);
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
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

    private static NBTTagCompound localAreaRenderSelection() {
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

    private static void openCachedWorkspace() {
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
                HologramTextures.resourceGeneration(),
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
            dismissControllerOpening(nbt.getLong("controllerOpenId"));
            pendingPositionLock.rejected(nbt);
            Minecraft mc = Minecraft.getMinecraft();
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
        HologramLocalControllerGhost.clear();
        HologramScreen.clearRetainedSite();
        controllerOpen.forgetTarget();
        boolean connectionChanged = connection != assemblyConnection;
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
        if ("blueprintPlacement".equals(nbt.getString("openPurpose"))) HologramScreen.rememberBlueprintPlacement(next);
        Minecraft mc = Minecraft.getMinecraft();
        snapshotWorld = mc.theWorld;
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
                if (same && screen.retainsPlacementReview(next)) screen.updateState(next);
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
        try (SliceBackend.Scope scope = SliceBackend.worldPreview()) {
            renderWorldPreview(event);
        }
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
        if (pendingPositionLock.cancelling(state.data)) return;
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
