// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiCanvas.*;
import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;
import static net.minecraft.client.gui.Gui.*;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;

/** Minecraft screen adapter. Domain state and behavior live in composed workflow modules. */
public final class HologramScreen extends HologramMuiCanvasScreen implements HologramUiHost {

    private static final long LOCAL_CONTROLLER_FRAME_NANOS = 3_000_000L;
    private static final int LOCAL_CONTROLLER_FRAME_ROWS = 8_192;
    private static final String[] NATIVE_TARGET_FIELDS = { "main", "mainExplicit", "channels", "presetActive",
        "hatchTier", "hatchDowngrade", "hatchProfile", "nativeHatchChoices", "siteKnown", "siteExplicitTarget",
        "siteControllerConfiguration", "siteControllerCopyRequiresPlayer", "siteActualBlocks" };

    HologramUiModules ui = new HologramUiModules(this);
    private final HologramEditorWorkspaces.Graphs workspaceGraphs = new HologramEditorWorkspaces.Graphs();
    private final java.util.Set<HologramUiModules> initializedGraphs = java.util.Collections
        .newSetFromMap(new java.util.IdentityHashMap<>());
    private com.cleanroommc.modularui.widget.ParentWidget<?> workspaceMount;
    private boolean websiteConfirmationResumePending;
    private boolean detached, detachedStarted, detachedReturned, detachedReplay;
    private String detachedTopic;
    private Runnable detachedReturn;
    private long controllerRequest;
    private TileEntity openingController;
    private Object openingConnection;
    private ItemStack openingTool, openingToolSnapshot;
    private String openingToolId;
    private int openingSlot;
    private HologramLocalControllerCapture localController;
    private volatile HologramState.Preparation localControllerPreparation;
    private HologramLocalControllerCapture localViewportCapture;
    private HologramCompactViewport localControllerViewport;
    private boolean nativeSiteProjectionPending, nativeSiteProjectionAdopted, remoteTargetProjectionPending;
    private boolean nativeSiteDeclarationReady;
    private java.util.List<com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell> nativeSiteCells = java.util.Collections
        .emptyList();
    private HologramState localControllerTarget;
    private HologramState nativeInstalledSite;
    private int localControllerSide;
    private HologramState localControllerPrevious;
    private HologramState localControllerBaseline;
    private HologramState.Cell localControllerInteractionCell;
    private net.minecraft.nbt.NBTTagList localControllerCapabilities;
    private NBTTagCompound localControllerToolSettings, pendingControllerToolSettings;
    private NBTTagCompound nativeTargetSettings;
    private NBTTagCompound nativeSiteSettings;
    private HologramNativeControllerState nativeControllerState;
    private com.miaokatze.gtmb.hologram.HologramStockNativeWire.Confirmation nativeObservationRequest;
    private HologramStockNativeWire.Confirmation nativePreparationRequest;
    private HologramStockNativeWire.Key preparedNativeKey;
    private boolean nativeObservationNeeded = true;
    private boolean nativeSiteInitialized;
    private static RetainedSite retainedSite;
    private RetainedSite reopeningSite;
    private NBTTagCompound pendingNativeTargetSettings;
    private String nativeReadOnlySiteReason;
    private NBTTagCompound controllerOptionsFallback;
    private boolean rememberControllerOptions;
    private HologramState suspendedLocalBlueprint;

    private final Object openedWorld, openedConnection, openedPlayer;
    private final int openedDimension;
    private final long openedPresentationResources;

    @com.github.bsideup.jabel.Desugar
    private record RetainedSite(HologramState state, Object world, Object connection, Object player, TileEntity tile,
        String tool, int slot, int side, long resources) {

        boolean current(HologramScreen screen) {
            return world == screen.openedWorld && connection == screen.openedConnection
                && player == screen.openedPlayer
                && tile == screen.openingController
                && !tool.isEmpty()
                && tool.equals(screen.openingToolId)
                && slot == screen.openingSlot
                && side == screen.localControllerSide
                && resources == HologramTextures.resourceGeneration();
        }
    }

    static void clearRetainedSite() {
        retainedSite = null;
    }

    HologramScreen(HologramState state) {
        this(state, 0);
    }

