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

import com.cleanroommc.modularui.api.IPanelHandler;
import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramControllerFormation;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;

import gregtech.common.misc.GTStructureChannels;

/** Minecraft screen adapter. Domain state and behavior live in composed workflow modules. */
public final class HologramScreen extends HologramMuiCanvasScreen implements HologramUiHost {

    private static final long LOCAL_CONTROLLER_FRAME_NANOS = 3_000_000L;
    private static final int LOCAL_CONTROLLER_FRAME_ROWS = HologramClientPreparation.SYNCHRONOUS_INDEX_ROWS;
    private static final String[] NATIVE_TARGET_FIELDS = { "main", "mainExplicit", "channels", "presetActive",
        "hatchTier", "hatchDowngrade", "hatchProfile", "nativeHatchChoices",
        HologramStockNativeWire.REPLACEMENT_CHOICES };

    HologramUiModules ui = new HologramUiModules(this);
    private boolean ordinaryOpening, isoServerMaterialOnly;
    private final HologramControllerPreferences.Scope controllerPreferenceScope;
    private final boolean isoSiteBound;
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
    private boolean preparedTargetSnapshot;
    private HologramReplacementPreview replacementPreview;
    private HologramLocalControllerCapture replacementDeclaration;
    private boolean replacementDeclarationReady, replacementDeclarationFailed;
    private NBTTagCompound formedSourceSettings;
    private NBTTagCompound formedOpening;
    private boolean reusedFormedDisplay;
    private NBTTagCompound observedFormation;
    private int observedFacing = -1;
    private boolean remoteTargetInstalled, nativeDeclarationReady, nativeDeclarationFailed;
    private String localControllerEditFailure = "";
    private HologramState localControllerTarget;
    private int localControllerSide;
    private HologramState localControllerPrevious;
    private HologramState localControllerBaseline;
    private HologramState.Cell localControllerInteractionCell;
    private net.minecraft.nbt.NBTTagList localControllerCapabilities;
    private NBTTagCompound localControllerToolSettings, pendingControllerToolSettings;
    private NBTTagCompound nativeTargetSettings;
    private HologramNativeControllerState nativeControllerState;
    private com.miaokatze.gtmb.hologram.HologramStockNativeWire.Confirmation nativeObservationRequest;
    private HologramClientStockNative.DeclarationSite nativeObservationSite;
    private long nativeObservationFormationRevision;
    private long worldProjectionFormationRevision = -1;
    private HologramStockNativeWire.Confirmation nativePreparationRequest;
    private HologramStockNativeWire.Key preparedNativeKey;
    private IPanelHandler demolitionDialog;
    private HologramStockNativeWire.Confirmation demolitionRequest;
    private NBTTagCompound demolitionPreview;
    private String demolitionStatus = "";
    private int demolitionDestination;
    private boolean nativeObservationNeeded = true;
    private boolean nativeTargetInitialized;
    private NBTTagCompound pendingNativeTargetSettings;
    private NBTTagCompound controllerOptionsFallback;
    private NBTTagCompound openingSiteChoices;
    private boolean rememberControllerOptions;
    private HologramState suspendedLocalBlueprint;
    private ItemStack carriedControllerStack;
    private boolean carriedPlacementPreparing;

    private final Object openedWorld, openedConnection, openedPlayer;
    private final int openedDimension;
    private final long openedPresentationResources;

    HologramScreen(HologramState state) {
        this(state, 0);
    }

    private HologramScreen(HologramState state, long modulesStarted) {
        this(state, modulesStarted, HologramControllerPreferences.Scope.WORKBENCH);
    }

    private HologramScreen(HologramState state, long modulesStarted,
        HologramControllerPreferences.Scope controllerPreferenceScope) {
        super("workstation");
        this.controllerPreferenceScope = controllerPreferenceScope;
        isoSiteBound = controllerPreferenceScope == HologramControllerPreferences.Scope.ISO_SITE;
        Minecraft client = minecraft();
        openedWorld = client.theWorld;
        openedConnection = client.getNetHandler();
        openedPlayer = client.thePlayer;
        openedDimension = client.thePlayer == null ? Integer.MIN_VALUE : client.thePlayer.dimension;
        openedPresentationResources = HologramPreviewAssets.resourceGeneration();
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
        HologramScreen screen = new HologramScreen(
            localWorkspaceState(HologramLocalControllerCapture.toolSettings(tool), dimension, "blueprint"));
        screen.ordinaryOpening = true;
        return screen;
    }

    boolean ordinaryOpening() {
        return ordinaryOpening;
    }

    boolean carriedControllerMode() {
        return carriedControllerStack != null && localControllerStandard();
    }

    boolean canChooseController() {
        return (ordinaryOpening || carriedControllerMode()) && !ui.session.controllerOpening()
            && ui.workspaces.projection()
            && !ui.session.isTutorial()
            && !ui.hatchPlacement.active()
            && !HologramBackgroundTasks.busy();
    }

    boolean canProjectHere() {
        return !isoSiteBound && siteToolCurrent()
            && siteReady()
            && !stockNativePending()
            && !HologramBackgroundTasks.busy()
            && !ui.hatchPlacement.active();
    }

    void projectHere() {
        if (!canProjectHere()) return;
        var site = stockNativeSite();
        var choices = isoSiteSettings();
        var mc = minecraft();
        if (site == null || !site.current(mc.theWorld) || !HologramIsoSite.idleInput()) return;
        int x = openingController.xCoord, y = openingController.yCoord, z = openingController.zCoord;
        var hit = new net.minecraft.util.MovingObjectPosition(
            x,
            y,
            z,
            localControllerSide,
            net.minecraft.util.Vec3.createVectorHelper(x + .5, y + .5, z + .5));
        if (!HologramIsoSite.near(mc, x, y, z)) {
            ui.session.notice = HologramIsoSite.tr("far", "靠近控制器后再选择。");
            return;
        }
        int[] selectedOffsets = ui.preview.selection()
            .controllerOffsets(ui.session.state());
        mc.displayGuiScreen(null);
        if (mc.currentScreen != null || !site.current(mc.theWorld) || !HologramIsoSite.selectTarget(hit)) return;
        var current = HologramIsoSite.get();
        if (current == null || !current.declaration.equals(site)) return;
        current.screen.openingSiteChoices = choices;
        current.editor.restoreOnLoad(selectedOffsets);
        HologramPlacementView.enter(HologramPlacementView.requested());
    }

    boolean canPrepareCarriedPlacement() {
        return carriedControllerMode() && !carriedPlacementPreparing
            && localControllerTarget != null
            && !localControllerTarget.cells.isEmpty()
            && ui.session.state().data.getBoolean("nativeTargetReady")
            && !ui.hatchPlacement.active()
            && !HologramBackgroundTasks.busy();
    }

    void openCarriedController(ItemStack stack, NBTTagCompound savedSettings) {
        Minecraft client = minecraft();
        if (stack == null || client == null || client.thePlayer == null || client.theWorld == null) return;
        ItemStack tool = client.thePlayer.getHeldItem();
        if (!ItemNekoHologramProjector.isProjector(tool)) return;
        NBTTagCompound inherited = HologramLocalControllerCapture.toolSettings(tool);
        NBTTagCompound initial = savedSettings != null && HologramLocalControllerCapture.validSettings(savedSettings)
            ? (NBTTagCompound) savedSettings.copy()
            : initialTargetConfiguration(inherited, new NBTTagCompound());
        var facing = com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing
            .of(net.minecraftforge.common.util.ForgeDirection.NORTH);
        HologramLocalControllerCapture capture;
        try {
            capture = com.miaokatze.gtmb.hologram.HologramCarriedController.openLocal(stack, tool, initial, facing);
        } catch (java.io.IOException | RuntimeException | LinkageError failure) {
            ui.session.notice = localControllerFailureMessage(failure);
            return;
        }
        retireLocalController();
        localControllerBaseline = null;
        carriedControllerStack = stack.copy();
        carriedPlacementPreparing = false;
        openingController = null;
        rememberControllerContext(null);
        var nativeState = new HologramNativeControllerState();
        nativeState.assumeLocalUnformed();
        nativeControllerState = nativeState;
        localController = capture;
        localControllerSide = 1;
        localControllerToolSettings = inherited;
        nativeTargetSettings = (NBTTagCompound) initial.copy();
        pendingNativeTargetSettings = (NBTTagCompound) initial.copy();
        nativeTargetInitialized = true;
        nativeObservationNeeded = false;
        observedFacing = facing.ordinal();
        controllerOptionsFallback = null;
        HologramControllerPicker.rememberCarried(carriedControllerStack, initial);
        NBTTagCompound opening = capture.opening();
        var metadata = nativeState.metadata();
        for (Object key : metadata.func_150296_c()) opening.setTag((String) key, metadata.getTag((String) key));
        opening.setString("editorWorkspace", "projection");
        opening.setBoolean("localStandardController", true);
        opening.setBoolean("carriedController", true);
        opening.setString("status", nativeState.statusCaption());
        updateState(new HologramState(opening));
    }

    boolean ownsCarriedPlacement(HologramState source) {
        return carriedPlacementPreparing && carriedControllerMode()
            && localControllerTarget == source
            && minecraft().currentScreen == this
            && controllerContextCurrent();
    }

    boolean prepareCarriedPlacement() {
        if (!canPrepareCarriedPlacement()) return false;
        var mode = HologramPlacementView.requested();
        carriedPlacementPreparing = true;
        HologramControllerPicker.rememberCarried(carriedControllerStack, nativeTargetSettings);
        var declaration = nativeTargetSettings == null || !localControllerTarget.data.getBoolean("nativeTargetReady")
            ? null
            : new HologramIsoDeclaration(carriedControllerStack, nativeTargetSettings);
        if (declaration != null) declaration.selectedOffsets = ui.preview.selection()
            .controllerOffsets(ui.session.state());
        HologramLibraryClient.INSTANCE
            .prepareCarriedPlacement(localControllerTarget, carriedControllerStack, declaration, null, () -> {
                carriedPlacementPreparing = false;
                HologramPlacementView.installed(mode);
            }, error -> {
                carriedPlacementPreparing = false;
                if (minecraft().currentScreen == this) ui.session.notice = error;
                else HologramClient.selectionNotice(error);
            });
        return true;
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
        return localController(tile, dimension, side, HologramControllerPreferences.Scope.WORKBENCH);
    }

    static HologramScreen isoSiteController(TileEntity tile, int dimension, int side) {
        return localController(tile, dimension, side, HologramControllerPreferences.Scope.ISO_SITE);
    }

