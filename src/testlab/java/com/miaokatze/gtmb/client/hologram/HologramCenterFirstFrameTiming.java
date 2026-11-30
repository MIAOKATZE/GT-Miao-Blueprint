// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraft.world.chunk.EmptyChunk;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;

import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit;
import com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.blocks.ItemMachines;

/** Same-controller preview-only crossover in the existing host-owned world. */
final class HologramCenterFirstFrameTiming {

    private static final String FLAG = "gtmb.testlab.firstFrameAB";
    private static final String CONSTRUCT_FLAG = "gtmb.testlab.nativeConstructAB";
    private static final String CENTER = "com.miaokatze.gtsr.common.machine.orecenter.MTEMineralIntegrationCenter";
    private static final String GTSR_SOURCE = "94bebbf397f87ce65882302ba9ac268133a3ebb9";
    private static final String GTSR_SHA = "71ec9b27baefd3cef063c27286b9d4aa01d6473dc8140f1fb8d7c3c64d1f767b";
    private static final int WIDTH = 1280, HEIGHT = 720, FIVE_SECTOR_CELLS = 136393;
    private static final boolean[] SHARE_EXECUTION = { false, true, true, false, true, false, false, true };
    private static final long TIMEOUT = 200_000_000_000L;

    private enum Phase {
        RESET,
        PREVIEW,
        MATERIAL,
        BACK,
        SITE_CHECK,
        DONE
    }

    private final Map<String, Object> report;
    private final List<Map<String, Object>> samples = new ArrayList<>();
    private final boolean compareConstruct = Boolean.getBoolean(CONSTRUCT_FLAG);
    private final int sampleCount = compareConstruct ? 2 : SHARE_EXECUTION.length;
    private final long started = System.nanoTime();

    private volatile boolean ready;
    private WorldServer world;
    private EntityPlayerMP actor;
    private GameType originalGameType;
    private boolean ownedController, serverReleased;
    private int x, y, z, controllerId;
    private int[] finalTargetPositions;
    private CompletableFuture<Map<String, Object>> siteCheck;

    private HologramScreen screen;
    private HologramFourMachineWireAudit wire;
    private int initialBegins;
    private Object readyConnection;
    private BaseMetaTileEntity readyTile;
    private UUID readyTool;
    private int readySlot, readyTicks;
    private DisplayMode originalDisplayMode;
    private int originalWidth, originalHeight;
    private Map<String, Object> window;
    private Phase phase = Phase.RESET;
    private int index;
    private boolean tutorialExitSent, auditActive;
    private long openedAt;
    private long actionAt, firstVisibleAt, completeFrameAt, materialOpenAt, firstMaterialAt, confirmableAt,
        oldMaterialDraws, revision;
    private int visibleCells, firstMaterialRows, confirmableRows;
    private boolean firstMaterialConfirmable;
    private String firstMaterialBlocker, signature;
    private Map<NBTTagCompound, Integer> materialRequirements;
    private Map<String, Object> stageMetrics;
    private Map<HologramNativeTargetPlan.Offset, HologramNativeTargetPlan.Cell> baselineExecution;

    static boolean enabled() {
        return Boolean.getBoolean(FLAG) && Boolean.getBoolean("miaotest.host.environment")
            && HologramCenterConstructionTiming.PROFILE.equals(System.getProperty("miaotest.host.profile"));
    }

    HologramCenterFirstFrameTiming(Map<String, Object> report) {
        require(enabled(), "Exact isolated first-frame profile required");
        this.report = report;
        report.put("scope", "Real client preview and material dialog only; no construction submission");
        report.put("firstFrameAB", samples);
        report.put("firstFrameABPassed", false);
        if (compareConstruct) report.put("nativeConstructEquivalent", false);
    }