    private HologramScreen(HologramState state, long modulesStarted) {
        super("workstation");
        Minecraft client = minecraft();
        openedWorld = client.theWorld;
        openedConnection = client.getNetHandler();
        openedPlayer = client.thePlayer;
        openedDimension = client.thePlayer == null ? Integer.MIN_VALUE : client.thePlayer.dimension;
        openedPresentationResources = HologramTextures.resourceGeneration();
        HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_SCREEN_MODULES, modulesStarted);
        long sessionStarted = modulesStarted == 0 ? 0 : HologramRuntimeMetrics.start();
        try {
            ui.session.initialize(state);
            workspaceGraphs.retain(state, () -> ui);
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_SESSION_INITIALIZE, sessionStarted);
        }
    }

    HologramScreen(TileEntity tile, int dimension, long request) {
        this(controllerWaitingState(dimension, tile.xCoord, tile.yCoord, tile.zCoord));
        controllerRequest = request;
        rememberControllerContext(tile);
    }

    static HologramScreen localWorkspace(ItemStack tool, int dimension) {
        return new HologramScreen(
            localWorkspaceState(HologramLocalControllerCapture.toolSettings(tool), dimension, "blueprint"));
    }

    private static HologramState localWorkspaceState(NBTTagCompound settings, int dimension, String workspace) {
        NBTTagCompound data = new NBTTagCompound();
        for (String key : new String[] { "main", "mainExplicit", "channels", "mode", "scope", "layer", "noHatches",
            "materialMain", "materialContainers", "materialMe", "materialPriority" })
            if (settings.hasKey(key)) data.setTag(
                key,
                settings.getTag(key)
                    .copy());
        data.setString("session", "local-workspace:" + java.util.UUID.randomUUID());
        data.setString("editorWorkspace", workspace);
        data.setString("workspaceTab", "projection".equals(workspace) ? "structure" : "blueprint");
        data.setBoolean("localWorkspace", true);
        data.setBoolean("virtual", true);
        data.setBoolean("blueprintPreview", !"projection".equals(workspace));
        data.setInteger("dimension", dimension);
        data.setInteger("selected", -1);
        data.setString("title", projectorOr("native.ui.holographic_constructor", "全息构造器"));
        data.setString(
            "status",
            projectorOr("native.ui.right_click_a_real_controller_or_choose", "右击真实控制器导入结构，或在蓝图库选择蓝图后点击放置"));
        return new HologramState(data);
    }

    static HologramScreen localController(TileEntity tile, int dimension, int side) {
        long started = HologramRuntimeMetrics.start();
        try {
            HologramLocalControllerCapture capture;
            NBTTagCompound settings, inheritedSettings;
            HologramState state;
            try {
                Minecraft client = Minecraft.getMinecraft();
                ItemStack tool = client.thePlayer.getHeldItem();
                inheritedSettings = HologramLocalControllerCapture.toolSettings(tool);
                settings = (NBTTagCompound) inheritedSettings.copy();
                capture = new HologramLocalControllerCapture(tile, dimension, side, tool, settings, "");
                NBTTagCompound opening = capture.opening();
                opening.setString(
                    "status",
                    HologramClient.text(
                        "controllerLocalPreparing",
                        projectorOr("native.ui.reading_the_local_native_structure", "正在读取本地标准结构…")));
                state = new HologramState(opening);
            } finally {
                HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_CONTROLLER_CAPTURE, started);
            }
            HologramScreen screen = new HologramScreen(state, HologramRuntimeMetrics.start());
            screen.localController = capture;
            screen.localControllerSide = side;
            screen.localControllerToolSettings = inheritedSettings;
            screen.nativeTargetSettings = (NBTTagCompound) settings.copy();
            screen.nativeControllerState = new HologramNativeControllerState();
            screen.rememberControllerContext(tile);
            return screen;
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_CONTROLLER_OPENING, started);
        }
    }

    private void rememberControllerContext(TileEntity tile) {
        Minecraft client = minecraft();
        openingController = tile;
        openingConnection = client.getNetHandler();
        openingTool = client.thePlayer.getHeldItem();
        openingToolId = toolId(openingTool);
        openingToolSnapshot = openingToolId.isEmpty() && openingTool != null ? openingTool.copy() : null;
        openingSlot = client.thePlayer.inventory.currentItem;
    }

    boolean localControllerStandard() {
        return ui.session.state().data.getBoolean("localStandardController");
    }

    /** Read-only ownership check for the detached material pane and its deferred controls. */
    boolean localMaterialOwnerCurrent(HologramUiModules graph) {
        Minecraft client = minecraft();
        return client != null && client.currentScreen == this
            && ui == graph
            && localControllerStandard()
            && openedPlayer != null
            && openedPlayer == client.thePlayer
            && openedDimension == client.thePlayer.dimension
            && controllerContextCurrent();
    }

    HologramLocalMachineState localMachineState() {
        if (!localControllerStandard() || !controllerContextCurrent()) return HologramLocalMachineState.UNKNOWN;
        return HologramLocalMachineState.read(openingController);
    }

    HologramNativeControllerState nativeControllerState() {
        if (nativeControllerState == null) nativeControllerState = new HologramNativeControllerState();
        return nativeControllerState;
    }

    String nativeStatusCaption() {
        if (stockNativePending()) {
            var context = HologramClientStockNative.context(minecraft());
            if (context != null) {
                String progress = HologramClientStockNative.OWNER.worldStatus(context, System.nanoTime());
                if (!progress.isEmpty()) return progress;
            }
        }
        return nativeControllerState().statusCaption();
    }

    String nativeActionBlocker(com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation action) {
        if (!localConfigurationCurrent(ui))
            return projectorOr("native.ui.the_controller_or_held_projector_changed_reopen", "控制器或手持投影仪已变化，请重新打开结构。");
        if (stockNativePending())
            return projectorOr("native.ui.waiting_for_the_current_construction_request_to", "正在等待当前施工请求结束。");
        return nativeTargetBlocker(nativeControllerState(), ui.session.state().data, action);
    }

    static String nativeTargetBlocker(HologramNativeControllerState state, NBTTagCompound target,
        com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation action) {
        if (state.siteReviewPending()) return state.blocker(action);
        if (target.hasKey("siteKnown") && !target.getBoolean("siteKnown")
            && (!target.getBoolean("siteExplicitTarget")
                || action == com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.REPLACE
                || action == com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.DEMOLISH))
            return projectorOr("native.ui.site_parameters_unconfirmed", "现场完整范围尚未确认；请重新扫描后再替换或拆除。");
        if (action != com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.DEMOLISH
            && target.hasKey("nativeExecutionSupported")
            && !target.getBoolean("nativeExecutionSupported"))
            return projectorOr(
                "native.ui.this_controller_has_no_synchronously_executable_native",
                "此控制器尚未提供可同步执行的原生目标，当前仅供预览。");
        return state.blocker(action);
    }

    boolean selectNativeAction(int action) {
        var operation = com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.fromUiIndex(action);
        if (operation == null || !nativeActionBlocker(operation).isEmpty()) return false;
        if (!nativeControllerState().select(operation)) return false;
        if (operation == com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.REPLACE) ui.preview.view(0);
        updateState(
            ui.session.state()
                .withMetadata(nativeControllerState().metadata()));
        ui.review.closeLocalMaterials();
        return true;
    }

    private HologramStockNativeWire.Projection nativeProjection(NBTTagCompound settings, int destination,
        Command command, boolean readSiteSettings) {
        var channels = new java.util.LinkedHashMap<String, Integer>();
        var values = settings.getCompoundTag("channels");
        if (command != Command.BEGIN) for (Object name : values.func_150296_c()) {
            if (!values.hasKey((String) name, 3)) return null;
            channels.put((String) name, values.getInteger((String) name));
        }
        var action = nativeControllerState().action();
        if (command == Command.PREPARE && action == HologramStockNativeWire.Operation.DEMOLISH)
            action = HologramStockNativeWire.Operation.REPLACE;
        var hatches = new java.util.ArrayList<com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice>();
        var configuration = new NBTTagCompound();
        if (readSiteSettings) {
            configuration.setBoolean("readSiteSettings", true);
            if (reopeningSite != null && reopeningSite.current(this)) configuration.setLong(
                HologramStockNativeWire.SITE_DISPLAY_REVISION,
                reopeningSite.state.data.getLong(HologramStockNativeWire.SITE_DISPLAY_REVISION));
        }
        if (command == Command.BEGIN && action == HologramStockNativeWire.Operation.BUILD
            && settings.getBoolean(HologramStockNativeWire.USE_DECORATION_VOUCHER))
            configuration.setBoolean(HologramStockNativeWire.USE_DECORATION_VOUCHER, true);
        if (command == Command.PREPARE) {
            for (String key : new String[] { "presetActive", "hatchTier", "hatchDowngrade", "hatchProfile" })
                if (settings.hasKey(key)) configuration.setTag(
                    key,
                    settings.getTag(key)
                        .copy());
            var explicit = settings.getTagList("nativeHatchChoices", 10);
            if (explicit.tagCount() > 128) return null;
            for (int i = 0; i < explicit.tagCount(); i++) {
                var row = explicit.getCompoundTagAt(i);
                hatches.add(
                    new com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice(
                        row.getInteger("x"),
                        row.getInteger("y"),
                        row.getInteger("z"),
                        row.getInteger("id"),
                        row.hasKey("facing", 3) ? row.getInteger("facing") : -1));
            }
        }
        var site = stockNativeSite();
        return site == null ? null
            : new com.miaokatze.gtmb.hologram.HologramStockNativeWire.Projection(
                site.controllerId(),
                action,
                channels,
                hatches,
                destination,
                nativeControllerState().targetRevision()).withConfiguration(configuration);
    }

    @Override
    protected void beforeOpen() {
        if (localControllerStandard() && controllerContextCurrent()) {
            if (retainedSite != null && retainedSite.current(this)) reopeningSite = retainedSite;
            requestNativeObservation();
        }
    }

    private void requestNativeObservation() {
        if (stockNativePending()) return;
        if (!nativeObservationNeeded || nativeObservationRequest != null || nativePreparationRequest != null) return;
        if (nativeControllerState().siteReviewPending() || nativeReadOnlySiteReason != null) return;
        if (!nativeSiteInitialized && !integratedStructureHost()) {
            var site = stockNativeSite();
            if (site == null || HologramClientStockNative.canonicalTool(openingToolId) == null) return;
            var planning = new NBTTagCompound();
            planning.setBoolean("sitePlanning", true);
            var requested = initialSiteConfiguration(
                pendingNativeTargetSettings == null ? ui.config.configuration() : pendingNativeTargetSettings,
                planning);
            pendingNativeTargetSettings = HologramControllerPreferences.recall(site, requested);
            nativeObservationNeeded = false;
            if (!prepareStructureTarget(pendingNativeTargetSettings, false, true)) updateState(
                ui.session.state()
                    .withMetadata(nativeControllerState().metadata()));
            return;
        }
        var state = ui.session.state();
        var settings = ui.config.configuration();
        var projection = nativeProjection(settings, 0, Command.PROBE, !nativeSiteInitialized);
        var client = minecraft();
        var held = client.thePlayer.getHeldItem();
        var tool = HologramClientStockNative.canonicalTool(toolId(held));
        var site = stockNativeSite();
        if (projection == null || site == null || tool == null) return;
        var key = new com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key(
            java.util.UUID.randomUUID(),
            com.miaokatze.gtmb.hologram.HologramNetwork.nextConstructionIntentSequence());
        var request = com.miaokatze.gtmb.hologram.HologramStockNativeWire.Confirmation.projection(
            key,
            client.thePlayer.dimension,
            tool,
            openingController.xCoord,
            openingController.yCoord,
            openingController.zCoord,
            localControllerSide,
            openingSlot,
            site.facing(),
            settings.getInteger("main"),
            state.data.getBoolean("mainExplicit"),
            false,
            Math.max(0, nativeSourceKey(settings, true)),
            projection);
        nativeObservationNeeded = false;
        nativeObservationRequest = request;
        if (!nativeSiteInitialized)
            nativeControllerState().readingSite(HologramLocalControllerCapture.formedStructureState(openingController));
        if (!com.miaokatze.gtmb.hologram.HologramNetwork.sendStockNativeProbe(request)) {
            nativeObservationRequest = null;
            nativeControllerState().observationFailed(
                projectorOr(
                    "native.ui.server_structure_state_unavailable_please_retry_shortly",
                    "未取得服务器结构状态，请重新打开或扫描。"));
            updateState(
                ui.session.state()
                    .withMetadata(nativeControllerState().metadata()));
        }
    }

    boolean receiveNativeObservation(com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply reply, Object from) {
        if (nativePreparationRequest != null && nativePreparationRequest.key()
            .equals(reply.key())) {
            if (from == openingConnection && controllerContextCurrent()) receivePreparedTarget(reply);
            return true;
        }
        var pending = nativeObservationRequest;
        if (pending == null || !pending.key()
            .request()
            .equals(
                reply.key()
                    .request())
            || pending.key()
                .sequence()
                != reply.key()
                    .sequence())
            return false;
        if (from != openingConnection || !controllerContextCurrent()) return true;
        if (pending.projection()
            .targetRevision() != nativeControllerState().targetRevision()) {
            nativeObservationRequest = null;
            return true;
        }
        var observation = reply.observation();
        if (observation == null) {
            nativeObservationRequest = null;
            nativeControllerState().observationFailed(reply.reason());
            var changes = nativeControllerState().metadata();
            changes.removeTag("mode");
            updateState(
                ui.session.state()
                    .withMetadata(changes));
            return true;
        }
        if (observation.controller() != pending.projection()
            .controller() || observation.x() != openingController.xCoord
            || observation.y() != openingController.yCoord
            || observation.z() != openingController.zCoord
            || observation.targetRevision() != pending.projection()
                .targetRevision())
            return true;
        nativeObservationRequest = null;
        if (nativeObservationNeeded) return true;
        nativeControllerState().observe(observation);
        if (!nativeSiteInitialized) {
            NBTTagCompound settings = observation.siteSettings();
            boolean retained = settings.getBoolean(HologramStockNativeWire.SITE_DISPLAY_RETAINED);
            if (retained && !retainedSiteAvailable(settings)) return true;
            if (unprovedSite(observation, settings, reply.siteSnapshot())) {
                showUnprovedSite(settings, settings.getString("siteLastCandidateFailure"));
                return true;
            }
            if (!HologramLocalControllerCapture.validSettings(settings)) {
                nativeControllerState().observationFailed(
                    projectorOr("native.ui.server_structure_state_has_not_been_received", "尚未取得服务器结构状态。"));
                updateState(
                    ui.session.state()
                        .withMetadata(nativeControllerState().metadata()));
                return true;
            }
            NBTTagCompound initial = initialSiteConfiguration(ui.config.configuration(), settings);
            nativeSiteSettings = (NBTTagCompound) settings.copy();
            var site = stockNativeSite();
            if (settings.getBoolean("sitePlanning") && site != null) {
                var remembered = HologramControllerPreferences.recall(site, initial);
                if (remembered != initial) {
                    controllerOptionsFallback = initial;
                    initial = remembered;
                }
            }
            startInitialNativeTarget(initial);
            nativeSiteInitialized = true;
            if (retained) installRetainedSite(settings);
            else if (reply.siteSnapshot() != null) {
                NBTTagCompound snapshot = reply.siteSnapshot();
                snapshot.setString("session", ui.session.state().session);
                snapshot.removeTag("nativeSiteReply");
                localControllerCapabilities = snapshot.getTagList("capabilities", 10);
                localControllerPreparation = new HologramState.Preparation(snapshot);
                nativeSiteProjectionPending = true;
                nativeSiteProjectionAdopted = true;
            } else updateState(new HologramState(withNativeControllerState(localController.opening())));
        }
        var changes = nativeControllerState().metadata();
        // An automatic action default is business state, not a request to rebuild the preview mode.
        changes.removeTag("mode");
        if (!stockNativePending()) changes.setString("status", nativeControllerState().statusCaption());
        updateState(
            ui.session.state()
                .withMetadata(changes));
        return true;
    }

    private boolean integratedStructureHost() {
        return minecraft().isIntegratedServerRunning();
    }

    /** Register this version at configuration/target publication, never from material confirmation. */
    private boolean prepareStructureTarget(NBTTagCompound settings, boolean offerLocalTarget) {
        return prepareStructureTarget(settings, offerLocalTarget, false);
    }

    private boolean prepareStructureTarget(NBTTagCompound settings, boolean offerLocalTarget,
        boolean readSiteSettings) {
        if (settings == null || nativeReadOnlySiteReason != null || !controllerContextCurrent()) return false;
        var site = stockNativeSite();
        var tool = HologramClientStockNative.canonicalTool(toolId(minecraft().thePlayer.getHeldItem()));
        var projection = nativeProjection(settings, 0, Command.PREPARE, readSiteSettings);
        if (site == null || tool == null || projection == null) return false;
        var key = new HologramStockNativeWire.Key(
            java.util.UUID.randomUUID(),
            HologramNetwork.nextConstructionIntentSequence());
        var request = HologramStockNativeWire.Confirmation.projection(
            key,
            minecraft().thePlayer.dimension,
            tool,
            openingController.xCoord,
            openingController.yCoord,
            openingController.zCoord,
            localControllerSide,
            openingSlot,
            site.facing(),
            settings.getInteger("main"),
            settings.getBoolean("mainExplicit"),
            settings.getBoolean("noHatches"),
            Math.max(0, nativeSourceKey(settings, true)),
            projection);
        nativePreparationRequest = request;
        if (readSiteSettings)
            nativeControllerState().readingSite(HologramLocalControllerCapture.formedStructureState(openingController));
        boolean submitted = offerLocalTarget ? HologramNetwork.offerIntegratedStockNative(
            request,
            localController.executionCells(),
            settings,
            localController.executionDemand()) : HologramNetwork.sendStockNativePrepare(request);
        if (submitted) {
            preparedNativeKey = key;
            return true;
        }
        nativePreparationRequest = null;
        nativeControllerState().targetFailed(
            projectorOr("native.ui.server_structure_state_unavailable_please_retry_shortly", "未取得服务器结构状态，请重新打开或扫描。"));
        return false;
    }

    private void receivePreparedTarget(HologramStockNativeWire.Reply reply) {
        var pending = nativePreparationRequest;
        nativePreparationRequest = null;
        if (pending.projection()
            .targetRevision() != nativeControllerState().targetRevision()) return;
        var observation = reply.observation();
        boolean current = observation != null && observation.targetRevision() == pending.projection()
            .targetRevision()
            && observation.controller() == pending.projection()
                .controller()
            && observation.x() == openingController.xCoord
            && observation.y() == openingController.yCoord
            && observation.z() == openingController.zCoord;
        boolean readSite = pending.projection()
            .configuration()
            .getBoolean("readSiteSettings");
        NBTTagCompound snapshot = reply.siteSnapshot();
        NBTTagCompound settings = current && readSite ? observation.siteSettings() : null;
        if (!nativeSiteInitialized && settings != null && unprovedSite(observation, settings, snapshot)) {
            preparedNativeKey = null;
            nativeControllerState().observe(observation);
            showUnprovedSite(settings, reply.reason());
            return;
        }
        if (reply.phase() != HologramStockNativeWire.Phase.CAPABLE || !current) {
            preparedNativeKey = null;
            HologramNetwork.sendStockNativeControl(pending.key(), Command.STOP);
            nativeControllerState().targetFailed(reply.reason());
            updateState(failedControllerTarget(ui.session.state(), nativeControllerState().metadata(), reply.reason()));
            return;
        }
        nativeControllerState().observe(observation);
        if (settings != null) {
            boolean retained = settings.getBoolean(HologramStockNativeWire.SITE_DISPLAY_RETAINED);
            if (retained && !retainedSiteAvailable(settings)) return;
            nativeSiteInitialized = true;
            nativeSiteSettings = settings;
            if (retained || snapshot != null && snapshot.getBoolean("nativeSiteSnapshot")) {
                var actual = initialSiteConfiguration(pendingNativeTargetSettings, settings);
                startInitialNativeTarget(actual);
            } else startInitialNativeTarget(pendingNativeTargetSettings);
            if (retained) {
                installRetainedSite(settings);
                return;
            }
        }
        if (snapshot != null
            && (snapshot.getBoolean("nativeTargetSnapshot") || snapshot.getBoolean("nativeSiteSnapshot"))) {
            snapshot.setString("session", ui.session.state().session);
            snapshot.removeTag("nativeSiteReply");
            localControllerCapabilities = snapshot.getTagList("capabilities", 10);
            localControllerPreparation = new HologramState.Preparation(snapshot);
            nativeSiteProjectionPending = snapshot.getBoolean("nativeSiteSnapshot");
            remoteTargetProjectionPending = !nativeSiteProjectionPending;
            return;
        }
        // A server-ready reversion is the already installed projection, not a second target generation.
        if (localControllerTarget == null && nativeInstalledSite != null
            && observation.siteSettings()
                .getBoolean("preparedFromSite")) {
            localControllerTarget = carryLocalControllerPreferences(nativeInstalledSite, ui.session.state());
            localControllerBaseline = localControllerTarget;
            nativeSiteProjectionAdopted = true;
            publishLocalController(localControllerTarget, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
            return;
        }
        // A same-process handoff or initial unchanged proved site already has its display object.
        if (localControllerTarget != null) {
            nativeControllerState().targetReady();
            var changes = nativeControllerState().metadata();
            changes.removeTag("mode");
            changes.setBoolean(
                "nativeExecutionSupported",
                localControllerTarget.data.getBoolean("nativeExecutionSupported"));
            updateState(
                ui.session.state()
                    .withMetadata(changes));
        }
    }

    private static boolean unprovedSite(HologramStockNativeWire.ServerObservation observation, NBTTagCompound settings,
        NBTTagCompound snapshot) {
        return settings.getBoolean(HologramStockNativeWire.SITE_REVIEW_PENDING)
            || observation.stage() == HologramStockNativeWire.Stage.FORMED && (!settings.getBoolean("siteKnown")
                || snapshot == null && !settings.getBoolean(HologramStockNativeWire.SITE_DISPLAY_RETAINED));
    }

    private void showUnprovedSite(NBTTagCompound observation, String failure) {
        boolean reviewing = observation.getBoolean(HologramStockNativeWire.SITE_REVIEW_PENDING);
        nativeReadOnlySiteReason = reviewing ? null
            : failure == null || failure.isEmpty()
                ? projectorOr("native.ui.server_structure_state_has_not_been_received", "尚未取得服务器结构状态。")
                : HologramNativeUiText.reason(failure);
        nativeSiteInitialized = false;
        nativeObservationNeeded = false;
        nativeSiteSettings = observation;
        nativeControllerState().siteUnavailable(reviewing, nativeReadOnlySiteReason);
        var changes = nativeControllerState().metadata();
        changes.removeTag("mode");
        changes.setBoolean("siteKnown", false);
        changes.setString("status", nativeControllerState().statusCaption());
        HologramState opening = localController == null ? ui.session.state()
            : new HologramState(localController.opening());
        updateState(opening.withMetadata(changes));
        // Vanilla can apply the authoritative tile update before this request's wait response arrives.
        if (reviewing) resumeNativeSiteReview();
    }

    private void resumeNativeSiteReview() {
        if (nativeControllerState().resumeSiteReview(
            HologramLocalControllerCapture.formedStructureState(openingController))) nativeObservationNeeded = true;
    }

    private boolean retainedSiteAvailable(NBTTagCompound settings) {
        if (reopeningSite != null && reopeningSite.current(this)
            && settings.getBoolean("siteKnown")
            && reopeningSite.state.data.getLong(HologramStockNativeWire.SITE_DISPLAY_REVISION)
                == settings.getLong(HologramStockNativeWire.SITE_DISPLAY_BASE))
            return true;
        retrySiteRead();
        return false;
    }

    private void retrySiteRead() {
        reopeningSite = null;
        nativeObservationNeeded = true;
        nativeSiteInitialized = false;
        cancelNativeObservation();
    }

    private void installRetainedSite(NBTTagCompound settings) {
        HologramState previous = reopeningSite.state;
        NBTTagCompound metadata = new NBTTagCompound();
        metadata.setString("session", ui.session.state().session);
        metadata.setLong("nativeTargetRevision", nativeControllerState().targetRevision());
        metadata.setLong(
            HologramStockNativeWire.SITE_DISPLAY_REVISION,
            settings.getLong(HologramStockNativeWire.SITE_DISPLAY_REVISION));
        var paints = settings.getTagList(HologramStockNativeWire.SITE_DISPLAY_PAINTS, 10);
        if (paints.tagCount() > 128) {
            retrySiteRead();
            return;
        }
        if (paints.tagCount() > 0) {
            var cells = new NBTTagList();
            for (int i = 0; i < paints.tagCount(); i++) {
                var paint = paints.getCompoundTagAt(i);
                var previousCell = previous.regions
                    .at(paint.getInteger("x"), paint.getInteger("y"), paint.getInteger("z"));
                if (previousCell == null || !"hatch".equals(previousCell.role) || !paint.hasKey("color", 3)) {
                    retrySiteRead();
                    return;
                }
                var cell = previousCell.tag();
                cell.setInteger("index", previousCell.index);
                cell.getCompoundTag("actualDisplay")
                    .setInteger("color", paint.getInteger("color"));
                cell.getCompoundTag("targetDisplay")
                    .setInteger("color", paint.getInteger("color"));
                cells.appendTag(cell);
            }
            metadata.setTag("cells", cells);
        }
        HologramState site;
        try {
            site = previous.reopenControllerSite(metadata);
        } catch (IllegalArgumentException invalid) {
            retrySiteRead();
            return;
        }
        reopeningSite = null;
        nativeSiteSettings = (NBTTagCompound) settings.copy();
        localControllerCapabilities = site.data.getTagList("capabilities", 10);
        nativeSiteProjectionPending = true;
        installPreparedProjection(site);
        if (paints.tagCount() > 0) {
            // The installed rows own the delta; the published view owns the resolved construction mode.
            int view = ui.preview.view();
            HologramRenderer.editor()
                .reopenSitePatch(
                    previous,
                    ui.session.state()
                        .controllerView(view),
                    site,
                    view);
        }
    }

    private void startInitialNativeTarget(NBTTagCompound initial) {
        if (localController != null) localController.close();
        discardLocalControllerViewport();
        localController = new HologramLocalControllerCapture(
            openingController,
            minecraft().thePlayer.dimension,
            localControllerSide,
            minecraft().thePlayer.getHeldItem(),
            initial,
            ui.session.state().session);
        nativeTargetSettings = (NBTTagCompound) initial.copy();
        pendingNativeTargetSettings = (NBTTagCompound) initial.copy();
    }

    static NBTTagCompound initialSiteConfiguration(NBTTagCompound preferences, NBTTagCompound site) {
        NBTTagCompound initial = (NBTTagCompound) preferences.copy();
        if (site.getBoolean("sitePlanning")) {
            for (Object name : new java.util.ArrayList<>(initial.func_150296_c()))
                if (((String) name).startsWith("site")) initial.removeTag((String) name);
            var planned = new net.minecraft.nbt.NBTTagList();
            var choices = initial.getTagList("nativeHatchChoices", 10);
            for (int i = 0; i < choices.tagCount(); i++) if (!choices.getCompoundTagAt(i)
                .getBoolean("siteNativeAccepted"))
                planned.appendTag(
                    choices.getCompoundTagAt(i)
                        .copy());
            initial.setTag("nativeHatchChoices", planned);
        }
        for (Object name : site.func_150296_c()) {
            String key = (String) name;
            if (key.equals("main") || key.equals("mainExplicit")
                || key.equals("channels")
                || key.equals("nativeHatchChoices")
                || key.equals("presetActive")
                || key.equals("hatchTier")
                || key.startsWith("site"))
                initial.setTag(
                    key,
                    site.getTag(key)
                        .copy());
        }
        return initial;
    }

    boolean localWorkspaceView() {
        return localControllerStandard() || ui.session.localDocument()
            || ui.session.state().data.getBoolean("localWorkspace");
    }

    void switchLocalWorkspace(NBTTagCompound request) {
        HologramState current = ui.session.state();
        String next = request.getString("editorWorkspace");
        if ("blueprint".equals(next) && localControllerStandard()) {
            NBTTagCompound proposal = current.data.getCompoundTag("discardTargetAction");
            if (proposal.getString("sourceSwitchNonce")
                .isEmpty()
                || !proposal.getString("sourceSwitchNonce")
                    .equals(request.getString("sourceSwitchNonce"))) {
                NBTTagCompound confirm = new NBTTagCompound();
                confirm.setString("op", "switchEditorWorkspace");
                confirm.setString("editorWorkspace", "blueprint");
                confirm.setString("session", current.session);
                confirm.setLong("planRevision", current.data.getLong("planRevision"));
                confirm.setString(
                    "sourceSwitchNonce",
                    java.util.UUID.randomUUID()
                        .toString());
                NBTTagCompound changes = new NBTTagCompound();
                changes.setBoolean("discardConfirmationRequired", true);
                changes.setString("discardTargetOp", "switchEditorWorkspace");
                changes.setTag("discardTargetAction", confirm);
                updateState(current.withMetadata(changes));
                return;
            }
            retireLocalController();
            localControllerBaseline = null;
            clearInstalledSite();
        }
        if ("projection".equals(next)) suspendedLocalBlueprint = current;
        if ("blueprint".equals(next) && suspendedLocalBlueprint != null) {
            updateState(suspendedLocalBlueprint);
            suspendedLocalBlueprint = null;
        } else if ("blueprint".equals(next) || "projection".equals(next))
            updateState(localWorkspaceState(current.data, current.data.getInteger("dimension"), next));
    }

    void cancelLocalSourceSwitch() {
        NBTTagCompound changes = new NBTTagCompound();
        changes.setBoolean("discardConfirmationRequired", false);
        changes.setString("discardTargetOp", "");
        changes.setTag("discardTargetAction", new NBTTagCompound());
        updateState(
            ui.session.state()
                .withMetadata(changes));
    }

    void clearLocalWorkspace(NBTTagCompound request) {
        HologramState current = ui.session.state();
        String nonce = current.data.getCompoundTag("discardTargetAction")
            .getString("sourceSwitchNonce");
        if ((localControllerStandard() || ui.session.localDocument() && ui.session.document()
            .dirty())
            && (request == null || nonce.isEmpty() || !nonce.equals(request.getString("sourceSwitchNonce")))) {
            NBTTagCompound confirm = new NBTTagCompound();
            confirm.setString("op", "clearWorkspace");
            confirm.setString("session", current.session);
            confirm.setLong("planRevision", current.data.getLong("planRevision"));
            confirm.setString(
                "sourceSwitchNonce",
                java.util.UUID.randomUUID()
                    .toString());
            NBTTagCompound changes = new NBTTagCompound();
            changes.setBoolean("discardConfirmationRequired", true);
            changes.setString("discardTargetOp", "clearWorkspace");
            changes.setTag("discardTargetAction", confirm);
            updateState(current.withMetadata(changes));
            return;
        }
        retireLocalController();
        localControllerBaseline = null;
        clearInstalledSite();
        suspendedLocalBlueprint = null;
        HologramClient.rememberLocalDocument(null);
        updateState(
            localWorkspaceState(
                current.data,
                current.data.getInteger("dimension"),
                current.data.getString("editorWorkspace")));
    }

    boolean startEditableBlueprint(String operation, NBTTagCompound request) {
        if (!localWorkspaceView() || ui.session.localDocument()) return false;
        try {
            HologramState current = ui.session.state();
            if (localControllerStandard() && !current.data.getBoolean("nativeTargetReady")) return true;
            if (localControllerStandard() && HologramLocalControllerEdits.handles(operation)) {
                if ("customPin".equals(operation)) {
                    int slot = request.getInteger("inventorySlot");
                    ItemStack[] inventory = minecraft().thePlayer.inventory.mainInventory;
                    ItemStack expected = ItemStack.loadItemStackFromNBT(request.getCompoundTag("expectedSample"));
                    ItemStack actual = slot >= 0 && slot < inventory.length ? inventory[slot] : null;
                    if (actual == null || expected == null
                        || !actual.isItemEqual(expected)
                        || !ItemStack.areItemStackTagsEqual(actual, expected))
                        throw new java.io.IOException(
                            projectorOr("native.ui.the_inventory_sample_changed_select_it_again", "库存样本已变化，请重新选择"));
                }
                if (request.getIntArray("selectedIndices").length > 128) throw new java.io.IOException(
                    projectorOr("native.ui.at_most_128_explicit_hatch_positions_may", "单次最多配置128个显式仓室位置。"));
                var changed = new java.util.ArrayList<HologramState.Cell>();
                HologramLocalControllerEdits.apply(
                    current,
                    localControllerBaseline,
                    operation,
                    request,
                    this::nativeDeclarationRow,
                    changed::add);
                NBTTagCompound settings = ui.config.configuration();
                var selected = new java.util.LinkedHashMap<String, NBTTagCompound>();
                NBTTagList previous = settings.getTagList("nativeHatchChoices", 10);
                for (int i = 0; i < previous.tagCount(); i++) {
                    var choice = previous.getCompoundTagAt(i);
                    selected.put(
                        choice.getInteger("x") + "," + choice.getInteger("y") + "," + choice.getInteger("z"),
                        (NBTTagCompound) choice.copy());
                }
                boolean restore = "restoreCell".equals(operation) || "clearPin".equals(operation);
                for (var cell : changed) {
                    String position = cell.dx + "," + cell.dy + "," + cell.dz;
                    if (restore) {
                        selected.remove(position);
                        continue;
                    }
                    selected.put(position, HologramLocalControllerEdits.nativeChoice(cell));
                }
                if (selected.size() > 128) throw new java.io.IOException(
                    projectorOr("native.ui.at_most_128_explicit_hatch_positions_may_253", "最多配置128个显式仓室位置。"));
                NBTTagList choices = new NBTTagList();
                for (var choice : selected.values()) choices.appendTag(choice);
                settings.setTag("nativeHatchChoices", choices);
                refreshLocalController(settings);
                localControllerInteractionCell = null;
                return true;
            }
            com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument document;
            if (localControllerStandard() && "exportDraft".equals(operation)) {
                document = com.miaokatze.gtmb.hologram.HologramLocalBlueprintInputs.controller(
                    current.data,
                    current.cells.size(),
                    index -> current.cells.get(index)
                        .tag());
            } else if (!localControllerStandard() && "addPosition".equals(operation)) {
                document = com.miaokatze.gtmb.hologram.HologramLocalBlueprintInputs.empty();
                request.removeTag("planRevision");
                document.apply(operation, request);
            } else return false;
            ui.library.openCapture(document, "");
            return true;
        } catch (java.io.IOException | RuntimeException failure) {
            ui.session.notice(
                failure.getMessage() == null ? projectorOr("native.ui.cannot_edit_the_current_structure", "无法编辑当前结构")
                    : failure.getMessage());
            return true;
        }
    }

    /** Planning does not submit; direct construction requires a click in the existing material panel. */
    boolean reviewLocalConstruction(NBTTagCompound settings) {
        if (!localControllerStandard()) return false;
        String unavailable = nativeActionBlocker(nativeControllerState().action());
        ui.session.notice(
            unavailable.isEmpty() ? projectorOr("native.ui.confirm_construction_on_the_materials_page", "请在材料页确认施工。")
                : unavailable);
        return false;
    }

    HologramClientStockNative.DeclarationSite stockNativeSite() {
        return localControllerStandard() && controllerContextCurrent()
            ? HologramClientStockNative.DeclarationSite.read(minecraft().theWorld, openingController)
            : null;
    }

    boolean hasLocalNativeChoices() {
        return nativeTargetSettings != null && (nativeTargetSettings.getBoolean("presetActive")
            || nativeTargetSettings.getTagList("nativeHatchChoices", 10)
                .tagCount() > 0);
    }

    private java.util.Set<Integer> nativeConstructionChoices() {
        java.util.Set<Integer> result = new java.util.LinkedHashSet<>();
        if (nativeTargetSettings != null)
            for (var cell : ui.session.state().cells) if (!cell.anchor && cell.targetStack != null
                && cell.targetStack.getItem() instanceof gregtech.common.blocks.ItemMachines
                && gregtech.common.blocks.ItemMachines.getMetaTileEntity(
                    cell.targetStack) instanceof gregtech.api.metatileentity.implementations.MTEHatch)
                result.add(cell.index);
        return result;
    }

    void applyNativePreset(NBTTagCompound settings) {
        if (!localMaterialOwnerCurrent(ui) || !ui.session.configurationEditable()) return;
        int tier = settings.getInteger("hatchTier");
        if (!settings.hasKey("hatchTier", 3) || tier < 0 || tier >= gregtech.api.enums.GTValues.VN.length) return;
        NBTTagCompound target = (NBTTagCompound) settings.copy();
        target.setBoolean("presetActive", true);
        target.removeTag("applyHatchPreset");
        releaseObservedHatchPins(target, nativeSiteSettings);
        refreshLocalController(target);
    }

    void receiveNativePreset(com.miaokatze.gtmb.hologram.HologramNativePresetStock.Reply reply) {
        // Legacy inventory quotes cannot publish a target in the revisioned native controller workflow.
    }

    NBTTagCompound currentNativeHatchProfile(int tier, boolean downgrade) throws java.io.IOException {
        HologramState current = ui.session.state();
        if (!localMaterialOwnerCurrent(ui) || !sameLocalControllerTarget(current) || localController == null)
            throw new java.io.IOException(HologramClient.text("nativePresetUnavailable", "Preset unavailable"));
        var overrides = new java.util.LinkedHashMap<Integer, ItemStack>();
        for (int index : nativeConstructionChoices()) {
            ItemStack sample = current.cells.get(index).targetStack;
            if (sample != null) overrides.put(index, sample.copy());
        }
        NBTTagCompound settings = new NBTTagCompound();
        settings.setInteger(
            "hatchTier",
            current.data.getBoolean("presetActive") && current.data.hasKey("hatchTier", 3)
                ? current.data.getInteger("hatchTier")
                : Math.max(0, tier));
        settings.setBoolean("hatchDowngrade", downgrade);
        if (nativeSiteProjectionAdopted)
            return HologramLocalControllerCapture.captureNativeHatchProfile(overrides.values(), settings);
        return localController.captureNativeHatchProfile(overrides, settings);
    }

    void clearNativePreset() {
        if (!localMaterialOwnerCurrent(ui) || !ui.session.configurationEditable()) return;
        NBTTagCompound target = ui.config.configuration();
        target.setBoolean("presetActive", false);
        target.setInteger("hatchTier", -1);
        target.removeTag("hatchProfile");
        releaseObservedHatchPins(target, nativeSiteSettings);
        refreshLocalController(target);
    }

    /** A complete preset replaces automatic site pins; explicit per-position edits still win. */
    static void releaseObservedHatchPins(NBTTagCompound target, NBTTagCompound site) {
        if (site == null) return;
        var installed = new java.util.HashMap<com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset, NBTTagCompound>();
        var source = site.getTagList("nativeHatchChoices", 10);
        for (int i = 0; i < source.tagCount(); i++) {
            var row = source.getCompoundTagAt(i);
            installed.put(
                new com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset(
                    row.getInteger("x"),
                    row.getInteger("y"),
                    row.getInteger("z")),
                row);
        }
        var choices = target.getTagList("nativeHatchChoices", 10);
        var kept = new NBTTagList();
        for (int i = 0; i < choices.tagCount(); i++) {
            var row = choices.getCompoundTagAt(i);
            var old = installed.get(
                new com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset(
                    row.getInteger("x"),
                    row.getInteger("y"),
                    row.getInteger("z")));
            if (row.getBoolean("siteNativeAccepted") && old != null
                && row.getInteger("id") == old.getInteger("id")
                && row.getInteger("facing") == old.getInteger("facing")) continue;
            kept.appendTag(row.copy());
        }
        target.setTag("nativeHatchChoices", kept);
    }

    boolean stockNativePending() {
        return HologramClientStockNative.OWNER.pending(this);
    }

    boolean confirmStockNative(NBTTagCompound settings, HologramClientStockNative.DeclarationSite paneSite) {
        if (!localControllerStandard()) return false;
        var nativeState = nativeControllerState();
        String blocker = nativeActionBlocker(nativeState.action());
        if (!blocker.isEmpty()) {
            ui.session.notice(blocker);
            return false;
        }
        if (settings.getLong("nativeTargetRevision") != nativeState.targetRevision() || paneSite == null
            || !paneSite.equals(stockNativeSite())) {
            ui.session
                .notice(projectorOr("native.ui.the_complete_target_or_world_changed_review", "当前完整目标或现场已变化，请重新核对材料。"));
            return false;
        }
        var client = minecraft();
        var held = client.thePlayer.getHeldItem();
        var tool = HologramClientStockNative.canonicalTool(toolId(held));
        boolean creative = client.thePlayer.capabilities != null && client.thePlayer.capabilities.isCreativeMode;
        boolean sourceLess = nativeState.action()
            == com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.DEMOLISH;
        if (tool == null || !tool.toString()
            .equals(openingToolId) || nativeSourceKey(settings, creative || sourceLess) < 0) {
            ui.session.notice(
                projectorOr("native.ui.the_projector_identity_or_material_sources_changed", "投影仪身份或材料来源已变化，请重新确认。"));
            return false;
        }
        var projection = nativeProjection(settings, settings.getInteger("demolitionDestination"), Command.BEGIN, false);
        var context = HologramClientStockNative.context(client);
        long sequence = com.miaokatze.gtmb.hologram.HologramNetwork.nextConstructionIntentSequence();
        if (projection == null || context == null || sequence <= 0) return false;
        var key = new com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key(java.util.UUID.randomUUID(), sequence);
        var original = com.miaokatze.gtmb.hologram.HologramStockNativeWire.Confirmation.projection(
            key,
            client.thePlayer.dimension,
            tool,
            openingController.xCoord,
            openingController.yCoord,
            openingController.zCoord,
            localControllerSide,
            openingSlot,
            paneSite.facing(),
            1,
            false,
            false,
            nativeSourceKey(settings, creative || sourceLess),
            projection);
        long revision = nativeState.targetRevision();
        var operation = nativeState.action();
        var view = ui;
        ItemStack pinnedTool = held.copy();
        java.util.function.BooleanSupplier visible = () -> minecraft().currentScreen == this && ui == view
            && localControllerStandard()
            && context.same(HologramClientStockNative.context(minecraft()));
        java.util.function.BooleanSupplier exact = () -> controllerContextCurrent()
            && context.same(HologramClientStockNative.context(minecraft()))
            && nativeControllerState().targetRevision() == revision
            && nativeControllerState().action() == operation
            && (ui.session.state().data.getBoolean("nativeTargetReady")
                || operation == com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.DEMOLISH)
            && minecraft().thePlayer.inventory.currentItem == original.slot()
            && minecraft().thePlayer.capabilities.isCreativeMode == creative
            && ItemStack.areItemStacksEqual(pinnedTool, minecraft().thePlayer.getHeldItem())
            && nativeSourceKey(ui.config.configuration(), creative || sourceLess) == original.sources()
            && paneSite.current(minecraft().theWorld);
        var owner = new HologramClientStockNative.Owner(
            this,
            () -> visible.getAsBoolean() && exact.getAsBoolean(),
            visible,
            view.review::stockNativeNotice,
            reply -> {
                nativeControllerState().invalidateObservation();
                nativeObservationNeeded = true;
                if (visible.getAsBoolean()) refreshLocalController(null);
            },
            exact,
            () -> { if (controllerContextCurrent()) minecraft().thePlayer.closeScreen(); });
        com.miaokatze.gtmb.hologram.HologramStockActionTrace.event("client.admitted", key, "operation=" + operation);
        return HologramClientStockNative.OWNER.submit(original, context, owner, System.nanoTime());
    }

    private static int nativeSourceKey(NBTTagCompound settings, boolean sourceLess) {
        var sources = new com.miaokatze.gtmb.hologram.HologramMaterials.Settings();
        sources.main = settings.getBoolean("materialMain");
        sources.containers = settings.getBoolean("materialContainers");
        sources.me = settings.getBoolean("materialMe");
        sources.priority = settings.getInteger("materialPriority");
        sources.recoveryDestination = settings.getInteger("demolitionDestination");
        return com.miaokatze.gtmb.hologram.HologramProjectedMainPolicy.structurePlacementKey(sources, sourceLess);
    }

    void rescanDisplayedStructure() {
        if (localControllerStandard()) {
            refreshLocalController(null);
            return;
        }
        HologramState current = ui.session.state();
        if (ui.session.localDocument() || !current.data.getBoolean("target") || current.data.getBoolean("virtual"))
            return;
        // A server-backed structure retains its prepared preset and current editor owner.
        ui.session.send("scan", null, true);
    }

    boolean localConfigurationCurrent(HologramUiModules owner) {
        return owner == ui && localControllerStandard()
            && (localController != null || nativeTargetSettings != null)
            && minecraft().currentScreen == this
            && controllerContextCurrent();
    }

    /** Options with no geometry dependency survive the independently completed capture publications. */
    static NBTTagCompound localControllerPreferences(NBTTagCompound settings) {
        NBTTagCompound preferences = new NBTTagCompound();
        for (String key : new String[] { "mode", "scope", "layer", "materialPriority", "materialMain",
            "materialContainers", "materialMe" }) {
            if (settings.hasKey(key)) preferences.setTag(
                key,
                settings.getTag(key)
                    .copy());
        }
        return preferences;
    }

    void refreshLocalController(NBTTagCompound request) {
        if (!localControllerStandard() || !controllerContextCurrent()
            || nativeControllerState().siteReviewPending()
            || localController != null && localControllerTarget == null
                && (request == null || !localConfigurationCurrent(ui)))
            return;
        Minecraft client = minecraft();
        HologramState previous = ui.session.state();
        ItemStack tool = client.thePlayer.getHeldItem();
        NBTTagCompound live = HologramLocalControllerCapture.toolSettings(tool);
        NBTTagCompound settings = request == null ? ui.config.configuration() : (NBTTagCompound) request.copy();
        settings.setBoolean(
            "mainExplicit",
            previous.data.getBoolean("mainExplicit")
                || settings.getInteger("main") != previous.data.getInteger("main"));
        settings = com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.retainSiteChoices(settings, nativeSiteSettings);
        if (!HologramLocalControllerCapture.validSettings(settings)) {
            ui.session.notice(projectorOr("native.ui.invalid_parameters_configuration_unchanged", "参数无效，配置未修改"));
            return;
        }
        boolean geometryChanged = request == null || requiresControllerCapture(
            previous,
            settings,
            nativeTargetSettings,
            nativeControllerState().metadata()
                .getBoolean("nativeTargetReady"));
        if (request != null && geometryChanged) {
            settings.setBoolean("siteExplicitTarget", true);
            ui.preview.view(0);
        }
        if (!geometryChanged && nativeControllerState().metadata()
            .getBoolean("nativeTargetReady")) {
            nativeTargetSettings = (NBTTagCompound) settings.copy();
            updateState(
                previous.withMetadata(localController == null ? settings : localControllerPreferences(settings)));
            if (localController == null || localControllerTarget != null) localControllerToolSettings = live;
            else pendingControllerToolSettings = live;
            return;
        }
        if (request != null && revisePreparedPreset(previous, settings, live)) return;
        HologramState fallback = localController == null || localControllerTarget != null ? previous
            : localControllerPrevious;
        boolean refreshObservation = request == null || nativeObservationNeeded || nativeObservationRequest != null;
        if (request == null) {
            nativeReadOnlySiteReason = null;
            reopeningSite = null;
            nativeSiteInitialized = false;
            clearInstalledSite();
            nativeControllerState().invalidateObservation();
        }
        nativeControllerState().targetChanged();
        retireLocalController();
        nativeObservationNeeded = refreshObservation;
        localController = new HologramLocalControllerCapture(
            openingController,
            client.thePlayer.dimension,
            localControllerSide,
            tool,
            settings,
            previous.session,
            nativeSiteCells,
            nativeSiteSettings);
        if (nativeInstalledSite != null) {
            var installed = nativeInstalledSite;
            int x = openingController.xCoord, y = openingController.yCoord, z = openingController.zCoord;
            localController.adoptSiteRecovery(installed.data, (recovery, dx, dy, dz) -> {
                var cell = installed.regions.at(x + dx, y + dy, z + dz);
                if (cell != null && !cell.anchor)
                    recovery.remove(cell.localObservationMissing(), cell.block(true), cell.actualStack, -1);
            });
        }
        pendingControllerToolSettings = live;
        localControllerPrevious = fallback;
        pendingNativeTargetSettings = (NBTTagCompound) settings.copy();
        rememberControllerOptions = request != null;
        NBTTagCompound reading = localController.opening();
        reading = withNativeControllerState(reading);
        reading.setString(
            "status",
            HologramClient.text(
                "controllerLocalPreparing",
                projectorOr("native.ui.reading_the_local_native_structure", "正在读取本地标准结构…")));
        if (fallback == null || fallback.cells.isEmpty()) updateState(new HologramState(reading));
        else {
            var pending = withNativeControllerState(new NBTTagCompound());
            pending.setBoolean("capturePending", true);
            pending.setString("status", reading.getString("status"));
            updateState(fallback.withMetadata(pending));
        }
        if (request != null && !integratedStructureHost()) prepareStructureTarget(settings, false);
    }

    private boolean revisePreparedPreset(HologramState previous, NBTTagCompound settings, NBTTagCompound live) {
        if (!integratedStructureHost() || localController == null
            || !sameLocalControllerTarget(previous)
            || nativeSiteProjectionAdopted
            || !localController.canReviseNativePreset()
            || nativeTargetSettings == null
            || !nativeControllerState().metadata()
                .getBoolean("nativeTargetReady")
            || stockNativePending()) return false;
        for (String key : new String[] { "main", "channels", "noHatches", "siteControllerConfiguration",
            "siteActualBlocks" })
            if (!java.util.Objects.equals(settings.getTag(key), nativeTargetSettings.getTag(key))) return false;
        NBTTagCompound patch;
        try {
            patch = localController.reviseNativePreset(settings);
        } catch (java.io.IOException | RuntimeException | LinkageError failure) {
            updateState(previous);
            ui.session.notice(HologramNativeUiText.reason(failure.getMessage()));
            return true;
        }
        patch.setBoolean("partial", true);
        patch.setString("session", previous.session);
        patch.setString("generation", previous.data.getString("generation"));
        patch.setInteger("cellCount", previous.cells.size());
        patch.setLong("baseRevision", previous.data.getLong("planRevision"));
        patch.setLong("planRevision", previous.data.getLong("planRevision") + 1);
        patch.setBoolean("nativeBuildSatisfied", false);
        HologramState target = HologramState.apply(previous, patch);
        for (String key : NATIVE_TARGET_FIELDS) if (!settings.hasKey(key)) target.data.removeTag(key);
        HologramStockNativeWire.Key oldPrepared = preparedNativeKey;
        preparedNativeKey = null;
        nativePreparationRequest = null;
        if (oldPrepared != null) HologramNetwork.sendStockNativeControl(oldPrepared, Command.STOP);
        nativeControllerState().targetChanged();
        localControllerTarget = localControllerBaseline = target;
        localControllerToolSettings = live;
        localControllerInteractionCell = null;
        pendingNativeTargetSettings = (NBTTagCompound) settings.copy();
        rememberControllerOptions = true;
        publishLocalController(target, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
        int view = ui.preview.view();
        HologramRenderer.editor()
            .reopenSitePatch(
                previous,
                ui.session.state()
                    .controllerView(view),
                target,
                view);
        return true;
    }

    static boolean requiresControllerCapture(HologramState published, NBTTagCompound settings, NBTTagCompound canonical,
        boolean ready) {
        return !ready || published.data.getBoolean("localStructureUnavailable")
            || settings.getInteger("main") != published.data.getInteger("main")
            || !settings.getCompoundTag("channels")
                .equals(published.data.getCompoundTag("channels"))
            || settings.getBoolean("noHatches") != published.data.getBoolean("noHatches")
            || !sameNativeTargetOptions(settings, canonical);
    }

    private static boolean sameNativeTargetOptions(NBTTagCompound a, NBTTagCompound b) {
        if (b == null) return false;
        for (String key : new String[] { "presetActive", "hatchTier", "hatchDowngrade", "hatchProfile",
            "nativeHatchChoices", "siteControllerConfiguration", "siteActualBlocks" })
            if (!java.util.Objects.equals(a.getTag(key), b.getTag(key))) return false;
        return true;
    }

    private NBTTagCompound mergeNativeTargetMetadata(NBTTagCompound source) {
        NBTTagCompound result = (NBTTagCompound) source.copy();
        if (nativeTargetSettings != null)
            for (String key : NATIVE_TARGET_FIELDS) if (nativeTargetSettings.hasKey(key)) result.setTag(
                key,
                nativeTargetSettings.getTag(key)
                    .copy());
        var state = nativeControllerState().metadata();
        for (Object key : state.func_150296_c()) result.setTag((String) key, state.getTag((String) key));
        result.setBoolean("siteFormed", "FORMED".equals(state.getString("nativeStage")));
        return result;
    }

    private NBTTagCompound withNativeControllerState(NBTTagCompound source) {
        NBTTagCompound result = (NBTTagCompound) source.copy();
        var state = nativeControllerState().metadata();
        for (Object key : state.func_150296_c()) result.setTag((String) key, state.getTag((String) key));
        return result;
    }

    static NBTTagCompound targetSettings(HologramState source) {
        NBTTagCompound result = new NBTTagCompound();
        for (String key : NATIVE_TARGET_FIELDS) if (source.data.hasKey(key)) result.setTag(
            key,
            source.data.getTag(key)
                .copy());
        return result;
    }

    /** A fresh held-tool sync updates inherited values and leaves explicit workbench edits intact. */
    static void rebaseControllerChannels(NBTTagCompound settings, NBTTagCompound before, NBTTagCompound now) {
        if (settings.getInteger("main") == before.getInteger("main")) {
            settings.setInteger("main", now.getInteger("main"));
            settings.setBoolean("mainExplicit", now.getBoolean("mainExplicit"));
        }
        NBTTagCompound active = settings.getCompoundTag("channels");
        NBTTagCompound oldChannels = before.getCompoundTag("channels");
        NBTTagCompound newChannels = now.getCompoundTag("channels");
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Object key : oldChannels.func_150296_c()) names.add((String) key);
        for (Object key : newChannels.func_150296_c()) names.add((String) key);
        for (String name : names) {
            if (!java.util.Objects.equals(active.getTag(name), oldChannels.getTag(name))) continue;
            if (newChannels.hasKey(name, 3)) active.setInteger(name, newChannels.getInteger(name));
            else active.removeTag(name);
        }
    }

    void advanceLocalController() {
        HologramClientStockNative.OWNER.tick(this, HologramClientStockNative.context(minecraft()), System.nanoTime());
        if (!localControllerStandard()) return;
        if (localConfigurationCurrent(ui)) requestNativeObservation();
        if (!nativeSiteInitialized) return;
        if (localController == null) return;
        boolean retire = false;
        try {
            Minecraft client = minecraft();
            if (!controllerContextCurrent() || !(localControllerTarget == null
                ? localController.matches(client.theWorld, client.thePlayer.dimension)
                : localController.controllerContextMatches(client.theWorld, client.thePlayer.dimension)))
                throw new java.io.IOException("LOCAL_CONTROLLER_CHANGED");
            long deadline = System.nanoTime() + LOCAL_CONTROLLER_FRAME_NANOS;
            if (nativeSiteProjectionPending || remoteTargetProjectionPending) {
                var preparation = localControllerPreparation;
                long remaining = Math.max(1, deadline - System.nanoTime());
                if (preparation.isDetached() || preparation.canDetachSiteIndex(LOCAL_CONTROLLER_FRAME_ROWS)
                    && queueSiteIndex(client, preparation, remaining)) return;
                if (!preparation.step(LOCAL_CONTROLLER_FRAME_ROWS, remaining)) return;
                installPreparedProjection(preparation.result());
                return;
            }
            if (localControllerTarget == null) {
                if (!integratedStructureHost() && nativeReadOnlySiteReason == null) return;
                advanceLocalControllerTarget(deadline);
                if (System.nanoTime() < deadline) advanceLocalControllerConfiguration();
                return;
            }
            if (System.nanoTime() < deadline) try {
                if (nativeSiteProjectionAdopted && !nativeSiteDeclarationReady && ui.preview.selected() >= 0) {
                    if (localController
                        .stepTarget(LOCAL_CONTROLLER_FRAME_ROWS, Math.max(1, deadline - System.nanoTime())) == null)
                        return;
                    nativeSiteDeclarationReady = true;
                }
                prepareSelectedControllerRow();
            } catch (java.io.IOException | RuntimeException | LinkageError unavailable) {
                int index = ui.preview.selected();
                if (index >= 0 && index < ui.session.state().cells.size())
                    localControllerInteractionCell = ui.session.state().cells.get(index);
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                    .debug("Local native declaration options unavailable", unavailable);
            }
        } catch (java.io.IOException | RuntimeException | LinkageError failure) {
            if (controllerOptionsFallback != null && controllerContextCurrent()) {
                var defaults = controllerOptionsFallback;
                controllerOptionsFallback = null;
                localControllerPreparation = null;
                startInitialNativeTarget(defaults);
                updateState(new HologramState(withNativeControllerState(localController.opening())));
                return;
            }
            retire = true;
            failLocalController(failure);
        } finally {
            if (retire) retireLocalController();
        }
    }

    private boolean queueSiteIndex(Minecraft client, HologramState.Preparation preparation, long nanos) {
        var index = preparation.detachSiteIndex(nanos);
        if (index == null) return true;
        try {
            HologramClientPreparation.execute(() -> {
                try {
                    HologramState site = index.finish(() -> localControllerPreparation == preparation);
                    if (site != null) client.func_152344_a(() -> completeSiteIndex(preparation, site, null));
                } catch (RuntimeException | LinkageError failure) {
                    client.func_152344_a(() -> completeSiteIndex(preparation, null, failure));
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            preparation.resumeUnqueuedSiteIndex();
            return false;
        }
    }

    private void completeSiteIndex(HologramState.Preparation preparation, HologramState site, Throwable failure) {
        if (localControllerPreparation != preparation) return;
        if (!controllerContextCurrent()) {
            retireLocalController();
            return;
        }
        if (failure == null) try {
            installPreparedProjection(site);
            return;
        } catch (RuntimeException | LinkageError unavailable) {
            failure = unavailable;
        }
        try {
            failLocalController(failure);
        } finally {
            retireLocalController();
        }
    }

    private void installPreparedProjection(HologramState site) {
        localControllerTarget = carryLocalControllerPreferences(site, ui.session.state());
        boolean installed = nativeSiteProjectionPending;
        if (installed) {
            nativeInstalledSite = localControllerTarget;
            nativeSiteCells = frozenSiteCells(localControllerTarget);
            localController.adoptSite(nativeSiteCells, nativeSiteSettings);
        } else if (nativeInstalledSite != null) {
            localControllerTarget = localControllerTarget.withControllerSite(nativeInstalledSite);
        }
        localControllerBaseline = localControllerTarget;
        nativeSiteProjectionAdopted = true;
        localControllerPreparation = null;
        nativeSiteProjectionPending = false;
        remoteTargetProjectionPending = false;
        if (installed && preparedNativeKey == null) prepareStructureTarget(pendingNativeTargetSettings, false);
        publishLocalController(localControllerTarget, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
    }

    private void failLocalController(Throwable failure) {
        com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Local controller standard structure unavailable", failure);
        String status = HologramClient.text(
            "controllerLocalUnavailable",
            projectorOr("native.ui.this_controller_has_no_available_local_native", "此控制器没有可用的本地标准结构"));
        if (failure.getMessage() != null && !failure.getMessage()
            .isEmpty()) status = HologramNativeUiText.reason(failure.getMessage());
        nativeControllerState().targetFailed(status);
        nativeObservationNeeded = true;
        if (failure instanceof java.io.IOException && "LOCAL_NATIVE_PREVIEW_INCOMPLETE".equals(failure.getMessage())) {
            boolean retained = localControllerPrevious != null && !localControllerPrevious.cells.isEmpty();
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn(
                "Controller preview stage=capture-failed generation={} reason=LOCAL_NATIVE_PREVIEW_INCOMPLETE retainedPrevious={}",
                ui.session.state().data.getString("generation"),
                retained);
            status = retained
                ? projectorOr(
                    "native.ui.the_native_declaration_returned_an_incomplete_structure",
                    "原生声明未返回完整结构，已保留上一次预览")
                : projectorOr(
                    "native.ui.the_native_declaration_returned_an_incomplete_structure_261",
                    "原生声明未返回完整结构，未显示不完整的预览");
        }
        if (localControllerPrevious != null && !localControllerPrevious.cells.isEmpty()) {
            updateState(
                failedControllerTarget(
                    localControllerPrevious,
                    withNativeControllerState(localControllerPreferences(ui.session.state().data)),
                    status));
            nativeTargetSettings = targetSettings(localControllerPrevious);
            ui.session.notice(status);
        } else {
            // Read-only site observation remains possible even when no target has ever been published.
            if (nativeTargetSettings == null && pendingNativeTargetSettings != null)
                nativeTargetSettings = (NBTTagCompound) pendingNativeTargetSettings.copy();
            NBTTagCompound unavailable = withNativeControllerState(localControllerPreferences(ui.session.state().data));
            unavailable.setBoolean("supported", false);
            unavailable.setBoolean("localStructureUnavailable", true);
            // Failure publication uses only already-owned metadata. Never call back into the
            // incomplete native target (or its capabilities) while handling its exception.
            updateState(failedControllerTarget(ui.session.state(), unavailable, status));
        }
    }

    static HologramState failedControllerTarget(HologramState previous, NBTTagCompound metadata, String status) {
        NBTTagCompound failure = (NBTTagCompound) metadata.copy();
        failure.setBoolean("capturePending", false);
        failure.setBoolean("nativeTargetReady", false);
        failure.setBoolean("nativeExecutionSupported", false);
        failure.setString("status", HologramNativeUiText.reason(status));
        return previous.withMetadata(failure);
    }

    /** The prepared snapshot is immutable. Resolve typed edit inputs only when their budgeted consumer asks. */
    private static java.util.List<com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell> frozenSiteCells(
        HologramState site) {
        return new java.util.AbstractList<>() {

            public int size() {
                return site.cells.size();
            }

            public com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell get(int index) {
                var cell = site.cells.get(index);
                return new com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell(
                    cell.dx,
                    cell.dy,
                    cell.dz,
                    cell.block(false),
                    cell.wantMeta,
                    cell.targetStack,
                    cell.targetFacing,
                    cell.display(false),
                    null,
                    null,
                    null,
                    cell.nativeRequiredAir());
            }
        };
    }

    private void advanceLocalControllerTarget(long deadline) throws java.io.IOException {
        if (localControllerPreparation == null) {
            if (localViewportCapture != localController) {
                localControllerViewport = HologramCompactViewport.collect(localController);
                localViewportCapture = localController;
            }
            HologramControllerTarget.Projection snapshot = localController
                .stepTarget(LOCAL_CONTROLLER_FRAME_ROWS, Math.max(1, deadline - System.nanoTime()));
            if (snapshot == null) return;
            snapshot.metadata()
                .setString("status", localSiteCaption(snapshot.metadata()));
            localControllerPreparation = new HologramState.Preparation(snapshot, localControllerViewport);
            discardLocalControllerViewport();
        }
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) return;
        long preparation = HologramRuntimeMetrics.start();
        try {
            if (!localControllerPreparation.step(LOCAL_CONTROLLER_FRAME_ROWS, remaining)) return;
            localControllerTarget = carryLocalControllerPreferences(
                localControllerPreparation.result(),
                ui.session.state());
            if (nativeInstalledSite != null)
                localControllerTarget = localControllerTarget.withControllerSite(nativeInstalledSite);
            if (localControllerCapabilities != null)
                localControllerTarget = localControllerTarget.withMetadata(localControllerCapabilityMetadata());
            localControllerBaseline = localControllerTarget;
            if (pendingControllerToolSettings != null) localControllerToolSettings = pendingControllerToolSettings;
            pendingControllerToolSettings = null;
            localControllerPreparation = null;
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.LOCAL_CONTROLLER_PREPARE, preparation);
        }
        publishLocalController(localControllerTarget, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
    }

    private NBTTagCompound localControllerCapabilityMetadata() {
        NBTTagCompound changes = new NBTTagCompound();
        changes.setTag("capabilities", localControllerCapabilities);
        return changes;
    }

    static String localSiteCaption(NBTTagCompound data) {
        if (!data.hasKey("siteOccupied", 3)) return projectorOr("native.ui.reading_the_controller_site", "正在读取控制器现场");
        boolean installed = data.hasKey("siteNativeGroups", 3);
        int occupied = data.getInteger(installed ? "siteNativeOccupied" : "siteOccupied");
        int unknown = data.getInteger(installed ? "siteNativeUnknown" : "siteUnknown");
        String description = occupied > 0
            ? (projectorOr("native.ui.world", "现场：") + " ") + occupied
                + (" " + projectorOr("native.ui.non_air_cells", "格非空，") + " ")
                + data.getInteger(installed ? "siteNativeHatches" : "siteHatches")
                + (" " + projectorOr("native.ui.hatches", "个仓室"))
            : unknown > 0 ? projectorOr("native.ui.world_no_body_found_in_the_read", "现场：已读取范围内未见机身")
                : projectorOr("native.ui.world_controller_only", "现场：仅控制器");
        return description + (" " + projectorOr("native.ui.missing_268", "· 缺") + " ")
            + data.getInteger("siteMissing")
            + (projectorOr("native.ui.different_from_target", "，与目标不同") + " ")
            + data.getInteger("siteDifferent")
            + (unknown > 0 ? (projectorOr("native.ui.unverified", "，未确认") + " ") + unknown : "");
    }

    private void advanceLocalControllerConfiguration() {
        if (localControllerCapabilities != null) return;
        localControllerCapabilities = localController.readyCapabilities();
        if (localControllerCapabilities != null) updateState(
            ui.session.state()
                .withMetadata(localControllerCapabilityMetadata()));
    }

    private static HologramState carryLocalControllerPreferences(HologramState target, HologramState current) {
        NBTTagCompound preferences = localControllerPreferences(current.data);
        boolean sameCompleted = current.data.getBoolean("nativeBuildSatisfied")
            && current.session.equals(target.session)
            && current.data.getLong("planRevision") == target.data.getLong("planRevision")
            && current.data.getString("generation")
                .equals(target.data.getString("generation"));
        if (sameCompleted) preferences.setBoolean("nativeBuildSatisfied", true);
        return preferences.equals(localControllerPreferences(target.data)) ? target : target.withMetadata(preferences);
    }

    private boolean sameLocalControllerTarget(HologramState state) {
        return localControllerTarget != null && state.cells.size() == localControllerTarget.cells.size()
            && state.session.equals(localControllerTarget.session)
            && state.data.getString("generation")
                .equals(localControllerTarget.data.getString("generation"));
    }

    HologramState.Cell interactionCell(HologramUiModules owner, HologramState state, int index) {
        return owner == ui && sameLocalControllerTarget(state)
            && localControllerInteractionCell != null
            && localControllerInteractionCell.index == index ? localControllerInteractionCell : null;
    }

    boolean earlyControllerRowReady(HologramUiModules owner) {
        HologramState state = ui.session.state();
        HologramState.Cell selected = interactionCell(owner, state, ui.preview.selected());
        return selected != null && !selected.anchor
            && state.data.getInteger("mode") != 2
            && localConfigurationCurrent(owner);
    }

    private void prepareSelectedControllerRow() throws java.io.IOException {
        HologramState state = ui.session.state();
        if (!sameLocalControllerTarget(state)) return;
        int selected = ui.preview.selected();
        if (localControllerInteractionCell != null && localControllerInteractionCell.index == selected) return;
        localControllerInteractionCell = selected >= 0 && selected < state.cells.size()
            ? nativeDeclarationRow(state.cells.get(selected))
            : null;
    }

    private HologramState.Cell nativeDeclarationRow(HologramState.Cell cell) throws java.io.IOException {
        if (localController == null || localControllerTarget == null || cell.anchor || !cell.candidates.isEmpty())
            return cell;
        var offers = localController.selectedOffersByOffset(cell.index, cell.dx, cell.dy, cell.dz);
        if (offers == null) return cell;
        // Geometry carries the replayed facing; the sparse choice keeps the explicit override for Restore Facing.
        NBTTagCompound row = HologramLocalControllerEdits.nativeFacingRow(
            cell,
            ui.config.configuration()
                .getTagList("nativeHatchChoices", 10));
        return new HologramState.Cell(new HologramState.Cell(cell.index, row), offers);
    }

    private void publishLocalController(HologramState state, HologramRuntimeMetrics.LoadStage stage) {
        long install = HologramRuntimeMetrics.start();
        try {
            if (pendingNativeTargetSettings != null) {
                nativeTargetSettings = pendingNativeTargetSettings;
                if (integratedStructureHost() && !nativeSiteProjectionAdopted
                    && state.data.getBoolean("nativeExecutionSupported"))
                    prepareStructureTarget(nativeTargetSettings, true);
            }
            if (preparedNativeKey != null
                && (nativePreparationRequest == null || integratedStructureHost() && !nativeSiteProjectionAdopted))
                nativeControllerState().targetReady();
            pendingNativeTargetSettings = null;
            controllerOptionsFallback = null;
            if (rememberControllerOptions) {
                rememberControllerOptions = false;
                var site = stockNativeSite();
                if (site != null)
                    HologramControllerPreferences.remember(site, nativeTargetSettings, nativeSiteSettings);
            }
            state = state.withMetadata(mergeNativeTargetMetadata(state.data));
            if (nativeReadOnlySiteReason != null) {
                var readonly = new NBTTagCompound();
                readonly.setBoolean("nativeExecutionSupported", false);
                readonly.setString("status", nativeReadOnlySiteReason);
                state = state.withMetadata(readonly);
            }
            ui.preview.chooseControllerSiteView(state.data);
            updateState(state);
            HologramRuntimeMetrics.loadStage(stage, state.data, -1, state.cells.size());
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.LOCAL_CONTROLLER_INSTALL, install);
        }
    }

    void nativeBlockChanged(int x, int y, int z) {
        if (!nativeSiteInitialized || nativeObservationNeeded
            || !localControllerStandard()
            || !controllerContextCurrent()) return;
        if (ui.session.state().regions.at(x, y, z) != null
            || nativeInstalledSite != null && nativeInstalledSite.regions.at(x, y, z) != null)
            invalidateNativeObservation();
    }

    boolean nativeChunkChanged(int x, int z, int sections) {
        if (!nativeSiteInitialized || !localControllerStandard() || !controllerContextCurrent()) return false;
        if (nativeObservationNeeded) return true;
        if (!ui.session.state().regions.intersectsChunk(x, z, sections)
            && (nativeInstalledSite == null || !nativeInstalledSite.regions.intersectsChunk(x, z, sections)))
            return false;
        invalidateNativeObservation();
        return true;
    }

    void nativeFormedSiteChanged(int x, int y, int z) {
        if (openingController == null || openingController.xCoord != x
            || openingController.yCoord != y
            || openingController.zCoord != z
            || !nativeControllerState().siteReviewPending()
            || openedPlayer != minecraft().thePlayer
            || !localConfigurationCurrent(ui)) return;
        resumeNativeSiteReview();
    }

    private void invalidateNativeObservation() {
        nativeObservationNeeded = true;
        nativeControllerState().invalidateObservation();
        var changes = nativeControllerState().metadata();
        changes.removeTag("mode");
        updateState(
            ui.session.state()
                .withMetadata(changes));
    }

    private void retireLocalController() {
        cancelNativeObservation();
        if (nativeControllerState != null && nativeControllerState.siteReviewPending())
            nativeControllerState.invalidateObservation();
        nativeObservationNeeded = true;
        if (localController != null) localController.close();
        discardLocalControllerViewport();
        localController = null;
        localControllerPreparation = null;
        nativeSiteProjectionPending = false;
        nativeSiteProjectionAdopted = false;
        remoteTargetProjectionPending = false;
        nativeSiteDeclarationReady = false;
        localControllerTarget = null;
        localControllerInteractionCell = null;
        localControllerCapabilities = null;
        localControllerPrevious = null;
        pendingNativeTargetSettings = null;
        pendingControllerToolSettings = null;
        controllerOptionsFallback = null;
        rememberControllerOptions = false;
    }

    private void discardLocalControllerViewport() {
        localViewportCapture = null;
        localControllerViewport = null;
    }

    private void clearInstalledSite() {
        nativeInstalledSite = null;
        nativeSiteCells = java.util.Collections.emptyList();
        nativeSiteSettings = null;
    }

    private void cancelNativeObservation() {
        var pending = nativeObservationRequest;
        nativeObservationRequest = null;
        if (minecraft().getNetHandler() == openingConnection) {
            if (pending != null) HologramNetwork.sendStockNativeControl(pending.key(), Command.STOP);
            if (preparedNativeKey != null && !stockNativePending())
                HologramNetwork.sendStockNativeControl(preparedNativeKey, Command.STOP);
        }
        nativePreparationRequest = null;
        preparedNativeKey = null;
    }

    static HologramState controllerWaitingState(int dimension, int x, int y, int z) {
        NBTTagCompound data = new NBTTagCompound();
        data.setString("editorWorkspace", "projection");
        data.setString("workspaceTab", "structure");
        data.setString("title", HologramClient.text("controllerOpening", "Reading controller"));
        data.setBoolean("target", true);
        data.setBoolean("controllerOpening", true);
        data.setBoolean("snapshotPending", true);
        data.setBoolean("areaSelectionShell", true);
        data.setInteger("dimension", dimension);
        data.setInteger("x", x);
        data.setInteger("y", y);
        data.setInteger("z", z);
        return new HologramState(data);
    }

    long controllerRequest() {
        return controllerRequest;
    }

    boolean controllerOpeningCurrent() {
        return controllerRequest > 0 && HologramClient.controllerOpen.accepts(controllerRequest)
            && controllerContextCurrent();
    }

    private boolean controllerContextCurrent() {
        Minecraft client = minecraft();
        if (openingController == null || client.thePlayer == null
            || client.theWorld == null
            || client.getNetHandler() != openingConnection
            || client.theWorld != openingController.getWorldObj()
            || client.thePlayer.inventory.currentItem != openingSlot
            || !client.theWorld
                .blockExists(openingController.xCoord, openingController.yCoord, openingController.zCoord)
            || client.theWorld
                .getTileEntity(openingController.xCoord, openingController.yCoord, openingController.zCoord)
                != openingController)
            return false;
        ItemStack held = client.thePlayer.getHeldItem();
        if (!ItemNekoHologramProjector.isProjector(held)) return false;
        String heldId = toolId(held);
        // Normal inventory sync may replace the ItemStack while the held slot gets its first server UUID.
        // The owner, world, slot and controller above must still match, and no other stack data may change.
        if (!openingToolId.isEmpty()) return openingToolId.equals(heldId);
        if (heldId.isEmpty()) return held == openingTool || ItemStack.areItemStacksEqual(held, openingToolSnapshot);
        if (!sameToolWithFirstIdentity(openingToolSnapshot, held)) return false;
        openingTool = held;
        openingToolId = heldId;
        openingToolSnapshot = null;
        return true;
    }

    static boolean sameToolWithFirstIdentity(ItemStack old, ItemStack synced) {
        if (old == null || synced == null
            || !toolId(old).isEmpty()
            || HologramClientStockNative.canonicalTool(toolId(synced)) == null) return false;
        return ItemStack.areItemStacksEqual(withoutToolIdentity(old), withoutToolIdentity(synced));
    }

    private static ItemStack withoutToolIdentity(ItemStack value) {
        ItemStack copy = value.copy();
        NBTTagCompound tag = copy.getTagCompound();
        if (tag != null) {
            tag.removeTag("gtitHologramToolId");
            if (tag.hasNoTags()) copy.setTagCompound(null);
        }
        return copy;
    }

    boolean acceptsControllerTool(String serverToolId) {
        String heldId = toolId(minecraft().thePlayer.getHeldItem());
        return heldId.isEmpty() || serverToolId.isEmpty() || heldId.equals(serverToolId);
    }

    private static String toolId(ItemStack stack) {
        return stack == null || !stack.hasTagCompound() ? ""
            : stack.getTagCompound()
                .getString("gtitHologramToolId");
    }

    void controllerOpened(boolean ready) {
        controllerRequest = 0;
        if (localControllerStandard()) {
            if (!ready) return;
            retireLocalController();
            clearInstalledSite();
        }
        openingController = null;
        openingConnection = null;
        openingTool = null;
        openingToolSnapshot = null;
        openingToolId = null;
    }

    boolean closeControllerOpening() {
        if (controllerRequest == 0) return false;
        HologramClient.controllerOpen.dismiss(controllerRequest);
        if (localControllerStandard()) controllerOpened(false);
        else if (minecraft().currentScreen == this) minecraft().displayGuiScreen(null);
        return true;
    }

    private void deferControllerClose(boolean escape) {
        HologramClient.controllerOpen.dismiss(controllerRequest);
        deferRootBack(escape, this::closeControllerOpening);
    }

    private void deferRootBack(boolean escape, Runnable action) {
        if (!escape) {
            deferAction(action);
            return;
        }
        HologramUiModules inputOwner = ui;
        deferEscapeAction(() -> { if (ui == inputOwner) action.run(); });
    }

    private HologramScreen(String topic, boolean replay, Runnable returnToStorage) {
        super("detached_tutorial");
        openedWorld = openedConnection = openedPlayer = null;
        openedDimension = Integer.MIN_VALUE;
        openedPresentationResources = -1;
        if (returnToStorage == null) throw new IllegalArgumentException("A detached tutorial requires a return target");
        detached = true;
        detachedTopic = topic;
        detachedReplay = replay;
        detachedReturn = returnToStorage;
        ui.session.initializeIsolated(HologramEditorTutorial.detachedState(), (operation, request) -> {});
    }

    static HologramScreen detachedTutorial(String topic, boolean replay, Runnable returnToStorage) {
        return new HologramScreen(topic, replay, returnToStorage);
    }

    private void returnFromDetached() {
        if (detachedReturned) return;
        detachedReturned = true;
        detachedReturn.run();
    }

    boolean acceptsLibraryNavigation(HologramState next) {
        return ui.library.acceptsLibraryNavigation(next);
    }

    void updateState(HologramState next) {
        if (!detached && !ui.tutorial.active()
            && HologramEditorWorkspaces.domain(ui.session.state()) != HologramEditorWorkspaces.domain(next)) {
            ui.memory.rememberUi();
            ui.preview.releasePointerCapture();
            ui.tools.closeTransient();
            ui.review.closeLocalMaterials();
            ui.shell.pauseWorkspace();
            ui.workspaces.acknowledged();
            ui = workspaceGraphs.retain(next, () -> {
                HologramUiModules created = new HologramUiModules(this);
                created.session.initialize(next);
                return created;
            });
            ui.workspaces.domainActivated();
            if (workspaceMount != null) mountWorkspaceGraph();
            ui.shell.resumeWorkspace();
        }
        if (!detached) try (FieldGraph ignored = fieldGraph(ui)) {
            ui.session.updateState(next);
            ui.shell.prepareAvailableBlueprintPages();
        }
    }

    @Override
    protected boolean buildNativePanel() {
        if (detached) return true;
        workspaceMount = new com.cleanroommc.modularui.widget.ParentWidget<>().sizeRel(1f);
        mountWorkspaceGraph();
        panel().child(workspaceMount);
        return true;
    }

    private void mountWorkspaceGraph() {
        if (initializedGraphs.add(ui)) {
            try (FieldGraph ignored = fieldGraph(ui)) {
                ui.router.initGui();
                long shell = localControllerStandard() ? HologramRuntimeMetrics.start() : 0;
                try {
                    workspaceMount.child(ui.shell.build(panel()));
                } finally {
                    HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_SHELL, shell);
                }
            }
            if (workspaceMount.isValid()) workspaceMount.scheduleResize();
        }
    }

    public void initGui() {
        super.initGui();
        // openFrom builds this graph before displayGuiScreen attaches its main panel to MUI.
        // Secondary tutorial panels therefore start from the first valid native tick, never construction.
        if (detached) return;
        if (websiteConfirmationResumePending) websiteConfirmationResumePending = false;
        ui.canvas.resize();
        if (controllerRequest == 0 && !localWorkspaceView()) HologramBackgroundTasks.restoreUi(ui);
    }

    void resumeAfterWebsiteConfirmation() {
        websiteConfirmationResumePending = true;
    }

    boolean occludesWorldProjection(HologramState snapshot) {
        return snapshot != null && workspaceMount != null
            && workspaceMount.isValid()
            && ui.session.state() == snapshot
            && snapshot.data.getBoolean("target")
            && !snapshot.data.getBoolean("virtual")
            && HologramEditorWorkspaces.domain(snapshot) == HologramEditorWorkspaces.Mode.PROJECTION;
    }

    public boolean doesGuiPauseGame() {
        return ui.router.doesGuiPauseGame();
    }

    protected void onMuiClose() {
        try {
            if (detached) {
                ui.tutorial.closeWithoutProgress();
                endTutorialFields();
            } else if (controllerRequest == 0 && !localWorkspaceView()) ui.router.onGuiClosed();
            else org.lwjgl.input.Keyboard.enableRepeatEvents(false);
        } finally {
            if (!detached && controllerRequest == 0 && localControllerStandard() && controllerContextCurrent()) {
                if (nativeInstalledSite != null
                    && nativeInstalledSite.data.getLong(HologramStockNativeWire.SITE_DISPLAY_REVISION) > 0
                    && openedPresentationResources == HologramTextures.resourceGeneration())
                    retainedSite = new RetainedSite(
                        nativeInstalledSite,
                        openedWorld,
                        openedConnection,
                        openedPlayer,
                        openingController,
                        openingToolId,
                        openingSlot,
                        localControllerSide,
                        openedPresentationResources);
                var stockContext = HologramClientStockNative.context(minecraft());
                HologramLocalControllerGhost.retain(
                    minecraft(),
                    openingController,
                    openingToolId,
                    ui.session.state(),
                    HologramClientStockNative.OWNER.requestFor(this, stockContext));
            }
            HologramClientStockNative.OWNER.close(this, HologramClientStockNative.context(minecraft()));
            retireLocalController();
            localControllerBaseline = null;
            clearInstalledSite();
            // This hook runs on final MUI panel disposal, unlike onGuiClosed's
            // temporary website/NEI suspensions. Dormant graph GPU resources end here.
            java.util.Set<HologramUiModules> graphs = java.util.Collections
                .newSetFromMap(new java.util.IdentityHashMap<>());
            graphs.addAll(workspaceGraphs.values());
            graphs.add(ui);
            Minecraft client = minecraft();
            // A retiring old screen must not assign its draft to a new player/world on close.
            boolean sameOwner = openedWorld != null && openedWorld == client.theWorld
                && openedConnection != null
                && openedConnection == client.getNetHandler()
                && openedPlayer != null
                && openedPlayer == client.thePlayer
                && openedDimension == client.thePlayer.dimension;
            for (HologramUiModules graph : graphs) {
                if (!detached && sameOwner && graph.session.localDocument()) HologramClient.rememberLocalDocument(
                    graph.session.document(),
                    graph.session.state(),
                    !graph.library.localBusy() && graph.session.pendingSequence() < 0
                        && !graph.session.isTutorial()
                        && openedPresentationResources == HologramTextures.resourceGeneration());
                graph.library.retireLocalView();
                graph.shell.close();
                graph.canvas.layout()
                    .release();
                releaseFieldGraph(graph);
            }
            workspaceGraphs.clear();
            initializedGraphs.clear();
        }
    }

    @Override
    protected void onMuiActionFailure(RuntimeException failure) {
        ui.session.notice(
            failure.getMessage() == null ? projectorOr("native.ui.the_ui_action_failed_please_retry", "界面操作失败，请重试")
                : failure.getMessage());
    }

    @Override
    public void onGuiClosed() {
        nativeObservationNeeded = true;
        ui.review.closeLocalMaterials();
        ui.tutorial.closeWithoutProgress();
        ui.tools.closeTransient();
        ui.canvas.layout()
            .release();
        ui.preview.releasePointerCapture();
        if (detached) {
            detachedReturned = true;
            endTutorialFields();
            return;
        }
        if (controllerRequest > 0) {
            HologramClient.controllerOpen.dismiss(controllerRequest);
            return;
        }
        if (localWorkspaceView()) return;
        ui.memory.rememberUi();
        HologramBackgroundTasks.rememberUi(ui);
        if (ui.ae.aePreviewTransition()) ui.ae.aePreviewTransition(false);
    }

    static void rememberBlueprintPlacement(HologramState snapshot) {
        HologramUiMemory.rememberBlueprintPlacement(snapshot);
    }

    boolean retainsPlacementReview(HologramState next) {
        return ui.review.retainsPlacementReview(next);
    }

    public void updateScreen() {
        if (controllerRequest > 0) {
            if (!controllerOpeningCurrent()) closeControllerOpening();
            else try (FieldGraph ignored = fieldGraph(ui)) {
                ui.shell.tick();
            }
            return;
        }
        if (detached) {
            if (!detachedStarted) {
                if (detachedHostReady()) tryDeferAction(() -> {
                    if (!detachedHostReady() || detachedStarted) return;
                    detachedStarted = true;
                    ui.tutorial.startDetached(detachedTopic, detachedReplay, this::returnFromDetached);
                });
                return;
            }
            ui.tutorial.tick();
            if (detachedStarted && !ui.tutorial.active() && !detachedReturned) deferAction(this::returnFromDetached);
            return;
        }
        try (FieldGraph ignored = fieldGraph(ui)) {
            ui.router.updateScreen();
            ui.shell.tick();
        }
    }

    private boolean detachedHostReady() {
        return !detachedReturned && minecraft().currentScreen == this
            && panel().isValid()
            && getScreen().getPanelManager()
                .isOpen();
    }

    long saveQuantumGroups(NBTTagList groups, long sourceRevision) {
        return ui.processing.saveQuantumGroups(groups, sourceRevision);
    }

    void quantumGroupsSaved() {
        ui.processing.quantumGroupsSaved();
    }

    boolean hasPendingAeReviewNavigation() {
        return ui.ae.hasPendingAeReviewNavigation();
    }

    NBTTagCompound smokeAeUiState() {
        return ui.diagnostics.smokeAeUiState();
    }

    net.minecraft.nbt.NBTTagList smokeAeWarningMarkers() {
        return ui.diagnostics.smokeAeWarningMarkers();
    }

    String smokeAeReviewGui() {
        return ui.diagnostics.smokeAeReviewGui();
    }

    NBTTagCompound smokeLibraryUiState() {
        return ui.diagnostics.smokeLibraryUiState();
    }

    public void mouseClicked(int x, int y, int button) {
        if (detached) return;
        ui.router.mouseClicked(x, y, button);
    }

    public void mouseClickMove(int x, int y, int button, long elapsed) {
        if (detached) return;
        ui.router.mouseClickMove(x, y, button, elapsed);
    }

    public void mouseMovedOrUp(int x, int y, int button) {
        if (detached) return;
        ui.router.mouseMovedOrUp(x, y, button);
    }

    public void handleMouseInput() {
        if (detached && !ui.tutorial.active()) return;
        super.handleMouseInput();
        // Native panels and the bounded scene widget own wheel routing.
    }

    public void keyTyped(char c, int key) {
        if (detached || controllerRequest > 0 && muiKeyBefore(c, key)) return;
        ui.router.keyTyped(c, key);
    }

    @Override
    protected void activateNative(int id) {
        if (detached) {
            ui.tutorial.activate(id);
            return;
        }
        if (ui.tutorial.activate(id)) return;
        ui.shortcuts.activity();
        ui.memory.initialEditHint(ui.memory.savedEditHint(false));
        ui.memory.rememberGuidance();
        try (FieldGraph ignored = fieldGraph(ui)) {
            ui.router.activate(id);
        }
    }

    @Override
    protected void sceneScroll() {
        ui.router.handleMouseInput();
    }

    @Override
    protected String nativeTooltip(int id, boolean enabled) {
        if (id == HologramEditorControlIds.GUIDE) return projectorOr(
            "native.ui.collapse_expand_smart_guidance_this_preference_is",
            "收纳 / 展开智能指引；此偏好会保留到下次打开。");
        if (id == HologramEditorControlIds.GUIDE + 1)
            return projectorOr("native.ui.full_operation_guide_and_eight_independent_tutorials", "完整操作说明与八门独立教程。");
        if (id == HologramEditorControlIds.TUTORIAL + 1)
            return projectorOr("native.ui.return_to_the_beginning_of_the_previous", "回到上一步的动画开头。");
        if (id == HologramEditorControlIds.TUTORIAL + 2)
            return projectorOr("native.ui.continue_to_the_next_step_after_this", "继续下一步；当前动画会先完整播放。");
        if (id == HologramEditorControlIds.TUTORIAL + 3)
            return projectorOr("native.ui.skip_the_tutorial_and_restore_the_original", "跳过教程并恢复原工作区。");
        if (id == HologramEditorControlIds.TUTORIAL + 4)
            return projectorOr("native.ui.clear_tutorial_progress_and_restart_this_lesson", "清空教学进度，从本课程第一步重新播放。");
        String tool = ui.tools.tooltip(id);
        if (tool != null) return tool;
        String help = ui.canvas.controlHelp(id);
        if (help == null) return "";
        return enabled ? help : help + "\n" + ui.canvas.disabledReason(id);
    }

    @Override
    protected String nativeIcon(int id, String label) {
        return id == HologramEditorControlIds.GUIDE + 1 ? "help-circle" : ui.tools.icon(id);
    }

    @Override
    protected boolean nativeIconOnly(int id) {
        return id == HologramEditorControlIds.GUIDE + 1 || ui.tools.iconOnly(id);
    }

    @Override
    protected boolean muiKeyBefore(char character, int key) {
        boolean escape = key == org.lwjgl.input.Keyboard.KEY_ESCAPE;
        boolean back = escape || key == org.lwjgl.input.Keyboard.KEY_E && !ui.router.textFieldFocused();
        if (controllerRequest > 0) {
            if (back) deferControllerClose(escape);
            return true;
        }
        if (back && ui.tutorial.active()) {
            deferRootBack(escape, ui.tutorial::closeWithoutProgress);
            return true;
        }
        if (ui.tutorial.blockInput()) return true;
        if (detached) return true;
        if (back && ui.textBoxes.editorOpen()) {
            deferRootBack(escape, ui.textBoxes::consumeEditorBack);
            return true;
        }
        if (key == org.lwjgl.input.Keyboard.KEY_ESCAPE && ui.router.textFieldFocused()) {
            // Keep the current draft. MUI's late Escape closes every panel when a world is loaded.
            getScreen().getContext()
                .removeFocus();
            return true;
        }
        if (back) {
            deferRootBack(escape, ui.router::back);
            return true;
        }
        return false;
    }

    @Override
    protected boolean muiMouseBefore(int button) {
        if (controllerRequest > 0) {
            if (ui.shell.controllerOpeningExitHovered(button)) deferControllerClose(false);
            return true;
        }
        if (ui.tutorial.blockInput()) return button != 0 || !ui.tutorial.navigationContains(
            getScreen().getContext()
                .getAbsMouseX(),
            getScreen().getContext()
                .getAbsMouseY(),
            button);
        return detached && !ui.tutorial.active();
    }

    @Override
    protected boolean muiScrollBefore() {
        return controllerRequest > 0 || ui.tutorial.blockInput() || detached && !ui.tutorial.active();
    }

    @Override
    protected void muiActivity() {
        if (!detached) ui.shortcuts.activity();
    }

    @Override
    protected boolean muiKey(char character, int key) {
        if (detached || ui.tutorial.blockInput()) return true;
        if (ui.shell.hasModalPanel()) return false;
        ui.router.keyTyped(character, key);
        return true;
    }

    int[] smokeControlPoint(int id) {
        return ui.diagnostics.smokeControlPoint(id);
    }

    void smokeClickControl(int id) {
        ui.diagnostics.smokeClickControl(id);
    }

    void smokeClickAt(int x, int y, int button) {
        ui.diagnostics.smokeClickAt(x, y, button);
    }

    NBTTagCompound smokeAreaImportUiState() {
        return ui.diagnostics.smokeAreaImportUiState();
    }

    int[] smokeViewportBounds() {
        return ui.diagnostics.smokeViewportBounds();
    }

    int[] smokePanelBounds() {
        return ui.diagnostics.smokePanelBounds();
    }

    boolean smokeKey(int key, int modifiers) {
        return ui.diagnostics.smokeKey(key, modifiers);
    }

    String smokeBinding(int index) {
        return ui.diagnostics.smokeBinding(index);
    }

    NBTTagCompound smokeSnapshot() {
        return ui.diagnostics.smokeSnapshot();
    }

    int[] smokeSelectedIndices() {
        return ui.diagnostics.smokeSelectedIndices();
    }

    int[] smokeCapturePreviewSelection(int logicalX, int logicalY, boolean sameType, boolean additive) {
        return ui.diagnostics.smokeCapturePreviewSelection(logicalX, logicalY, sameType, additive);
    }

    boolean smokeHasControl(int id) {
        return ui.diagnostics.smokeHasControl(id);
    }

    long smokeRenderGeneration() {
        return ui.diagnostics.smokeRenderGeneration();
    }

    boolean smokePending() {
        return ui.diagnostics.smokePending();
    }

    NBTTagCompound smokeCaptureMissingBuildClick() {
        return ui.diagnostics.smokeCaptureMissingBuildClick();
    }

    void smokeRenderScenario(String scenario) {
        ui.diagnostics.smokeRenderScenario(scenario);
    }

    String smokeCaptureLocalSelection() {
        return ui.diagnostics.smokeCaptureLocalSelection();
    }

    String smokeCaptureV004Editor() {
        return ui.diagnostics.smokeCaptureV004Editor();
    }

    String smokeCaptureV004Tabs() {
        return ui.diagnostics.smokeCaptureV004Tabs();
    }

    String smokePlacementReviewContext() {
        return ui.diagnostics.smokePlacementReviewContext();
    }

    String smokeConstructionScopeContext() {
        return ui.diagnostics.smokeConstructionScopeContext();
    }

    String smokeProcessingFlowContext() {
        return ui.diagnostics.smokeProcessingFlowContext();
    }

    static String smokeLibraryNavigationFences() {
        return HologramUiDiagnostics.smokeLibraryNavigationFences();
    }

    String smokeCaptureLibraryWorkflow() {
        return ui.diagnostics.smokeCaptureLibraryWorkflow();
    }

    String smokeRenderGizmoHover(String scenario) {
        return ui.diagnostics.smokeRenderGizmoHover(scenario);
    }

    String smokeLayout() {
        return ui.diagnostics.smokeLayout();
    }

    public net.minecraft.client.Minecraft minecraft() {
        return mc == null ? net.minecraft.client.Minecraft.getMinecraft() : mc;
    }

    public net.minecraft.client.gui.FontRenderer font() {
        return fontRendererObj;
    }

    public int screenWidth() {
        return width;
    }

    public int screenHeight() {
        return height;
    }

    public HologramScreen parent() {
        return this;
    }

    @Override
    public void renderBackground() {
        super.drawDefaultBackground();
    }

    @Override
    public void renderText(net.minecraft.client.gui.FontRenderer font, String text, int x, int y, int color) {
        font.drawString(text, x, y, color);
    }

    @Override
    public void renderCenteredText(net.minecraft.client.gui.FontRenderer font, String text, int x, int y, int color) {
        font.drawString(text, x - font.getStringWidth(text) / 2, y, color);
    }

    @Override
    public void renderTooltip(java.util.List<String> rows, int x, int y, net.minecraft.client.gui.FontRenderer font) {
        super.drawHoveringText(rows, x, y, font);
    }
}