    private static HologramScreen localController(TileEntity tile, int dimension, int side,
        HologramControllerPreferences.Scope controllerPreferenceScope) {
        long started = HologramRuntimeMetrics.start();
        try {
            HologramLocalControllerCapture capture;
            NBTTagCompound settings, inheritedSettings, fallbackSettings = null;
            HologramState state;
            var nativeState = new HologramNativeControllerState();
            boolean formed = HologramControllerFormation.formed(tile);
            int initialFacing = -1;
            try {
                Minecraft client = Minecraft.getMinecraft();
                ItemStack tool = client.thePlayer.getHeldItem();
                inheritedSettings = HologramLocalControllerCapture.toolSettings(tool);
                if (!formed) {
                    nativeState.assumeLocalUnformed();
                    var site = HologramClientStockNative.DeclarationSite.read(client.theWorld, tile);
                    initialFacing = site == null ? HologramLocalControllerCapture.liveOrientation(tile, side)
                        : site.facing();
                    var initial = initialTargetConfiguration(inheritedSettings, new NBTTagCompound());
                    var remembered = controllerPreferenceScope.recall(site, initial);
                    if (remembered != initial) fallbackSettings = initial;
                    settings = (NBTTagCompound) remembered.copy();
                } else {
                    settings = (NBTTagCompound) inheritedSettings.copy();
                }
                capture = new HologramLocalControllerCapture(tile, dimension, side, tool, settings, "");
                NBTTagCompound opening = capture.opening();
                var metadata = nativeState.metadata();
                for (Object key : metadata.func_150296_c()) opening.setTag((String) key, metadata.getTag((String) key));
                opening.setString("status", nativeState.statusCaption());
                state = new HologramState(opening);
            } finally {
                HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_CONTROLLER_CAPTURE, started);
            }
            HologramScreen screen = new HologramScreen(
                state,
                HologramRuntimeMetrics.start(),
                controllerPreferenceScope);
            screen.localController = capture;
            screen.localControllerSide = side;
            screen.localControllerToolSettings = inheritedSettings;
            screen.nativeTargetSettings = (NBTTagCompound) settings.copy();
            screen.nativeControllerState = nativeState;
            screen.rememberControllerContext(tile);
            if (!formed) {
                screen.nativeTargetInitialized = true;
                screen.nativeObservationNeeded = false;
                screen.observedFacing = initialFacing;
                screen.controllerOptionsFallback = fallbackSettings;
                screen.pendingNativeTargetSettings = (NBTTagCompound) settings.copy();
                screen.worldProjectionFormationRevision = HologramControllerFormation.revision(tile);
            }
            if (screen.isoSiteBound) {
                // The ISO camera sees farther than a normal interaction; verify the real served site.
                screen.nativeControllerState()
                    .invalidateObservation();
                screen.nativeTargetInitialized = false;
                screen.nativeObservationNeeded = true;
            }
            return screen;
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_CONTROLLER_OPENING, started);
        }
    }

    private void rememberControllerContext(TileEntity tile) {
        Minecraft client = minecraft();
        if (tile != null) HologramLocalControllerGhost.reopened(tile);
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
        return client != null && materialViewFocused(client)
            && (!isoSiteBound || HologramIsoSite.get() != null && HologramIsoSite.owns(this))
            && ui == graph
            && localControllerStandard()
            && openedPlayer != null
            && openedPlayer == client.thePlayer
            && openedDimension == client.thePlayer.dimension
            && controllerContextCurrent();
    }

    static HologramScreen isoServerMaterials(HologramState lockedQuote) {
        HologramScreen view = new HologramScreen(lockedQuote);
        view.isoServerMaterialOnly = true;
        view.ui.review.acknowledgeReview(lockedQuote);
        return view;
    }

    boolean isoServerMaterialOnly() {
        return isoServerMaterialOnly;
    }

    void leaveIsoServerMaterials() {
        deferAction(() -> {
            if (minecraft().currentScreen != this) return;
            ui.review.dismissConfirmation();
            // Unlike cancelBlueprintPlacement, regular close retains the server's current locked pose.
            ui.session.send("close", null, false);
            minecraft().displayGuiScreen(null);
        });
    }

    boolean materialViewFocused(Minecraft client) {
        return client.currentScreen == this
            || isoSiteBound && client.currentScreen instanceof HologramIsoMaterialReviewScreen review
                && review.site().screen == this;
    }

    private void stockConstructionStarted() {
        if (!isoSiteBound) {
            if (controllerContextCurrent()) minecraft().thePlayer.closeScreen();
            return;
        }
        // An ACK dismisses the quote. The matching terminal reply owns projection retirement.
        if (minecraft().currentScreen instanceof HologramIsoMaterialReviewScreen review && review.site().screen == this)
            review.returnToWorld();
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
        if (isoSiteBound && (HologramIsoSite.get() == null || !HologramIsoSite.owns(this)))
            return HologramIsoSite.tr("invalid", "现场或手持投影仪已变化，未执行施工。");
        if (!localConfigurationCurrent(ui))
            return projectorOr("native.ui.the_controller_or_held_projector_changed_reopen", "控制器或手持投影仪已变化，请重新打开结构。");
        if (stockNativePending())
            return projectorOr("native.ui.waiting_for_the_current_construction_request_to", "正在等待当前施工请求结束。");
        if (nativeObservationRequest != null)
            return projectorOr("native.ui.reading_server_structure_state", "正在读取服务器结构状态。");
        if (action == Operation.DEMOLISH) return nativeControllerState().selectionBlocker(action);
        String blocker = nativeTargetBlocker(nativeControllerState(), ui.session.state().data, action);
        if (!blocker.isEmpty()) return blocker;
        if (action == Operation.REPLACE && ui.session.state().data.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL)
            && !HologramRenderer.replacementTargetPresented(ui.session.state()))
            return projectorOr("native.replace.wait_preview", "请等目标显示后再确认。");
        if (action == Operation.REPLACE
            && (preparedNativeKey == null || ui.session.state().data.getInteger("nativeReplacementCount") <= 0))
            return preparedNativeKey != null && replacementRequested(nativeTargetSettings)
                ? projectorOr("native.replace.no_change", "目标与现场相同，请修改目标。")
                : projectorOr("native.replace.select_parts", "选中要换的部件，或在「结构等级／信道」中修改目标。");
        if (action == Operation.BUILD) return localControllerTarget == null
            ? projectorOr("native.ui.reading_the_local_native_structure", "正在读取本地标准结构…")
            : "";
        return preparedNativeKey == null ? projectorOr("native.ui.target_not_accepted", "服务器尚未接受此目标，请重新打开投影仪。") : "";
    }

    static String nativeTargetBlocker(HologramNativeControllerState state, NBTTagCompound target,
        com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation action) {
        String blocker = state.blocker(action);
        if (!blocker.isEmpty()) return blocker;
        if (action == Operation.BUILD && target.hasKey("nativeExecutionSupported")
            && !target.getBoolean("nativeExecutionSupported"))
            return projectorOr(
                "native.ui.this_controller_has_no_synchronously_executable_native",
                "此控制器尚未提供可同步执行的原生目标，当前仅供预览。");
        return "";
    }

    private void openDemolitionReview() {
        if (demolitionDialog == null) {
            demolitionDialog = IPanelHandler.simple(
                panel(),
                (parent, player) -> HologramMachineDemolitionDialog.build(
                    projectorOr(
                        "native.demolition.controller",
                        "%1$s · %2$s, %3$s, %4$s",
                        ui.session.state().data.getString("title"),
                        openingController.xCoord,
                        openingController.yCoord,
                        openingController.zCoord),
                    this::demolitionScope,
                    () -> demolitionStatus,
                    () -> demolitionDestination,
                    target -> deferNativeCommand(
                        () -> { if (demolitionDialog.isPanelOpen()) requestDemolition(target); }),
                    this::closeDemolitionReview,
                    () -> deferNativeCommand(this::confirmDemolition),
                    this::canConfirmDemolition,
                    ui.shell),
                true);
        }
        demolitionDialog.openPanel();
        requestDemolition(ui.review.nativeRecoveryDestination());
    }

    private void requestDemolition(int destination) {
        if (!localMaterialOwnerCurrent(ui) || nativeControllerState().action() != Operation.DEMOLISH
            || !observedFacingCurrent()
            || stockNativePending()
            || demolitionRequest != null && destination == demolitionDestination) return;
        retireDemolitionPreview();
        demolitionDestination = destination;
        var site = stockNativeSite();
        var player = minecraft().thePlayer;
        var tool = HologramClientStockNative.canonicalTool(toolId(player.getHeldItem()));
        if (site == null || tool == null) {
            demolitionStatus = demolitionRetryText();
            return;
        }
        var settings = ui.config.configuration();
        settings.setInteger("demolitionDestination", destination);
        var projection = new HologramStockNativeWire.Projection(
            site.controllerId(),
            Operation.DEMOLISH,
            java.util.Collections.emptyMap(),
            java.util.Collections.emptyList(),
            destination,
            nativeControllerState().targetRevision(),
            new NBTTagCompound());
        var request = HologramStockNativeWire.Confirmation.projection(
            new HologramStockNativeWire.Key(
                java.util.UUID.randomUUID(),
                HologramNetwork.nextConstructionIntentSequence()),
            player.dimension,
            tool,
            openingController.xCoord,
            openingController.yCoord,
            openingController.zCoord,
            localControllerSide,
            openingSlot,
            site.facing(),
            1,
            false,
            false,
            Math.max(0, nativeSourceKey(settings, true)),
            projection);
        demolitionStatus = projectorOr("native.demolition.loading", "正在核对机器部件…");
        if (HologramNetwork.sendStockNativePrepare(request)) demolitionRequest = request;
        else demolitionStatus = demolitionRetryText();
    }

    private void receiveDemolitionPreview(HologramStockNativeWire.Reply reply) {
        var observation = reply.observation();
        var expected = demolitionRequest;
        if (reply.phase() == HologramStockNativeWire.Phase.CAPABLE && observation != null
            && observation.stage() == HologramStockNativeWire.Stage.FORMED
            && observation.controller() == expected.projection()
                .controller()
            && observation.targetRevision() == expected.projection()
                .targetRevision()
            && observation.targetRevision() == nativeControllerState().targetRevision()
            && observation.x() == expected.x()
            && observation.y() == expected.y()
            && observation.z() == expected.z()) {
            var preview = observation.siteSettings();
            int body = preview.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT);
            if (body > 0 && com.miaokatze.gtmb.hologram.HologramBlueprintLimits.accepts((long) body + 1)
                && preview.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) == 1
                && preview.hasKey(HologramStockNativeWire.DEMOLITION_DESTINATION, 3)
                && preview.getInteger(HologramStockNativeWire.DEMOLITION_DESTINATION) == demolitionDestination) {
                demolitionPreview = preview;
                demolitionStatus = projectorOr("native.demolition.ready", "掉落物会在拆除结束时送出。");
                return;
            }
        }
        retireDemolitionPreview();
        demolitionStatus = reply.reason()
            .isEmpty() ? demolitionRetryText() : HologramNativeUiText.reason(reply.reason());
    }

    private static String demolitionRetryText() {
        return projectorOr("native.demolition.retry", "未能核对部件，请重新选择回收位置。");
    }

    private boolean canConfirmDemolition() {
        return demolitionRequest != null && demolitionPreview != null
            && nativeControllerState().action() == Operation.DEMOLISH
            && !stockNativePending()
            && demolitionDialog != null
            && demolitionDialog.isPanelOpen();
    }

    private void confirmDemolition() {
        if (!canConfirmDemolition() || !localMaterialOwnerCurrent(ui)) return;
        var preview = demolitionRequest;
        var client = minecraft();
        var context = HologramClientStockNative.context(client);
        var site = stockNativeSite();
        var view = ui;
        if (context == null || site == null
            || site.facing() != preview.facing()
            || site.controllerId() != preview.projection()
                .controller()
            || nativeControllerState().targetRevision() != preview.projection()
                .targetRevision()) {
            retireDemolitionPreview();
            demolitionStatus = projectorOr("native.demolition.expired", "拆除清单已失效，请重新预览。");
            return;
        }
        var key = new HologramStockNativeWire.Key(
            java.util.UUID.randomUUID(),
            HologramNetwork.nextConstructionIntentSequence());
        var request = HologramStockNativeWire.Confirmation.projection(
            key,
            preview.dimension(),
            preview.tool(),
            preview.x(),
            preview.y(),
            preview.z(),
            preview.side(),
            preview.slot(),
            preview.facing(),
            preview.main(),
            preview.mainExplicit(),
            preview.noHatches(),
            preview.sources(),
            preview.projection());
        java.util.function.BooleanSupplier visible = () -> client.currentScreen == this && ui == view
            && context.same(HologramClientStockNative.context(client));
        var owner = new HologramClientStockNative.Owner(
            this,
            () -> visible.getAsBoolean() && localMaterialOwnerCurrent(view) && site.current(client.theWorld),
            visible,
            message -> {
                if (demolitionRequest == null && !stockNativePending()) demolitionPreview = null;
                demolitionStatus = message;
                view.review.stockNativeNotice(message);
            },
            reply -> {
                nativeControllerState().invalidateObservation();
                nativeObservationNeeded = true;
                if (visible.getAsBoolean() && controllerContextCurrent()) refreshLocalController(null);
            },
            () -> false,
            () -> { if (visible.getAsBoolean()) client.thePlayer.closeScreen(); });
        if (HologramClientStockNative.OWNER.submit(request, context, owner, System.nanoTime())) {
            // The server now owns the result. Closing the page must not STOP its preparation.
            demolitionRequest = null;
        }
    }

    private String demolitionScope() {
        var preview = demolitionPreview;
        return preview == null ? ""
            : projectorOr(
                "native.demolition.scope",
                "机身 %1$s 格 · 控制器 %2$s 个",
                preview.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT),
                preview.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT));
    }

    private void retireDemolitionPreview() {
        var request = demolitionRequest;
        demolitionRequest = null;
        demolitionPreview = null;
        if (request != null && minecraft().getNetHandler() == openingConnection)
            HologramNetwork.sendStockNativeControl(request.key(), Command.STOP);
    }

    private void closeDemolitionReview() {
        retireDemolitionPreview();
        if (nativeControllerState().action() != Operation.DEMOLISH || stockNativePending()) return;
        deferNativeCommand(() -> {
            if (!demolitionDialog.isPanelOpen() && nativeControllerState().action() == Operation.DEMOLISH)
                selectNativeAction(Operation.REPLACE.uiIndex());
        });
    }

    int nativeDifferenceFilter() {
        return HologramNativeDifference.filter(ui.session.state());
    }

    void selectNativeDifferenceFilter(int filter) {
        var current = ui.session.state();
        if (!HologramNativeDifference.available(current.data) || filter < 0
            || filter > 3
            || filter == nativeDifferenceFilter() && ui.preview.view() == 0) return;
        ui.preview.clearSelection();
        ui.preview.view(0);
        var changes = new NBTTagCompound();
        changes.setInteger(HologramNativeDifference.FILTER, filter);
        updateState(current.withMetadata(changes));
    }

    String nativeActionSelectionBlocker(Operation action) {
        if (!localMaterialOwnerCurrent(ui) || !observedFacingCurrent())
            return projectorOr("native.ui.the_controller_or_held_projector_changed_reopen", "控制器或手持投影仪已变化，请重新打开结构。");
        if (stockNativePending())
            return projectorOr("native.ui.waiting_for_the_current_construction_request_to", "正在等待当前施工请求结束。");
        return nativeControllerState().selectionBlocker(action);
    }

    boolean selectNativeAction(int index) {
        Operation operation = Operation.fromUiIndex(index);
        if (operation == null || !nativeActionSelectionBlocker(operation).isEmpty()) return false;
        if (operation == Operation.DEMOLISH && ui.shell.hasModalPanel()) return false;
        if (nativeControllerState().action() != operation) {
            cancelNativeObservation();
            replacementPreview = null;
            if (preparedTargetSnapshot) {
                localControllerPreparation = null;
                preparedTargetSnapshot = false;
            }
            nativeControllerState().select(operation);
            nativeControllerState().targetChanged();
            boolean prepareReplacement = operation == Operation.REPLACE && replacementRequested(nativeTargetSettings);
            if (localControllerTarget != null && !prepareReplacement && operation != Operation.DEMOLISH)
                nativeControllerState().targetReady();
            ui.review.closeLocalMaterials();
            HologramState shown = localControllerTarget == null ? ui.session.state() : localControllerTarget;
            updateState(
                shown.withMetadata(mergeNativeTargetMetadata(localControllerPreferences(ui.session.state().data))));
            if (operation != Operation.DEMOLISH && demolitionDialog != null && demolitionDialog.isPanelOpen())
                demolitionDialog.closePanel();
            if (prepareReplacement) prepareStructureTarget(nativeTargetSettings, false);
        }
        if (operation == Operation.DEMOLISH) openDemolitionReview();
        return true;
    }

    private boolean replacementRequested(NBTTagCompound settings) {
        return settings != null && formedSourceSettings != null
            && (!settings.getCompoundTag("channels")
                .equals(formedSourceSettings.getCompoundTag("channels"))
                || replacementMainRequested(settings, formedSourceSettings)
                || settings.getTagList("nativeHatchChoices", 10)
                    .tagCount() > 0
                || settings.getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10)
                    .tagCount() > 0);
    }

    static boolean replacementMainRequested(NBTTagCompound settings, NBTTagCompound source) {
        return settings.getBoolean("mainExplicit")
            && (!source.getBoolean("mainExplicit") || settings.getInteger("main") != source.getInteger("main"));
    }

    void inheritReplacementChannel(NBTTagCompound draft, String channel) {
        if (formedSourceSettings != null) inheritReplacementChannel(draft, formedSourceSettings, channel);
    }

    static void inheritReplacementChannel(NBTTagCompound draft, NBTTagCompound source, String channel) {
        if ("main".equals(channel)) {
            draft.setInteger("main", source.getInteger("main"));
            draft.setBoolean("mainExplicit", false);
            return;
        }
        var channels = draft.getCompoundTag("channels");
        var actual = source.getCompoundTag("channels");
        if (actual.hasKey(channel, 3)) channels.setInteger(channel, actual.getInteger(channel));
        else channels.removeTag(channel);
    }

    private void retireReplacementDeclaration() {
        if (replacementDeclaration != null) replacementDeclaration.close();
        replacementDeclaration = null;
        replacementDeclarationReady = replacementDeclarationFailed = false;
    }

    private HologramStockNativeWire.Projection nativeProjection(NBTTagCompound settings, int destination,
        Command command) {
        var channels = new java.util.LinkedHashMap<String, Integer>();
        var values = settings.getCompoundTag("channels");
        var action = nativeControllerState().action();
        boolean includeTarget = command == Command.PREPARE || command == Command.BEGIN && action == Operation.BUILD;
        if (command != Command.BEGIN || action == Operation.BUILD) for (Object name : values.func_150296_c()) {
            if (!values.hasKey((String) name, 3)) return null;
            if (action != Operation.REPLACE || formedSourceSettings == null
                || !values.getTag((String) name)
                    .equals(
                        formedSourceSettings.getCompoundTag("channels")
                            .getTag((String) name)))
                channels.put((String) name, values.getInteger((String) name));
        }
        var hatches = new java.util.ArrayList<com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice>();
        var configuration = new NBTTagCompound();
        if (command == Command.BEGIN && action == HologramStockNativeWire.Operation.BUILD
            && settings.getBoolean(HologramStockNativeWire.USE_DECORATION_VOUCHER))
            configuration.setBoolean(HologramStockNativeWire.USE_DECORATION_VOUCHER, true);
        if (includeTarget && action != Operation.DEMOLISH) {
            if (command == Command.PREPARE && settings.hasKey(HologramStockNativeWire.REPLACEMENT_CHOICES, 9))
                configuration.setTag(
                    HologramStockNativeWire.REPLACEMENT_CHOICES,
                    settings.getTag(HologramStockNativeWire.REPLACEMENT_CHOICES)
                        .copy());
            if (action == Operation.BUILD) HologramPaletteChoices.copyPreset(settings, configuration);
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
            requestNativeObservation();
        }
    }

    private void requestNativeObservation() {
        if (stockNativePending() || nativeControllerState().action() == Operation.DEMOLISH) return;
        if (!nativeObservationNeeded || nativeObservationRequest != null || nativePreparationRequest != null) return;
        var client = minecraft();
        var held = client.thePlayer.getHeldItem();
        var tool = HologramClientStockNative.canonicalTool(toolId(held));
        var site = stockNativeSite();
        if (site == null || tool == null) return;
        var projection = new HologramStockNativeWire.Projection(
            site.controllerId(),
            Operation.BUILD,
            java.util.Collections.emptyMap(),
            java.util.Collections.emptyList(),
            0,
            nativeControllerState().targetRevision());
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
            1,
            false,
            false,
            Math.max(0, nativeSourceKey(ui.session.state().data, true)),
            projection);
        nativeObservationNeeded = false;
        nativeObservationRequest = request;
        nativeObservationSite = site;
        nativeObservationFormationRevision = HologramControllerFormation.revision(openingController);
        if (!com.miaokatze.gtmb.hologram.HologramNetwork.sendStockNativeProbe(request)) {
            failNativeObservation(unknownControllerState());
        }
    }

    boolean receiveNativeObservation(com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply reply, Object from) {
        if (demolitionRequest != null && demolitionRequest.key()
            .equals(reply.key())) {
            if (from == openingConnection && localMaterialOwnerCurrent(ui)) receiveDemolitionPreview(reply);
            return true;
        }
        if (nativePreparationRequest != null && nativePreparationRequest.key()
            .equals(reply.key())) {
            if (from == openingConnection && controllerContextCurrent()) receivePreparedTarget(reply);
            return true;
        }
        var pending = nativeObservationRequest;
        if (pending == null || !pending.key()
            .equals(reply.key())) return false;
        if (from != openingConnection || !controllerContextCurrent()) return true;
        var site = nativeObservationSite;
        nativeObservationRequest = null;
        nativeObservationSite = null;
        if (nativeObservationNeeded) return true;
        if (pending.projection()
            .targetRevision() != nativeControllerState().targetRevision()) return true;
        if (site == null || !site.current(minecraft().theWorld)) {
            failNativeObservation(unknownControllerState());
            return true;
        }
        var observation = reply.observation();
        if (reply.phase() != HologramStockNativeWire.Phase.CAPABLE || observation == null) {
            failNativeObservation(reply.reason());
            return true;
        }
        if (!matchesObservation(pending, observation)) {
            failNativeObservation(unknownControllerState());
            return true;
        }
        var siteSettings = observation.siteSettings();
        boolean wasVerified = nativeControllerState().hasVerifiedStage();
        if (!nativeControllerState().observe(observation, siteSettings)) return true;
        if (!nativeControllerState().hasVerifiedStage()
            || observation.stage() == Stage.FORMED && !hasFormedGeometry(siteSettings)) {
            var reason = observation.reason()
                .isEmpty() ? observation.formedActionReason() : observation.reason();
            failNativeObservation(reason);
            return true;
        }
        if (observation.stage() == Stage.UNFORMED)
            worldProjectionFormationRevision = nativeObservationFormationRevision;
        acceptObservedTarget(site, observation.stage() == Stage.FORMED ? siteSettings : null, wasVerified);
        return true;
    }

    static boolean matchesObservation(HologramStockNativeWire.Confirmation pending,
        HologramStockNativeWire.ServerObservation observation) {
        return observation.controller() == pending.projection()
            .controller() && observation.x() == pending.x()
            && observation.y() == pending.y()
            && observation.z() == pending.z()
            && observation.targetRevision() == pending.projection()
                .targetRevision();
    }

    private static String unknownControllerState() {
        return projectorOr("native.ui.reopen_for_controller_state", "未取得服务器结构状态，请重新打开投影仪。");
    }

    private void failNativeObservation(String reason) {
        var header = localController == null ? ui.session.state().data : localController.opening();
        var status = (NBTTagCompound) header.copy();
        retireLocalController();
        nativeObservationNeeded = nativeTargetInitialized = false;
        localControllerBaseline = null;
        nativeControllerState().observationFailed(reason.isEmpty() ? unknownControllerState() : reason);
        status.setBoolean("capturePending", false);
        status.setString("status", nativeControllerState().statusCaption());
        updateState(new HologramState(withNativeControllerState(status)));
    }

    private void acceptObservedTarget(HologramClientStockNative.DeclarationSite site, NBTTagCompound formation,
        boolean wasVerified) {
        boolean rebuild = !nativeTargetInitialized || observedFacing != site.facing()
            || !sameFormedGeometry(observedFormation, formation);
        boolean revisionChanged = nativeTargetInitialized && formedRevisionChanged(observedFormation, formation);
        if (rebuild) {
            startObservedTarget(site, formation);
            return;
        }
        observedFormation = formation;
        if (revisionChanged) {
            cancelNativeObservation();
            retireDemolitionPreview();
            replacementPreview = null;
            if (preparedTargetSnapshot) localControllerPreparation = null;
            preparedTargetSnapshot = false;
            nativeControllerState().targetChanged();
            ui.review.closeLocalMaterials();
        }
        if ((revisionChanged || !wasVerified) && localControllerTarget != null) {
            if (nativeControllerState().action() == Operation.REPLACE && !nativeControllerState().formedReadOnly()
                && replacementRequested(nativeTargetSettings)) prepareStructureTarget(nativeTargetSettings, false);
            else nativeControllerState().targetReady();
        }
        publishObservedStatus();
    }

    private void startObservedTarget(HologramClientStockNative.DeclarationSite site, NBTTagCompound formation) {
        var preferences = ui.config.configuration();
        if (observedFormation != null && formation == null) {
            var tool = HologramLocalControllerCapture.toolSettings(minecraft().thePlayer.getHeldItem());
            var local = localControllerPreferences(preferences);
            for (Object key : local.func_150296_c()) tool.setTag((String) key, local.getTag((String) key));
            preferences = tool;
        }
        if (nativeTargetInitialized) {
            retireLocalController();
            localControllerBaseline = null;
            nativeControllerState().targetChanged();
            ui.review.closeLocalMaterials();
        }
        observedFormation = formation;
        observedFacing = site.facing();
        var initial = initialTargetConfiguration(preferences, formation == null ? new NBTTagCompound() : formation);
        if (nativeControllerState().canPrepareBuild()) {
            var remembered = openingSiteChoices == null ? controllerPreferenceScope.recall(site, initial)
                : openingSiteChoices;
            if (remembered != initial) {
                controllerOptionsFallback = initial;
                initial = remembered;
            }
        }
        openingSiteChoices = null;
        formedSourceSettings = formation == null ? null : (NBTTagCompound) initial.copy();
        startInitialNativeTarget(initial);
        nativeTargetInitialized = true;
        nativeObservationNeeded = false;
        var opening = localController.opening();
        opening.setString("status", nativeControllerState().statusCaption());
        if (HologramFormedPresentation.eligible(formation) && site.current(minecraft().theWorld)) {
            var cached = HologramRenderer.editor().lastFormed;
            HologramState display = cached == null ? null
                : cached.reopen(site, openedConnection, openedPlayer, formation, opening);
            if (display != null) {
                // Keep the new capture for lazy selection/offers, as for an authoritative display snapshot.
                reusedFormedDisplay = remoteTargetInstalled = true;
                localControllerTarget = localControllerBaseline = display;
                publishLocalController(display, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
                return;
            }
            formedOpening = (NBTTagCompound) opening.copy();
        }
        updateState(new HologramState(withNativeControllerState(opening)));
    }

    private void publishObservedStatus() {
        var changes = nativeControllerState().metadata();
        changes.removeTag("mode");
        if (!stockNativePending()) changes.setString("status", nativeControllerState().statusCaption());
        updateState(
            ui.session.state()
                .withMetadata(changes));
    }

    private boolean integratedStructureHost() {
        return minecraft().isIntegratedServerRunning();
    }

    /** Register this version at configuration/target publication, never from material confirmation. */
    private boolean prepareStructureTarget(NBTTagCompound settings, boolean offerLocalTarget) {
        var state = nativeControllerState();
        boolean allowed = state.action() == Operation.REPLACE ? !offerLocalTarget && replacementRequested(settings)
            : state.action() == Operation.BUILD && state.canPrepareBuild();
        if (settings == null || !allowed
            || !state.hasVerifiedStage()
            || state.formedReadOnly()
            || !controllerContextCurrent()
            || !observedFacingCurrent()) return false;
        var site = stockNativeSite();
        var tool = HologramClientStockNative.canonicalTool(toolId(minecraft().thePlayer.getHeldItem()));
        var projection = nativeProjection(settings, 0, Command.PREPARE);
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
        nativeControllerState()
            .targetFailed(projectorOr("native.ui.reopen_for_controller_state", "未取得服务器结构状态，请重新打开投影仪。"));
        return false;
    }

    boolean receiveNativePreparationTransportError(String session, Object from) {
        if (demolitionRequest != null && from != null
            && from == openingConnection
            && demolitionRequest.key()
                .request()
                .toString()
                .equals(session)) {
            retireDemolitionPreview();
            demolitionStatus = demolitionRetryText();
            return true;
        }
        var pending = nativePreparationRequest;
        if (pending == null || from == null
            || from != openingConnection
            || !pending.key()
                .request()
                .toString()
                .equals(session)
            || pending.projection()
                .targetRevision() != nativeControllerState().targetRevision()
            || !controllerContextCurrent()) return false;
        String retry = pending.projection()
            .operation() == Operation.REPLACE ? projectorOr("native.replace.retry", "未能核对替换目标，请重新选择部件或档位。")
                : projectorOr("native.ui.reopen_for_controller_state", "未取得服务器结构状态，请重新打开投影仪。");
        receivePreparedTarget(
            new HologramStockNativeWire.Reply(pending.key(), HologramStockNativeWire.Phase.REFUSED, 0, retry));
        return true;
    }

    private void receivePreparedTarget(HologramStockNativeWire.Reply reply) {
        var pending = nativePreparationRequest;
        nativePreparationRequest = null;
        if (pending.projection()
            .targetRevision() != nativeControllerState().targetRevision()) {
            if (pending.key()
                .equals(preparedNativeKey)) {
                preparedNativeKey = null;
                HologramNetwork.sendStockNativeControl(pending.key(), Command.STOP);
            }
            return;
        }
        if (!observedFacingCurrent()) {
            failNativeObservation(unknownControllerState());
            return;
        }
        var observation = reply.observation();
        boolean current = observation != null && matchesObservation(pending, observation);
        var action = pending.projection()
            .operation();
        if (current) nativeControllerState().observe(observation);
        if (reply.phase() != HologramStockNativeWire.Phase.CAPABLE || !current) {
            preparedNativeKey = null;
            HologramNetwork.sendStockNativeControl(pending.key(), Command.STOP);
            if (action == Operation.BUILD && recoverNativeBuildEdit(reply.reason())) return;
            nativeControllerState().targetFailed(reply.reason());
            if (action == Operation.REPLACE) {
                updateState(
                    ui.session.state()
                        .withMetadata(nativeControllerState().metadata()));
                ui.session.notice = HologramNativeUiText.reason(reply.reason());
            } else {
                localControllerEditFailure = reply.reason()
                    .isEmpty() ? projectorOr("native.selection.change_failed", "换材失败，请重新选择。")
                        : HologramNativeUiText.reason(reply.reason());
                updateState(
                    failedControllerTarget(
                        ui.session.state(),
                        nativeControllerState().metadata(),
                        localControllerEditFailure));
            }
            return;
        }
        NBTTagCompound snapshot = reply.siteSnapshot();
        if (action == Operation.REPLACE
            && (observation.stage() != HologramStockNativeWire.Stage.FORMED || snapshot == null
                || !snapshot.getBoolean("nativeTargetSnapshot")
                || snapshot.getLong("nativeTargetRevision") != nativeControllerState().targetRevision()
                || !HologramReplacementPreview.matchesController(snapshot, observation)
                || !HologramReplacementPreview.matchesDifference(snapshot, observation))) {
            failReplacementPreview();
            return;
        }
        if (snapshot != null && snapshot.getBoolean("nativeTargetSnapshot")) {
            snapshot.setString("session", ui.session.state().session);
            snapshot.setBoolean("controllerTargetOnly", action == Operation.BUILD);
            if (snapshot.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL)) {
                var header = localController.opening();
                for (Object key : header.func_150296_c())
                    if (!snapshot.hasKey((String) key)) snapshot.setTag((String) key, header.getTag((String) key));
                snapshot.setBoolean("capturePending", false);
                snapshot.setBoolean("projectionDataComplete", true);
            }
            snapshot.removeTag("nativeSiteReply");
            if (action == Operation.BUILD) localControllerCapabilities = snapshot.getTagList("capabilities", 10);
            localControllerPreparation = new HologramState.Preparation(snapshot);
            preparedTargetSnapshot = true;
        } else if (localControllerTarget != null) {
            // The integrated host has accepted the target it already shares with this screen.
            nativeControllerState().targetReady();
            localControllerPrevious = null;
            rememberAcceptedControllerOptions();
            var changes = nativeControllerState().metadata();
            changes.removeTag("mode");
            changes.setBoolean(
                "nativeExecutionSupported",
                localControllerTarget.data.getBoolean("nativeExecutionSupported"));
            updateState(
                ui.session.state()
                    .withMetadata(changes));
        } else {
            // Legacy replies never supply site data to a current projection.
            preparedNativeKey = null;
            HologramNetwork.sendStockNativeControl(pending.key(), Command.STOP);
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
            ui.session.state().session,
            observedFormation);
        nativeTargetSettings = (NBTTagCompound) initial.copy();
        pendingNativeTargetSettings = (NBTTagCompound) initial.copy();
        if (formedSourceSettings != null) {
            nativeTargetSettings.setBoolean("mainExplicit", false);
            pendingNativeTargetSettings.setBoolean("mainExplicit", false);
        }
    }

    static NBTTagCompound initialTargetConfiguration(NBTTagCompound preferences, NBTTagCompound formation) {
        boolean formed = hasFormedGeometry(formation);
        var initial = formed ? localControllerPreferences(preferences) : (NBTTagCompound) preferences.copy();
        if (formed) {
            boolean hasMain = formation.hasKey("main", 3) && formation.getInteger("main") > 0;
            initial.setInteger("main", hasMain ? formation.getInteger("main") : 1);
            initial.setBoolean("mainExplicit", hasMain);
            initial.setTag(
                "channels",
                formation.getCompoundTag("channels")
                    .copy());
        } else {
            var choices = initial.getTagList("nativeHatchChoices", 10);
            var explicit = new NBTTagList();
            for (int i = 0; i < choices.tagCount(); i++) {
                var choice = choices.getCompoundTagAt(i);
                if (!choice.getBoolean("siteNativeAccepted")) explicit.appendTag(choice.copy());
            }
            initial.setTag("nativeHatchChoices", explicit);
        }
        if (formation.hasKey(HologramStockNativeWire.FORMED_COIL_SETTING, 3)) {
            int level = formation.getInteger(HologramStockNativeWire.FORMED_COIL_SETTING);
            if (com.miaokatze.gtmb.hologram.HologramCoilTiers.valid(level)) {
                var channels = initial.getCompoundTag("channels");
                channels.setInteger(GTStructureChannels.HEATING_COIL.get(), level);
                initial.setTag("channels", channels);
            }
        }
        return initial;
    }

    static boolean hasFormedGeometry(NBTTagCompound observation) {
        if (observation.getTagList(HologramStockNativeWire.FORMED_PIECES, 10)
            .tagCount() > 0) return true;
        return !observation.getBoolean(HologramStockNativeWire.FORMED_READ_ONLY)
            && observation.getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS)
            && observation.hasKey("main", 3)
            && observation.getInteger("main") > 0;
    }

    static boolean sameFormedGeometry(NBTTagCompound before, NBTTagCompound after) {
        if (before == null || after == null) return before == after;
        return before.getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS)
            == after.getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS)
            && before.getInteger("main") == after.getInteger("main")
            && before.getInteger(HologramStockNativeWire.FORMED_COIL_SETTING)
                == after.getInteger(HologramStockNativeWire.FORMED_COIL_SETTING)
            && before.getCompoundTag("channels")
                .equals(after.getCompoundTag("channels"))
            && java.util.Objects.equals(
                before.getTag(HologramStockNativeWire.FORMED_PIECES),
                after.getTag(HologramStockNativeWire.FORMED_PIECES))
            && java.util.Objects.equals(
                before.getTag(HologramStockNativeWire.FORMED_HATCHES),
                after.getTag(HologramStockNativeWire.FORMED_HATCHES));
    }

    static boolean formedRevisionChanged(NBTTagCompound before, NBTTagCompound after) {
        return before != null && after != null
            && (before.getLong(HologramStockNativeWire.FORMATION_REVISION)
                != after.getLong(HologramStockNativeWire.FORMATION_REVISION)
                || before.getBoolean(HologramStockNativeWire.FORMED_READ_ONLY)
                    != after.getBoolean(HologramStockNativeWire.FORMED_READ_ONLY));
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
            carriedControllerStack = null;
            carriedPlacementPreparing = false;
        }
        if ("projection".equals(next)) suspendedLocalBlueprint = current;
        if ("blueprint".equals(next) && suspendedLocalBlueprint != null) {
            updateState(suspendedLocalBlueprint);
            suspendedLocalBlueprint = null;
        } else if ("blueprint".equals(next) || "projection".equals(next)) {
            if (ordinaryOpening && "projection".equals(next)) {
                ItemStack remembered = HologramControllerPicker.rememberedController(minecraft());
                if (remembered != null) {
                    openCarriedController(remembered, HologramControllerPicker.rememberedSettings(minecraft()));
                    return;
                }
            }
            HologramState local = localWorkspaceState(current.data, current.data.getInteger("dimension"), next);
            if (ordinaryOpening && "projection".equals(next)) {
                HologramState old = HologramControllerPicker.retainedPreview(minecraft());
                if (old != null) {
                    NBTTagCompound view = local.data;
                    view.setBoolean("target", true);
                    view.setBoolean("localStandardController", false);
                    view.setBoolean("virtualPlacement", false);
                    view.setBoolean("virtualLocked", false);
                    view.setBoolean("blueprintAwaitingConfirmation", false);
                    view.setString("title", old.data.getString("title"));
                    local = old.reopenControllerSite(view);
                }
            }
            updateState(local);
        }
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
        if (localControllerStandard()
            && (nativeControllerState().action() == Operation.DEMOLISH || !nativeControllerState().hasVerifiedStage()
                || nativeControllerState().formedReadOnly()))
            return true;
        try {
            HologramState current = ui.session.state();
            if (localControllerStandard() && !nativeCandidatesReady() && !current.data.getBoolean("nativeTargetReady"))
                return true;
            if (localControllerStandard() && HologramLocalControllerEdits.handles(operation)) {
                if (request.getLong("nativeTargetRevision") != nativeControllerState().targetRevision())
                    throw new java.io.IOException(
                        projectorOr("native.ui.target_or_controller_changed", "目标或控制器已变化，请重新核对材料。"));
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
                    this::candidateFacings,
                    changed::add);
                NBTTagCompound settings = ui.config.configuration();
                boolean restore = "restoreCell".equals(operation) || "clearPin".equals(operation);
                if (restore && nativeControllerState().action() == Operation.BUILD
                    && settings.getBoolean("presetActive")) {
                    if (!nativeCandidatesReady()) {
                        ui.session.notice = replacementCandidateStatus();
                        return true;
                    }
                    HologramLocalControllerEdits
                        .mergeNativeChoices(settings, changed, true, localController::defaultCasingAt);
                } else HologramLocalControllerEdits.mergeNativeChoices(settings, changed, restore);
                refreshLocalController(settings);
                // A new declaration invalidates the old multi-selection and its candidate rows.
                // Leave the drawer open on a conflict or a rejected request so the player can correct it.
                if ("pin".equals(operation) && request.getIntArray("selectedIndices").length > 1
                    && localController != null
                    && nativeControllerState().targetRevision() != request.getLong("nativeTargetRevision"))
                    ui.config.hatchDrawer(false);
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
            String message = failure.getMessage() == null
                ? projectorOr("native.ui.cannot_edit_the_current_structure", "无法编辑当前结构")
                : HologramNativeUiText.reason(failure.getMessage());
            if (localControllerStandard() && HologramLocalControllerEdits.handles(operation))
                localControllerEditFailure = message;
            ui.session.notice = message;
            return true;
        }
    }

    /** Planning does not submit; direct construction requires a click in the existing material panel. */
    boolean reviewLocalConstruction(NBTTagCompound settings) {
        if (!localControllerStandard()) return false;
        if (carriedControllerStack != null) {
            if (!canPrepareCarriedPlacement()) return false;
            HologramPlacementView.choose(ui, this::prepareCarriedPlacement);
            return true;
        }
        String unavailable = nativeActionBlocker(nativeControllerState().action());
        ui.session.notice = unavailable.isEmpty()
            ? projectorOr("native.ui.confirm_construction_on_the_materials_page", "请在材料页确认施工。")
            : unavailable;
        return false;
    }

    HologramClientStockNative.DeclarationSite stockNativeSite() {
        return localControllerStandard() && openingController != null && controllerContextCurrent()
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
        if (!localMaterialOwnerCurrent(ui) || !ui.session.configurationEditable()
            || nativeControllerState().action() != Operation.BUILD) return;
        int tier = settings.getInteger("hatchTier");
        if (!settings.hasKey("hatchTier", 3) || tier < 0 || tier >= gregtech.api.enums.GTValues.VN.length) return;
        NBTTagCompound target = (NBTTagCompound) settings.copy();
        target.setBoolean("presetActive", true);
        target.removeTag("applyHatchPreset");
        refreshLocalController(target, target.hasKey("hatchProfile", 10));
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
        if (remoteTargetInstalled)
            return HologramLocalControllerCapture.captureNativeHatchProfile(overrides.values(), settings);
        return localController.captureNativeHatchProfile(overrides, settings);
    }

    void clearNativePreset() {
        if (!localMaterialOwnerCurrent(ui) || !ui.session.configurationEditable()
            || nativeControllerState().action() != Operation.BUILD) return;
        NBTTagCompound target = ui.config.configuration();
        HologramLocalControllerEdits.clearNativePreset(target);
        refreshLocalController(target);
    }

    boolean canClearOptionalNativeHatches() {
        if (!localMaterialOwnerCurrent(ui) || !ui.session.editable()
            || nativeControllerState().action() != Operation.BUILD) return false;
        var state = ui.session.state().data;
        return hasExplicitNativeHatches(state) ? nativeCandidatesReady() : state.getBoolean("presetActive");
    }

    boolean clearOptionalNativeHatches() {
        if (!canClearOptionalNativeHatches()) return false;
        NBTTagCompound settings = ui.config.configuration();
        if (!HologramLocalControllerEdits
            .clearOptionalNativeHatches(settings, offset -> localController.defaultCasingAt(offset) != null)) {
            ui.session.notice = projectorOr("native.hatch_presets.no_optional_hatches", "当前没有可清空的仓室。");
        } else refreshLocalController(settings);
        return true;
    }

    private static boolean hasExplicitNativeHatches(NBTTagCompound settings) {
        return settings.getTagList("nativeHatchChoices", 10)
            .tagCount() > 0;
    }

    boolean stockNativePending() {
        return HologramClientStockNative.OWNER.pending(this);
    }

    boolean confirmStockNative(NBTTagCompound settings, HologramClientStockNative.DeclarationSite paneSite) {
        if (!localControllerStandard() || carriedControllerStack != null) return false;
        var nativeState = nativeControllerState();
        if (nativeState.action() == Operation.DEMOLISH) return false;
        String blocker = nativeActionBlocker(nativeState.action());
        if (!blocker.isEmpty()) {
            ui.session.notice = blocker;
            return false;
        }
        if (settings.getLong("nativeTargetRevision") != nativeState.targetRevision() || paneSite == null
            || !paneSite.equals(stockNativeSite())) {
            ui.session.notice = projectorOr("native.ui.target_or_controller_changed", "目标或控制器已变化，请重新核对材料。");
            return false;
        }
        var client = minecraft();
        var held = client.thePlayer.getHeldItem();
        var tool = HologramClientStockNative.canonicalTool(toolId(held));
        boolean creative = client.thePlayer.capabilities != null && client.thePlayer.capabilities.isCreativeMode;
        if (tool == null || !tool.toString()
            .equals(openingToolId) || nativeSourceKey(settings, creative) < 0) {
            ui.session.notice = projectorOr(
                "native.ui.the_projector_identity_or_material_sources_changed",
                "投影仪身份或材料来源已变化，请重新确认。");
            return false;
        }
        boolean directBuild = nativeState.action() == Operation.BUILD;
        NBTTagCompound buildSettings = directBuild && nativeTargetSettings != null
            ? (NBTTagCompound) nativeTargetSettings.copy()
            : (NBTTagCompound) settings.copy();
        if (directBuild && settings.getBoolean(HologramStockNativeWire.USE_DECORATION_VOUCHER))
            buildSettings.setBoolean(HologramStockNativeWire.USE_DECORATION_VOUCHER, true);
        var projection = nativeProjection(buildSettings, settings.getInteger("demolitionDestination"), Command.BEGIN);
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
            directBuild ? Math.max(1, buildSettings.getInteger("main")) : 1,
            directBuild && buildSettings.getBoolean("mainExplicit"),
            directBuild && buildSettings.getBoolean("noHatches"),
            nativeSourceKey(settings, creative),
            projection);
        long revision = nativeState.targetRevision();
        var operation = nativeState.action();
        var view = ui;
        ItemStack pinnedTool = held.copy();
        java.util.function.BooleanSupplier visible = () -> materialViewFocused(minecraft()) && ui == view
            && localControllerStandard()
            && context.same(HologramClientStockNative.context(minecraft()));
        java.util.function.BooleanSupplier exact = () -> controllerContextCurrent()
            && (!isoSiteBound || HologramIsoSite.get() != null && HologramIsoSite.owns(this))
            && context.same(HologramClientStockNative.context(minecraft()))
            && nativeControllerState().targetRevision() == revision
            && nativeControllerState().action() == operation
            && (ui.session.state().data.getBoolean("nativeTargetReady")
                || operation == com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.DEMOLISH)
            && minecraft().thePlayer.inventory.currentItem == original.slot()
            && minecraft().thePlayer.capabilities.isCreativeMode == creative
            && ItemStack.areItemStacksEqual(pinnedTool, minecraft().thePlayer.getHeldItem())
            && nativeSourceKey(ui.config.configuration(), creative) == original.sources()
            && paneSite.current(minecraft().theWorld);
        var owner = new HologramClientStockNative.Owner(
            this,
            () -> visible.getAsBoolean() && exact.getAsBoolean(),
            visible,
            view.review::stockNativeNotice,
            reply -> {
                HologramIsoSite.constructionReply(this, reply.phase());
                if (HologramControllerFormation.formed(openingController)) {
                    nativeControllerState().invalidateObservation();
                    nativeObservationNeeded = true;
                    if (visible.getAsBoolean()) refreshLocalController(null);
                }
            },
            exact,
            this::stockConstructionStarted);
        java.util.function.BooleanSupplier customBegin = null;
        if (directBuild && integratedStructureHost() && localController != null && !remoteTargetInstalled) {
            var cells = localController.executionCells();
            var demand = localController.executionDemand();
            var offeredSettings = nativeTargetSettings != null ? (NBTTagCompound) nativeTargetSettings.copy()
                : (NBTTagCompound) settings.copy();
            if (!cells.isEmpty())
                customBegin = () -> HologramNetwork.beginIntegratedStockNative(original, cells, offeredSettings, demand)
                    || HologramNetwork.sendStockNativeConfirmation(original);
        }
        com.miaokatze.gtmb.hologram.HologramStockActionTrace.event("client.admitted", key, "operation=" + operation);
        return HologramClientStockNative.OWNER.submit(original, context, owner, System.nanoTime(), customBegin);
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

    boolean localConfigurationCurrent(HologramUiModules owner) {
        return owner == ui && localControllerStandard()
            && (!isoSiteBound || HologramIsoSite.get() != null && HologramIsoSite.owns(this))
            && (localController != null || nativeTargetSettings != null)
            && materialViewFocused(minecraft())
            && controllerContextCurrent()
            && observedFacingCurrent();
    }

    private boolean observedFacingCurrent() {
        if (carriedControllerStack != null) return true;
        int facing = nativeObservationSite == null ? observedFacing : nativeObservationSite.facing();
        return facing < 0
            || HologramLocalControllerCapture.liveOrientation(openingController, localControllerSide) == facing;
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
        refreshLocalController(request, false);
    }

    private void refreshLocalController(NBTTagCompound request, boolean reapplyPreset) {
        refreshLocalController(request, reapplyPreset, false);
    }

    // Off-hand samples may revise local optional hatches only. No transport or material UI.
    ItemStack storedProjector() {
        var client = minecraft();
        if (openingSlot < 0 || openingSlot >= 9
            || client.thePlayer == null
            || client.getNetHandler() != openingConnection) return null;
        var tool = client.thePlayer.inventory.getStackInSlot(openingSlot);
        if (!ItemNekoHologramProjector.isProjector(tool) || (openingToolId.isEmpty()
            ? tool != openingTool && !ItemStack.areItemStacksEqual(tool, openingToolSnapshot)
            : !openingToolId.equals(toolId(tool)))) return null;
        return tool;
    }

    private boolean detachedDraft() {
        return HologramFieldScreen.emptyDraft() && HologramIsoSite.owns(this) && storedProjector() != null;
    }

    boolean reviseHeldHatch(HologramState source, int rank, ItemStack stack) throws java.io.IOException {
        var client = minecraft();
        if (!HologramIsoSite.owns(this) || source != ui.session.state()
            || !siteReady()
            || !observedFacingCurrent()
            || openingSlot < 0
            || openingSlot >= 9
            || client.getNetHandler() != openingConnection
            || stockNativePending()
            || preparedNativeKey != null
            || localController == null
            || usesPreparedReplacement()) return false;
        var tool = storedProjector();
        if (tool == null) return false;
        var cell = nativeDeclarationRow(source.cells.get(rank));
        if (cell == null || cell.anchor || HologramNativeDifference.removedFromTarget(cell)) return false;
        var settings = isoSiteSettings();
        if (settings == null) return false;
        ItemStack expected = stack;
        if (stack == null || ItemNekoHologramProjector.isProjector(stack)) {
            if (!HologramLocalControllerEdits.isNativeHatch(cell.targetStack)) return false;
            expected = localController.defaultCasingAt(
                new com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset(cell.dx, cell.dy, cell.dz));
            if (expected == null || HologramLocalControllerEdits.isNativeHatch(expected)) return false;
            HologramLocalControllerEdits.mergeNativeChoices(
                settings,
                java.util.Collections.singletonList(cell),
                true,
                localController::defaultCasingAt);
        } else {
            if (!HologramLocalControllerEdits.isNativeHatch(stack) || cell.candidateIndex(stack) < 0
                || !HologramLocalControllerEdits.canPinNativeTarget(cell, stack)
                || !localController.acceptsHatchChoice(rank, cell.dx, cell.dy, cell.dz, stack)) return false;
            int[] legal = localController.hatchPlacementFacings(cell.dx, cell.dy, cell.dz, stack);
            int facing = HologramHatchBatch.preservedFacing(cell);
            if (!HologramHatchBatch.compatible(legal, facing)) return false;
            var row = HologramLocalControllerEdits.hatchPlacementRow(cell, stack, facing, legal);
            HologramLocalControllerEdits.mergeNativeChoices(
                settings,
                java.util.Collections.singletonList(new HologramState.Cell(rank, row)),
                false);
        }
        if (sameControllerTargetInput(settings, nativeTargetSettings)) return false;
        if (nativeControllerState().action() != Operation.BUILD || heldPlan != null) return false;
        var live = HologramLocalControllerCapture.toolSettings(tool);
        if (revisePreparedPreset(source, settings, live))
            return sameControllerTargetInput(settings, nativeTargetSettings);
        // Some machines have no incremental preset. Prepare their native declaration beside the last verified view.
        var next = new HologramLocalControllerCapture(
            openingController,
            client.thePlayer.dimension,
            localControllerSide,
            tool,
            settings,
            source.session);
        heldPlan = new HologramIsoDeclaration.Plan(next);
        heldCapture = next;
        heldSettings = settings;
        heldSource = source;
        heldSample = ItemStack.copyItemStack(stack);
        heldExpected = expected.copy();
        heldCell = cell;
        return true;
    }

    private HologramIsoDeclaration.Plan heldPlan;
    private HologramLocalControllerCapture heldCapture;
    private HologramState heldSource;
    private HologramState.Cell heldCell;
    private ItemStack heldSample, heldExpected;
    private NBTTagCompound heldSettings;

    boolean heldPending() {
        return heldPlan != null;
    }

    private void releaseHeldPlan() {
        if (heldPlan != null) heldPlan.close();
        heldPlan = null;
        heldSource = null;
        heldCapture = null;
        heldSample = heldExpected = null;
        heldCell = null;
        heldSettings = null;
    }

    void advanceHeldPlan(boolean present) {
        if (heldPlan == null) return;
        var mc = minecraft();
        try {
            if (!present || mc.currentScreen != null
                || heldSource != ui.session.state()
                || !ItemStack.areItemStacksEqual(heldSample, mc.thePlayer.getHeldItem())
                || !siteReady()
                || !heldCapture.matches(mc.theWorld, mc.thePlayer.dimension)
                || stockNativePending()
                || !HologramIsoSite.owns(this)) throw HologramIsoDeclaration.invalidChoice();
            var tool = mc.thePlayer.inventory.getStackInSlot(openingSlot);
            if (!ItemNekoHologramProjector.isProjector(tool) || (openingToolId.isEmpty()
                ? tool != openingTool && !ItemStack.areItemStacksEqual(tool, openingToolSnapshot)
                : !openingToolId.equals(toolId(tool)))) throw HologramIsoDeclaration.invalidChoice();
            heldPlan.step();
            if (heldPlan.state == null) return;
            var result = heldPlan.at(heldCell.dx, heldCell.dy, heldCell.dz);
            if (result == null || !HologramLocalControllerEdits.matchesCandidate(result.targetStack, heldExpected))
                throw HologramIsoDeclaration.invalidChoice();
            var next = carryLocalControllerPreferences(heldPlan.state, heldSource);
            var settings = heldSettings;
            var capture = heldCapture;
            int facing = observedFacing;
            heldPlan = null; // Transfer the verified capture to the screen.
            releaseHeldPlan();
            retireLocalController();
            observedFacing = facing;
            nativeObservationNeeded = false;
            localController = capture;
            localControllerToolSettings = HologramLocalControllerCapture.toolSettings(tool);
            localControllerTarget = localControllerBaseline = next;
            pendingNativeTargetSettings = settings;
            nativeControllerState().targetChanged();
            publishLocalController(next, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
            advanceLocalControllerConfiguration();
        } catch (java.io.IOException | RuntimeException | LinkageError rejected) {
            releaseHeldPlan();
            HologramClient.selectionNotice(HologramIsoSite.tr("recheck", "候选或现场已变化，请重新选择。"));
        }
    }

    boolean applyIsoSiteDraft(NBTTagCompound draft) {
        var site = HologramIsoSite.get();
        if (site == null || site.screen != this
            || minecraft().currentScreen != null && !HologramFieldScreen.open()
            || !site.editable()
            || stockNativePending()
            || draft == null
            || !HologramLocalControllerCapture.validSettings(draft)) return false;
        refreshLocalController(draft, false, true);
        return true;
    }

    ItemStack paletteDefaultCasing(com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset offset) {
        return localController == null || localControllerTarget == null ? null
            : localController.defaultCasingAt(offset);
    }

    NBTTagCompound isoSiteSettings() {
        return nativeTargetSettings == null ? null : (NBTTagCompound) nativeTargetSettings.copy();
    }

    private void refreshLocalController(NBTTagCompound request, boolean reapplyPreset, boolean siteEdit) {
        if (!localControllerStandard() || !(controllerContextCurrent() || siteEdit && detachedDraft())) return;
        if (request == null) {
            cancelNativeObservation();
            nativeObservationNeeded = true;
            nativeControllerState().targetChanged();
            nativeControllerState().invalidateObservation();
            publishObservedStatus();
            return;
        }
        if (!(siteEdit ? HologramIsoSite.reader() == this : localConfigurationCurrent(ui)) || stockNativePending())
            return;
        localControllerEditFailure = "";
        if (!nativeTargetInitialized || !nativeControllerState().hasVerifiedStage()
            || nativeObservationRequest != null
            || nativeControllerState().formedReadOnly()
            || nativeControllerState().action() == Operation.DEMOLISH
            || nativeControllerState().action() == Operation.REPLACE && localControllerBaseline == null) {
            updateState(
                ui.session.state()
                    .withMetadata(localControllerPreferences(request)));
            return;
        }
        if (nativeControllerState().action() == Operation.REPLACE) {
            if (!HologramLocalControllerCapture.validSettings(request)) {
                ui.session.notice = projectorOr("native.ui.invalid_parameters_configuration_unchanged", "参数无效，配置未修改");
                return;
            }
            if ((preparedNativeKey != null || nativePreparationRequest != null || !replacementRequested(request))
                && nativeTargetSettings != null
                && sameControllerTargetInput(request, nativeTargetSettings)
                && request.getBoolean("mainExplicit") == nativeTargetSettings.getBoolean("mainExplicit")) {
                updateState(
                    ui.session.state()
                        .withMetadata(localControllerPreferences(request)));
                return;
            }
            cancelNativeObservation();
            localControllerPreparation = null;
            preparedTargetSnapshot = false;
            replacementPreview = null;
            retireReplacementDeclaration();
            ui.review.closeLocalMaterials();
            nativeTargetSettings = (NBTTagCompound) request.copy();
            localControllerInteractionCell = null;
            nativeControllerState().targetChanged();
            boolean requested = replacementRequested(request);
            if (!requested) nativeControllerState().targetReady();
            var next = mergeNativeTargetMetadata(localControllerPreferences(request));
            next.setInteger("nativeReplacementCount", 0);
            localControllerTarget = localControllerBaseline.withMetadata(next);
            if (ui.session.state().data.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL))
                ui.preview.clearSelection();
            updateState(localControllerTarget);
            if (requested) prepareStructureTarget(request, false);
            return;
        }
        Minecraft client = minecraft();
        HologramState previous = ui.session.state();
        ItemStack tool = siteEdit && detachedDraft() ? storedProjector() : client.thePlayer.getHeldItem();
        NBTTagCompound live = HologramLocalControllerCapture.toolSettings(tool);
        NBTTagCompound settings = (NBTTagCompound) request.copy();
        settings.setBoolean(
            "mainExplicit",
            previous.data.getBoolean("mainExplicit")
                || settings.getInteger("main") != previous.data.getInteger("main"));
        if (!HologramLocalControllerCapture.validSettings(settings)) {
            ui.session.notice = projectorOr("native.ui.invalid_parameters_configuration_unchanged", "参数无效，配置未修改");
            return;
        }
        if (!reapplyPreset && localControllerTarget == null
            && !previous.data.getBoolean("localStructureUnavailable")
            && sameControllerTargetInput(settings, pendingNativeTargetSettings)) {
            updateState(previous.withMetadata(localControllerPreferences(settings)));
            return;
        }
        boolean geometryChanged = reapplyPreset || requiresControllerCapture(
            previous,
            settings,
            nativeTargetSettings,
            nativeControllerState().metadata()
                .getBoolean("nativeTargetReady"));
        if (geometryChanged) ui.preview.view(0);
        if (!geometryChanged && nativeControllerState().metadata()
            .getBoolean("nativeTargetReady")) {
            nativeTargetSettings = (NBTTagCompound) settings.copy();
            updateState(
                previous.withMetadata(localController == null ? settings : localControllerPreferences(settings)));
            if (localController == null || localControllerTarget != null) localControllerToolSettings = live;
            else pendingControllerToolSettings = live;
            return;
        }
        if (revisePreparedPreset(previous, settings, live)) return;
        HologramState fallback = previous;
        if (!previous.data.getBoolean("nativeTargetReady") && localControllerPrevious != null
            && (localControllerPrevious.data.getBoolean("nativeTargetReady") || localControllerTarget == null))
            fallback = localControllerPrevious;
        int facing = observedFacing;
        nativeControllerState().targetChanged();
        retireLocalController();
        observedFacing = facing;
        nativeObservationNeeded = false;
        if (carriedControllerStack != null) {
            try {
                localController = com.miaokatze.gtmb.hologram.HologramCarriedController.openLocal(
                    carriedControllerStack,
                    tool,
                    settings,
                    com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing
                        .of(net.minecraftforge.common.util.ForgeDirection.NORTH));
                HologramControllerPicker.rememberCarried(carriedControllerStack, settings);
            } catch (java.io.IOException | RuntimeException | LinkageError failure) {
                localControllerEditFailure = localControllerFailureMessage(failure);
                ui.session.notice = localControllerEditFailure;
                return;
            }
        } else {
            localController = new HologramLocalControllerCapture(
                openingController,
                client.thePlayer.dimension,
                localControllerSide,
                tool,
                settings,
                previous.session);
        }
        pendingControllerToolSettings = live;
        localControllerPrevious = fallback;
        pendingNativeTargetSettings = (NBTTagCompound) settings.copy();
        rememberControllerOptions = true;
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
    }

    private boolean revisePreparedPreset(HologramState previous, NBTTagCompound settings, NBTTagCompound live) {
        if (localController == null || !sameLocalControllerTarget(previous)
            || remoteTargetInstalled
            || !localController.canReviseNativePreset()
            || nativeTargetSettings == null
            || !nativeControllerState().metadata()
                .getBoolean("nativeTargetReady")
            || stockNativePending()) return false;
        for (String key : new String[] { "main", "channels", "noHatches", HologramStockNativeWire.REPLACEMENT_CHOICES })
            if (!java.util.Objects.equals(settings.getTag(key), nativeTargetSettings.getTag(key))) return false;
        NBTTagCompound patch;
        try {
            patch = localController.reviseNativePreset(settings);
        } catch (java.io.IOException | RuntimeException | LinkageError failure) {
            updateState(previous);
            localControllerEditFailure = localControllerFailureMessage(failure);
            ui.session.notice = localControllerEditFailure;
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
        localControllerPrevious = previous;
        localControllerTarget = localControllerBaseline = target;
        localControllerToolSettings = live;
        localControllerInteractionCell = null;
        pendingNativeTargetSettings = (NBTTagCompound) settings.copy();
        rememberControllerOptions = true;
        publishLocalController(target, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
        if (localControllerTarget != target) return true;
        if (HologramIsoSite.owns(this))
            HologramRenderer.replaceDraft(previous, ui.session.state(), HologramRegionCache.affected(target));
        int view = ui.preview.view();
        HologramRenderer.editor()
            .reopenPreviewPatch(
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
            "nativeHatchChoices", HologramStockNativeWire.REPLACEMENT_CHOICES })
            if (!java.util.Objects.equals(a.getTag(key), b.getTag(key))) return false;
        return true;
    }

    static boolean sameControllerTargetInput(NBTTagCompound settings, NBTTagCompound pending) {
        return pending != null && settings.getInteger("main") == pending.getInteger("main")
            && settings.getBoolean("noHatches") == pending.getBoolean("noHatches")
            && settings.getCompoundTag("channels")
                .equals(pending.getCompoundTag("channels"))
            && sameNativeTargetOptions(settings, pending);
    }

    private NBTTagCompound mergeNativeTargetMetadata(NBTTagCompound source) {
        NBTTagCompound result = (NBTTagCompound) source.copy();
        if (carriedControllerStack != null) result.setBoolean("carriedController", true);
        if (nativeTargetSettings != null)
            for (String key : NATIVE_TARGET_FIELDS) if (nativeTargetSettings.hasKey(key)) result.setTag(
                key,
                nativeTargetSettings.getTag(key)
                    .copy());
        if (formedSourceSettings != null && nativeTargetSettings != null) {
            var actual = (NBTTagCompound) formedSourceSettings.getCompoundTag("channels")
                .copy();
            if (formedSourceSettings.getBoolean("mainExplicit"))
                actual.setInteger("main", formedSourceSettings.getInteger("main"));
            result.setTag("siteChannels", actual);
            var declared = localControllerBaseline == null ? localControllerCapabilities
                : localControllerBaseline.data.getTagList("capabilities", 10);
            if (declared != null)
                result.setTag("capabilities", replacementCapabilities(declared, actual, nativeTargetSettings));
        }
        var state = nativeControllerState().metadata();
        for (Object key : state.func_150296_c()) result.setTag((String) key, state.getTag((String) key));
        return result;
    }

    static NBTTagList replacementCapabilities(NBTTagList declared, NBTTagCompound actual, NBTTagCompound draft) {
        var caps = (NBTTagList) declared.copy();
        var channels = draft.getCompoundTag("channels");
        for (int i = 0; i < caps.tagCount(); i++) {
            var cap = caps.getCompoundTagAt(i);
            String id = cap.getString("id");
            if ("main".equals(id)) {
                cap.setInteger("current", draft.getInteger("main"));
                cap.setBoolean("explicit", draft.getBoolean("mainExplicit"));
                var options = cap.getTagList("options", 10);
                var withInheritance = new NBTTagList();
                withInheritance.appendTag(new NBTTagCompound());
                for (int n = 0; n < options.tagCount(); n++) withInheritance.appendTag(options.getCompoundTagAt(n));
                cap.setTag("options", withInheritance);
            } else {
                if (channels.hasKey(id, 3)) cap.setInteger("current", channels.getInteger(id));
                cap.setBoolean(
                    "explicit",
                    channels.hasKey(id, 3) && !java.util.Objects.equals(channels.getTag(id), actual.getTag(id)));
            }
        }
        return caps;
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

    boolean siteToolCurrent() {
        return openingController != null && carriedControllerStack == null && controllerContextCurrent();
    }

    boolean siteReady() {
        return localControllerTarget != null && nativeControllerState().hasVerifiedStage()
            && nativeObservationRequest == null
            && nativePreparationRequest == null
            && ui.session.state().data.getBoolean("nativeTargetReady")
            && observedFacingCurrent();
    }

    void retireIsoSitePreview() {
        releaseHeldPlan();
        var shown = localControllerTarget;
        retireLocalController();
        localControllerBaseline = null;
        if (shown != null) HologramRenderer.releaseWorldFor(shown);
    }

    void advanceIsoSitePreview() {
        if (HologramIsoSite.reader() == this) advanceLocalController(true);
    }

    void advanceLocalController() {
        advanceLocalController(false);
    }

    private void advanceLocalController(boolean siteRead) {
        if (!siteRead) HologramClientStockNative.OWNER
            .tick(this, HologramClientStockNative.context(minecraft()), System.nanoTime());
        if (!localControllerStandard()
            || (siteRead ? HologramIsoSite.reader() != this : minecraft().currentScreen != this)) return;
        if (HologramClientStockNative.OWNER.pending(this)
            && HologramAssemblyAnimation.previewInFlight(ui.session.state())) {
            minecraft().displayGuiScreen(null);
            return;
        }
        if (!(siteRead ? siteToolCurrent() || detachedDraft() : localMaterialOwnerCurrent(ui))
            || !observedFacingCurrent()) {
            if (nativeObservationRequest != null || nativeTargetInitialized) failNativeObservation(
                projectorOr("native.ui.the_controller_or_held_projector_changed_reopen", "控制器或手持投影仪已变化，请重新打开结构。"));
            return;
        }
        if (nativeControllerState().action() == Operation.DEMOLISH) return;
        if (!nativeObservationNeeded && nativeObservationRequest == null
            && nativeControllerState().stage() != Stage.FORMED
            && HologramControllerFormation.formed(openingController)) nativeObservationNeeded = true;
        requestNativeObservation();
        if (!nativeTargetInitialized || !nativeControllerState().hasVerifiedStage() || nativeObservationRequest != null)
            return;
        if (localController == null) return;
        boolean retire = false;
        try {
            Minecraft client = minecraft();
            if (!(controllerContextCurrent() || siteRead && detachedDraft()) || !(localControllerTarget == null
                ? localController.matches(client.theWorld, client.thePlayer.dimension)
                : localController.controllerContextMatches(client.theWorld, client.thePlayer.dimension)))
                throw new java.io.IOException("LOCAL_CONTROLLER_CHANGED");
            long deadline = System.nanoTime() + LOCAL_CONTROLLER_FRAME_NANOS;
            if (replacementPreview != null) {
                HologramState full = replacementPreview.step(deadline);
                if (full != null) {
                    replacementPreview = null;
                    localControllerTarget = full;
                    nativeControllerState().targetReady();
                    updateState(
                        full.withMetadata(
                            mergeNativeTargetMetadata(localControllerPreferences(ui.session.state().data))));
                }
                return;
            }
            if (preparedTargetSnapshot) {
                var preparation = localControllerPreparation;
                long remaining = Math.max(1, deadline - System.nanoTime());
                if (preparation.isDetached() || preparation.canDetachSiteIndex(LOCAL_CONTROLLER_FRAME_ROWS)
                    && queuePreparedIndex(client, preparation, remaining)) return;
                if (!preparation.step(LOCAL_CONTROLLER_FRAME_ROWS, remaining)) return;
                installPreparedProjection(preparation.result());
                return;
            }
            if (localControllerTarget == null) {
                if (nativePreparationRequest != null || nativeObservationRequest != null) return;
                advanceLocalControllerTarget(deadline);
                if (System.nanoTime() < deadline) advanceLocalControllerConfiguration();
                return;
            }
            if (!nativeControllerState().formedReadOnly() && System.nanoTime() < deadline) try {
                if (remoteTargetInstalled && !nativeDeclarationReady
                    && (ui.preview.selected >= 0 || ui.hatchPlacement.active()
                        || ui.config.showCustomHatchPresetWindow()
                            && hasExplicitNativeHatches(ui.session.state().data))) {
                    if (nativeDeclarationFailed) return;
                    if (localController
                        .stepTarget(LOCAL_CONTROLLER_FRAME_ROWS, Math.max(1, deadline - System.nanoTime())) == null)
                        return;
                    nativeDeclarationReady = true;
                    ui.hatchPlacement.refreshCompatibility();
                }
                if (usesPreparedReplacement() && !advanceReplacementDeclaration(deadline)) return;
                prepareSelectedControllerRow();
            } catch (java.io.IOException | RuntimeException | LinkageError unavailable) {
                if (remoteTargetInstalled && !nativeDeclarationReady) nativeDeclarationFailed = true;
                if (usesPreparedReplacement()) {
                    retireReplacementDeclaration();
                    replacementDeclarationFailed = true;
                }
                int index = ui.preview.selected;
                if (index >= 0 && index < ui.session.state().cells.size())
                    localControllerInteractionCell = ui.session.state().cells.get(index);
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                    .debug("Local native declaration options unavailable", unavailable);
            }
        } catch (java.io.IOException | RuntimeException | LinkageError failure) {
            if (nativeControllerState().action() == Operation.REPLACE
                && (replacementPreview != null || preparedTargetSnapshot)
                && controllerContextCurrent()) {
                failReplacementPreview();
                return;
            }
            if (controllerOptionsFallback != null && controllerContextCurrent()) {
                var defaults = controllerOptionsFallback;
                controllerOptionsFallback = null;
                localControllerPreparation = null;
                startInitialNativeTarget(defaults);
                updateState(new HologramState(withNativeControllerState(localController.opening())));
                return;
            }
            if (recoverNativeBuildEdit(localControllerFailureMessage(failure))) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Reverted failed native build edit", failure);
                return;
            }
            retire = true;
            failLocalController(failure);
        } finally {
            if (retire) {
                retireLocalController();
                nativeObservationNeeded = nativeTargetInitialized = false;
            }
        }
    }

    private boolean queuePreparedIndex(Minecraft client, HologramState.Preparation preparation, long nanos) {
        return HologramClientPreparation.queueIndex(
            client,
            preparation,
            nanos,
            () -> localControllerPreparation == preparation,
            (state, failure) -> completePreparedIndex(preparation, state, failure));
    }

    private void completePreparedIndex(HologramState.Preparation preparation, HologramState site, Throwable failure) {
        if (localControllerPreparation != preparation) return;
        if (!controllerContextCurrent() || !observedFacingCurrent()) {
            retireLocalController();
            return;
        }
        if (failure == null) try {
            installPreparedProjection(site);
            return;
        } catch (RuntimeException | LinkageError unavailable) {
            failure = unavailable;
        }
        if (nativeControllerState().action() == Operation.REPLACE && localControllerBaseline != null) {
            failReplacementPreview();
            return;
        }
        if (recoverNativeBuildEdit(localControllerFailureMessage(failure))) return;
        try {
            failLocalController(failure);
        } finally {
            retireLocalController();
        }
    }

    private void installPreparedProjection(HologramState target) {
        if (target.data.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL)) {
            if (!HologramReplacementPreview.completeDifference(target))
                throw new IllegalArgumentException("Incomplete replacement snapshot");
            localControllerPreparation = null;
            preparedTargetSnapshot = false;
            retireReplacementDeclaration();
            localControllerInteractionCell = null;
            ui.preview.clearSelection();
            ui.preview.view(0);
            var metadata = new NBTTagCompound();
            metadata.setInteger("nativeReplacementCount", HologramNativeDifference.changed(target.data));
            localControllerTarget = target.withMetadata(metadata);
            nativeControllerState().targetReady();
            updateState(
                localControllerTarget
                    .withMetadata(mergeNativeTargetMetadata(localControllerPreferences(ui.session.state().data))));
            return;
        }
        if (nativeControllerState().action() == Operation.REPLACE) {
            replacementPreview = new HologramReplacementPreview(localControllerBaseline, target);
            preparedTargetSnapshot = false;
            localControllerPreparation = null;
            return;
        }
        localControllerTarget = carryLocalControllerPreferences(target, ui.session.state());
        localControllerBaseline = localControllerTarget;
        remoteTargetInstalled = true;
        localControllerPreparation = null;
        preparedTargetSnapshot = false;
        publishLocalController(localControllerTarget, HologramRuntimeMetrics.LoadStage.CLIENT_CONTROLLER_TARGET);
    }

    private void failReplacementPreview() {
        cancelNativeObservation();
        replacementPreview = null;
        preparedTargetSnapshot = false;
        localControllerPreparation = null;
        String message = projectorOr("native.replace.retry", "未能核对替换目标，请重新选择部件或档位。");
        nativeControllerState().targetFailed(message);
        updateState(
            ui.session.state()
                .withMetadata(nativeControllerState().metadata()));
        ui.session.notice = message;
    }

    private static String localControllerFailureMessage(Throwable failure) {
        String message = failure.getMessage();
        return message != null && !message.isEmpty() ? HologramNativeUiText.reason(message)
            : HologramClient.text(
                "controllerLocalUnavailable",
                projectorOr("native.ui.this_controller_has_no_available_local_native", "此控制器没有可用的本地标准结构"));
    }

    private boolean recoverNativeBuildEdit(String reason) {
        if (nativeControllerState().action() != Operation.BUILD || !nativeControllerState().canPrepareBuild()
            || !observedFacingCurrent()
            || !controllerContextCurrent()) return false;
        var previous = localControllerPrevious;
        var rejected = pendingNativeTargetSettings != null ? pendingNativeTargetSettings : nativeTargetSettings;
        var accepted = recoverableNativeBuildSettings(previous, rejected);
        if (accepted == null) return false;
        String message = reason.isEmpty() ? projectorOr("native.selection.change_failed", "换材失败，请重新选择。")
            : HologramNativeUiText.reason(reason);
        nativeControllerState().targetFailed(message);
        updateState(
            previous.withMetadata(localControllerPreferences(ui.session.state().data))
                .withMetadata(nativeControllerState().metadata()));
        refreshLocalController(accepted);
        localControllerEditFailure = message;
        ui.session.notice = message;
        return true;
    }

    static NBTTagCompound recoverableNativeBuildSettings(HologramState previous, NBTTagCompound rejected) {
        if (previous == null || rejected == null
            || !previous.data.getBoolean("nativeTargetReady")
            || previous.cells.isEmpty()) return null;
        var accepted = targetSettings(previous);
        return sameControllerTargetInput(accepted, rejected) ? null : accepted;
    }

    private void failLocalController(Throwable failure) {
        com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Local controller standard structure unavailable", failure);
        String status = localControllerFailureMessage(failure);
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
            ui.session.notice = status;
        } else {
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
                .setString("status", nativeControllerState().statusCaption());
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
            if (localControllerCapabilities != null)
                localControllerTarget = localControllerTarget.withMetadata(localControllerCapabilityMetadata());
            localControllerBaseline = localControllerTarget;
            if (formedOpening != null && localController.sealedNativeDisplay()
                && localControllerTarget.compactViewport != null
                && localControllerTarget.cells.size() > LOCAL_CONTROLLER_FRAME_ROWS
                && localControllerTarget.data.getString("presetReason")
                    .isEmpty()
                && HologramFormedPresentation.eligible(observedFormation)
                && openedPresentationResources == HologramPreviewAssets.resourceGeneration()) {
                var site = stockNativeSite();
                if (site != null && site.current(minecraft().theWorld)) HologramRenderer.editor()
                    .rememberFormed(
                        new HologramFormedPresentation(
                            site,
                            openedConnection,
                            openedPlayer,
                            observedFormation,
                            formedOpening,
                            localControllerTarget));
            }
            formedOpening = null;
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

    private void prepareSelectedControllerRow() throws java.io.IOException {
        HologramState state = ui.session.state();
        if (!sameLocalControllerTarget(state)) return;
        int selected = ui.preview.selected;
        if (localControllerInteractionCell != null && localControllerInteractionCell.index == selected) return;
        localControllerInteractionCell = selected >= 0 && selected < state.cells.size()
            ? nativeDeclarationRow(state.cells.get(selected))
            : null;
    }

    String replacementCandidateStatus() {
        String issue = nativeCandidateIssue();
        return issue.isEmpty() ? projectorOr("native.replace.candidates_preparing", "正在读取所选目标的部件候选。") : issue;
    }

    String nativeCandidateIssue() {
        if (!localControllerEditFailure.isEmpty()) return localControllerEditFailure;
        if (nativeDeclarationFailed || replacementDeclarationFailed)
            return projectorOr("native.replace.candidates_unavailable", "无法读取这版目标的部件候选。");
        var state = ui.session.state().data;
        if (localController == null && !state.getBoolean("capturePending"))
            return HologramNativeUiText.reason(state.getString("nativeTargetReason"));
        return "";
    }

    private boolean usesPreparedReplacement() {
        return localControllerTarget != null
            && localControllerTarget.data.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL);
    }

    private boolean advanceReplacementDeclaration(long deadline) throws java.io.IOException {
        if (replacementDeclarationReady) return true;
        int selected = ui.preview.selected;
        var current = ui.session.state();
        if (replacementDeclarationFailed || selected < 0 || selected >= current.cells.size()) return false;
        var cell = current.cells.get(selected);
        if (cell.anchor || HologramNativeDifference.removedFromTarget(cell)) return false;
        if (replacementDeclaration == null) replacementDeclaration = new HologramLocalControllerCapture(
            openingController,
            minecraft().thePlayer.dimension,
            localControllerSide,
            minecraft().thePlayer.getHeldItem(),
            targetSettings(localControllerTarget),
            current.session);
        replacementDeclarationReady = replacementDeclaration
            .advancePreparedDeclaration(Math.max(1, deadline - System.nanoTime()));
        return replacementDeclarationReady;
    }

    boolean nativeCandidatesReady() {
        return nativeControllerState().hasVerifiedStage() && !nativeControllerState().formedReadOnly()
            && localControllerTarget != null
            && localController != null
            && (!remoteTargetInstalled || nativeDeclarationReady && !nativeDeclarationFailed)
            && (!usesPreparedReplacement() || replacementDeclarationReady);
    }

    boolean acceptsHatchPlacement(HologramState.Cell cell, ItemStack model) throws java.io.IOException {
        if (!nativeCandidatesReady() || !localMaterialOwnerCurrent(ui))
            throw new java.io.IOException(projectorOr("native.replace.candidates_preparing", "正在读取所选目标的部件候选。"));
        return localController.acceptsHatchChoice(cell.index, cell.dx, cell.dy, cell.dz, model);
    }

    java.util.Set<com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset> hatchPlacementCandidates(
        ItemStack model) {
        return nativeCandidatesReady() ? localController.hatchPlacementCandidates(model)
            : java.util.Collections.emptySet();
    }

    int[] hatchPlacementFacings(HologramState.Cell cell, ItemStack model) throws java.io.IOException {
        return nativeCandidatesReady() && localMaterialOwnerCurrent(ui)
            ? localController.hatchPlacementFacings(cell.dx, cell.dy, cell.dz, model)
            : new int[0];
    }

    int[] siteFacings(HologramState.Cell cell, ItemStack model) throws java.io.IOException {
        if (HologramIsoSite.reader() != this || !nativeCandidatesReady() || cell == null || model == null)
            return new int[0];
        if (usesPreparedReplacement()) {
            var offers = replacementDeclaration.selectedPreparedOffers(cell.dx, cell.dy, cell.dz, model);
            return offers == null ? new int[0] : offers.hatchFacings();
        }
        return localController.acceptsHatchChoice(cell.index, cell.dx, cell.dy, cell.dz, model)
            ? localController.hatchPlacementFacings(cell.dx, cell.dy, cell.dz, model)
            : new int[0];
    }

    int nativeSampleDefaultFacing(HologramState.Cell cell, ItemStack model) throws java.io.IOException {
        var declaration = usesPreparedReplacement() ? replacementDeclaration : localController;
        return declaration == null ? -1 : declaration.defaultHatchFacing(cell.dx, cell.dy, cell.dz, model);
    }

    int[] candidateFacings(HologramState.Cell cell, ItemStack model) throws java.io.IOException {
        if (!nativeCandidatesReady() || !localMaterialOwnerCurrent(ui)) return new int[0];
        if (!usesPreparedReplacement()) return hatchPlacementFacings(cell, model);
        var offers = replacementDeclaration.selectedPreparedOffers(cell.dx, cell.dy, cell.dz, model);
        return offers == null ? new int[0] : offers.hatchFacings();
    }

    HologramState.Cell nativeDeclarationRow(HologramState.Cell cell) throws java.io.IOException {
        if (nativeControllerState().formedReadOnly() || localController == null
            || localControllerTarget == null
            || cell.anchor
            || HologramNativeDifference.removedFromTarget(cell)
            || !cell.candidates.isEmpty()) return cell;
        var offers = usesPreparedReplacement()
            ? replacementDeclarationReady
                ? replacementDeclaration.selectedPreparedOffers(cell.dx, cell.dy, cell.dz, cell.targetStack)
                : null
            : localController.selectedOffersByOffset(cell.index, cell.dx, cell.dy, cell.dz);
        if (offers == null) return cell;
        // Geometry carries the replayed facing; the sparse choice keeps the explicit override for Restore Facing.
        var settings = pendingNativeTargetSettings != null ? pendingNativeTargetSettings : nativeTargetSettings;
        NBTTagCompound row = HologramLocalControllerEdits
            .nativeFacingRow(cell, settings == null ? new NBTTagList() : settings.getTagList("nativeHatchChoices", 10));
        return new HologramState.Cell(new HologramState.Cell(cell.index, row), offers);
    }

    private void publishLocalController(HologramState state, HologramRuntimeMetrics.LoadStage stage) {
        long install = HologramRuntimeMetrics.start();
        try {
            boolean prepareFailed = false;
            if (pendingNativeTargetSettings != null) {
                nativeTargetSettings = pendingNativeTargetSettings;
            }
            if (prepareFailed && recoverNativeBuildEdit(
                nativeControllerState().metadata()
                    .getString("nativeTargetReason")))
                return;
            if (!prepareFailed && nativePreparationRequest == null) {
                nativeControllerState().targetReady();
                localControllerPrevious = null;
                rememberAcceptedControllerOptions();
            }
            pendingNativeTargetSettings = null;
            controllerOptionsFallback = null;
            NBTTagCompound publishedMeta = withNativeControllerState(mergeNativeTargetMetadata(state.data));
            publishedMeta.setString("status", nativeControllerState().statusCaption());
            state = state.withMetadata(publishedMeta);
            ui.preview.view(0);
            updateState(state);
            String selection = state.data.getString("presetReason");
            if (selection.startsWith(com.miaokatze.gtmb.hologram.HologramHatchPreferences.RESULT_PREFIX))
                ui.session.notice = HologramUiText.reason(selection);
            HologramRuntimeMetrics.loadStage(stage, state.data, -1, state.cells.size());
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.LOCAL_CONTROLLER_INSTALL, install);
        }
    }

    private void rememberAcceptedControllerOptions() {
        if (!rememberControllerOptions) return;
        rememberControllerOptions = false;
        if (carriedControllerStack != null) {
            HologramControllerPicker.rememberCarried(carriedControllerStack, nativeTargetSettings);
            return;
        }
        controllerPreferenceScope.remember(stockNativeSite(), nativeTargetSettings);
    }

    private void retireLocalController() {
        retireDemolitionPreview();
        cancelNativeObservation();
        nativeObservationNeeded = HologramControllerFormation.formed(openingController);
        if (localController != null) localController.close();
        retireReplacementDeclaration();
        discardLocalControllerViewport();
        localController = null;
        localControllerPreparation = null;
        remoteTargetInstalled = false;
        preparedTargetSnapshot = false;
        replacementPreview = null;
        formedSourceSettings = formedOpening = null;
        reusedFormedDisplay = false;
        observedFormation = null;
        observedFacing = -1;
        nativeDeclarationReady = false;
        nativeDeclarationFailed = false;
        localControllerEditFailure = "";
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

    private void cancelNativeObservation() {
        var pending = nativeObservationRequest;
        nativeObservationRequest = null;
        nativeObservationSite = null;
        if (minecraft().getNetHandler() == openingConnection) {
            if (pending != null) HologramNetwork.sendStockNativeControl(pending.key(), Command.STOP);
            if (nativePreparationRequest != null && preparedNativeKey == null)
                HologramNetwork.sendStockNativeControl(nativePreparationRequest.key(), Command.STOP);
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
        if (carriedControllerStack != null) {
            if (client.thePlayer == null || client.theWorld == null
                || client.getNetHandler() != openingConnection
                || client.theWorld != openedWorld
                || client.thePlayer.dimension != openedDimension
                || client.thePlayer.inventory.currentItem != openingSlot) return false;
        } else if (openingController == null || client.thePlayer == null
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

    static String toolId(ItemStack stack) {
        return stack == null || !stack.hasTagCompound() ? ""
            : stack.getTagCompound()
                .getString("gtitHologramToolId");
    }

    void controllerOpened(boolean ready) {
        controllerRequest = 0;
        if (localControllerStandard()) {
            if (!ready) return;
            retireLocalController();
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
        controllerPreferenceScope = HologramControllerPreferences.Scope.WORKBENCH;
        isoSiteBound = false;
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
        if (isoServerMaterialOnly) {
            panel().invisible();
            ui.shell.attachWorldReviewDialogs(panel());
            return true;
        }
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
        return !isoServerMaterialOnly && ui.router.doesGuiPauseGame();
    }

    protected void onMuiClose() {
        try {
            if (detached) {
                ui.tutorial.closeWithoutProgress();
                endTutorialFields();
            } else
                if (controllerRequest == 0 && !isoServerMaterialOnly && !localWorkspaceView()) ui.router.onGuiClosed();
                else org.lwjgl.input.Keyboard.enableRepeatEvents(false);
        } finally {
            if (!detached && !isoSiteBound
                && controllerRequest == 0
                && openingController != null
                && localControllerStandard()
                && controllerContextCurrent()) {
                var stockContext = HologramClientStockNative.context(minecraft());
                var request = HologramClientStockNative.OWNER.requestFor(this, stockContext);
                // Only a submitted operation may carry this panel's preview into the world.
                if (request != null) HologramLocalControllerGhost.retain(
                    minecraft(),
                    openingController,
                    openingToolId,
                    ui.session.state(),
                    worldProjectionFormationRevision,
                    request);
            }
            HologramClientStockNative.OWNER.close(this, HologramClientStockNative.context(minecraft()));
            retireLocalController();
            localControllerBaseline = null;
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
                        && openedPresentationResources == HologramPreviewAssets.resourceGeneration());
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
        ui.session.notice = failure.getMessage() == null
            ? projectorOr("native.ui.the_ui_action_failed_please_retry", "界面操作失败，请重试")
            : failure.getMessage();
    }

    @Override
    public void onGuiClosed() {
        if (isoServerMaterialOnly) return;
        if (nativeObservationRequest == null && HologramControllerFormation.formed(openingController))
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
        if (ui.ae.aePreviewTransition) ui.ae.aePreviewTransition = false;
    }

    static void rememberBlueprintPlacement(HologramState snapshot) {
        HologramUiMemory.rememberBlueprintPlacement(snapshot);
    }

    boolean retainsPlacementReview(HologramState next) {
        return ui.review.retainsPlacementReview(next);
    }

    public void updateScreen() {
        if (isoServerMaterialOnly) {
            try (FieldGraph ignored = fieldGraph(ui)) {
                ui.review.tickMaterialDialog();
                if (ui.nbt.nbtDrawer()) ui.nbt.tickField();
                if (ui.bindings.networkDrawer) ui.bindings.tickField();
                ui.shell.tickWorldReviewDialogs();
            }
            return;
        }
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
            if (demolitionDialog != null && demolitionDialog.isPanelOpen()
                && (!nativeControllerState().selectionBlocker(Operation.DEMOLISH)
                    .isEmpty() || !localMaterialOwnerCurrent(ui)))
                demolitionDialog.closePanel();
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
        if (detached || isoServerMaterialOnly) return;
        ui.router.mouseClicked(x, y, button);
    }

    public void mouseClickMove(int x, int y, int button, long elapsed) {
        if (detached || isoServerMaterialOnly) return;
        ui.router.mouseClickMove(x, y, button, elapsed);
    }

    public void mouseMovedOrUp(int x, int y, int button) {
        if (detached || isoServerMaterialOnly) return;
        ui.router.mouseMovedOrUp(x, y, button);
    }

    public void handleMouseInput() {
        if (detached && !ui.tutorial.active()) return;
        super.handleMouseInput();
        // Native panels and the bounded scene widget own wheel routing.
    }

    public void keyTyped(char c, int key) {
        if (detached || isoServerMaterialOnly || controllerRequest > 0 && muiKeyBefore(c, key)) return;
        ui.router.keyTyped(c, key);
    }

    @Override
    protected void activateNative(int id) {
        if (isoServerMaterialOnly) return;
        if (detached) {
            ui.tutorial.activate(id);
            return;
        }
        if (ui.tutorial.activate(id)) return;
        ui.shortcuts.activity();
        ui.memory.initialEditHint = ui.memory.savedEditHint = false;
        ui.memory.rememberGuidance();
        try (FieldGraph ignored = fieldGraph(ui)) {
            ui.router.activate(id);
        }
    }

    @Override
    protected void sceneScroll() {
        if (!isoServerMaterialOnly) ui.router.handleMouseInput();
    }

    @Override
    protected String nativeTooltip(int id, boolean enabled) {
        if (id == HologramEditorControlIds.GUIDE) return projectorOr(
            "native.ui.collapse_expand_smart_guidance_this_preference_is",
            "收纳 / 展开智能指引；此偏好会保留到下次打开。");
        if (id == HologramEditorControlIds.GUIDE + 1)
            return projectorOr("native.ui.full_operation_guide_and_eight_independent_tutorials", "操作说明与分步教程。");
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
        if (isoServerMaterialOnly) {
            if (back) {
                deferRootBack(escape, () -> { if (!ui.shell.consumeBackLayer()) leaveIsoServerMaterials(); });
                return true;
            }
            return ui.review.materialDialogOpen();
        }
        if (escape && ui.tray.armed()) {
            ui.tray.cancel();
            return true;
        }
        if (back && HologramControllerPicker.back(this)) return true;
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
        if (!detached && !isoServerMaterialOnly) ui.shortcuts.activity();
    }

    @Override
    protected boolean muiKey(char character, int key) {
        if (detached || isoServerMaterialOnly || ui.tutorial.blockInput()) return true;
        if (ui.shell.hasModalPanel()) return false;
        ui.router.keyTyped(character, key);
        return true;
    }

    int[] smokeControlPoint(int id) {
        return ui.diagnostics.smokeControlPoint(id);
    }

    NBTTagCompound smokeDemolitionPreview() {
        var result = demolitionPreview == null ? new NBTTagCompound() : (NBTTagCompound) demolitionPreview.copy();
        result.setBoolean("open", demolitionDialog != null && demolitionDialog.isPanelOpen());
        result.setBoolean("ready", demolitionPreview != null);
        result.setBoolean("canConfirm", canConfirmDemolition());
        result.setInteger("destination", demolitionDestination);
        result.setString("status", demolitionStatus);
        result.setString("scope", demolitionScope());
        return result;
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