    void stage(WorldServer world, EntityPlayerMP actor, int[] fixtureAnchor) throws Exception {
        if (ready || serverReleased) return;
        require(this.world == null, "First-frame controller preparation already attempted");
        require(
            actor != null && actor.worldObj == world && !actor.canCommandSenderUseCommand(2, "miaotest"),
            "A real non-OP actor in the owned world is required");
        this.world = world;
        this.actor = actor;
        x = fixtureAnchor[0];
        y = 128;
        z = fixtureAnchor[2];
        originalGameType = actor.theItemInWorldManager.getGameType();
        require(originalGameType == GameType.SURVIVAL, "Expected the original survival actor");
        Class<?> list = Class.forName("com.miaokatze.gtsr.common.api.enums.GTSRItemList");
        Object entry = list.getField("OreIntegrationCenter")
            .get(null);
        ItemStack item = ((ItemStack) list.getMethod("get", int.class)
            .invoke(entry, 1)).copy();
        controllerId = item.getItemDamage();
        var registered = GregTechAPI.METATILEENTITIES[controllerId];
        require(
            item.getItem() instanceof ItemMachines && registered != null
                && CENTER.equals(
                    registered.getClass()
                        .getName()),
            "GTSR center registration differs");
        var source = ArtifactIdentity.capture(registered.getClass())
            .asMap();
        require(
            GTSR_SOURCE.equals(source.get("sourceCommit")) && GTSR_SHA.equals(source.get("jarSha256"))
                && "false".equals(source.get("sourceDirty")),
            "Exact GTSR v2.1.92 ordinary JAR required: " + source);
        report.put("firstFrameGtsrArtifact", source);
        report.put("firstFrameAnchor", new int[] { x, y, z });
        report.put(
            "firstFrameActor",
            actor.getUniqueID()
                .toString());
        require(
            world.theChunkProviderServer.chunkExists(x >> 4, z >> 4)
                && !(world.getChunkFromBlockCoords(x, z) instanceof EmptyChunk),
            "The existing actor-fixture anchor does not have a loaded native chunk");
        require(
            world.isAirBlock(x, y, z) && world.getTileEntity(x, y, z) == null,
            "Owned first-frame controller coordinate is not empty");
        ownedController = true;
        var facing = ExtendedFacing.DEFAULT;
        require(
            ((ItemMachines) item.getItem()).placeBlockAt(
                item,
                actor,
                world,
                x,
                y,
                z,
                facing.getDirection()
                    .ordinal(),
                .5F,
                .5F,
                .5F,
                0),
            "Native center fixture placement failed");
        require(world.getTileEntity(x, y, z) instanceof BaseMetaTileEntity, "Center fixture tile was not created");
        var tile = (BaseMetaTileEntity) world.getTileEntity(x, y, z);
        require(center(tile) && tile.getMetaTileEntity() instanceof IAlignment, "Center fixture tile differs");
        tile.setOwnerName(actor.getCommandSenderName());
        tile.setOwnerUuid(actor.getUniqueID());
        tile.setFrontFacing(facing.getDirection());
        ((IAlignment) tile.getMetaTileEntity()).setExtendedFacing(facing);
        tile.disableWorking();
        world.markBlockForUpdate(x, y, z);
        actor.setGameType(GameType.CREATIVE);
        actor.capabilities.isFlying = true;
        actor.sendPlayerAbilities();
        actor.setPositionAndUpdate(x + .5, y + .25, z - 4.5);
        ready = true;
    }

    boolean client(Minecraft mc, HologramFourMachineWorldFixture fixture) throws Exception {
        long now = System.nanoTime();
        if (now - started >= TIMEOUT
            || openedAt != 0 && index == 0 && phase == Phase.RESET && now - openedAt >= 35_000_000_000L)
            throw new IllegalStateException(
                "First-frame sample timed out: " + index + " " + phase + " " + diagnostics(mc));
        if (!ready || mc.theWorld == null
            || mc.thePlayer == null
            || !mc.thePlayer.capabilities.isCreativeMode
            || !(mc.theWorld.getTileEntity(x, y, z) instanceof BaseMetaTileEntity tile)
            || !center(tile)) return false;
        if (screen == null) {
            if (mc.currentScreen != null || !stableOpeningContext(mc, tile)) return false;
            fixDisplay(mc);
            wire = new HologramFourMachineWireAudit(mc);
            initialBegins = wire.beginCount();
            HologramEditorPreferences.get(mc.mcDataDir)
                .finish("projection", false);
            screen = HologramScreen.localController(
                tile,
                mc.thePlayer.dimension,
                ExtendedFacing.DEFAULT.getDirection()
                    .ordinal());
            screen.openFrom(null);
            openedAt = System.nanoTime();
            report.put("firstFrameInput", "Production controller-open handler and actual MUI material controls");
            GTMiaoBlueprint.LOG
                .info("First-frame A/B controller opened after three stable native context ticks: {}", diagnostics(mc));
            return false;
        }
        require(mc.currentScreen == screen, "Owned first-frame screen unexpectedly changed");
        if (screen.ui.tutorial.active()) {
            if (!tutorialExitSent) {
                HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
                tutorialExitSent = true;
            }
            return false;
        }
        switch (phase) {
            case RESET -> {
                if (!unformedTarget()) return false;
                if (currentSectors() != 1) {
                    configure(1);
                    return false;
                }
                if (!present("control.50")) {
                    if (present("launcher.8")) click("launcher.8");
                    return false;
                }
                if (window == null) {
                    window = window(mc);
                    report.put("firstFrameWindow", window);
                } else checkWindow(mc);
                actionAt = System.nanoTime();
                firstVisibleAt = completeFrameAt = materialOpenAt = firstMaterialAt = confirmableAt = 0;
                visibleCells = firstMaterialRows = confirmableRows = 0;
                firstMaterialConfirmable = false;
                firstMaterialBlocker = "";
                FirstFrameAudit.begin(!compareConstruct && SHARE_EXECUTION[index], compareConstruct && index == 1);
                auditActive = true;
                long oldRevision = screen.nativeControllerState()
                    .targetRevision();
                configure(5);
                revision = screen.nativeControllerState()
                    .targetRevision();
                require(revision != oldRevision, "The five-sector configuration did not start a new target revision");
                phase = Phase.PREVIEW;
            }
            case PREVIEW -> {
                if (firstVisibleAt == 0 || compareConstruct && completeFrameAt == 0
                    || !present("control.50")
                    || !screen.nativeActionBlocker(Operation.BUILD)
                        .isEmpty())
                    return false;
                oldMaterialDraws = screen.ui.review.materialDialogProbeState()
                    .getLong("drawnFrames");
                materialOpenAt = System.nanoTime();
                phase = Phase.MATERIAL;
                click("control.50");
            }
            case MATERIAL -> {
                if (confirmableAt == 0 || !present("materials.control.54")) return false;
                require(wire.beginCount() == initialBegins, "Preview measurement sent a real construction BEGIN");
                verifyInstrumentedStages();
                String currentSignature = signature(screen.ui.session.state());
                if (signature == null) signature = currentSignature;
                if (compareConstruct) compareExecution();
                else require(signature.equals(currentSignature), "A/B changed the finalized model identity");
                var currentMaterials = materialRequirements();
                if (materialRequirements == null) materialRequirements = currentMaterials;
                if (!materialRequirements.equals(currentMaterials)) {
                    report.put("firstFrameExpectedMaterialRows", materialRequirements.toString());
                    report.put("firstFrameObservedMaterialRows", currentMaterials.toString());
                    throw new IllegalStateException("A/B changed the finalized material demand on sample " + index);
                }
                var sample = new LinkedHashMap<String, Object>();
                sample.put("pairingIndex", index);
                sample.put(
                    "arm",
                    compareConstruct && index == 1 ? "nativeConstruct"
                        : !compareConstruct && SHARE_EXECUTION[index] ? "sharedExecution" : "baseline");
                sample.put("targetRevision", revision);
                sample.put("cells", FIVE_SECTOR_CELLS);
                sample.put("shapeAndAppearanceSha256", currentSignature);
                sample.put("firstFrameVisibleCells", visibleCells);
                sample.put("operationToFirstVisibleNanos", firstVisibleAt - actionAt);
                if (completeFrameAt != 0) sample.put("operationToCompleteFrameNanos", completeFrameAt - actionAt);
                sample.put("operationToMaterialClickNanos", materialOpenAt - actionAt);
                sample.put("materialClickToFirstDrawNanos", firstMaterialAt - materialOpenAt);
                sample.put("materialClickToFirstConfirmableNanos", confirmableAt - materialOpenAt);
                sample.put("operationToFirstConfirmableNanos", confirmableAt - actionAt);
                sample.put("firstMaterialFrameConfirmable", firstMaterialConfirmable);
                sample.put("firstMaterialFrameRows", firstMaterialRows);
                sample.put("firstMaterialFrameBlocker", firstMaterialBlocker);
                sample.put("confirmableRows", confirmableRows);
                sample.put("materialRequirementKinds", currentMaterials.size());
                sample.put("stages", stageMetrics);
                samples.add(sample);
                if (index + 1 == sampleCount) {
                    var cells = screen.ui.session.state().cells;
                    finalTargetPositions = new int[cells.size() * 3];
                    int offset = 0;
                    for (var cell : cells) {
                        finalTargetPositions[offset++] = x + cell.dx;
                        finalTargetPositions[offset++] = y + cell.dy;
                        finalTargetPositions[offset++] = z + cell.dz;
                    }
                }
                click("materials.control.54");
                phase = Phase.BACK;
            }
            case BACK -> {
                if (screen.ui.review.materialDialogOpen()) return false;
                if (++index == sampleCount) {
                    report.put("firstFrameNoBuildRequests", wire.beginCount() == initialBegins);
                    require(wire.beginCount() == initialBegins, "Preview measurement sent a real construction BEGIN");
                    siteCheck = fixture.request(this::verifyOwnedSite);
                    phase = Phase.SITE_CHECK;
                    return false;
                }
                configure(1);
                phase = Phase.RESET;
            }
            case SITE_CHECK -> {
                if (!siteCheck.isDone()) return false;
                var result = siteCheck.get();
                report.put("firstFrameSiteReadback", result);
                require(
                    Boolean.TRUE.equals(result.get("unchanged")),
                    "Five-sector preview changed its owned site: " + result);
                if (compareConstruct) report.put("nativeConstructEquivalent", true);
                report.put("firstFrameABPassed", true);
                phase = Phase.DONE;
                return true;
            }
            case DONE -> {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> verifyOwnedSite() {
        int loaded = 0, unloaded = 0, nonAir = 0;
        var examples = new ArrayList<String>();
        for (int i = 0; i < finalTargetPositions.length; i += 3) {
            int px = finalTargetPositions[i], py = finalTargetPositions[i + 1], pz = finalTargetPositions[i + 2];
            if (px == x && py == y && pz == z) continue;
            if (!world.blockExists(px, py, pz)) {
                unloaded++;
                continue;
            }
            loaded++;
            if (world.isAirBlock(px, py, pz) && world.getTileEntity(px, py, pz) == null) continue;
            nonAir++;
            if (examples.size() < 8) examples.add(px + "," + py + "," + pz + " " + world.getBlock(px, py, pz));
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("loadedTargetMembers", loaded);
        result.put("unloadedTargetMembers", unloaded);
        result.put("nonAirTargetMembers", nonAir);
        result.put("examples", examples);
        result.put("unchanged", loaded > 0 && nonAir == 0);
        return result;
    }

    void guiPost(GuiScreen gui) {
        if (gui != screen) return;
        if (phase == Phase.PREVIEW && (firstVisibleAt == 0 || compareConstruct && completeFrameAt == 0)) {
            var state = screen.ui.session.state();
            if (currentSectors() != 5 || !unformedTarget()
                || state.cells.size() != FIVE_SECTOR_CELLS
                || screen.nativeControllerState()
                    .targetRevision() != revision)
                return;
            var rendered = HologramRenderer.previewDisplayState();
            if (rendered == null || rendered.identity != state.controllerView(0).identity
                || rendered.cells.size() != FIVE_SECTOR_CELLS) return;
            var snapshot = HologramRenderer.editor()
                .lessonInspection(rendered);
            int count = snapshot.getInteger("presentedVisibleCellCount");
            if (!snapshot.getBoolean("snapshotPresented") || count <= 0) return;
            long now = System.nanoTime();
            if (firstVisibleAt == 0) {
                firstVisibleAt = now;
                FirstFrameAudit.markFirstVisible();
                visibleCells = count;
                checkWindow(Minecraft.getMinecraft());
            }
            if (compareConstruct && HologramRenderer.editor()
                .previewMeshReady(rendered)
                && HologramRenderer.editor()
                    .previewMeshCompleted(rendered) == FIVE_SECTOR_CELLS)
                completeFrameAt = now;
        } else if (phase == Phase.MATERIAL && confirmableAt == 0) {
            var dialog = screen.ui.review.materialDialogProbeState();
            if (!dialog.getBoolean("open") || dialog.getLong("drawnFrames") <= oldMaterialDraws) return;
            require(
                currentSectors() == 5 && screen.nativeControllerState()
                    .targetRevision() == revision,
                "Material dialog switched away from the witnessed five-sector target");
            long now = System.nanoTime();
            if (firstMaterialAt == 0) {
                firstMaterialAt = now;
                firstMaterialRows = dialog.getInteger("rows");
                firstMaterialConfirmable = dialog.getBoolean("submitAvailable");
                firstMaterialBlocker = dialog.getString("submitBlocker");
            }
            if (dialog.getInteger("rows") <= 0 || !dialog.getBoolean("submitAvailable")
                || !screen.ui.review.materialControlEnabled(55)
                || !present("materials.control.55")) return;
            confirmableAt = now;
            confirmableRows = dialog.getInteger("rows");
            stageMetrics = FirstFrameAudit.end();
            auditActive = false;
            checkWindow(Minecraft.getMinecraft());
        }
    }

    private boolean unformedTarget() {
        var state = screen.ui.session.state();
        return state.data.getBoolean("nativeTargetReady") && state.cells.size() > 1;
    }

    private int currentSectors() {
        var channels = screen.ui.session.state().data.getCompoundTag("channels");
        return channels.hasKey("ore_center_sectors", 3) ? channels.getInteger("ore_center_sectors") : 1;
    }

    private void configure(int sectors) {
        var options = screen.ui.config.configuration();
        options.setInteger("main", 1);
        options.setBoolean("mainExplicit", true);
        var channels = new NBTTagCompound();
        channels.setInteger("ore_center_sectors", sectors);
        options.setTag("channels", channels);
        options.removeTag("nativeHatchChoices");
        options.removeTag("hatchProfile");
        options.setBoolean("presetActive", false);
        screen.refreshLocalController(options);
    }

    private boolean present(String control) {
        return screen.ui.shell.targetBounds(control) != null;
    }

    private void click(String control) throws Exception {
        HologramMuiProbeInput.nativeTarget(screen, control, new LinkedHashMap<>());
    }

    private boolean center(BaseMetaTileEntity tile) {
        return tile.getMetaTileID() == controllerId && tile.getMetaTileEntity() != null
            && CENTER.equals(
                tile.getMetaTileEntity()
                    .getClass()
                    .getName());
    }

    private boolean stableOpeningContext(Minecraft mc, BaseMetaTileEntity tile) {
        var held = mc.thePlayer.getHeldItem();
        UUID tool = held != null && held.getItem() == ProjectorRegistry.projector && held.hasTagCompound()
            ? HologramClientStockNative.canonicalTool(
                held.getTagCompound()
                    .getString("gtitHologramToolId"))
            : null;
        if (tool == null || mc.getNetHandler() == null) {
            readyTicks = 0;
            return false;
        }
        int slot = mc.thePlayer.inventory.currentItem;
        if (tile != readyTile || mc.getNetHandler() != readyConnection
            || !tool.equals(readyTool)
            || slot != readySlot) {
            readyTile = tile;
            readyConnection = mc.getNetHandler();
            readyTool = tool;
            readySlot = slot;
            readyTicks = 0;
        }
        return ++readyTicks >= 3;
    }

    private Map<String, Object> diagnostics(Minecraft mc) throws ReflectiveOperationException {
        var state = new LinkedHashMap<String, Object>();
        state.put("readyTicks", readyTicks);
        state.put("heldTool", readyTool);
        state.put("skyActorCreative", mc.thePlayer != null && mc.thePlayer.capabilities.isCreativeMode);
        if (screen == null) return state;
        state.put("localControllerStandard", screen.localControllerStandard());
        state.put(
            "nativeState",
            screen.nativeControllerState()
                .metadata()
                .toString());
        state.put("nativeStatus", screen.nativeStatusCaption());
        state.put("nativeActionBlocker", screen.nativeActionBlocker(Operation.BUILD));
        state.put("uiNotice", screen.ui.session.notice());
        state.put("tutorialActive", screen.ui.tutorial.active());
        state.put("currentSectors", currentSectors());
        state.put("cells", screen.ui.session.state().cells.size());
        state.put(
            "material",
            screen.ui.review.materialDialogProbeState()
                .toString());
        for (String name : new String[] { "nativeObservationNeeded", "nativeTargetInitialized",
            "nativeObservationRequest", "nativePreparationRequest" }) {
            var field = HologramScreen.class.getDeclaredField(name);
            field.setAccessible(true);
            Object value = field.get(screen);
            state.put(name, field.getType() == boolean.class ? value : value != null);
        }
        if (wire != null) state.put("wire", wire.snapshot());
        return state;
    }

    private void fixDisplay(Minecraft mc) throws Exception {
        if (mc.displayWidth == WIDTH && mc.displayHeight == HEIGHT
            && Display.getWidth() == WIDTH
            && Display.getHeight() == HEIGHT) return;
        originalDisplayMode = Display.getDisplayMode();
        originalWidth = mc.displayWidth;
        originalHeight = mc.displayHeight;
        Display.setDisplayMode(new DisplayMode(WIDTH, HEIGHT));
        mc.resize(WIDTH, HEIGHT);
    }

    static Map<String, Object> window(Minecraft mc) {
        require(
            mc.displayWidth == WIDTH && mc.displayHeight == HEIGHT
                && Display.getWidth() == WIDTH
                && Display.getHeight() == HEIGHT,
            "The client framebuffer changed from the fixed 1280×720 mode");
        var values = new LinkedHashMap<String, Object>();
        values.put("framebufferWidth", mc.displayWidth);
        values.put("framebufferHeight", mc.displayHeight);
        values.put("windowWidth", Display.getWidth());
        values.put("windowHeight", Display.getHeight());
        values.put("visible", Display.isVisible());
        values.put("active", Display.isActive());
        values.put("guiScale", mc.gameSettings.guiScale);
        values.put("frameLimit", mc.gameSettings.limitFramerate);
        values.put("vsync", mc.gameSettings.enableVsync);
        return values;
    }

    private void checkWindow(Minecraft mc) {
        require(window.equals(window(mc)), "First-frame window properties changed between A/B samples");
    }

    void close(Minecraft mc) throws Exception {
        if (phase != Phase.DONE && !report.containsKey("firstFrameLastDiagnostic"))
            report.put("firstFrameLastDiagnostic", diagnostics(mc));
        if (auditActive) {
            FirstFrameAudit.discard();
            auditActive = false;
        }
        if (wire != null) {
            wire.close();
            wire = null;
        }
        if (screen != null && mc.currentScreen == screen) mc.displayGuiScreen(null);
        if (originalDisplayMode != null) {
            Display.setDisplayMode(originalDisplayMode);
            mc.resize(originalWidth, originalHeight);
            originalDisplayMode = null;
        }
    }

    void closeServer() {
        serverReleased = true;
        if (ownedController) {
            require(
                world.isAirBlock(x, y, z)
                    || world.getTileEntity(x, y, z) instanceof BaseMetaTileEntity tile && center(tile),
                "Unrecognized block or controller appeared at the owned fixture anchor");
            if (!world.isAirBlock(x, y, z)) world.setBlockToAir(x, y, z);
            require(
                world.isAirBlock(x, y, z) && world.getTileEntity(x, y, z) == null,
                "First-frame fixture did not restore the owned controller coordinate");
            ownedController = false;
        }
        if (actor != null && originalGameType != null) {
            actor.capabilities.isFlying = false;
            actor.setGameType(originalGameType);
            require(
                !actor.capabilities.isCreativeMode && actor.theItemInWorldManager.getGameType() == originalGameType,
                "First-frame actor did not return to its original game mode");
            report.put("firstFrameActorModeRestored", true);
        }
    }

    private static String signature(HologramState state) throws Exception {
        require(state.cells.size() == FIVE_SECTOR_CELLS, "Wrong five-sector footprint at material confirmation");
        var hash = MessageDigest.getInstance("SHA-256");
        ByteBuffer row = ByteBuffer.allocate(9 * Integer.BYTES);
        for (var cell : state.cells) {
            ItemStack item = cell.targetStack;
            row.clear();
            row.putInt(cell.dx)
                .putInt(cell.dy)
                .putInt(cell.dz)
                .putInt(Block.getIdFromBlock(cell.block(false)))
                .putInt(cell.wantMeta)
                .putInt(cell.targetFacing)
                .putInt(item == null ? 0 : Item.getIdFromItem(item.getItem()))
                .putInt(item == null ? 0 : item.getItemDamage())
                .putInt(cell.nativeRequiredAir() ? 1 : 0);
            hash.update(row.array());
            hashTag(hash, item == null ? null : item.getTagCompound());
            hashTag(hash, cell.display(false));
        }
        var hex = new StringBuilder(64);
        for (byte value : hash.digest()) {
            int code = value & 255;
            hex.append(Character.forDigit(code >>> 4, 16))
                .append(Character.forDigit(code & 15, 16));
        }
        return hex.toString();
    }

    private static void hashTag(MessageDigest hash, NBTTagCompound tag) {
        if (tag != null) hash.update(
            tag.toString()
                .getBytes(StandardCharsets.UTF_8));
        hash.update((byte) 0);
    }

    private void compareExecution() throws ReflectiveOperationException {
        var field = HologramScreen.class.getDeclaredField("localController");
        field.setAccessible(true);
        var capture = (HologramLocalControllerCapture) field.get(screen);
        require(capture != null, "Missing integrated native construction target");
        var rows = capture.executionCells();
        require(rows.size() == FIVE_SECTOR_CELLS - 1, "Wrong raw native execution footprint: " + rows.size());
        if (baselineExecution == null) {
            baselineExecution = new HashMap<>();
            for (var row : rows) {
                var offset = new HologramNativeTargetPlan.Offset(row.dx(), row.dy(), row.dz());
                require(
                    baselineExecution.put(offset, row) == null,
                    "Duplicate survival execution coordinate: " + offset);
            }
            return;
        }
        var differences = new ArrayList<String>();
        int differing = 0, nbtRows = 0, requiredAirRows = 0, facingRows = 0;
        for (var row : rows) {
            var offset = new HologramNativeTargetPlan.Offset(row.dx(), row.dy(), row.dz());
            var expected = baselineExecution.remove(offset);
            var item = row.material();
            var state = row.tileData();
            var display = row.display();
            if (state != null || display != null || item != null && item.hasTagCompound()) nbtRows++;
            if (row.requiredAir()) requiredAirRows++;
            if (row.facing() >= 0) facingRows++;
            if (expected != null && expected.block() == row.block()
                && expected.metadata() == row.metadata()
                && expected.facing() == row.facing()
                && expected.requiredAir() == row.requiredAir()
                && ItemStack.areItemStacksEqual(expected.material(), item)
                && Objects.equals(expected.tileData(), state)
                && Objects.equals(expected.display(), display)) continue;
            differing++;
            if (differences.size() < 12) differences
                .add(offset + " survival=" + describeExecution(expected) + " construct=" + describeExecution(row));
        }
        report.put("nativeConstructComparedRows", rows.size());
        report.put("nativeConstructDifferingRows", differing);
        report.put("nativeConstructMissingRows", baselineExecution.size());
        report.put("nativeConstructRequiredAirRows", requiredAirRows);
        report.put("nativeConstructFacingRows", facingRows);
        report.put("nativeConstructNbtRows", nbtRows);
        report.put("nativeConstructDifferences", differences);
        require(differing == 0 && baselineExecution.isEmpty(), "Native construct changed exact execution cells");
    }

    private static String describeExecution(HologramNativeTargetPlan.Cell row) {
        if (row == null) return "absent";
        return String.valueOf(row.block()) + "/"
            + row.metadata()
            + " "
            + row.material()
            + " @"
            + row.facing()
            + " air="
            + row.requiredAir()
            + " display="
            + row.display()
            + " tile="
            + row.tileData();
    }

    private Map<NBTTagCompound, Integer> materialRequirements() {
        var materials = screen.ui.review.localMaterials();
        require(
            materials != null && materials.hatchDelta != null && materials.hatchDelta.ready(),
            "Native material review source is missing");
        var rows = materials.hatchDelta.theory.getTagList("rows", 10);
        var requirements = new LinkedHashMap<NBTTagCompound, Integer>();
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            var identity = new NBTTagCompound();
            for (String field : new String[] { "kind", "itemRegistry", "item", "fluid", "aspect", "requiredExact",
                "required", "recovered", "voucherWaivable" }) {
                var value = row.getTag(field);
                if (value != null) identity.setTag(field, value.copy());
            }
            requirements.merge(identity, 1, Integer::sum);
        }
        require(!requirements.isEmpty(), "The native check returned no material demand");
        return requirements;
    }

    private void verifyInstrumentedStages() {
        if (!(stageMetrics.get("atFirstVisible") instanceof Map<?, ?>first))
            throw new IllegalStateException("The native renderer did not mark its first visible frame");
        if (compareConstruct) {
            require(first.get("NATIVE_CONSTRUCT") instanceof Map<?, ?>, "Missing measured native constructor");
            var construction = (Map<?, ?>) first.get("NATIVE_CONSTRUCT");
            long calls = ((Number) construction.get("calls")).longValue();
            require(
                index == 0 ? calls > 1 : calls == 1,
                "Native construct A/B unexpectedly called native generation " + calls + " times on sample " + index);
            return;
        }
        for (String stage : new String[] { "NATIVE_CONSTRUCT", "EXECUTION_ROW", "MATERIAL_ROW", "DISPLAY_INDEX" }) {
            require(
                first.get(stage) instanceof Map<?, ?>measurement && measurement.get("calls") instanceof Number count
                    && count.longValue() > 0,
                "Missing measured stage: " + stage);
        }
        require(
            first.get("itemStackCopySites") instanceof Number hits && hits.longValue() > 0,
            "The execution payload A/B did not reach any copy site");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
