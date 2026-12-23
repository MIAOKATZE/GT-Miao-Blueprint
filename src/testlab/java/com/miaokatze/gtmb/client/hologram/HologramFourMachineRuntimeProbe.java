// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.WorldServer;

import org.lwjgl.input.Keyboard;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramEbfDemolitionExecutionFixture;
import com.miaokatze.gtmb.hologram.HologramEbfSharedCoilFixture;
import com.miaokatze.gtmb.hologram.HologramFourMachineSpec;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldAudit;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.enums.ItemList;
import gregtech.api.interfaces.IHeatingCoil;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.ItemMachines;

/** New action-wire acceptance. The initial EBF slice is explicitly a slice, never four-machine acceptance. */
final class HologramFourMachineRuntimeProbe {

    static final String FLAG = "gtmb.testlab.fourMachineRuntime";
    private static final int COIL_COUNT = 16;

    static boolean enabled() {
        return Boolean.getBoolean(FLAG);
    }

    private final Path save, output;
    private final UUID actorId;
    private final boolean fullMatrix, ebfRepairSlice, ebfActionsSlice, coilSlice, coilBaseline;
    private final boolean coldEbfSlice, steamExtruder;
    private com.miaokatze.gtmb.hologram.HologramColdEbfFixture coldEbf;
    private final boolean formedReopenSlice;
    private final boolean sharedCoilSlice;
    private final boolean demolitionPreviewSlice;
    private final boolean demolitionExecutionSlice;
    private final boolean demolitionDisconnectSlice;
    private final boolean survivalPreflight = Boolean.getBoolean("gtmb.testlab.survivalPreflight")
        && ("ebf-actions".equals(System.getProperty("miaotest.host.profile"))
            || "preview-performance".equals(System.getProperty("miaotest.host.profile")));
    private final boolean inspectCenterMaterials = !Boolean.getBoolean("gtmb.testlab.dedupTiming")
        || Boolean.getBoolean("gtmb.testlab.dedupFormedReview");
    private final List<MachineCase> cases = new ArrayList<>();
    private final List<Map<String, Object>> caseResults = new ArrayList<>();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final HologramFourMachinePerformanceProbe performance;
    private final HologramIntegratedCenterProbe integratedCenter;
    private final HologramPreviewMeasurements previewMeasurements;
    private boolean centerMeasurementPending, centerMeasured, centerReviewOpened, centerReviewPrepared;
    private boolean centerReviewLauncherUsed, centerReviewBlocked;
    private long centerReviewStarted;
    private boolean nativeSectionVerified;
    private volatile HologramOwnedLargeBlueprintProbe retainedBlueprint;
    private boolean retainedClientFinished, retainedCleanupRequested;
    private final List<Map<String, Object>> steps = new ArrayList<>();
    private final java.util.Set<String> capturedPanels = new java.util.HashSet<>();
    private volatile HologramFourMachineWorldFixture fixture;
    private volatile boolean ready;
    private HologramScreen screen;
    private HologramFourMachineWireAudit wire;
    private CompletableFuture<?> pending;
    private CompletableFuture<NBTTagCompound> cleanup;
    private List<Target> target, previous = new ArrayList<>();
    private NBTTagCompound before;
    private HologramFourMachineWireAudit.Begin submittedBegin;
    private int submittedOperation, submittedSources, submittedDestination;
    private int beginsBefore;
    private UUID performanceTerminal;
    private HologramClientStockNative.Context submittedContext;
    private NBTTagCompound submittedSettings;
    private String submittedTool;
    private long submittedTargetRevision;
    private int submittedSlot;
    private boolean submittedScreenClosed, performanceCompleted, businessReopened, businessReopenedDrawn;
    private long submittedAt;
    private long initialOpenAt;
    private boolean initialGuiPostObserved;
    private long cleanupAuditAt;
    private int phase, ticks, submitPhase;
    private int survivalSample;
    private Target survivalGap;
    private long[] pendingFundingCounts;
    private long survivalMaterialOpened, survivalMaterialFirstFrame;
    private boolean survivalMaterialFirstFrameReady;
    private final List<Map<String, Object>> survivalEvidence = new ArrayList<>();
    private long since = System.nanoTime();
    private final HologramFourMachineScreenVisit screenVisit = new HologramFourMachineScreenVisit();
    private Boolean tutorialObservedActive;
    private boolean done, restored;
    private boolean initialStageAttempted, aeCycle;
    private int caseIndex, sourcePhase, editPhase, channelIndex;
    private int disabledActionIndex, disabledActionBegins;
    private final Map<String, Target> coilTargets = new LinkedHashMap<>();
    private NBTTagCompound coilChannels, coilOriginal;
    private int coilTierWireStart;
    private UUID coilTierRequest;
    private List<Target> coilPreviewBaseline, defaultEbfTarget;
    private ItemStack coilSupply, originalCoil;
    private boolean coilShortageDisabled;
    private int coilBeginsBefore;
    private long nativeGuiFrame, coilModePressedFrame = -1, coilModePressedAt;
    private boolean coilChannelsPressed;
    private long coilPreviousDrawNanos, coilRenderedRevision = -1;
    private HologramEbfCoilWorldWitness coilWorldWitness;
    private FormedReopen formedReopen;
    private NBTTagCompound formedReopenBefore;
    private int formedReopenBeginCount;
    private boolean formedReopenAuditQueued;
    private boolean openingFormedEbf, openedFormedEbf;
    private volatile HologramEbfSharedCoilFixture sharedCoilFixture;
    private HologramEbfSharedCoilProbe sharedCoilProbe;
    private HologramEbfDemolitionPreviewProbe demolitionPreviewProbe;
    private String demolitionProgressPhase = "";
    private volatile HologramEbfDemolitionExecutionFixture demolitionExecutionFixture;
    private HologramEbfDemolitionExecutionProbe demolitionExecutionProbe;
    private boolean unformedDemolitionPreviewVerified;
    private int formedRefreshPhase = -1;
    private NBTTagCompound unchangedWorld, expectedDrops, conflictBefore;
    private Map<NBTTagCompound, Long> plannedDelta;
    private List<Target> damaged;
    private String screenshot;
    private volatile com.miaokatze.gtmb.hologram.HologramCenterNeighborRuntimeProbe centerNeighbor;
    private final HologramCenterFirstFrameTiming firstFrameTiming;
    private volatile HologramCenterConstructionTiming centerTiming;
    private volatile NBTTagCompound centerEvidence;
    private volatile boolean centerUiVerified;
    private boolean centerUiAssembled;

    HologramFourMachineRuntimeProbe(Path save, Path output, UUID actorId, Map<String, Object> parent) throws Exception {
        require(enabled() && Boolean.getBoolean("miaotest.host.environment"), "Exact isolated host opt-in required");
        String slice = System.getProperty("gtmb.testlab.fourMachineSlice", "ebf");
        steamExtruder = HologramFourMachineSpec.GTNL_EXTRUDER.key.equals(slice);
        coilBaseline = "ebf-coil-replace-baseline".equals(slice);
        coilSlice = coilBaseline || "ebf-coil-replace".equals(slice);
        coldEbfSlice = "ebf-formed-cold-timing".equals(slice);
        formedReopenSlice = "ebf-formed-reopen-timing".equals(slice);
        sharedCoilSlice = "ebf-shared-coils".equals(slice);
        demolitionPreviewSlice = HologramEbfDemolitionPreviewProbe.PROFILE.equals(slice);
        demolitionDisconnectSlice = HologramEbfDemolitionExecutionProbe.DISCONNECT_PROFILE.equals(slice);
        demolitionExecutionSlice = demolitionDisconnectSlice
            || HologramEbfDemolitionExecutionProbe.PROFILE.equals(slice);
        require(
            steamExtruder || coldEbfSlice
                || formedReopenSlice
                || coilSlice
                || sharedCoilSlice
                || demolitionPreviewSlice
                || demolitionExecutionSlice
                || "ebf".equals(slice)
                || "ebf-repair".equals(slice)
                || "ebf-actions".equals(slice)
                || "all".equals(slice),
            "Unknown bounded native action matrix");
        fullMatrix = "all".equals(slice);
        ebfRepairSlice = "ebf-repair".equals(slice);
        ebfActionsSlice = "ebf-actions".equals(slice);
        if (fullMatrix) for (HologramFourMachineSpec spec : HologramFourMachineSpec.standardMachines())
            for (ExtendedFacing facing : spec.orientations()) cases.add(new MachineCase(spec, facing));
        else if (steamExtruder)
            cases.add(new MachineCase(HologramFourMachineSpec.GTNL_EXTRUDER, ExtendedFacing.EAST_NORMAL_NONE));
        else cases.add(new MachineCase(HologramFourMachineSpec.EBF, ExtendedFacing.NORTH_NORMAL_NONE));
        this.save = save;
        this.output = output;
        this.actorId = actorId;
        report.put("schema", "gtmb-four-machine-action-runtime-v1");
        report.put("slice", slice);
        report.put(
            "scope",
            steamExtruder ? "Installed GTNL steam extruder, bronze, casings and reinforced glass"
                : formedReopenSlice ? "Naturally formed LV EBF, real native right-click to complete workbench draw"
                    : coilSlice
                        ? (coilBaseline ? "Formed EBF coil edit with the old native REPLACE capability disabled"
                            : "One real formed EBF, only the 16 native coil positions, finite inventory and recovery")
                        : fullMatrix
                            ? "Four live native machine action matrix including NORTH/EAST, inventory and finite AE"
                            : ebfActionsSlice
                                ? "One EBF: real GUI initialization, UNFORMED BUILD, native FORMED gate, unchanged REPLACE and FORMED DEMOLISH; other matrix NOT_RUN"
                                : ebfRepairSlice
                                    ? "EBF damaged-body BUILD slice: explicit fixture clearing, real conflict BUILD rejection, natural UNFORMED to FORMED; remaining matrix NOT_RUN"
                                    : "EBF vertical slice: default BUILD and LV preset BUILD with explicit fixture clearing; remaining matrix NOT_RUN");
        if (ebfRepairSlice) report.put(
            "remainingMatrix",
            "NOT_RUN: MV replacement, formed/unformed demolition, other machines/orientations, AE and preset-clear matrix; this EBF slice cannot satisfy four-machine acceptance");
        report.put("runId", System.getProperty("miaotest.host.runId"));
        report.put(
            "artifact",
            com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity.capture(getClass())
                .asMap());
        report.put(
            "coreArtifact",
            com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity
                .capture(com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity.class)
                .asMap());
        report.put(
            "nativeGTArtifact",
            com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity.capture(GregTechAPI.class)
                .asMap());
        report.put("cases", caseResults);
        report.put(
            "actualMaxHeapBytes",
            Runtime.getRuntime()
                .maxMemory());
        require(
            Runtime.getRuntime()
                .maxMemory() <= 5120L * 1024 * 1024,
            "Registered client heap cap exceeded");
        report.put("passed", false);
        report.put("steps", steps);
        report.put("cleanupPending", true);
        report.put("input", "Real MUI widget events, normal stock PROBE/BEGIN wire, real non-OP survival actor");
        if (sharedCoilSlice) report.put("scope", "Two naturally formed, idle EBFs with shared native coils");
        if (demolitionPreviewSlice)
            report.put("scope", "Read-only formed EBF demolition preview, opposite facings, shared native coils");
        if (demolitionExecutionSlice) report.put(
            "scope",
            demolitionDisconnectSlice ? "Native EBF demolition cut point, disconnect and same-save relogin"
                : "Native whole-machine EBF demolition and batched settlement");
        if (survivalPreflight) report.put("survivalPreflight", survivalEvidence);
        report.put("retainedBlueprintOutcome", "NOT_RUN");
        parent.put("fourMachineRuntime", report);
        integratedCenter = HologramIntegratedCenterProbe.create(output, report);
        firstFrameTiming = integratedCenter == null && HologramCenterFirstFrameTiming.enabled()
            ? new HologramCenterFirstFrameTiming(report)
            : null;
        performance = integratedCenter == null ? new HologramFourMachinePerformanceProbe(report) : null;
        previewMeasurements = Boolean.getBoolean("gtmb.testlab.previewMeasurement")
            && "preview-performance".equals(System.getProperty("miaotest.host.profile"))
                ? new HologramPreviewMeasurements(output, report)
                : null;
    }

    void server(WorldServer world) throws Exception {
        require(
            world.getSaveHandler()
                .getWorldDirectory()
                .toPath()
                .toRealPath()
                .equals(save.toRealPath()),
            "Fixture save changed");
        if (integratedCenter != null) {
            integratedCenter.server();
            return;
        }
        var retained = retainedBlueprint;
        if (retained != null) {
            retained.server(world);
            return;
        }
        if (fixture == null) {
            if (world.playerEntities.size() != 1 || !(world.playerEntities.get(0) instanceof EntityPlayerMP)) return;
            EntityPlayerMP actor = (EntityPlayerMP) world.playerEntities.get(0);
            if (actor.ticksExisted < 60) return;
            require(
                !(actor instanceof net.minecraftforge.common.util.FakePlayer),
                "A connected real actor is required");
            fixture = new HologramFourMachineWorldFixture(
                world,
                actor,
                actorId,
                output.resolve("four-machine-actor-recovery.snbt"));
            fixture.prepare(fullMatrix || demolitionExecutionSlice && !demolitionDisconnectSlice);
            if (sharedCoilSlice || demolitionPreviewSlice)
                sharedCoilFixture = new HologramEbfSharedCoilFixture(world, actor, fixture);
        }
        if (demolitionDisconnectSlice && !fixture.ownsLiveWorld(world)) {
            require(demolitionReconnectRequested(), "The disconnect scenario was never armed for re-entry");
            if (world.playerEntities.size() != 1 || !(world.playerEntities.get(0) instanceof EntityPlayerMP player))
                return;
            demolitionExecutionFixture.reopenAfterDisconnect(world, player);
            demolitionExecutionProbe.rejoined();
        }
        fixture.tick(world);
        if (fixture.isClosed() || fixture.preparationBlocked()) return;
        if (demolitionExecutionSlice) {
            if (demolitionExecutionFixture == null)
                demolitionExecutionFixture = new HologramEbfDemolitionExecutionFixture(
                    world,
                    (EntityPlayerMP) world.playerEntities.get(0),
                    fixture);
            if (!ready && demolitionExecutionFixture.readyForClient()
                && (demolitionDisconnectSlice || fixture.settleControllerReward())) {
                if (!demolitionDisconnectSlice) report.put(
                    "controllerRewardPreparation",
                    fixture.rewardPreparationReceipt()
                        .toString());
                ready = true;
            }
            demolitionExecutionFixture.keepRecipePowered();
            return;
        }
        if (coldEbfSlice) {
            if (coldEbf == null) {
                coldEbf = new com.miaokatze.gtmb.hologram.HologramColdEbfFixture(world);
                coldEbf.stage(fixture, (EntityPlayerMP) world.playerEntities.get(0));
            }
            if (!ready) ready = fixture.controller()
                .getBoolean("naturalFormed") && fixture.electricBlastFurnaceRegisteredCoils() == 16;
            return;
        }
        if (firstFrameTiming != null) {
            firstFrameTiming.stage(world, (EntityPlayerMP) world.playerEntities.get(0), fixture.anchor());
            return;
        }
        if (!initialStageAttempted) {
            if (fullMatrix && !fixture.bankReady()) return;
            if (!fixture.settleControllerReward()) return;
            if (ebfActionsSlice && (!survivalPreflight || previewMeasurements != null)) {
                if (centerNeighbor == null) {
                    int[] anchor = fixture.anchor();
                    centerNeighbor = com.miaokatze.gtmb.hologram.HologramCenterNeighborRuntimeProbe.begin(
                        world,
                        (EntityPlayerMP) world.playerEntities.get(0),
                        anchor[0] + 256,
                        128,
                        anchor[2],
                        output.resolve("center-neighbor-owned-recovery.txt"));
                }
                centerNeighbor.tick(System.nanoTime() + 5_000_000L);
                if (!centerNeighbor.done()) return;
                if (centerEvidence == null) {
                    NBTTagCompound evidence = centerNeighbor.result();
                    if (!evidence.getBoolean("passed"))
                        throw new IllegalStateException("Native center runtime failed: " + evidence);
                    since = System.nanoTime();
                    centerEvidence = evidence;
                }
                if (previewMeasurements != null) previewMeasurements.server(centerNeighbor);
                if (centerTiming != null) centerTiming.server();
                if (!centerUiVerified) return;
                centerNeighbor.close();
                report.put(
                    "centerNeighbor",
                    centerNeighbor.result()
                        .toString());
                centerNeighbor = null;
                since = System.nanoTime();
            }
            report.put(
                "controllerRewardPreparation",
                fixture.rewardPreparationReceipt()
                    .toString());
            initialStageAttempted = true;
            report.put(
                "constructionSoundAudit",
                fixture.constructionSoundAudit()
                    .toString());
            fixture.stageController(current().spec, current().facing);
            List<ItemStack> hatches = new ArrayList<>();
            for (String tier : new String[] { "LV", "MV" })
                for (String role : new String[] { "Energy", "Input", "Output", "Input_Bus", "Output_Bus", "Muffler" })
                    hatches.add(
                        ItemList.valueOf("Hatch_" + role + "_" + tier)
                            .get(8));
            hatches.add(ItemList.Hatch_Maintenance.get(8));
            fixture.supply(hatches, false);
            ready = true;
        }
    }

    boolean client(Minecraft mc) throws Exception {
        if (integratedCenter != null) return integratedCenter.client(mc);
        if (done) return true;
        if (demolitionExecutionSlice) {
            if (demolitionExecutionProbe == null) {
                if (!ready || mc.thePlayer == null || mc.theWorld == null) return false;
                wire = new HologramFourMachineWireAudit(mc);
                demolitionExecutionProbe = new HologramEbfDemolitionExecutionProbe(
                    fixture,
                    demolitionExecutionFixture,
                    wire,
                    output,
                    report);
            }
            boolean executionVerified = demolitionExecutionProbe.advance(mc);
            demolitionExecutionProbe.publishProgress();
            if (!executionVerified) return false;
            return finishCoils(demolitionExecutionPassedKey());
        }
        if (firstFrameTiming != null) return firstFrameTiming.client(mc, fixture);
        var timing = centerTiming;
        if (timing != null) {
            if (!timing.client(mc)) return false;
            report.put("centerConstructionTimingPassed", timing.passed());
            report.put("centerConstructionFinalizedFlowPassed", timing.finalizedFlowPassed());
            return true;
        }
        var center = centerNeighbor;
        if (!ready && !centerUiVerified && center != null && center.done()) {
            var evidence = centerEvidence;
            if (evidence == null) return false;
            require(System.nanoTime() - since < 100_000_000_000L, "Center display measurements timed out");
            if (HologramCenterConstructionTiming.PROFILE.equals(System.getProperty("miaotest.host.profile"))) {
                centerTiming = new HologramCenterConstructionTiming(save, center, evidence, report);
            } else verifyCenterUi(mc);
            return false;
        }
        if (!ready || mc.thePlayer == null || mc.theWorld == null) return false;
        require(
            System.nanoTime() - since < 100_000_000_000L,
            "Four-machine EBF phase timed out: " + phase + " " + demolitionProgressPhase);
        report.put("phase", phase);
        report.put("machine", current().spec.key);
        report.put("orientation", current().facing.toString());
        report.put("aeDemolitionCycle", aeCycle);
        if (pending != null && !pending.isDone()) return false;
        if (pending != null) {
            pending.join();
            pending = null;
        }
        if (coldEbfSlice && formedReopen != null) {
            if (!formedReopen.advance()) return false;
            report.put("coldOpen", formedReopen.receipt());
            report.put("ebfFormedColdTimingPassed", true);
            return true;
        }
        if (formedReopen != null) return measureFormedReopen();
        if (demolitionPreviewSlice && phase == 1 && !unformedDemolitionPreviewVerified) {
            if (demolitionPreviewProbe == null) {
                if (!targetReady("UNFORMED")) return false;
                demolitionPreviewProbe = new HologramEbfDemolitionPreviewProbe(
                    fixture,
                    sharedCoilFixture,
                    wire,
                    output,
                    report);
            }
            boolean unformedVerified = demolitionPreviewProbe.verifyInitialUnformed(mc, screen);
            recordDemolitionPreviewProgress(true);
            if (!unformedVerified) return false;
            unformedDemolitionPreviewVerified = true;
            return false;
        }
        if (demolitionPreviewSlice && phase == 70) {
            boolean previewVerified = demolitionPreviewProbe.advance(mc);
            recordDemolitionPreviewProgress(false);
            if (!previewVerified) return false;
            screen = demolitionPreviewProbe.screen();
            return finishCoils(HologramEbfDemolitionPreviewProbe.PASSED);
        }
        if (openingFormedEbf) {
            reopenFormedEbf(mc);
            return false;
        }
        if (phase == 0) {
            int[] p = fixture.anchor();
            if (mc.theWorld.getTileEntity(p[0], p[1], p[2]) == null
                || mc.thePlayer.inventory.currentItem != fixture.toolSlot()
                || mc.thePlayer.getHeldItem() == null
                || mc.thePlayer.getHeldItem()
                    .getItem() != ProjectorRegistry.projector)
                return false;
            if (!(mc.theWorld
                .getTileEntity(p[0], p[1], p[2]) instanceof gregtech.api.metatileentity.BaseMetaTileEntity base)
                || base.getMetaTileID() != current().spec.controllerId
                || base.getMetaTileEntity() == null
                || !mc.thePlayer.getHeldItem()
                    .hasTagCompound()
                || HologramClientStockNative.canonicalTool(
                    mc.thePlayer.getHeldItem()
                        .getTagCompound()
                        .getString("gtitHologramToolId"))
                    == null)
                return false;
            if (coldEbfSlice) {
                require(screen == null && mc.currentScreen == null, "Cold EBF had a previous workbench");
                formedReopen = startFormedReopen(mc);
                return false;
            }
            if (wire == null) wire = new HologramFourMachineWireAudit(mc);
            screen = HologramScreen.localController(
                mc.theWorld.getTileEntity(p[0], p[1], p[2]),
                0,
                current().facing.getDirection()
                    .ordinal());
            GuiScreen previous = mc.currentScreen;
            if (initialOpenAt == 0) initialOpenAt = System.nanoTime();
            screenVisit.open(screen, () -> screen.openFrom(previous));
            tutorialObservedActive = null;
            next();
            return false;
        }
        if (mc.currentScreen != screen) {
            if (survivalPreflight && survivalSample == 2 && (phase == 57 || phase == 58))
                require(mc.currentScreen == null, "Shortage probe was replaced by a competing GUI");
            else if (businessWaitPhase()) requireDetachedBusiness(mc);
            else require(
                (phase == 28 || phase == 29) && mc.currentScreen == null,
                "Native machine screen ownership changed");
        }
        observationEvidence();
        report.put("lastState", screen.ui.session.state().data.toString());
        report.put(
            "lastMaterialDialog",
            screen.ui.review.materialDialogProbeState()
                .toString());
        report.put("lastUiNotice", screen.ui.session.notice);
        report.put("flowPending", HologramClientStockNative.OWNER.pendingHere(HologramClientStockNative.context(mc)));
        report.put(
            "flowRequest",
            String.valueOf(HologramClientStockNative.OWNER.requestFor(screen, HologramClientStockNative.context(mc))));
        boolean tutorialActive = screen.ui.tutorial.active();
        report.put("lastTutorialActive", tutorialActive);
        if (tutorialObservedActive == null || tutorialObservedActive != tutorialActive) {
            tutorialObservedActive = tutorialActive;
            record("natural-tutorial-active-state", screen.ui.tutorial.diagnosticState());
        }
        if (tutorialActive) {
            if (screenVisit.takeTutorialExit(screen, true)) {
                record("tutorial-escape-dispatch-before", screen.ui.tutorial.diagnosticState());
                HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
                record("tutorial-escape-dispatch-after", screen.ui.tutorial.diagnosticState());
            }
            return false;
        }
        // The normal result review deliberately remains open after COMPLETE. Leave it through its actual Back
        // widget before accessing an inspector launcher or planning the next action; never click through a modal.
        if (mc.currentScreen == screen && postBusinessReviewPhase() && screen.ui.review.materialDialogOpen()) {
            if (!present("materials.control.54") || !screen.ui.review.materialControlEnabled(54)) return false;
            record("completed-material-review-before-back", screen.ui.review.materialDialogProbeState());
            click("materials.control.54");
            return false;
        }
        if (++ticks < 3 || screenshot != null) return false;
        switch (phase) {
            case 1 -> {
                if (!targetReady("UNFORMED")) return false;
                if (steamExtruder && editPhase == 0) {
                    var glassChannel = screen.ui.config.capability("glass");
                    require(screen.ui.config.canConfigureChannel(glassChannel), "GTNL glass selector unavailable");
                    int glass = gregtech.api.util.GlassTier.getGlassChannelValue(GregTechAPI.sBlockGlass1, 10);
                    require(glass > 0, "Reinforced glass channel missing");
                    screen.ui.config.applyRawChannel("glass", Integer.toString(glass));
                    editPhase++;
                    return false;
                }
                if (!present("control.1720")) {
                    click("launcher.3");
                    return false;
                }
                require(
                    !screen.ui.session.state().data.getBoolean("presetActive"),
                    "Fresh controller applied an optional preset");
                require(
                    screen.nativeActionBlocker(HologramStockNativeWire.Operation.BUILD)
                        .isEmpty(),
                    "Controller-only BUILD unavailable");
                for (HologramStockNativeWire.Operation action : new HologramStockNativeWire.Operation[] {
                    HologramStockNativeWire.Operation.REPLACE, HologramStockNativeWire.Operation.DEMOLISH })
                    require(
                        !screen.nativeActionBlocker(action)
                            .isEmpty(),
                        "Controller-only non-build action enabled: " + action);
                if (!steamExtruder && !survivalPreflight
                    && !coilSlice
                    && !formedReopenSlice
                    && !sharedCoilSlice
                    && !demolitionPreviewSlice
                    && !disabledActions()) return false;
                target = freeze();
                int hatchCount = 0, materials = 0;
                for (Target cell : target) if (cell.item != null) materials++;
                for (Target cell : target) if (cell.hatch()) {
                    hatchCount++;
                    require(
                        current().spec == HologramFourMachineSpec.EBF,
                        "Default optional hatch was not a casing on " + current().spec.key);
                    require(
                        GregTechAPI.METATILEENTITIES[cell.item
                            .getItemDamage()] instanceof gregtech.api.metatileentity.implementations.MTEHatchMuffler,
                        "Default optional hatch was not a casing");
                    require(cell.dy == 3, "Forced EBF muffler is not at native top");
                }
                if (current().spec == HologramFourMachineSpec.EBF) require(
                    hatchCount == 1 && materials == 33,
                    "EBF default native body or mandatory muffler differs: materials=" + materials
                        + " cells="
                        + target.size());
                else require(hatchCount == 0 && materials > 0, "Default optional-free native target differs");
                if (steamExtruder) {
                    long glass = target.stream()
                        .filter(c -> c.item != null && ItemList.ReinforcedGlass.isStackEqual(c.item, true, true))
                        .count();
                    require(
                        materials == 155 && glass == 36,
                        "GTNL bill mismatch: " + materials + " materials, glass=" + glass);
                }
                record("controller-only-default", targetTag(target));
                if (ebfActionsSlice) defaultEbfTarget = target;
                if (survivalPreflight) {
                    if (survivalGap == null) survivalGap = target.stream()
                        .filter(
                            cell -> cell.item != null && !cell.hatch()
                                && cell.item.getItem() instanceof net.minecraft.item.ItemBlock)
                        .filter(
                            cell -> !net.minecraft.block.Block.getBlockFromItem(cell.item.getItem())
                                .hasTileEntity(cell.meta))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("No ordinary owned casing"));
                    pending = fixture.request(() -> {
                        if (survivalSample == 0) fixture.supply(materials(target), false);
                        else if (survivalSample == 1)
                            fixture.supply(materials(java.util.Collections.singletonList(survivalGap)), false);
                        fixture.watch(points(target, true), "SURVIVAL_PREFLIGHT_" + survivalSample);
                        before = fixture.resources();
                        return before;
                    });
                    phase = 56;
                    return false;
                }
                if (ebfActionsSlice || coilSlice || formedReopenSlice || sharedCoilSlice || demolitionPreviewSlice) {
                    if (!present("control.94")) {
                        click("launcher.4");
                        return false;
                    }
                    previous = new ArrayList<>();
                    click("control.94");
                    screenshot = imageName("unformed-default-before-build");
                    phase = 6;
                    ticks = 0;
                    since = System.nanoTime();
                    return false;
                }
                pending = fixture.request(() -> {
                    fixture.supply(materials(target), fullMatrix);
                    return null;
                });
                screenshot = imageName("default-target");
                next();
            }
            case 2 -> {
                if (fullMatrix && !sources(!aeOnlyBuild())) return false;
                pending = fixture.request(() -> {
                    fixture.watch(points(target, true), "BUILD");
                    before = fixture.resources();
                    plannedDelta = prepareDelta(previous, target);
                    return before;
                });
                next();
            }
            case 3 -> {
                if (!submit(HologramStockNativeWire.Operation.BUILD)) return false;
                next();
            }
            case 4 -> {
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 5 -> {
                record("default-build-world", lastAudit);
                compareWorld(lastAudit, target);
                compareResources(before, lastAudit.getCompoundTag("resources"), plannedDelta);
                if (steamExtruder) {
                    require(
                        wire.failure()
                            .isEmpty(),
                        wire.failure());
                    report.put("wire", wire.snapshot());
                    report.put("gtnlBuildPassed", true);
                    done = true;
                    write();
                    return true;
                }
                if (aeOnlyBuild()) {
                    compareAeOnly(before, lastAudit.getCompoundTag("resources"), plannedDelta, "AE-only default BUILD");
                    report.put("aeOnlyBuildPaid", true);
                }
                require(
                    !lastAudit.getCompoundTag("controller")
                        .getBoolean("naturalFormed"),
                    "Default optional-free EBF unexpectedly formed");
                require(
                    !screen.nativeActionBlocker(HologramStockNativeWire.Operation.DEMOLISH)
                        .isEmpty(),
                    "UNFORMED body unexpectedly permits demolition");
                if (fullMatrix && current().spec == HologramFourMachineSpec.PRECISE_ASSEMBLER && !initialGlass())
                    return false;
                if (!present("control.94")) {
                    click("launcher.4");
                    return false;
                }
                previous = target;
                click("control.94");
                next();
            }
            case 6 -> {
                if (!selectBasePreset(1)) return false;
                next();
            }
            case 7 -> {
                if (!present("control.106")) return false;
                click("control.106");
                next();
            }
            case 8 -> {
                if (!screen.ui.session.state().data.getBoolean("presetActive") || !targetReady("UNFORMED"))
                    return false;
                require(screen.ui.session.state().data.getInteger("hatchTier") == 1, "Real LV preset was not applied");
                target = freeze();
                int hatches = 0;
                for (Target cell : target) if (cell.hatch()) hatches++;
                require(
                    hatches >= (current().spec == HologramFourMachineSpec.EXTRUDER
                        || current().spec == HologramFourMachineSpec.FLUID_EXTRACTOR ? 5 : 6),
                    "Preset did not generate real native hatch targets");
                record("lv-preset-target", targetTag(target));
                pending = fixture.request(() -> {
                    previous = vacateDifferences(previous, target);
                    fixture.supply(materials(target), fullMatrix);
                    return null;
                });
                screenshot = imageName("lv-preset-target");
                next();
            }
            case 9 -> {
                pending = fixture.request(() -> {
                    fixture.watch(points(target, true), "PRESET_BUILD");
                    before = fixture.resources();
                    plannedDelta = prepareDelta(previous, target);
                    return before;
                });
                next();
            }
            case 10 -> {
                if (!submit(HologramStockNativeWire.Operation.BUILD)) return false;
                next();
            }
            case 11 -> {
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 12 -> {
                compareWorld(lastAudit, target);
                compareResources(before, lastAudit.getCompoundTag("resources"), plannedDelta);
                firstHatchSkins(lastAudit, target, previous);
                record("preset-build-immediate-world", lastAudit);
                next();
            }
            case 13 -> {
                if (pending == null) pending = fixture.request(this::audit);
                if (!lastAudit.getCompoundTag("controller")
                    .getBoolean("naturalFormed")) return false;
                compareWorld(lastAudit, target);
                if ((formedReopenSlice || coilSlice || sharedCoilSlice) && !formedLvCoilProof(lastAudit)) return false;
                if (formedReopenSlice) {
                    record("preset-build-naturally-formed-world", lastAudit);
                    formedReopenBefore = lastAudit;
                    formedReopenBeginCount = wire.beginCount();
                    pending = fixture.request(() -> {
                        fixture.watchWithSentinels(points(target, true), "FORMED_EBF_REOPEN");
                        return audit();
                    });
                    formedReopen = startFormedReopen(mc);
                    since = System.nanoTime();
                    return false;
                }
                if (demolitionPreviewSlice) {
                    record("preset-build-naturally-formed-world", lastAudit);
                    demolitionPreviewProbe.stage(points(target, true), screen);
                    phase = 70;
                    since = System.nanoTime();
                    return false;
                }
                if (coilSlice || sharedCoilSlice) {
                    require(
                        lastAudit.getCompoundTag("controller")
                            .getInteger("front")
                            == current().facing.getDirection()
                                .ordinal(),
                        "The naturally formed LV furnace did not retain its setup facing");
                    if (!openedFormedEbf) {
                        previous = target;
                        openingFormedEbf = true;
                        return false;
                    }
                    if (!targetReady("FORMED")) return false;
                    require(
                        submittedBegin != null && wire.beginCount() == submittedBegin.ordinal,
                        "The real formed EBF right click issued another business BEGIN");
                    report.put("formedReopenObserved", true);
                    report.put("formedSourceCoilCount", lastAudit.getInteger("nativeElectricBlastFurnaceCoilCount"));
                    report.put("formedSourceCoilHeat", lastAudit.getString("nativeElectricBlastFurnaceCoilHeat"));
                } else if (!formedTargetReady()) return false;
                record("preset-build-naturally-formed-world", lastAudit);
                if (sharedCoilSlice) {
                    sharedCoilProbe = new HologramEbfSharedCoilProbe(
                        fixture,
                        sharedCoilFixture,
                        wire,
                        points(target, true),
                        report);
                    phase = 69;
                    ticks = 0;
                    since = System.nanoTime();
                    return false;
                }
                if (coilSlice) {
                    coilOriginal = lastAudit;
                    phase = 60;
                    ticks = 0;
                    since = System.nanoTime();
                    return false;
                }
                if (ebfActionsSlice) {
                    phase = 42;
                    ticks = 0;
                    since = System.nanoTime();
                    return false;
                }
                if (!fullMatrix && !ebfRepairSlice) {
                    report.put("ebfSlicePassed", true);
                    report.put("remainingMatrix", "NOT_RUN; this report cannot satisfy four-machine acceptance");
                    report.put("wire", wire.snapshot());
                    done = true;
                    write();
                    return true;
                }
                unchangedWorld = lastAudit;
                previous = target;
                next();
            }
            case 14 -> {
                List<Target> plain = new ArrayList<>();
                NBTTagList cells = lastAudit.getTagList("cells", 10);
                for (int i = 0; i < target.size(); i++) if (target.get(i).item != null && cells.getCompoundTagAt(i)
                    .getString("tileClass")
                    .isEmpty()) plain.add(target.get(i));
                require(plain.size() >= 2, "No reviewed real non-TE damage cells");
                Target missing = plain.get(0), wrong = plain.get(1);
                damaged = new ArrayList<>(target);
                damaged.set(target.indexOf(missing), new Target(missing, "minecraft:air", 0, null));
                damaged.set(
                    target.indexOf(wrong),
                    new Target(
                        wrong,
                        "minecraft:cobblestone",
                        0,
                        new ItemStack(net.minecraft.init.Blocks.cobblestone)));
                pending = fixture.request(() -> {
                    NBTTagCompound result = fixture.damage(missing.position(), wrong.position());
                    result.setTag("actualAfter", fixture.cells(new int[][] { missing.position(), wrong.position() }));
                    result.setTag("controllerAfter", fixture.controller());
                    actualDamage = (NBTTagCompound) result.copy();
                    record("explicit-fixture-damage", result);
                    return result;
                });
                next();
            }
            case 15 -> {
                if (pending == null) pending = fixture.request(this::audit);
                if (lastAudit.getCompoundTag("controller")
                    .getBoolean("naturalFormed") || !targetReady("UNFORMED")) return false;
                record("damage-naturally-unformed-world", lastAudit);
                record("damage-unformed-native-ui", screen.ui.session.state().data);
                require(
                    !screen.nativeActionBlocker(HologramStockNativeWire.Operation.REPLACE)
                        .isEmpty()
                        && !screen.nativeActionBlocker(HologramStockNativeWire.Operation.DEMOLISH)
                            .isEmpty(),
                    "Damaged UNFORMED body permits replacement or demolition");
                conflictBefore = lastAudit;
                pending = fixture.request(() -> {
                    fixture.supply(materials(target), fullMatrix);
                    before = fixture.resources();
                    return before;
                });
                phase = 46;
                ticks = 0;
                since = System.nanoTime();
            }
            case 16 -> {
                if (!submit(HologramStockNativeWire.Operation.BUILD)) return false;
                next();
            }
            case 17 -> {
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 18 -> {
                compareWorld(lastAudit, target);
                compareResources(before, lastAudit.getCompoundTag("resources"), plannedDelta);
                retainedTiles(unchangedWorld, lastAudit);
                record("damage-build-world", lastAudit);
                next();
            }
            case 19 -> {
                if (pending == null) pending = fixture.request(this::audit);
                if (!lastAudit.getCompoundTag("controller")
                    .getBoolean("naturalFormed") || !formedTargetReady()) return false;
                compareWorld(lastAudit, target);
                retainedTiles(unchangedWorld, lastAudit);
                record("damage-build-naturally-formed-world", lastAudit);
                record("damage-build-formed-native-ui", screen.ui.session.state().data);
                if (ebfRepairSlice) {
                    report.put("ebfRepairSlicePassed", true);
                    report.put("wire", wire.snapshot());
                    done = true;
                    observationEvidence();
                    write();
                    return true;
                }
                unchangedWorld = lastAudit;
                editPhase = 0;
                sourcePhase = 0;
                channelIndex = 0;
                next();
            }
            case 20 -> {
                if (!changedTarget()) return false;
                next();
            }
            case 21 -> {
                rejectFailedNativeTarget("MV preset replacement");
                if (!targetReady("FORMED") || !screen.ui.session.state().data.getBoolean("presetActive")
                    || screen.ui.session.state().data.getInteger("hatchTier") != 2) return false;
                require(
                    screen.ui.session.state().data.getBoolean("hatchDowngrade"),
                    "MV preset lost allowed downgrade");
                if (aeRecoveryReplace() && !sources(false)) return false;
                target = freeze();
                requireMixedMvHatches(target);
                require(
                    !targetTag(previous).equals(targetTag(target)),
                    "Main/channel/MV preset change did not change rendered target");
                record("changed-native-render-target", targetTag(target));
                pending = fixture.request(() -> {
                    NBTTagCompound snapshot = audit();
                    sameWorld(unchangedWorld, snapshot);
                    fixture.supply(materials(target), true);
                    fixture.watch(points(target, true), "REPLACE");
                    before = fixture.resources();
                    plannedDelta = prepareDelta(previous, target);
                    return before;
                });
                screenshot = imageName("changed-target");
                next();
            }
            case 22 -> {
                if (!submit(HologramStockNativeWire.Operation.REPLACE)) return false;
                next();
            }
            case 23 -> {
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 24 -> {
                compareWorld(lastAudit, target);
                compareResources(before, lastAudit.getCompoundTag("resources"), plannedDelta);
                if (aeRecoveryReplace()) {
                    compareAeOnly(
                        before,
                        lastAudit.getCompoundTag("resources"),
                        plannedDelta,
                        "AE-only REPLACE with AE recovery");
                    report.put("aeReplacementRecovered", true);
                }
                firstHatchSkins(lastAudit, target, previous);
                record("replacement-world", lastAudit);
                previous = target;
                if (current().spec == HologramFourMachineSpec.EBF && !aeCycle) {
                    phase = 30;
                    ticks = 0;
                    since = System.nanoTime();
                } else next();
            }
            case 25 -> {
                if (pending == null) pending = fixture.request(this::audit);
                boolean formed = lastAudit.getCompoundTag("controller")
                    .getBoolean("naturalFormed");
                if (!formed || !formedTargetReady()) return false;
                require(
                    !screen.nativeActionBlocker(HologramStockNativeWire.Operation.BUILD)
                        .isEmpty(),
                    "FORMED body unexpectedly permits BUILD");
                compareWorld(lastAudit, target);
                screen.ui.preview.clearSelection();
                pending = fixture.request(() -> {
                    expectedDrops = fixture.expectedDrops(points(target, true));
                    fixture.watch(points(target, true), "DEMOLISH");
                    before = fixture.resources();
                    return before;
                });
                next();
            }
            case 26 -> {
                if (!submit(HologramStockNativeWire.Operation.DEMOLISH)) return false;
                next();
            }
            case 27 -> {
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 28 -> {
                for (int i = 0; i < lastAudit.getTagList("cells", 10)
                    .tagCount(); i++) {
                    NBTTagCompound cell = lastAudit.getTagList("cells", 10)
                        .getCompoundTagAt(i);
                    require(
                        "minecraft:air".equals(cell.getString("block")) && cell.getString("tileClass")
                            .isEmpty(),
                        "Whole demolition left body block or orphan TE");
                }
                require(
                    "minecraft:air".equals(
                        lastAudit.getCompoundTag("controller")
                            .getString("block"))
                        && lastAudit.getCompoundTag("controller")
                            .getString("tileClass")
                            .isEmpty(),
                    "Whole demolition left controller or orphan TE");
                compareResources(
                    before,
                    lastAudit.getCompoundTag("resources"),
                    readCounts(expectedDrops.getTagList("items", 10)));
                compareDelivery(
                    before,
                    lastAudit.getCompoundTag("resources"),
                    readCounts(expectedDrops.getTagList("items", 10)),
                    aeCycle);
                controllerLast(lastAudit);
                record(aeCycle ? "formed-demolished-to-AE" : "formed-demolished-to-inventory", lastAudit);
                next();
            }
            case 29 -> {
                Map<String, Object> finished = new LinkedHashMap<>();
                finished.put("machine", current().spec.key);
                finished.put("orientation", current().facing.toString());
                finished.put(
                    "cycle",
                    ebfActionsSlice ? "THREE_ACTIONS_TO_INVENTORY"
                        : aeCycle ? "FORMED_TO_AE" : "FULL_CHAIN_TO_INVENTORY");
                finished.put("passed", true);
                caseResults.add(finished);
                mc.displayGuiScreen(null);
                if (ebfActionsSlice) {
                    report.put("ebfActionsSlicePassed", true);
                    report.put(
                        "remainingMatrix",
                        "NOT_RUN: damaged-body rejection, other machines/orientations, AE and changed replacement");
                    report.put("wire", wire.snapshot());
                    done = true;
                    write();
                    return true;
                }
                if (!aeCycle) aeCycle = true;
                else {
                    aeCycle = false;
                    caseIndex++;
                }
                if (caseIndex >= cases.size()) {
                    require(
                        wire.failure()
                            .isEmpty(),
                        wire.failure());
                    report.put("allActionsPassed", true);
                    report.put("wire", wire.snapshot());
                    done = true;
                    write();
                    return true;
                }
                previous = new ArrayList<>();
                target = null;
                submitPhase = 0;
                sourcePhase = 0;
                editPhase = 0;
                disabledActionIndex = 0;
                pending = fixture.request(() -> fixture.stageController(current().spec, current().facing));
                phase = 0;
                ticks = 0;
                since = System.nanoTime();
            }
            case 30 -> {
                if (!present("control.94")) {
                    click("launcher.4");
                    return false;
                }
                click("control.94");
                next();
            }
            case 31 -> {
                if (!present("control.107")) return false;
                click("control.107");
                next();
            }
            case 32 -> {
                if (screen.ui.session.state().data.getBoolean("presetActive") || !targetReady("FORMED")) return false;
                target = freeze();
                requireOptionalFreeEbf(target);
                record("preset-cleared-casing-target", targetTag(target));
                pending = fixture.request(() -> {
                    fixture.supply(materials(target), true);
                    fixture.watch(points(target, true), "CLEAR_PRESET_REPLACE");
                    before = fixture.resources();
                    plannedDelta = prepareDelta(previous, target);
                    return before;
                });
                screenshot = imageName("cleared-preset-target");
                next();
            }
            case 33 -> {
                if (!submit(HologramStockNativeWire.Operation.REPLACE)) return false;
                next();
            }
            case 34 -> {
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 35 -> {
                compareWorld(lastAudit, target);
                requireOptionalFreeEbf(target);
                compareResources(before, lastAudit.getCompoundTag("resources"), plannedDelta);
                compareAeOnly(
                    before,
                    lastAudit.getCompoundTag("resources"),
                    plannedDelta,
                    "AE-only CLEAR_PRESET_REPLACE with AE recovery");
                if (lastAudit.getCompoundTag("controller")
                    .getBoolean("naturalFormed") || !targetReady("UNFORMED")) {
                    pending = fixture.request(this::audit);
                    return false;
                }
                record("preset-cleared-physical-casing-unformed", lastAudit);
                report.put("presetClearedToCasing", true);
                previous = target;
                if (!present("control.94")) {
                    click("launcher.4");
                    return false;
                }
                click("control.94");
                next();
            }
            case 36 -> {
                if (!selectBasePreset(2)) return false;
                next();
            }
            case 37 -> {
                if (!present("control.106")) return false;
                if (!allowPresetDowngrade()) return false;
                click("control.106");
                next();
            }
            case 38 -> {
                rejectFailedNativeTarget("Reapplied MV preset");
                if (!screen.ui.session.state().data.getBoolean("presetActive") || !targetReady("UNFORMED"))
                    return false;
                require(
                    screen.ui.session.state().data.getInteger("hatchTier") == 2
                        && screen.ui.session.state().data.getBoolean("hatchDowngrade"),
                    "Reapplied MV preset lost tier or allowed downgrade");
                target = freeze();
                requireMixedMvHatches(target);
                long hatches = target.stream()
                    .filter(Target::hatch)
                    .count();
                require(hatches >= 6, "Reapplied MV preset has no optional native hatches");
                pending = fixture.request(() -> {
                    previous = vacateDifferences(previous, target);
                    fixture.supply(materials(target), true);
                    fixture.watch(points(target, true), "REAPPLY_PRESET_BUILD");
                    before = fixture.resources();
                    plannedDelta = prepareDelta(previous, target);
                    return before;
                });
                screenshot = imageName("reapplied-preset-target");
                next();
            }
            case 39 -> {
                if (!submit(HologramStockNativeWire.Operation.BUILD)) return false;
                next();
            }
            case 40 -> {
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 41 -> {
                compareWorld(lastAudit, target);
                compareResources(before, lastAudit.getCompoundTag("resources"), plannedDelta);
                firstHatchSkins(lastAudit, target, previous);
                if (!lastAudit.getCompoundTag("controller")
                    .getBoolean("naturalFormed") || !formedTargetReady()) {
                    pending = fixture.request(this::audit);
                    return false;
                }
                record("preset-reapplied-build-naturally-formed", lastAudit);
                report.put("presetRepairedAfterClear", true);
                previous = target;
                phase = 25;
                ticks = 0;
                since = System.nanoTime();
            }
            case 42 -> {
                if (!targetReady("FORMED")) return false;
                require(
                    !screen.nativeActionBlocker(HologramStockNativeWire.Operation.BUILD)
                        .isEmpty(),
                    "FORMED native gate enabled BUILD");
                require(
                    screen.nativeActionSelectionBlocker(HologramStockNativeWire.Operation.REPLACE)
                        .isEmpty()
                        && screen.nativeActionSelectionBlocker(HologramStockNativeWire.Operation.DEMOLISH)
                            .isEmpty(),
                    "FORMED native gate did not enable replacement and demolition");
                // A formed controller can show the optional-free proposal. It is not a receipt for the paid build.
                requireUnchangedProposal(freeze());
                previous = target;
                pending = fixture.request(() -> {
                    unchangedWorld = audit();
                    compareWorld(unchangedWorld, target);
                    fixture.watch(points(target, true), "UNCHANGED_REPLACE");
                    before = fixture.resources();
                    plannedDelta = prepareDelta(target, target);
                    require(plannedDelta.isEmpty(), "Unchanged replacement unexpectedly has a material delta");
                    return before;
                });
                screenshot = imageName("formed-gates-and-unchanged-target");
                next();
            }
            case 43 -> {
                if (!present("control.1721")) {
                    if (!screen.ui.shell.dockExpanded() || screen.ui.shell.dockPage() != 3) click("launcher.3");
                    return false;
                }
                beginsBefore = wire.beginCount();
                click("control.1721");
                next();
            }
            case 44 -> {
                require(
                    screen.nativeControllerState()
                        .action() == HologramStockNativeWire.Operation.REPLACE
                        && !screen.nativeActionBlocker(HologramStockNativeWire.Operation.REPLACE)
                            .isEmpty()
                        && !screen.stockNativePending()
                        && wire.beginCount() == beginsBefore,
                    "An unchanged replacement is not actionable before a part or channel is changed");
                report.put("unchangedReplaceBlockedBeforeBegin", true);
                pending = fixture.request(this::audit);
                next();
            }
            case 45 -> {
                compareWorld(lastAudit, target);
                retainedTiles(unchangedWorld, lastAudit);
                compareResources(before, lastAudit.getCompoundTag("resources"), plannedDelta);
                require(
                    lastAudit.getCompoundTag("worldWrites")
                        .getBoolean("complete"),
                    "Unchanged replacement write trace is incomplete; zero writes cannot be proved");
                require(
                    lastAudit.getCompoundTag("worldWrites")
                        .getTagList("writes", 10)
                        .tagCount() == 0,
                    "Unchanged replacement performed physical block writes");
                record("unchanged-replace-zero-writes-zero-materials", lastAudit);
                phase = 25;
                ticks = 0;
                since = System.nanoTime();
            }
            case 46 -> {
                if (!submit(HologramStockNativeWire.Operation.BUILD)) return false;
                next();
            }
            case 47 -> {
                if (!conflictRefused()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 48 -> {
                sameWorld(conflictBefore, lastAudit);
                compareResources(before, lastAudit.getCompoundTag("resources"), new LinkedHashMap<>());
                record("conflicting-build-refused-without-world-or-material-changes", lastAudit);
                pending = fixture.request(() -> {
                    damaged = vacateDifferences(damaged, target);
                    fixture.watch(points(target, true), "DAMAGE_BUILD_AFTER_EXPLICIT_FIXTURE_CLEAR");
                    before = fixture.resources();
                    plannedDelta = prepareDelta(damaged, target);
                    return before;
                });
                phase = 16;
                ticks = 0;
                since = System.nanoTime();
            }
            case 56 -> {
                if (pendingFundingCounts == null) pendingFundingCounts = fundingCounts();
                if (!submit(HologramStockNativeWire.Operation.BUILD)) return false;
                next();
            }
            case 57 -> {
                if (survivalSample == 2 ? !shortageRefused() : !completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 58 -> {
                verifySurvivalPreflight();
                if (++survivalSample == 3) {
                    report.put("survivalPreflightPassed", true);
                    return true;
                }
                if (mc.currentScreen == screen) mc.displayGuiScreen(null);
                screen = null;
                pendingFundingCounts = null;
                pending = fixture.request(() -> {
                    fixture.vacateSurvivalPreflightCell(survivalGap.position());
                    return null;
                });
                phase = 0;
                ticks = 0;
                since = System.nanoTime();
            }
            case 60 -> {
                if (!sources(true, false)) return false;
                if (!targetReady("FORMED")) return false;
                coilPreviewBaseline = freeze();
                if (!coilBaseline) coilWorldWitness = new HologramEbfCoilWorldWitness(mc);
                coilChannels = (NBTTagCompound) screen.ui.session.state().data.getCompoundTag("channels")
                    .copy();
                require(
                    coilChannels.getInteger("coil") <= 1,
                    "Fresh formed EBF should use the native default LV channel");
                coilChannels.setInteger("coil", 2);
                next();
            }
            case 61 -> {
                if (!changeCoilTarget()) return false;
                target = verifiedCoilWorldTarget(freeze());
                pending = fixture.request(() -> {
                    fixture
                        .watchWithSentinels(points(target, true), coilBaseline ? "BASELINE_REFUSAL" : "COIL_SHORTAGE");
                    int funded = coilBaseline ? COIL_COUNT : COIL_COUNT - 1;
                    before = fundCoils(funded, funded);
                    NBTTagCompound live = audit();
                    sameWorld(coilOriginal, live);
                    plannedDelta = prepareDelta(previous, target);
                    require(
                        plannedDelta.equals(expectedCoilLedger()),
                        "Native drop oracle disagreed with exact coil refund");
                    return live;
                });
                next();
            }
            case 69 -> {
                if (!sharedCoilProbe.advance(screen, this::present, this::click)) return false;
                return finishCoils("ebfSharedCoilRefusalPassed");
            }
            case 62 -> {
                if (coilBaseline) {
                    if (!observeBaselineCoilRefusal()) return false;
                } else if (!submit(HologramStockNativeWire.Operation.REPLACE)) return false;
                next();
            }
            case 63 -> {
                if (coilBaseline || coilShortageDisabled) {
                    require(wire.beginCount() == coilBeginsBefore, "A disabled coil action issued a business BEGIN");
                    require(!screen.stockNativePending(), "A disabled coil action started work");
                    if (coilBaseline) {
                        require(
                            !screen.ui.review.materialDialogOpen() && screen.nativeControllerState()
                                .action() == HologramStockNativeWire.Operation.BUILD,
                            "The refused baseline command opened construction review or changed the operation");
                        require(
                            screen.ui.session.notice.equals(report.get("coilBaselineRefusal")),
                            "The native replacement shortcut did not show the production refusal");
                    }
                } else if (!coilShortageRefused()) return false;
                report.put(
                    coilBaseline ? "coilBaselineBeginCount" : "coilShortageBeginCount",
                    coilBaseline || coilShortageDisabled ? 0 : 1);
                pending = fixture.request(this::audit);
                next();
            }
            case 64 -> {
                verifyUnchangedCoilAttempt();
                if (coilBaseline) return finishCoils("ebfCoilBaselineRefusalPassed");
                editPhase = 0;
                coilModePressedAt = 0;
                coilModePressedFrame = -1;
                coilChannelsPressed = false;
                pending = fixture.request(() -> {
                    before = fundCoils(1, COIL_COUNT);
                    fixture.watchWithSentinels(points(target, true), "COIL_REPLACE");
                    return before;
                });
                next();
            }
            case 65 -> {
                if (submitPhase == 0 && !changeCoilTarget()) return false;
                if (!submit(HologramStockNativeWire.Operation.REPLACE)) return false;
                next();
            }
            case 66 -> {
                if (!coilWorldWitness.resumeAfterActiveFrames()) {
                    var early = nativeTerminal();
                    require(early == null, "Coil job ended before the active closed-workbench render sample: " + early);
                    return false;
                }
                if (!completed()) return false;
                pending = fixture.request(this::audit);
                next();
            }
            case 67 -> {
                if (!lastAudit.getCompoundTag("controller")
                    .getBoolean("naturalFormed")
                    || !HeatingCoilLevel.MV.name()
                        .equals(lastAudit.getString("nativeElectricBlastFurnaceCoilHeat"))) {
                    pending = fixture.request(this::audit);
                    return false;
                }
                verifyReplacedCoils();
                report.put("ebfCoilWorldRender", coilWorldWitness.receipt());
                return finishCoils("ebfCoilReplacementPassed");
            }
            default -> throw new IllegalStateException("Unknown new runtime phase");
        }
        return false;
    }

    private boolean measureFormedReopen() throws Exception {
        if (!formedReopenAuditQueued) {
            if (!formedReopen.advance()) return false;
            pending = fixture.request(this::audit);
            formedReopenAuditQueued = true;
            return false;
        }
        require(wire.beginCount() == formedReopenBeginCount, "Measured right click issued a business BEGIN");
        requireStableCell(formedReopenBefore.getCompoundTag("controller"), lastAudit.getCompoundTag("controller"));
        sameWorld(formedReopenBefore, lastAudit);
        compareResources(
            formedReopenBefore.getCompoundTag("resources"),
            lastAudit.getCompoundTag("resources"),
            java.util.Collections.emptyMap());
        var trace = lastAudit.getCompoundTag("worldWrites");
        require(
            trace.getBoolean("complete") && trace.getTagList("writes", 10)
                .tagCount() == 0,
            "Measured right click wrote a watched world cell");
        require(
            lastAudit.getBoolean("nativeCoilRecoveryClear") && formedLvCoilProof(lastAudit),
            "Measured right click altered native EBF formation or recovery");
        report.put("ebfFormedReopenTiming", formedReopen.receipt());
        report.put("formedReopenBusinessBegins", 0);
        report.put("formedReopenWorldWrites", 0);
        return finishCoils("ebfFormedReopenTimingPassed");
    }

    private void recordDemolitionPreviewProgress(boolean initial) throws Exception {
        String nextStep = demolitionPreviewProbe.progressPhase(initial);
        if (nextStep.equals(demolitionProgressPhase)) return;
        demolitionProgressPhase = nextStep;
        since = System.nanoTime();
        report.put("demolitionPreviewStep", nextStep);
        write();
    }

    private void verifyCenterUi(Minecraft mc) throws Exception {
        if (mc.theWorld == null || mc.thePlayer == null) return;
        NBTTagCompound expected = centerEvidence;
        if (expected == null) return;
        if (previewMeasurements != null && previewMeasurements.leadingFile(mc, expected)) return;
        if (centerMeasurementPending) {
            centerUiVerified = previewMeasurements.tick(mc, expected);
            if (centerUiVerified) report.put("previewMeasurementPassed", true);
            return;
        }
        int x = expected.getInteger("anchorX"), y = expected.getInteger("anchorY"), z = expected.getInteger("anchorZ");
        if (screen == null) {
            var tile = mc.theWorld.getTileEntity(x, y, z);
            // Chunk TE creation can precede GregTech's initial machine packet. As in the EBF
            // phase, open only after the real native identity exists; do not freeze an ID=0 context.
            if (!(tile instanceof gregtech.api.metatileentity.BaseMetaTileEntity base)
                || base.getMetaTileID() != expected.getInteger("controllerId")
                || base.getMetaTileEntity() == null) return;
            wire = new HologramFourMachineWireAudit(mc);
            if (previewMeasurements != null) previewMeasurements.opening("center-first");
            screen = HologramScreen
                .localController(tile, 0, net.minecraftforge.common.util.ForgeDirection.NORTH.ordinal());
            if (previewMeasurements != null) previewMeasurements.observe(screen);
            initialOpenAt = System.nanoTime();
            GuiScreen previous = mc.currentScreen;
            screenVisit.open(screen, () -> screen.openFrom(previous));
            return;
        }
        HologramState state = screen.ui.session.state();
        if (screen.ui.tutorial.active()) {
            if (screenVisit.takeTutorialExit(screen, true))
                HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
            return;
        }
        if (!HologramPreviewMeasurements.formedTargetReady(state)) return;
        require(
            state.data.getCompoundTag("channels")
                .getInteger("ore_center_sectors") == expected.getInteger("nativePreparationSectorCount"),
            "Formed center target did not use the cached sector count");
        require(
            state.cells.size() == expected.getInteger("targetCellCount"),
            "Center UI target was truncated or included neighbor cells");
        if (!centerUiAssembled) {
            require(
                HologramStockNativeWire.VERSION < 11 || !state.data.hasKey("nativeTargetDigest"),
                "First formed geometry leaked obsolete construction digest state");
            centerUiAssembled = true;
            report.put("centerUi", state.data.toString());
            screenshot = "center-neighbor-complete-native-target";
            return;
        }
        if (screenshot != null) return;
        if (!centerMeasured) {
            if (previewMeasurements != null) previewMeasurements.completed(state, expected);
            report.put("centerOpenToCompleteNaturalFrameNanos", System.nanoTime() - initialOpenAt);
            centerMeasured = true;
        }
        // The first back action can close just the dock. A later tick must not request its review again.
        if (inspectCenterMaterials && !centerReviewBlocked) centerReviewBlocked = blockedNoChangePreview(state);
        boolean inspect = inspectCenterMaterials && !centerReviewBlocked;
        if (inspect && !centerReviewOpened) {
            if (!present("control.50")) {
                if (!present("launcher.8")) return;
                if (!centerReviewLauncherUsed) {
                    click("launcher.8");
                    centerReviewLauncherUsed = true;
                }
                return;
            }
            centerReviewStarted = System.nanoTime();
            click("control.50");
            centerReviewOpened = true;
            return;
        }
        if (inspect && !centerReviewPrepared) {
            var pane = screen.ui.review.localFrame();
            if (!screen.ui.review.materialDialogOpen() || pane == null || !pane.ready()) return;
            report.put("centerExplicitReviewWaitNanos", System.nanoTime() - centerReviewStarted);
            report.put("centerExplicitReviewVersion", state.data.getLong("nativeTargetRevision"));
            report.put("centerExplicitReviewConfirmAvailable", screen.ui.review.localSubmitAvailable());
            centerReviewPrepared = true;
        }
        if (screen.ui.review.materialDialogOpen()) {
            if (!present("materials.control.54")) return;
            click("materials.control.54");
            return;
        }
        if (mc.currentScreen == screen) {
            if (Boolean.getBoolean("gtmb.testlab.dedupTiming")) mc.displayGuiScreen(null);
            else HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
        }
        if (mc.currentScreen == screen) return;
        require(mc.currentScreen == null, "Center native workspace did not return to the owned world");
        report.put("centerOpenToNaturalGuiPostNanos", report.get("initialOpenToNaturalGuiPostNanos"));
        initialOpenAt = 0;
        initialGuiPostObserved = false;
        screen = null;
        centerMeasurementPending = previewMeasurements != null;
        centerUiVerified = previewMeasurements == null;
        report.put("centerCompleteNaturalFrame", true);
    }

    private volatile NBTTagCompound lastAudit, actualDamage;

    private static long[] fundingCounts() {
        return com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit.snapshot();
    }

    private boolean shortageRefused() {
        if (submittedBegin == null) submittedBegin = wire.beginAfter(beginsBefore);
        if (submittedBegin == null) return false;
        var reply = wire.latest(submittedBegin.request);
        if (reply == null || reply.phase() == HologramStockNativeWire.Phase.ACCEPTED
            || reply.phase() == HologramStockNativeWire.Phase.ACTIVE) return false;
        require(
            wire.beginCount() == beginsBefore + 1 && reply.placed() == 0
                && (reply.phase() == HologramStockNativeWire.Phase.STOPPED
                    || reply.phase() == HologramStockNativeWire.Phase.REFUSED)
                && reply.reason()
                    .contains("材料来源不足"),
            "Expected a real pre-write shortage refusal: " + reply);
        record("native-survival-shortage", reply.toString());
        return true;
    }

    private void verifySurvivalPreflight() {
        var audit = lastAudit.getCompoundTag("worldWrites");
        boolean shortage = survivalSample == 2;
        require(audit.getBoolean("complete"), "Survival write trace incomplete");
        int writes = audit.getTagList("writes", 10)
            .tagCount();
        require(shortage ? writes == 0 : writes > 0, "Unexpected number of observed survival writes: " + writes);
        if (!shortage) compareWorld(lastAudit, target);
        var debit = new LinkedHashMap<NBTTagCompound, Long>();
        if (!shortage)
            for (var item : materials(survivalSample == 0 ? target : java.util.Collections.singletonList(survivalGap)))
                debit.merge(HologramFourMachineWorldAudit.identity(item), -1L, Long::sum);
        var after = lastAudit.getCompoundTag("resources");
        compareResources(before, after, debit);
        require(
            !after.getBoolean("actorCreative") && !after.getBoolean("actorCanOp2"),
            "Preflight used the wrong real actor");
        require(
            survivalMaterialFirstFrame > 0 && survivalMaterialFirstFrameReady,
            "Settled survival target was not immediately confirmable on the first material frame");
        var delta = com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit
            .differences(pendingFundingCounts, fundingCounts());
        long checked = delta.get("STRUCTURE_FUNDING_CELL");
        long boundChecks = delta.get("STRUCTURE_FUNDING_BOUND");
        require(boundChecks > 0, "Real construction did not try the finalized material bound");
        require(
            survivalSample == 0 ? checked == 0 : checked > 0 && checked <= target.size(),
            "Unexpected precise preflight traversal count: " + checked);
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put(
            "case",
            java.util.Arrays.asList("upper-bound-covered", "upper-bound-short-actual-covered", "actual-short")
                .get(survivalSample));
        evidence.put("nativeRequest", submittedBegin.request.toString());
        evidence.put("preciseFundingCells", checked);
        evidence.put("fundingBoundCalls", boundChecks);
        evidence.put("observedWrites", writes);
        evidence.put(
            "expectedDebitedUnits",
            -debit.values()
                .stream()
                .mapToLong(Long::longValue)
                .sum());
        evidence.put("firstMaterialFrameNanos", survivalMaterialFirstFrame);
        evidence.put("firstMaterialFrameConfirmable", survivalMaterialFirstFrameReady);
        evidence.put("verifiedNoOpSurvival", true);
        evidence.put(
            "prepareReason",
            wire.latest(submittedBegin.request)
                .reason());
        survivalEvidence.add(evidence);
    }

    private List<Target> vacateDifferences(List<Target> actual, List<Target> wanted) throws Exception {
        Map<String, Target> desired = new LinkedHashMap<>();
        for (Target cell : wanted) desired.put(cell.key(), cell);
        List<int[]> positions = new ArrayList<>();
        List<Target> result = new ArrayList<>(actual.size());
        for (Target cell : actual) {
            Target next = desired.get(cell.key());
            if (cell.item != null && next != null && !cell.same(next)) {
                positions.add(cell.position());
                result.add(new Target(cell, "minecraft:air", 0, null));
            } else result.add(cell);
        }
        if (!positions.isEmpty()) record(
            "explicit-owned-fixture-vacating-before-build",
            fixture.vacateBuildDifferences(positions.toArray(new int[positions.size()][])));
        return result;
    }

    private boolean conflictRefused() {
        if (submittedBegin == null) submittedBegin = wire.beginAfter(beginsBefore);
        if (submittedBegin == null) return false;
        require(
            submittedBegin.operation == HologramStockNativeWire.Operation.BUILD.wireId()
                && wire.beginCount() == beginsBefore + 1,
            "Conflict probe did not send exactly one real BUILD");
        var reply = wire.latest(submittedBegin.request);
        if (reply == null || reply.phase() == HologramStockNativeWire.Phase.ACCEPTED
            || reply.phase() == HologramStockNativeWire.Phase.ACTIVE) return false;
        require(
            reply.phase() == HologramStockNativeWire.Phase.REFUSED,
            "Conflicting BUILD was not explicitly refused: " + reply);
        if (!performance.completed(submittedBegin.request.toString())) return false;
        require(
            !HologramClientStockNative.OWNER.pendingHere(HologramClientStockNative.context(Minecraft.getMinecraft())),
            "Refused conflict BUILD retained business ownership");
        record("actual-conflicting-build-refusal", reply.toString());
        return true;
    }

    /** Read-only evidence from the existing server audit and actual client state; never manufactures a stage. */
    private void observationEvidence() {
        NBTTagCompound audit = lastAudit, damage = actualDamage;
        if (audit != null) {
            report.put("lastAudit", audit.toString());
            report.put(
                "serverNaturalFormed",
                audit.getCompoundTag("controller")
                    .getBoolean("naturalFormed"));
            report.put(
                "lastServerController",
                audit.getCompoundTag("controller")
                    .toString());
        }
        if (damage != null) report.put("actualDamage", damage.toString());
        if (screen != null) {
            NBTTagCompound state = screen.ui.session.state().data;
            report.put("uiNativeStage", state.getString("nativeStage"));
            report.put("uiNativeTargetReady", state.getBoolean("nativeTargetReady"));
            report.put("uiCapturePending", state.getBoolean("capturePending"));
            report.put("uiNativeTargetRevision", state.getLong("nativeTargetRevision"));
        }
    }

    private void reopenFormedEbf(Minecraft mc) throws Exception {
        if (mc.currentScreen == screen) {
            HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
            return;
        }
        require(mc.currentScreen == null, "A competing GUI obscured the formed controller world click");
        int[] p = fixture.anchor();
        if (!(mc.theWorld.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity base)
            || base.getMetaTileID() != current().spec.controllerId
            || base.getMetaTileEntity() == null) return;
        require(
            mc.thePlayer.inventory.currentItem == fixture.toolSlot() && mc.thePlayer.getHeldItem() != null
                && mc.thePlayer.getHeldItem()
                    .getItem() == ProjectorRegistry.projector,
            "Owned projector is not held for the formed controller click");
        var hit = mc.objectMouseOver;
        HologramScreen reopened;
        try {
            reopened = HologramColdOpenTiming.nativeControllerClick(
                mc,
                p[0],
                p[1],
                p[2],
                current().facing.getDirection()
                    .ordinal(),
                at -> {});
        } finally {
            mc.objectMouseOver = hit;
        }
        require(reopened != screen, "The native world click reused the previous controller screen");
        screen = reopened;
        screenVisit.open(screen, () -> {});
        tutorialObservedActive = null;
        openingFormedEbf = false;
        openedFormedEbf = true;
        record("formed-ebf-native-world-reopen", lastAudit.getCompoundTag("controller"));
    }

    private FormedReopen startFormedReopen(Minecraft mc) throws ReflectiveOperationException {
        var type = Class.forName("com.miaokatze.gtmb.client.hologram.HologramFormedEbfReopenTiming");
        return (FormedReopen) type
            .getDeclaredConstructor(
                Minecraft.class,
                Path.class,
                HologramScreen.class,
                int[].class,
                int.class,
                int.class,
                int.class)
            .newInstance(
                mc,
                output,
                screen,
                fixture.anchor(),
                current().facing.getDirection()
                    .ordinal(),
                fixture.toolSlot(),
                current().spec.controllerId);
    }

    interface FormedReopen extends AutoCloseable {

        boolean advance() throws Exception;

        void guiPost(GuiScreen gui, long frame) throws Exception;

        JsonObject receipt();

        @Override
        void close();
    }

    private boolean changeCoilTarget() throws Exception {
        if (coilBaseline) return changeBaselineCoilTarget();
        var state = screen.nativeControllerState();
        if (coilModePressedFrame >= 0) {
            var data = screen.ui.session.state().data;
            boolean selected = state.action() == HologramStockNativeWire.Operation.REPLACE
                && data.getInteger("nativeAction") == HologramStockNativeWire.Operation.REPLACE.uiIndex();
            if (nativeGuiFrame <= coilModePressedFrame || !selected) {
                require(
                    System.nanoTime() - coilModePressedAt < 10_000_000_000L,
                    "Enabled structure action was dispatched but did not select REPLACE: action=" + state.action()
                        + ", nativeStage="
                        + data.getString("nativeStage")
                        + ", status="
                        + data.getString("status")
                        + ", notice="
                        + screen.ui.session.notice);
                return false;
            }
            require(!screen.ui.shell.hasModalPanel(), "The Replace action opened a channel modal automatically");
            var evidence = new LinkedHashMap<String, Object>();
            evidence.put("dispatchFrame", coilModePressedFrame);
            evidence.put("observedFrame", nativeGuiFrame);
            evidence.put(
                "mode",
                state.action()
                    .name());
            evidence.put("channelsOpen", false);
            evidence.put("stage", data.getString("nativeStage"));
            record("native-coil-action-selected", evidence);
            coilModePressedFrame = -1;
        }
        if (coilModePressedAt == 0) {
            if (!targetReady("FORMED")) return false;
            if (!present("control.1721")) {
                click("launcher.3");
                return false;
            }
            var event = click("control.1721");
            require(Boolean.TRUE.equals(event.get("widgetEnabled")), "The real coil action button was disabled");
            // The native MUI screen consumes this command during its following update.
            coilModePressedFrame = nativeGuiFrame;
            coilModePressedAt = System.nanoTime();
            return false;
        }
        if (editPhase == 0) {
            if (readyCoilTarget() && !screen.ui.shell.hasModalPanel()) return true;
            if (!present("config.channels.close")) {
                if (coilChannelsPressed) return false;
                if (present("control.60")) {
                    click("control.60");
                    coilChannelsPressed = true;
                } else if (!screen.ui.shell.hasModalPanel() && screen.ui.shell.dockPage() != 3) click("launcher.3");
                return false;
            }
            int slot = visibleCoilSlot(
                screen.ui.config.capabilities(),
                screen.ui.config.drawerOffset,
                4,
                row -> "coil".equals(row.getString("id")));
            require(slot >= 0, "Native Channels did not expose the coil capability");
            String row = "config.capability.row." + slot;
            if (!present(row)) return false;
            click(row);
            editPhase++;
            return false;
        }
        if (editPhase == 1) {
            if (!"coil".equals(screen.ui.config.optionChannel)) return false;
            var options = screen.ui.config.capability("coil")
                .getTagList("options", 10);
            int slot = visibleCoilSlot(
                options,
                screen.ui.config.drawerOffset,
                7,
                row -> row.getBoolean("present") && row.getInteger("value") == 2);
            require(slot >= 0, "Native coil options did not expose channel value 2");
            String row = "config.option.row." + slot;
            if (!present(row)) return false;
            coilTierWireStart = wire.snapshot()
                .size();
            coilTierRequest = null;
            click(row);
            editPhase++;
            return false;
        }
        if (editPhase == 2 && !screen.ui.config.optionChannel.isEmpty()) return false;
        return closeCoilChannels();
    }

    static int visibleCoilSlot(NBTTagList rows, int offset, int pageSize, Predicate<NBTTagCompound> desired) {
        for (int slot = 0; slot < pageSize && offset + slot < rows.tagCount(); slot++)
            if (desired.test(rows.getCompoundTagAt(offset + slot))) return slot;
        return -1;
    }

    private boolean changeBaselineCoilTarget() throws Exception {
        if (editPhase == 0) {
            if (!present("control.60")) {
                click("launcher.3");
                return false;
            }
            click("control.60");
            editPhase++;
            return false;
        }
        if (editPhase == 1) {
            if (!present("control.67")) return false;
            screen.ui.config.channelNameField.setText("coil");
            screen.ui.config.channelValueField.setText("2");
            click("control.67");
            editPhase++;
            return false;
        }
        return closeCoilChannels();
    }

    private boolean closeCoilChannels() throws Exception {
        if (editPhase == 2) {
            if (coilBaseline) rejectFailedNativeTarget("EBF coil-only replacement");
            else if (!coilTierPrepared()) return false;
            if (!readyCoilTarget()) return false;
            click("config.channels.close");
            editPhase++;
            return false;
        }
        return !screen.ui.shell.hasModalPanel();
    }

    private boolean coilTierPrepared() {
        if (coilTierRequest == null) {
            var events = wire.snapshot();
            for (var event : events.subList(coilTierWireStart, events.size())) {
                if (!"C2S".equals(event.get("direction"))
                    || !Integer.valueOf(HologramStockNativeWire.Command.PREPARE.ordinal())
                        .equals(event.get("nativeCommand")))
                    continue;
                require(coilTierRequest == null, "Selecting a coil tier issued duplicate PREPARE requests");
                coilTierRequest = UUID.fromString((String) event.get("request"));
            }
        }
        if (coilTierRequest == null) return false;
        var reply = wire.latest(coilTierRequest);
        if (reply == null) return false;
        require(
            reply.phase() == HologramStockNativeWire.Phase.CAPABLE,
            "The server refused the selected coil tier: " + reply.phase() + " " + reply.reason());
        return true;
    }

    private boolean readyCoilTarget() {
        if (!targetReady("FORMED")) return false;
        var channels = screen.ui.session.state().data.getCompoundTag("channels");
        return coilBaseline ? coilChannels.equals(channels)
            : channels.getInteger("coil") == 2
                && screen.ui.session.state().data.getInteger("nativeReplacementCount") == COIL_COUNT;
    }

    private void requireUnchangedProposal(List<Target> proposed) {
        Map<String, Target> defaults = new LinkedHashMap<>(), paid = new LinkedHashMap<>();
        for (Target cell : defaultEbfTarget) defaults.put(cell.key(), cell);
        for (Target cell : target) paid.put(cell.key(), cell);
        int casingProposals = 0;
        for (Target cell : proposed) {
            Target original = defaults.remove(cell.key()), placed = paid.remove(cell.key());
            require(original != null && placed != null, "Proposal moved or repeated a paid cell: " + cell.key());
            if (cell.same(placed)) continue;
            require(
                placed.hatch() && !original.hatch() && cell.same(original),
                "Unexpected formed proposal at " + cell
                    .key() + " actual=" + cell.tag() + " paid=" + placed.tag() + " default=" + original.tag());
            casingProposals++;
        }
        require(defaults.isEmpty() && paid.isEmpty(), "Proposal omitted part of the paid footprint");
        record("formed-proposal-vs-paid-casings", casingProposals);
        record("formed-no-selection-proposal", targetTag(proposed));
    }

    private List<Target> verifiedCoilWorldTarget(List<Target> offered) {
        Map<String, Target> published = new LinkedHashMap<>();
        for (Target cell : offered) published.put(cell.key(), cell);
        Map<String, Target> baseline = new LinkedHashMap<>();
        for (Target cell : coilPreviewBaseline) baseline.put(cell.key(), cell);
        require(
            published.size() == baseline.size(),
            "A channel edit must keep the complete machine available for inspection");
        List<Target> expectedWorld = new ArrayList<>(previous.size());
        for (Target original : previous) {
            Target cell = published.remove(original.key());
            if (coilHeat(original) == HeatingCoilLevel.LV) {
                require(
                    cell != null && coilHeat(cell) == HeatingCoilLevel.MV && original.item != null && cell.item != null,
                    "The original native LV coordinate did not become a material-backed MV coil: " + original.key());
                if (coilSupply == null) {
                    coilSupply = cell.item.copy();
                    originalCoil = original.item.copy();
                }
                require(
                    itemIdentity(coilSupply).equals(itemIdentity(cell.item))
                        && itemIdentity(originalCoil).equals(itemIdentity(original.item)),
                    "Inconsistent native coil items");
                coilTargets.put(Arrays.toString(cell.position()), cell);
                expectedWorld.add(cell);
            } else {
                Target unchanged = baseline.get(original.key());
                require(
                    cell != null && unchanged != null && unchanged.same(cell) && unchanged.display.equals(cell.display),
                    "Coil planning changed a non-coil coordinate: " + original.key());
                expectedWorld.add(original);
            }
        }
        require(
            published.isEmpty() && coilTargets.size() == COIL_COUNT,
            "Expected exactly 16 persistent native coil coordinates");
        record("coil-only-target-delta", new ArrayList<>(coilTargets.keySet()));
        report.put("coilTargetCount", COIL_COUNT);
        return expectedWorld;
    }

    private static HeatingCoilLevel coilHeat(Target cell) {
        var block = net.minecraft.block.Block.getBlockFromName(cell.block);
        return block instanceof IHeatingCoil coil ? coil.getCoilHeat(cell.meta) : HeatingCoilLevel.None;
    }

    private static NBTTagCompound itemIdentity(ItemStack item) {
        return HologramFourMachineWorldAudit.identity(item);
    }

    private NBTTagCompound fundCoils(int supplied, int total) throws Exception {
        ItemStack items = coilSupply.copy();
        items.stackSize = supplied;
        fixture.supply(java.util.Collections.singletonList(items), false);
        NBTTagCompound resources = fixture.resources();
        require(
            inventoryCounts(resources).getOrDefault(itemIdentity(items), 0L) == total
                && !resources.getBoolean("actorCreative")
                && !resources.getBoolean("actorCanOp2"),
            "Exact finite survival/non-OP coil inventory could not be proved: " + total);
        return resources;
    }

    private Map<NBTTagCompound, Long> expectedCoilLedger() {
        Map<NBTTagCompound, Long> expected = new LinkedHashMap<>();
        expected.put(itemIdentity(coilSupply), -(long) COIL_COUNT);
        expected.put(itemIdentity(originalCoil), (long) COIL_COUNT);
        return expected;
    }

    private boolean observeBaselineCoilRefusal() {
        var commands = screen.ui.tools.commands();
        if (!commands.sceneAvailable() || screen.ui.shell.hasModalPanel()) return false;
        var operation = HologramStockNativeWire.Operation.REPLACE;
        String blocker = screen.nativeActionBlocker(operation);
        require(
            blocker.equals(HologramUiText.projectorOr("native.ui.construction_action_paused", "整机替换和拆除已暂停。")),
            "Baseline did not expose the expected production capability refusal: " + blocker);
        var binding = commands.get("modeReplace");
        require(
            binding != null && binding.key != Keyboard.KEY_NONE && binding.modifiers == 0,
            "Baseline requires the native unmodified replacement shortcut");
        require(!blocker.equals(screen.ui.session.notice), "Expected a fresh refusal from the replacement shortcut");
        coilBeginsBefore = wire.beginCount();
        record("baseline-replace-shortcut", Keyboard.getKeyName(binding.key));
        HologramMuiProbeInput.key(screen, (char) 0, binding.key);
        require(
            screen.nativeControllerState()
                .action() == HologramStockNativeWire.Operation.BUILD,
            "Disabled baseline action changed the live workbench operation");
        report.put("coilBaselineRefusal", blocker);
        return true;
    }

    private boolean coilMaterialQuote(int available) {
        var frame = screen.ui.review.localFrame();
        if (frame == null || !frame.ready()) return false;
        var rows = frame.rows()
            .getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            var item = com.miaokatze.gtmb.hologram.HologramMaterialQuote.readItem(row);
            if (item == null || !itemIdentity(coilSupply).equals(itemIdentity(item))) continue;
            if (!row.getBoolean("availableKnown") || row.getLong("available") != available) return false;
            require(
                Integer.toString(COIL_COUNT)
                    .equals(HologramMaterialReview.amount(row, "required"))
                    && Integer.toString(COIL_COUNT - available)
                        .equals(HologramMaterialReview.amount(row, "missing")),
                "Native material page did not quote the exact replacement coils: " + row);
            record("native-coil-material-quote-" + available, row);
            return true;
        }
        return false;
    }

    private boolean coilShortageRefused() {
        if (submittedBegin != null && submittedBegin.request.equals(performanceTerminal))
            return finishBusinessObservation();
        var reply = nativeTerminal();
        if (reply == null) return false;
        require(
            (reply.phase() == HologramStockNativeWire.Phase.REFUSED
                || reply.phase() == HologramStockNativeWire.Phase.STOPPED) && reply.placed() == 0
                && reply.reason()
                    .contains("材料来源不足"),
            "One missing coil did not return an explicit zero-write server refusal: " + reply);
        require(
            wire.beginCount() == beginsBefore + 1 && (submittedBegin.sources & 7) == 1,
            "Coil shortage did not exercise exactly one inventory-only BEGIN");
        if (HologramClientStockNative.OWNER.pendingHere(HologramClientStockNative.context(Minecraft.getMinecraft())))
            return false;
        report.put("coilShortageRefusal", reply.toString());
        performanceTerminal = submittedBegin.request;
        return finishBusinessObservation();
    }

    private void verifyUnchangedCoilAttempt() {
        sameWorld(coilOriginal, lastAudit);
        requireStableCell(coilOriginal.getCompoundTag("controller"), lastAudit.getCompoundTag("controller"));
        require(
            HeatingCoilLevel.LV.name()
                .equals(lastAudit.getString("nativeElectricBlastFurnaceCoilHeat")),
            "Refused attempt changed native coil heat");
        var trace = lastAudit.getCompoundTag("worldWrites");
        require(
            trace.getBoolean("complete") && trace.getTagList("writes", 10)
                .tagCount() == 0,
            "Refused coil operation changed a watched block or tile: " + trace);
        require(lastAudit.getBoolean("nativeCoilRecoveryClear"), "Refused operation left unsettled native work");
        compareResources(before, lastAudit.getCompoundTag("resources"), java.util.Collections.emptyMap());
        record(coilBaseline ? "old-coil-capability-zero-writes" : "one-coil-short-zero-writes-and-debits", lastAudit);
        report.put(coilBaseline ? "coilBaselineWorldWrites" : "coilShortageWorldWrites", 0);
    }

    private void verifyReplacedCoils() {
        compareWorld(lastAudit, target);
        sameWorldExcept(coilOriginal, lastAudit, coilTargets.keySet());
        retainedTiles(coilOriginal, lastAudit);
        requireStableCell(coilOriginal.getCompoundTag("controller"), lastAudit.getCompoundTag("controller"));
        var trace = lastAudit.getCompoundTag("worldWrites");
        require(trace.getBoolean("complete"), "Missing actual replacement write trace");
        Set<String> installed = new LinkedHashSet<>();
        var writes = trace.getTagList("writes", 10);
        for (int i = 0; i < writes.tagCount(); i++) {
            var write = writes.getCompoundTagAt(i);
            String coordinate = Arrays.toString(write.getIntArray("position"));
            Target cell = coilTargets.get(coordinate);
            require(cell != null, "Coil operation wrote outside its exact coil positions: " + coordinate);
            if (cell.block.equals(write.getString("block")) && cell.meta == write.getInteger("metadata"))
                installed.add(coordinate);
        }
        require(
            installed.equals(coilTargets.keySet()),
            "The actual MV write coordinates differ from the 16 reviewed cells");
        NBTTagCompound after = lastAudit.getCompoundTag("resources");
        require(lastAudit.getBoolean("nativeCoilRecoveryClear"), "Replacement left unsettled native work");
        compareResources(before, after, plannedDelta);
        require(
            difference(inventoryCounts(before), inventoryCounts(after)).equals(expectedCoilLedger()),
            "The selected inventory did not pay 16 MV and receive 16 original LV coils");
        record("sixteen-coils-written-refundable-and-natively-reformed", lastAudit);
        report.put("coilActualReplacementCoordinates", new ArrayList<>(installed));
        report.put("coilRecoveredCount", COIL_COUNT);
        report.put("coilNativeFormedLevel", lastAudit.getString("nativeElectricBlastFurnaceCoilHeat"));
    }

    private boolean finishCoils(String resultKey) throws Exception {
        report.put(resultKey, true);
        report.put("wire", wire.snapshot());
        done = true;
        observationEvidence();
        write();
        return true;
    }

    private NBTTagCompound audit() throws Exception {
        NBTTagCompound result = new NBTTagCompound();
        int[][] points = new int[target.size()][];
        for (int i = 0; i < target.size(); i++) points[i] = target.get(i)
            .position();
        result.setTag("cells", fixture.cells(points));
        result.setTag("resources", fixture.resources());
        result.setTag("controller", fixture.controller());
        if (coilSlice || sharedCoilSlice || formedReopenSlice) {
            result.setInteger("nativeElectricBlastFurnaceCoilCount", fixture.electricBlastFurnaceRegisteredCoils());
            result.setString("nativeElectricBlastFurnaceCoilHeat", fixture.electricBlastFurnaceCoilHeat());
            result.setBoolean(
                "nativeCoilRecoveryClear",
                fixture.recoveryState()
                    .getBoolean("clear"));
        }
        result.setTag("worldWrites", fixture.worldWrites());
        result.setTag("outsideFootprintSentinels", fixture.sentinels());
        lastAudit = result;
        return result;
    }

    private static boolean formedLvCoilProof(NBTTagCompound audit) {
        var controller = audit.getCompoundTag("controller");
        return controller.getBoolean("naturalFormed") && !controller.getBoolean("active")
            && audit.getInteger("nativeElectricBlastFurnaceCoilCount") == COIL_COUNT
            && HeatingCoilLevel.LV.name()
                .equals(audit.getString("nativeElectricBlastFurnaceCoilHeat"));
    }

    private boolean targetReady(String stage) {
        NBTTagCompound data = screen.ui.session.state().data;
        return data.getBoolean("nativeTargetReady") && stage.equals(data.getString("nativeStage"))
            && !data.getBoolean("capturePending");
    }

    /** One explicit UI rescan after the server's native mMachine observation, never a timer retry. */
    private boolean formedTargetReady() {
        if (targetReady("FORMED")) return true;
        if (formedRefreshPhase != phase) {
            formedRefreshPhase = phase;
            record("explicit-ui-rescan-after-native-formed", lastAudit.getCompoundTag("controller"));
            screen.refreshLocalController(
                (NBTTagCompound) screen.ui.config.configuration()
                    .copy());
        }
        return false;
    }

    private boolean submit(HologramStockNativeWire.Operation operation) throws Exception {
        if (submitPhase == 0) {
            if (coilSlice && operation == HologramStockNativeWire.Operation.REPLACE
                && screen.nativeControllerState()
                    .action() == operation) {
                require(
                    screen.nativeActionBlocker(operation)
                        .isEmpty(),
                    "Prepared coil action cannot open review");
                submittedBegin = null;
                submitPhase++;
                return false;
            }
            if (!present("control." + (1720 + operation.uiIndex()))) {
                click("launcher.3");
                return false;
            }
            submittedBegin = null;
            require(
                screen.nativeActionBlocker(operation)
                    .isEmpty(),
                "Native action refused before submission: " + operation);
            click("control." + (1720 + operation.uiIndex()));
            submitPhase++;
            return false;
        }
        if (submitPhase == 1) {
            if (operation == HologramStockNativeWire.Operation.DEMOLISH) {
                var preview = screen.smokeDemolitionPreview();
                if (!preview.getBoolean("ready") || !preview.getBoolean("canConfirm")) return false;
                int destination = aeCycle ? 1 : 0;
                if (preview.getInteger("destination") != destination) {
                    if (present("control." + (1732 + destination))) click("control." + (1732 + destination));
                    return false;
                }
                if (!present("control.1730")) return false;
                record("demolition-confirm", preview);
                return confirmAction(operation, destination, "control.1730");
            }
            if (!present("control.50")) {
                click("launcher.8");
                return false;
            }
            require(
                screen.nativeControllerState()
                    .action() == operation,
                "Real action button did not select action");
            if (survivalPreflight) {
                survivalMaterialOpened = System.nanoTime();
                survivalMaterialFirstFrame = 0;
                survivalMaterialFirstFrameReady = false;
            }
            click("control.50");
            submitPhase++;
            return false;
        }
        if (submitPhase == 2) {
            int destination = operation == HologramStockNativeWire.Operation.REPLACE && aeRecoveryReplace() ? 1 : 0;
            if (operation != HologramStockNativeWire.Operation.BUILD
                && screen.ui.review.nativeRecoveryDestination() != destination) {
                if (!present("materials.control.252") || !screen.ui.review.materialControlEnabled(252)) return false;
                click("materials.control.252");
                return false;
            }
            if (!present("materials.control.55")) return false;
            if (coilSlice && operation == HologramStockNativeWire.Operation.REPLACE
                && !coilMaterialQuote(phase == 62 ? COIL_COUNT - 1 : COIL_COUNT)) return false;
            if (!screen.ui.review.materialControlEnabled(55)) {
                if (!coilSlice || phase != 62 || screen.ui.review.localSubmitAvailable()) return false;
                String blocker = screen.ui.review.localSubmitBlocker();
                require(
                    !blocker.isEmpty() && screen.nativeActionBlocker(operation)
                        .isEmpty() && !screen.stockNativePending(),
                    "The short material pane did not expose an owned, settled refusal");
                coilShortageDisabled = true;
                coilBeginsBefore = wire.beginCount();
                report.put("coilShortageRefusal", blocker);
                submitPhase = 0;
                return true;
            }
            if (phase == 65 && !coilWorldWitness.previewObserved(
                screen.nativeControllerState()
                    .targetRevision()))
                return false;
            record("material-confirm-" + operation, screen.ui.review.materialDialogProbeState());
            return confirmAction(operation, destination, "materials.control.55");
        }
        return false;
    }

    private boolean confirmAction(HologramStockNativeWire.Operation operation, int destination, String control)
        throws Exception {
        beginsBefore = wire.beginCount();
        submittedOperation = operation.wireId();
        submittedTargetRevision = screen.nativeControllerState()
            .targetRevision();
        require(submittedTargetRevision > 0, "Submitted UI has no finalized native target revision");
        submittedSources = (screen.ui.config.sourceEnabled("materialMain") ? 1 : 0)
            | (screen.ui.config.sourceEnabled("materialContainers") ? 2 : 0)
            | (screen.ui.config.sourceEnabled("materialMe") ? 4 : 0);
        submittedDestination = destination;
        Minecraft mc = Minecraft.getMinecraft();
        submittedContext = HologramClientStockNative.context(mc);
        submittedSettings = (NBTTagCompound) screen.ui.config.configuration()
            .copy();
        submittedSlot = mc.thePlayer.inventory.currentItem;
        submittedTool = mc.thePlayer.getHeldItem()
            .getTagCompound()
            .getString("gtitHologramToolId");
        submittedScreenClosed = false;
        performanceCompleted = false;
        businessReopened = false;
        businessReopenedDrawn = false;
        performance.submitted(current().spec.key, current().facing.toString(), phase, operation.name(), aeCycle);
        if (phase == 65) coilWorldWitness.armAfterFirstWrite();
        click(control);
        if (operation == HologramStockNativeWire.Operation.BUILD) wire.observeIntegratedBuild(mc, screen, beginsBefore);
        record("material-submit-post-input-" + operation, screen.ui.review.materialDialogProbeState());
        record("material-submit-post-notice-" + operation, screen.ui.session.notice);
        submittedAt = System.nanoTime();
        submitPhase = 0;
        return true;
    }

    private boolean completed() {
        if (submittedBegin != null && submittedBegin.request.equals(performanceTerminal))
            return finishBusinessObservation();
        var reply = nativeTerminal();
        if (reply == null) return false;
        require(
            reply.key()
                .sequence() == submittedBegin.sequence,
            "Native terminal does not match submission sequence");
        record("native-terminal", reply.toString());
        require(
            reply.phase() == HologramStockNativeWire.Phase.COMPLETE,
            "Actual native action did not complete: " + reply);
        if (survivalPreflight) {
            int expected = survivalSample == 0 ? materials(target).size() : 1;
            require(
                reply.placed() == expected,
                "Survival preflight WRITE count differs: expected=" + expected + " actual=" + reply.placed());
        } else if (ebfActionsSlice || coilSlice || formedEbfSetupBuild()) {
            int solid = 0;
            for (Target cell : target) if (cell.item != null) solid++;
            int expectedPlaced = phase == 11 ? solid
                : phase == 44 ? 0 : phase == 27 ? solid + 1 : phase == 66 ? COIL_COUNT : -1;
            if (formedEbfSetupBuild()) require(expectedPlaced == 33, "Formed EBF setup footprint changed");
            require(
                expectedPlaced >= 0 && reply.placed() == expectedPlaced,
                "Actual native terminal write count differs: phase=" + phase
                    + " expected="
                    + expectedPlaced
                    + " actual="
                    + reply.placed());
            record(
                "native-terminal-write-accounting",
                "placed=" + reply.placed()
                    + "; expected="
                    + expectedPlaced
                    + "; unchanged targets independently checked against world and ledger");
        }
        require(
            wire.beginCount() == submittedBegin.ordinal && submittedBegin.ordinal == beginsBefore + 1,
            "Terminal did not correspond to exactly one real outbound business BEGIN");
        if (aeOnlyBuild() && phase == 4 || aeRecoveryReplace() && phase == 23) require(
            (submittedBegin.sources & 7) == 4,
            "AE-only GUI selection did not enter actual business wire source mask");
        if (aeRecoveryReplace() && (phase == 23 || phase == 34)) require(
            submittedBegin.destination == 1,
            "AE replacement recovery did not enter actual business wire destination");
        if (coilSlice && phase == 66) require(
            (submittedBegin.sources & 7) == 1 && submittedBegin.destination == 0,
            "Coil replacement used the wrong material or recovery destination");
        performanceTerminal = submittedBegin.request;
        return finishBusinessObservation();
    }

    private HologramStockNativeWire.Reply nativeTerminal() {
        if (submittedBegin == null) {
            submittedBegin = wire.beginAfter(beginsBefore);
            if (submittedBegin != null) {
                require(
                    submittedBegin.ordinal == beginsBefore + 1,
                    "Multiple real business BEGINs followed one submit");
                require(
                    submittedBegin.operation == submittedOperation && (submittedBegin.sources & 7) == submittedSources
                        && submittedBegin.destination == submittedDestination
                        && submittedBegin.targetRevision == submittedTargetRevision
                        && (submittedBegin.integrated || submittedBegin.version < 11
                            || !submittedBegin.hasDigest && !submittedBegin.hasTargetConfiguration),
                    "Real business BEGIN differs from the UI revision, operation, source mask or destination");
                record(
                    "native-business-request",
                    "request=" + submittedBegin.request
                        + "; operation="
                        + submittedBegin.operation
                        + "; sources="
                        + submittedBegin.sources
                        + "; destination="
                        + submittedBegin.destination);
                record("submitted-native-ui-target-revision", submittedTargetRevision);
            }
        }
        HologramStockNativeWire.Reply reply = submittedBegin == null ? null : wire.latest(submittedBegin.request);
        if (reply == null || reply.phase() != HologramStockNativeWire.Phase.COMPLETE
            && reply.phase() != HologramStockNativeWire.Phase.REFUSED
            && reply.phase() != HologramStockNativeWire.Phase.STOPPED) {
            if (System.nanoTime() - submittedAt > 2_000_000_000L && !HologramClientStockNative.OWNER
                .pendingHere(HologramClientStockNative.context(Minecraft.getMinecraft())))
                throw new IllegalStateException(
                    "Native submit produced no active Flow or terminal within 2s; notice=" + screen.ui.session.notice
                        + "; material="
                        + screen.ui.review.materialDialogProbeState());
            return null;
        }
        return reply;
    }

    private boolean businessWaitPhase() {
        return phase == 63 && !coilBaseline && !coilShortageDisabled || phase == 66
            || phase == 57
            || phase == 58
            || phase == 4
            || phase == 11
            || phase == 17
            || phase == 23
            || phase == 27
            || phase == 34
            || phase == 40
            || phase == 44
            || phase == 47;
    }

    private void requireDetachedBusiness(Minecraft mc) {
        require(mc.currentScreen == null, "A competing GUI replaced the submitted native machine screen");
        require(
            submittedContext != null && submittedContext.same(HologramClientStockNative.context(mc)),
            "Detached native business connection/world/player/dimension changed");
        ItemStack held = mc.thePlayer.getHeldItem();
        require(
            mc.thePlayer.inventory.currentItem == submittedSlot && held != null
                && held.getItem() == ProjectorRegistry.projector
                && held.hasTagCompound()
                && submittedTool.equals(
                    held.getTagCompound()
                        .getString("gtitHologramToolId")),
            "Detached native business projector identity or slot changed");
        var begin = submittedBegin == null ? wire.beginAfter(beginsBefore) : submittedBegin;
        require(
            begin != null && begin.ordinal == beginsBefore + 1
                && wire.beginCount() == begin.ordinal
                && begin.operation == submittedOperation
                && (begin.sources & 7) == submittedSources
                && begin.destination == submittedDestination,
            "Screen closed without exactly the submitted real business BEGIN");
        var reply = wire.latest(begin.request);
        // A hot local preview releases the screen as soon as the handoff succeeds. This is NOT admission.
        if (reply == null) {
            long waiting = System.nanoTime() - submittedAt;
            boolean pending = begin.request
                .equals(HologramClientStockNative.OWNER.requestFor(screen, submittedContext));
            boolean visual = HologramFourMachineWireAudit.approaching(begin);
            boolean sameDisplay = HologramAssemblyAnimation.previewInFlight(screen.ui.session.state());
            require(
                begin.operation == HologramStockNativeWire.Operation.BUILD.wireId()
                    && begin.targetRevision == submittedTargetRevision
                    && waiting >= 0
                    && waiting < 2_000_000_000L
                    && pending
                    && visual,
                "Unowned early release: " + begin.request
                    + " pending="
                    + pending
                    + " visual="
                    + visual
                    + " sameDisplay="
                    + sameDisplay
                    + " elapsedNs="
                    + waiting);
            if (report.put("worldScreenReleasedBeforeAdmission", begin.request.toString()) == null) record(
                "keyed-preview-before-admission",
                "request=" + begin.request
                    + "; sequence="
                    + begin.sequence
                    + "; sameDisplay="
                    + sameDisplay
                    + "; waitNs="
                    + waiting);
            return;
        }
        require(
            reply != null && reply.key()
                .sequence() == begin.sequence
                && (reply.phase() == HologramStockNativeWire.Phase.ACCEPTED
                    || reply.phase() == HologramStockNativeWire.Phase.ACTIVE
                    || reply.phase() == HologramStockNativeWire.Phase.COMPLETE
                    || phase == 63 && reply.phase() == HologramStockNativeWire.Phase.STOPPED
                        && wire.admitted(begin.request)),
            "Screen closed without a matching admitted or completed real business reply");
        if (!submittedScreenClosed) {
            submittedScreenClosed = true;
            record(
                "production-start-closed-screen",
                "request=" + begin.request
                    + "; admitted="
                    + reply.phase()
                    + "; exact context/tool retained; no competing GUI");
        }
    }

    private boolean formedEbfSetupBuild() {
        return phase == 11 && (formedReopenSlice || coilSlice || sharedCoilSlice);
    }

    private boolean finishBusinessObservation() {
        if (!performanceCompleted) {
            if (!performance.completed(submittedBegin.request.toString())) return false;
            performanceCompleted = true;
        }
        Minecraft mc = Minecraft.getMinecraft();
        // The setup callback proves the post-BUILD frame; phase 13 observes native formation and right-clicks again.
        boolean formedReopenSetup = formedEbfSetupBuild();
        boolean businessPending = HologramClientStockNative.OWNER.pendingHere(HologramClientStockNative.context(mc));
        if ((coilSlice || formedReopenSetup) && businessPending) return false;
        require(!businessPending, "Matching COMPLETE left a live native business Flow");
        if (submittedOperation == HologramStockNativeWire.Operation.DEMOLISH.wireId()) {
            require(mc.currentScreen == null, "Demolition retained or replaced its closed native machine screen");
            return true;
        }
        if (!businessReopened && submittedScreenClosed) {
            requireDetachedBusiness(mc);
            if (phase == 66 && !coilWorldWitness.observeAfterCompletion()) return false;
            int[] p = fixture.anchor();
            require(
                mc.theWorld
                    .getTileEntity(p[0], p[1], p[2]) instanceof gregtech.api.metatileentity.BaseMetaTileEntity base
                    && base.getMetaTileID() == current().spec.controllerId,
                "Completed native action lost the real controller before reopening");
            screen = HologramScreen.localController(
                mc.theWorld.getTileEntity(p[0], p[1], p[2]),
                mc.thePlayer.dimension,
                current().facing.getDirection()
                    .ordinal());
            screenVisit.open(screen, () -> screen.openFrom(null));
            tutorialObservedActive = null;
            require(mc.currentScreen == screen, "Production localController/openFrom did not acquire the new screen");
            screen.refreshLocalController((NBTTagCompound) submittedSettings.copy());
            businessReopened = true;
            record(
                "production-controller-reopen-callback",
                "New localController/openFrom; submitted configuration replayed through refreshLocalController; callback observation, not a user click");
            return false;
        }
        require(mc.currentScreen == screen, "Native machine screen ownership changed after completed business");
        if (formedReopenSetup && !businessReopened) return false;
        if (businessReopened && (!businessReopenedDrawn
            || !formedReopenSetup && !screen.ui.session.state().data.getBoolean("nativeTargetReady")
            || screen.ui.session.state().data.getBoolean("capturePending"))) return false;
        if (formedReopenSetup)
            record("formed-reopen-setup-screen-drawn", screen.ui.session.state().data.getBoolean("nativeTargetReady"));
        return true;
    }

    private List<Target> freeze() {
        List<Target> result = new ArrayList<>();
        for (HologramState.Cell cell : screen.ui.session.state().cells) if (!cell.anchor) result.add(new Target(cell));
        require(
            !result.isEmpty() && result.size() <= HologramFourMachineSpec.MAX_TARGET_CELLS,
            "Unbounded or empty native target");
        return result;
    }

    private static List<ItemStack> materials(List<Target> cells) {
        List<ItemStack> result = new ArrayList<>();
        for (Target cell : cells) if (cell.item != null) {
            ItemStack item = cell.item.copy();
            item.stackSize = 1;
            result.add(item);
        }
        return result;
    }

    private void compareWorld(NBTTagCompound audit, List<Target> expected) {
        NBTTagList actual = audit.getTagList("cells", 10);
        java.util.Set<Integer> actualHatchPalettes = new java.util.HashSet<>();
        require(actual.tagCount() == expected.size(), "Actual footprint count differs");
        for (int i = 0; i < actual.tagCount(); i++) {
            Target want = expected.get(i);
            NBTTagCompound got = actual.getCompoundTagAt(i);
            require(
                Arrays.equals(want.position(), got.getIntArray("position")) && want.block.equals(got.getString("block"))
                    && want.meta == got.getInteger("metadata"),
                "Actual coordinate/block/meta differs at " + want
                    .key() + " expected=" + want.block + ":" + want.meta + " actual=" + got);
            if (want.item != null && want.item.getItem() instanceof ItemMachines) {
                require(
                    got.getInteger("metaTileId") == want.item.getItemDamage(),
                    "Actual MTE ID differs at " + want.key());
                if (want.facing >= 0)
                    require(got.getInteger("front") == want.facing, "Actual facing differs at " + want.key());
                if (want.hatch()) for (String field : new String[] { "texturePage", "textureIndex" }) {
                    actualHatchPalettes.add((got.getInteger("texturePage") << 7) | got.getInteger("textureIndex"));
                    require(want.display.hasKey(field), "Preview omitted exact hatch skin at " + want.key());
                    require(
                        got.getInteger(field) == want.display.getInteger(field),
                        "Actual/preview hatch skin differs at " + want.key() + " " + field);
                    int palette = HologramFourMachinePalette.texture(
                        current().spec,
                        current().facing,
                        want.dx,
                        want.dy,
                        want.dz,
                        screen.ui.session.state().data);
                    int independent = "texturePage".equals(field) ? palette >> 7 : palette & 127;
                    require(
                        got.getInteger(field) == independent && want.display.getInteger(field) == independent,
                        "Independent .265 native casing palette differs at " + want.key()
                            + " "
                            + field
                            + " expected="
                            + independent
                            + " actual="
                            + got.getInteger(field)
                            + " preview="
                            + want.display.getInteger(field));
                }
            }
        }
        if (current().spec == HologramFourMachineSpec.EXTRUDER
            && screen.ui.session.state().data.getBoolean("presetActive"))
            require(
                actualHatchPalettes.size() == 2,
                "Extruder fixture did not physically exercise both native A/C casing backgrounds");
    }

    private Map<NBTTagCompound, Long> prepareDelta(List<Target> old, List<Target> next) throws Exception {
        Map<String, Target> previous = new LinkedHashMap<>();
        for (Target cell : old) previous.put(cell.key(), cell);
        Map<NBTTagCompound, Long> result = new LinkedHashMap<>();
        List<int[]> removed = new ArrayList<>();
        for (Target cell : next) {
            Target existing = previous.remove(cell.key());
            if (existing != null && existing.sameMaterial(cell)) continue;
            if (existing != null && existing.item != null) removed.add(existing.position());
            if (cell.item != null) result.merge(HologramFourMachineWorldAudit.identity(cell.item), -1L, Long::sum);
        }
        require(previous.isEmpty(), "Expected target footprint unexpectedly shrank");
        NBTTagCompound nativeRefund = fixture.expectedDrops(removed.toArray(new int[0][]));
        for (var row : readCounts(nativeRefund.getTagList("items", 10)).entrySet())
            result.merge(row.getKey(), row.getValue(), Long::sum);
        result.entrySet()
            .removeIf(entry -> entry.getValue() == 0);
        return result;
    }

    private static void compareResources(NBTTagCompound before, NBTTagCompound after,
        Map<NBTTagCompound, Long> expected) {
        Map<NBTTagCompound, Long> oldLoose = readCounts(before.getTagList("looseItems", 10));
        for (var row : readCounts(after.getTagList("looseItems", 10)).entrySet()) require(
            row.getValue() <= oldLoose.getOrDefault(row.getKey(), 0L),
            "Business recovery leaked additional real loose items: " + row);
        java.util.Set<String> oldEntities = new java.util.HashSet<>();
        NBTTagList oldRows = before.getTagList("looseEntityDetails", 10),
            newRows = after.getTagList("looseEntityDetails", 10);
        for (int i = 0; i < oldRows.tagCount(); i++) oldEntities.add(
            oldRows.getCompoundTagAt(i)
                .getString("entity"));
        for (int i = 0; i < newRows.tagCount(); i++) require(
            oldEntities.contains(
                newRows.getCompoundTagAt(i)
                    .getString("entity")),
            "Business recovery spawned a new loose item entity instead of storage delivery");
        Map<NBTTagCompound, Long> actual = resourceCounts(after);
        for (var entry : resourceCounts(before).entrySet()) actual.merge(entry.getKey(), -entry.getValue(), Long::sum);
        actual.entrySet()
            .removeIf(entry -> entry.getValue() == 0);
        require(
            actual.equals(expected),
            "Actual survival material debit/refund differs: expected=" + expected + " actual=" + actual);
    }

    private static void compareAeOnly(NBTTagCompound before, NBTTagCompound after, Map<NBTTagCompound, Long> expected,
        String operation) {
        require(
            difference(inventoryCounts(before), inventoryCounts(after)).isEmpty(),
            operation + " changed the nonselected real main inventory");
        Map<NBTTagCompound, Long> ae = difference(
            readCounts(
                before.getCompoundTag("ae")
                    .getTagList("items", 10)),
            readCounts(
                after.getCompoundTag("ae")
                    .getTagList("items", 10)));
        require(
            ae.equals(expected),
            operation + " actual AE debit/recovery differs: expected=" + expected + " actual=" + ae);
        require(
            expected.values()
                .stream()
                .anyMatch(value -> value < 0),
            operation + " had no positive AE payment witness");
        if (operation.contains("REPLACE")) require(
            expected.values()
                .stream()
                .anyMatch(value -> value > 0),
            "Replacement had no actual native AE recovery witness");
    }

    private static void compareDelivery(NBTTagCompound before, NBTTagCompound after, Map<NBTTagCompound, Long> expected,
        boolean toAe) {
        Map<NBTTagCompound, Long> inventory = difference(inventoryCounts(before), inventoryCounts(after));
        Map<NBTTagCompound, Long> ae = difference(
            readCounts(
                before.getCompoundTag("ae")
                    .getTagList("items", 10)),
            readCounts(
                after.getCompoundTag("ae")
                    .getTagList("items", 10)));
        require(
            (toAe ? ae : inventory).equals(expected),
            "Actual selected demolition destination received wrong exact drops: destination="
                + (toAe ? "AE" : "inventory")
                + " expected="
                + expected
                + " actual="
                + (toAe ? ae : inventory));
        require(
            (toAe ? inventory : ae).isEmpty(),
            "Demolition changed the unselected storage destination: " + (toAe ? inventory : ae));
    }

    static Map<NBTTagCompound, Long> inventoryCounts(NBTTagCompound snapshot) {
        NBTTagCompound inventory = new NBTTagCompound();
        inventory.setTag(
            "inventory",
            snapshot.getTagList("inventory", 10)
                .copy());
        NBTTagCompound terminal = new NBTTagCompound();
        terminal.setTag(
            "terminal",
            snapshot.getCompoundTag("ae")
                .getCompoundTag("terminal")
                .copy());
        inventory.setTag("ae", terminal);
        return resourceCounts(inventory);
    }

    static Map<NBTTagCompound, Long> difference(Map<NBTTagCompound, Long> before, Map<NBTTagCompound, Long> after) {
        Map<NBTTagCompound, Long> result = new LinkedHashMap<>(after);
        for (var row : before.entrySet()) result.merge(row.getKey(), -row.getValue(), Long::sum);
        result.entrySet()
            .removeIf(row -> row.getValue() == 0);
        return result;
    }

    private static Map<NBTTagCompound, Long> resourceCounts(NBTTagCompound snapshot) {
        Map<NBTTagCompound, Long> result = new LinkedHashMap<>();
        String projector = String
            .valueOf(net.minecraft.item.Item.itemRegistry.getNameForObject(ProjectorRegistry.projector));
        ItemStack terminal = ItemStack.loadItemStackFromNBT(
            snapshot.getCompoundTag("ae")
                .getCompoundTag("terminal"));
        String terminalItem = terminal == null ? ""
            : String.valueOf(net.minecraft.item.Item.itemRegistry.getNameForObject(terminal.getItem()));
        for (String source : new String[] { "inventory", "looseItems" }) {
            NBTTagList rows = snapshot.getTagList(source, 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                NBTTagCompound key = (NBTTagCompound) rows.getCompoundTagAt(i)
                    .copy();
                long amount = key.getLong("amount");
                key.removeTag("amount");
                if (!projector.equals(key.getString("item")) && !terminalItem.equals(key.getString("item")))
                    result.merge(key, amount, Long::sum);
            }
        }
        for (var entry : readCounts(
            snapshot.getCompoundTag("ae")
                .getTagList("items", 10)).entrySet())
            result.merge(entry.getKey(), entry.getValue(), Long::sum);
        return result;
    }

    private static final class Target {

        final int x, y, z, dx, dy, dz, meta, facing;
        final String block;
        final ItemStack item;
        final NBTTagCompound display;

        Target(HologramState.Cell cell) {
            x = cell.x;
            y = cell.y;
            z = cell.z;
            dx = cell.dx;
            dy = cell.dy;
            dz = cell.dz;
            meta = cell.wantMeta;
            block = cell.wantId;
            facing = cell.targetFacing;
            item = cell.targetStack == null ? null : cell.targetStack.copy();
            display = (NBTTagCompound) cell.display(false)
                .copy();
        }

        Target(Target source, String block, int meta, ItemStack item) {
            x = source.x;
            y = source.y;
            z = source.z;
            dx = source.dx;
            dy = source.dy;
            dz = source.dz;
            this.block = block;
            this.meta = meta;
            this.item = item;
            facing = -1;
            display = new NBTTagCompound();
        }

        boolean hatch() {
            return item != null && item.getItem() instanceof ItemMachines
                && GregTechAPI.METATILEENTITIES[item.getItemDamage()] instanceof MTEHatch;
        }

        String key() {
            return x + "," + y + "," + z;
        }

        int[] position() {
            return new int[] { x, y, z };
        }

        boolean same(Target other) {
            return block.equals(other.block) && meta == other.meta
                && facing == other.facing
                && (item == null ? other.item == null
                    : other.item != null && HologramFourMachineWorldAudit.identity(item)
                        .equals(HologramFourMachineWorldAudit.identity(other.item)));
        }

        boolean sameMaterial(Target other) {
            return block.equals(other.block) && meta == other.meta
                && (item == null ? other.item == null
                    : other.item != null && HologramFourMachineWorldAudit.identity(item)
                        .equals(HologramFourMachineWorldAudit.identity(other.item)));
        }

        NBTTagCompound tag() {
            NBTTagCompound n = new NBTTagCompound();
            n.setIntArray("position", position());
            n.setString("block", block);
            n.setInteger("metadata", meta);
            n.setInteger("facing", facing);
            if (item != null) n.setTag("item", item.writeToNBT(new NBTTagCompound()));
            n.setTag("display", display.copy());
            return n;
        }
    }

    private static NBTTagList targetTag(List<Target> cells) {
        NBTTagList result = new NBTTagList();
        for (Target cell : cells) result.appendTag(cell.tag());
        return result;
    }

    // FORMED selects REPLACE. The unchanged preview has no selection to quote, unlike a payable build.
    private boolean blockedNoChangePreview(HologramState state) {
        if (previewMeasurements == null && !"ebf-actions".equals(System.getProperty("miaotest.host.profile"))
            || centerReviewOpened
            || !centerReviewLauncherUsed
            || !screen.ui.shell.dockExpanded()
            || screen.ui.shell.dockPage() != 8
            || !"FORMED".equals(state.data.getString("nativeStage"))
            || screen.nativeControllerState()
                .action() != HologramStockNativeWire.Operation.REPLACE
            || state.data.getInteger("nativeReplacementCount") != 0) return false;
        String blocker = screen.nativeActionBlocker(HologramStockNativeWire.Operation.REPLACE);
        if (!HologramUiText.projector("native.replace.select_parts")
            .equals(blocker)) return false;
        require(
            !present("control.50") && !screen.ui.review.materialDialogOpen()
                && !screen.ui.review.localSubmitAvailable(),
            "Unchanged center offered a replacement review or submission");
        report.put("centerNoSelectionBlocked", blocker);
        report.put("centerExplicitReview", "NOT_AVAILABLE_WITHOUT_REPLACEMENT");
        return true;
    }

    private boolean selectBasePreset(int tier) throws Exception {
        if (screen.ui.config.showCustomHatchPresetWindow()) {
            Map<String, Object> event = new LinkedHashMap<>();
            if (HologramMuiProbeInput.clickNamed(screen, "preset.basic", event)) record("input", event);
            return false;
        }
        String key = "control." + (1700 + tier);
        if (!present(key)) return false;
        click(key);
        return true;
    }

    private boolean present(String key) {
        return screen.ui.shell.targetBounds(key) != null;
    }

    private Map<String, Object> click(String key) throws Exception {
        Map<String, Object> event = new LinkedHashMap<>();
        HologramMuiProbeInput.nativeTarget(screen, key, event);
        record("input", event);
        return event;
    }

    private void next() {
        phase++;
        ticks = 0;
        since = System.nanoTime();
    }

    private void record(String name, Object value) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("name", name);
        step.put("phase", phase);
        step.put("machine", current().spec.key);
        step.put("orientation", current().facing.toString());
        step.put("aeCycle", aeCycle);
        step.put("evidence", value instanceof NBTTagCompound || value instanceof NBTTagList ? value.toString() : value);
        steps.add(step);
    }

    void guiPost(GuiScreen gui, long frame) throws Exception {
        if (integratedCenter != null) return;
        if (demolitionExecutionProbe != null) demolitionExecutionProbe.guiPost(gui);
        if (demolitionPreviewProbe != null) demolitionPreviewProbe.guiPost(gui, frame);
        if (formedReopen != null) {
            formedReopen.guiPost(gui, frame);
            return;
        }
        if (firstFrameTiming != null) {
            firstFrameTiming.guiPost(gui);
            return;
        }
        if (centerTiming != null) centerTiming.guiPost(gui);
        if (previewMeasurements != null) previewMeasurements.guiPost(gui, frame);
        if (gui != screen) return;
        nativeGuiFrame = frame;
        if (coilSlice && !coilBaseline) recordCoilFrame(frame);
        if (survivalPreflight && survivalMaterialOpened != 0 && survivalMaterialFirstFrame == 0) {
            var pane = screen.ui.review.materialDialogProbeState();
            if (pane.getBoolean("open") && pane.getLong("drawnFrames") > 0) {
                survivalMaterialFirstFrame = System.nanoTime() - survivalMaterialOpened;
                survivalMaterialFirstFrameReady = pane.getBoolean("submitAvailable") && pane.getInteger("rows") > 0;
            }
        }
        if (!nativeSectionVerified && Boolean.getBoolean("gtmb.testlab.nativeSectionMesh")
            && HologramPreviewMeasurements.formedTargetReady(screen.ui.session.state())
            && HologramRenderer.editor()
                .lessonInspection(
                    screen.ui.session.state()
                        .controllerView(0))
                .getBoolean("snapshotPresented")) {
            report.put(
                "nativeSectionMesh",
                HologramNativeSectionProbe.verify(
                    screen.ui.session.state()
                        .controllerView(0))
                    .toString());
            nativeSectionVerified = true;
        }
        if (!initialGuiPostObserved) {
            initialGuiPostObserved = true;
            report.put("initialOpenToNaturalGuiPostNanos", System.nanoTime() - initialOpenAt);
            report.put("initialNaturalGuiPostFrame", frame);
            record("initial-natural-native-gui-post", screen.ui.session.state().data);
        }
        if (businessReopened && !businessReopenedDrawn) {
            businessReopenedDrawn = true;
            record("production-controller-reopen-natural-gui-post", frame);
        }
        capturePanelFrame("presets", "config.presets", frame);
        capturePanelFrame("channels", "config.channels", frame);
        if (screen.ui.review.materialDialogOpen() && screen.ui.review.materialDialogProbeState()
            .getLong("drawnFrames") > 0) capturePanelFrame("materials", "materials.control.55", frame);
        if (screenshot == null) return;
        HologramState displayed = HologramRenderer.previewDisplayState();
        if (displayed == null || displayed.identity != screen.ui.session.state().identity) return;
        if (!HologramRenderer.editor()
            .previewMeshReady(displayed)) return;
        NBTTagCompound rendered = HologramRenderer.editor()
            .lessonInspection(displayed);
        if (!rendered.getBoolean("snapshotPresented") || rendered.getInteger("presentedVisibleCellCount") <= 0) return;
        require(
            displayed.data.getLong("nativeTargetRevision")
                == screen.ui.session.state().data.getLong("nativeTargetRevision"),
            "Presented native frame belongs to an old target revision");
        record("rendered-native-target-frame", rendered);
        String name = "four-machine-" + screenshot + ".png";
        Minecraft mc = Minecraft.getMinecraft();
        Files.createDirectories(output.resolve("screenshots"));
        ScreenShotHelper.saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(name)),
            "Natural GUI frame screenshot missing");
        record(
            "natural-draw-post",
            "screenshots/" + name + "; frame=" + frame + "; clientWorldTick=" + mc.theWorld.getTotalWorldTime());
        screenshot = null;
    }

    private void recordCoilFrame(long frame) {
        long previous = coilPreviousDrawNanos;
        coilPreviousDrawNanos = System.nanoTime();
        var target = screen.ui.session.state();
        long revision = target.data.getLong("nativeTargetRevision");
        if (!target.data.getBoolean("nativeTargetReady")
            || target.data.getInteger("nativeAction") != HologramStockNativeWire.Operation.REPLACE.uiIndex()
            || target.data.getCompoundTag("channels")
                .getInteger("coil") != 2)
            return;
        var rendered = HologramRenderer.editorMaterialPresentation();
        if (rendered == null || rendered.state() != target
            || rendered.drawnAtNanos() <= previous
            || !rendered.bodyMaterial()) return;
        if (phase == 65) coilWorldWitness.observeWorkbenchFrame(screen, frame, revision);
        if (revision == coilRenderedRevision) return;
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("guiFrame", frame);
        evidence.put("targetRevision", revision);
        evidence.put("declaredCells", target.cells.size());
        evidence.put("submittedCells", rendered.submittedCells());
        evidence.put("complete", rendered.complete());
        evidence.put("drawnAtNanos", rendered.drawnAtNanos());
        record("first-rendered-coil-target-frame", evidence);
        coilRenderedRevision = revision;
    }

    /** Read-only capture after the normal attached modal graph has drawn. No extra phase, click or wait gate. */
    private void capturePanelFrame(String panel, String target, long frame) throws Exception {
        String key = imageName("panel-" + panel);
        if (capturedPanels.contains(key) || screen.ui.shell.targetBounds(target) == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        Files.createDirectories(output.resolve("screenshots"));
        String name = "four-machine-" + key + ".png";
        ScreenShotHelper.saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(name)),
            "Natural panel PNG missing");
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("png", "screenshots/" + name);
        evidence.put("panel", panel);
        evidence.put("target", target);
        evidence.put("actualBounds", screen.ui.shell.targetBounds(target));
        evidence.put("captureEvent", "GuiScreenEvent.DrawScreenEvent.Post after actual native modal graph");
        evidence.put("frame", frame);
        evidence.put("clientWorldTick", mc.theWorld.getTotalWorldTime());
        evidence.put("language", mc.gameSettings.language);
        if ("materials".equals(panel)) evidence.put(
            "actualDialogState",
            screen.ui.review.materialDialogProbeState()
                .toString());
        // Capability labels are presentation helpers; raw native metadata is deliberately not a locale assertion.
        record("natural-native-panel-frame", evidence);
        capturedPanels.add(key);
    }

    boolean demolitionReconnectRequested() {
        return demolitionDisconnectSlice && demolitionExecutionProbe != null
            && demolitionExecutionProbe.disconnectRequested();
    }

    private String demolitionExecutionPassedKey() {
        return demolitionDisconnectSlice ? HologramEbfDemolitionExecutionProbe.DISCONNECT_PASSED
            : HologramEbfDemolitionExecutionProbe.PASSED;
    }

    boolean demolitionLogoutObserved() {
        return demolitionReconnectRequested() && demolitionExecutionProbe.serverActorLoggedOut();
    }

    boolean finish(Minecraft mc) throws Exception {
        if (integratedCenter != null) {
            boolean complete = integratedCenter.finish(mc);
            if (complete) write();
            return complete;
        }
        if (restored) return true;
        if (coilWorldWitness != null) {
            coilWorldWitness.close();
            coilWorldWitness = null;
        }
        if (demolitionPreviewProbe != null) {
            demolitionPreviewProbe.close();
            demolitionPreviewProbe = null;
        }
        if (demolitionExecutionProbe != null) {
            demolitionExecutionProbe.close();
            demolitionExecutionProbe = null;
        }
        if (formedReopen != null) formedReopen.close();
        if (retainedBlueprint != null) return finishRetainedBlueprint(mc);
        if (firstFrameTiming != null) firstFrameTiming.close(mc);
        if (centerTiming != null && !centerTiming.close(mc)) return false;
        if (previewMeasurements != null) previewMeasurements.close();
        performance.close();
        var context = HologramClientStockNative.context(mc);
        if (HologramClientStockNative.OWNER.pendingHere(context)) {
            report.put("pendingRequest", String.valueOf(HologramClientStockNative.OWNER.requestFor(screen, context)));
            HologramClientStockNative.OWNER.cancelHere(context, System.nanoTime());
            report.put("cleanupPending", true);
            if (wire != null) report.put("wire", wire.snapshot());
            write();
            return false; // Real STOP/terminal and resource settlement must precede actor restoration.
        }
        if (wire != null) {
            report.put("wire", wire.snapshot());
            wire.close();
        }
        if (fixture != null) {
            if (System.nanoTime() < cleanupAuditAt) return false;
            if (cleanup == null) cleanup = fixture.request(() -> {
                if (coldEbf != null) coldEbf.close();
                if (firstFrameTiming != null) firstFrameTiming.closeServer();
                if (centerNeighbor != null) {
                    if (Boolean.getBoolean("gtmb.testlab.centerCandidateTiming")) report.put(
                        "centerCandidatePreparation",
                        centerNeighbor.result()
                            .toString());
                    // In this profile the center itself is the business destination. Its evidence must
                    // survive a failed native rollback, just like the ordinary fixture destination.
                    if (centerTiming != null && !fixture.recoveryState()
                        .getBoolean("clear")) return fixture.restore();
                    centerNeighbor.close();
                    centerNeighbor = null;
                }
                if (sharedCoilFixture != null && fixture.recoveryState()
                    .getBoolean("clear")) {
                    sharedCoilFixture.restoreNeighbor();
                    sharedCoilFixture = null;
                }
                if (demolitionExecutionFixture != null && fixture.recoveryState()
                    .getBoolean("clear")) {
                    demolitionExecutionFixture.reset();
                    demolitionExecutionFixture = null;
                }
                return fixture.restore();
            });
            if (!cleanup.isDone()) return false;
            if (cleanup.isCompletedExceptionally()) {
                try {
                    cleanup.join();
                } catch (java.util.concurrent.CompletionException failure) {
                    report.put("restorationFailure", String.valueOf(failure.getCause()));
                    report.put("cleanupPending", true);
                    report.put("passed", false);
                    report.put("retainedOwnedWorld", save.toString());
                    cleanup = null;
                    cleanupAuditAt = System.nanoTime() + 1_000_000_000L;
                    write();
                    return false;
                }
            }
            NBTTagCompound attempt = cleanup.join(), guard = attempt.getCompoundTag("recoveryGuard");
            report.put("recoveryAudit", guard.toString());
            report.put("recoveryClear", guard.getBoolean("clear"));
            report.put("journalPending", guard.getBoolean("journalPending"));
            report.put("deliveryPending", guard.getBoolean("deliveryPending"));
            report.put("knownRecovery", guard.getBoolean("knownRecovery"));
            if (attempt.getBoolean("cleanupPending")) {
                report.put("restored", false);
                report.put("cleanupPending", true);
                report.put("passed", false);
                report.put("recoveryEntry", attempt.getString("recoveryEntry"));
                report.put("actorSnapshot", attempt.getString("actorSnapshot"));
                report.put("retainedOwnedWorld", save.toString());
                report.put("recoveryAttempt", attempt.toString());
                if (attempt.getBoolean("prepareBlocked") && !attempt.getBoolean("fixtureMutationStarted")) {
                    report.put("businessOutcome", "BLOCKED");
                    report.put("prepareBlocked", true);
                    report.put("fixtureMutationStarted", false);
                    report.put("originalStateNotBorrowed", true);
                    write();
                    return true; // Stop the owned world, retain it and its original recovery records.
                }
                cleanup = null;
                cleanupAuditAt = System.nanoTime() + 1_000_000_000L;
                write();
                return false;
            }
            if (attempt.getBoolean("originalStateUnchanged") && !attempt.getBoolean("restorationRequired")) {
                report.put("fixtureRestorationNotNeeded", true);
                report.put("restored", false);
                report.put("cleanupPending", false);
                write();
                return true;
            }
            require(
                guard.getBoolean("clear") && attempt.getBoolean("inventoryAndSlotRestored"),
                "Native restore guard did not prove complete settlement");
            record("actor-restoration", attempt);
        }
        if (previewMeasurements != null && !Boolean.getBoolean("gtmb.testlab.dedupTiming")
            && Boolean.TRUE.equals(report.get("previewMeasurementPassed"))
            && (Boolean.TRUE.equals(report.get("ebfActionsSlicePassed"))
                || Boolean.TRUE.equals(report.get("survivalPreflightPassed")))
            && !report.containsKey("failure")) {
            require(
                Boolean.TRUE.equals(report.get("recoveryClear")),
                "Retained blueprint must follow settled EBF recovery");
            report.put("ebfActorRestoredBeforeRetainedBlueprint", true);
            report.put("retainedBlueprintOutcome", "RUNNING");
            report.put("retainedBlueprintStarted", true);
            report.put("cleanupPending", true);
            report.put("restored", false);
            retainedBlueprint = HologramOwnedLargeBlueprintProbe.retainedNbt(save, actorId);
            write();
            return false;
        }
        return finishRestoredReport();
    }

    /** The saved-blueprint attempt owns its own settlement after EBF restoration; old stock STOP cannot cancel it. */
    private boolean finishRetainedBlueprint(Minecraft mc) throws Exception {
        if (!retainedClientFinished && !report.containsKey("failure")) {
            retainedClientFinished = retainedBlueprint.client(mc, report);
            if (!retainedClientFinished) return false;
        }
        if (!retainedCleanupRequested) {
            retainedBlueprint.requestRetainedCleanup(mc);
            retainedCleanupRequested = true;
        }
        if (!retainedBlueprint.retainedCleanupComplete()) return false;
        var evidence = retainedBlueprint.retainedEvidence();
        for (String proof : new String[] { "recoveryClear", "actorRestored", "worldRestored", "observerRemoved",
            "materialConserved" })
            require(Boolean.TRUE.equals(evidence.get(proof)), "Retained blueprint cleanup did not prove " + proof);
        report.put("retainedBlueprint", new LinkedHashMap<>(evidence));
        report.put("retainedBlueprintCleanupComplete", true);
        report.put("recoveryClear", true);
        boolean passed = retainedClientFinished;
        for (String proof : new String[] { "passed", "retainedFullNbtVerified", "retainedSourceFileUnchanged",
            "permissionRefundExact", "permissionObservedRestoredPrivateNbt", "permissionRefusalClosed",
            "permissionRefusalRetryable", "successfulRetryProjectionRetired" })
            passed &= Boolean.TRUE.equals(evidence.get(proof));
        report.put("retainedBlueprintPassed", passed);
        report.put("retainedBlueprintOutcome", passed ? "PASS" : "FAIL");
        return finishRestoredReport();
    }

    private boolean finishRestoredReport() throws Exception {
        report.put("restored", true);
        report.put("cleanupPending", false);
        report.put(
            "passed",
            (fullMatrix && Boolean.TRUE.equals(report.get("allActionsPassed"))
                && Boolean.TRUE.equals(report.get("aeOnlyBuildPaid"))
                && Boolean.TRUE.equals(report.get("aeReplacementRecovered"))
                && Boolean.TRUE.equals(report.get("presetClearedToCasing"))
                && Boolean.TRUE.equals(report.get("presetRepairedAfterClear"))
                || steamExtruder && Boolean.TRUE.equals(report.get("gtnlBuildPassed"))
                || ebfRepairSlice && Boolean.TRUE.equals(report.get("ebfRepairSlicePassed"))
                || ebfActionsSlice && centerUiVerified && Boolean.TRUE.equals(report.get("ebfActionsSlicePassed"))
                || coilSlice && Boolean.TRUE
                    .equals(report.get(coilBaseline ? "ebfCoilBaselineRefusalPassed" : "ebfCoilReplacementPassed"))
                || coldEbfSlice && Boolean.TRUE.equals(report.get("ebfFormedColdTimingPassed"))
                || formedReopenSlice && Boolean.TRUE.equals(report.get("ebfFormedReopenTimingPassed"))
                || sharedCoilSlice && Boolean.TRUE.equals(report.get("ebfSharedCoilRefusalPassed"))
                || demolitionPreviewSlice && Boolean.TRUE.equals(report.get(HologramEbfDemolitionPreviewProbe.PASSED))
                || demolitionExecutionSlice && Boolean.TRUE.equals(report.get(demolitionExecutionPassedKey()))
                || survivalPreflight && Boolean.TRUE.equals(report.get("survivalPreflightPassed"))
                || Boolean.TRUE.equals(report.get("centerConstructionTimingPassed"))
                || Boolean.TRUE.equals(report.get("firstFrameABPassed")))
                && (!Boolean.TRUE.equals(report.get("retainedBlueprintStarted"))
                    || Boolean.TRUE.equals(report.get("retainedBlueprintPassed")))
                && !report.containsKey("failure"));
        restored = true;
        write();
        return true;
    }

    void fail(String failure) throws Exception {
        if (integratedCenter != null) {
            integratedCenter.fail(failure);
            write();
            return;
        }
        if (report.containsKey("failure")) return;
        report.put("failure", failure);
        report.put("passed", false);
        observationEvidence();
        if (wire != null) report.put("wire", wire.snapshot());
        write();
    }

    private void write() throws Exception {
        Files.write(
            output.resolve("gtmb-four-machine-runtime.json"),
            new GsonBuilder().setPrettyPrinting()
                .create()
                .toJson(report)
                .getBytes(StandardCharsets.UTF_8));
    }

    private MachineCase current() {
        return cases.get(Math.min(caseIndex, cases.size() - 1));
    }

    private String imageName(String suffix) {
        return current().spec.key + "-"
            + current().facing.toString()
                .replace(' ', '-')
            + (aeCycle ? "-ae" : "")
            + "-"
            + suffix;
    }

    private static final class MachineCase {

        final HologramFourMachineSpec spec;
        final ExtendedFacing facing;

        MachineCase(HologramFourMachineSpec spec, ExtendedFacing facing) {
            this.spec = spec;
            this.facing = facing;
        }
    }

    private int[][] points(List<Target> cells, boolean anchor) {
        int[][] result = new int[cells.size() + (anchor ? 1 : 0)][];
        for (int i = 0; i < cells.size(); i++) result[i] = cells.get(i)
            .position();
        if (anchor) result[cells.size()] = fixture.anchor();
        return result;
    }

    private boolean sources(boolean main) throws Exception {
        return sources(main, true);
    }

    private boolean sources(boolean main, boolean ae) throws Exception {
        if (sourcePhase == 0) {
            if (!present("control.78")) {
                click("launcher.4");
                return false;
            }
            click("control.78");
            sourcePhase++;
            return false;
        }
        if (sourcePhase == 1) {
            if (!present("control.86")) return false;
            if (screen.ui.config.sourceEnabled("materialMe") != ae) {
                click("control.86");
                return false;
            }
            if (screen.ui.config.sourceEnabled("materialMain") != main) {
                click("control.84");
                return false;
            }
            if (screen.ui.config.sourceEnabled("materialContainers")) {
                click("control.85");
                return false;
            }
            require(!screen.ui.config.sourceEnabled("materialContainers"), "Unreviewed container source enabled");
            require(
                screen.ui.session.state().data.getInteger("materialPriority") == 0,
                "Unexpected native source priority");
            click("config.sources.close");
            sourcePhase++;
            return false;
        }
        return !screen.ui.shell.hasModalPanel();
    }

    private boolean aeOnlyBuild() {
        return fullMatrix && aeCycle && current().spec == HologramFourMachineSpec.EBF;
    }

    private boolean aeRecoveryReplace() {
        return fullMatrix && !aeCycle && current().spec == HologramFourMachineSpec.EBF;
    }

    private static void requireOptionalFreeEbf(List<Target> target) {
        int hatches = 0;
        for (Target cell : target) if (cell.hatch()) {
            hatches++;
            require(
                cell.dy == 3 && GregTechAPI.METATILEENTITIES[cell.item
                    .getItemDamage()] instanceof gregtech.api.metatileentity.implementations.MTEHatchMuffler,
                "Clearing preset left optional hatch instead of casing");
        }
        require(hatches == 1, "Clearing preset lost forced EBF muffler");
    }

    private boolean postBusinessReviewPhase() {
        return phase == 5 || phase == 12
            || phase == 18
            || phase == 24
            || phase == 28
            || phase == 35
            || phase == 41
            || phase == 45
            || phase == 48
            || phase == 64
            || phase == 67;
    }

    private boolean disabledActions() throws Exception {
        require(
            screen.nativeControllerState()
                .action() == HologramStockNativeWire.Operation.BUILD,
            "A disabled controller-only action changed selection");
        if (disabledActionIndex > 0) require(
            wire.beginCount() == disabledActionBegins && !HologramClientStockNative.OWNER
                .pendingHere(HologramClientStockNative.context(Minecraft.getMinecraft())),
            "A grey controller-only action dispatched business work");
        if (disabledActionIndex >= 2) return true;
        String key = "control." + (1721 + disabledActionIndex);
        disabledActionBegins = wire.beginCount();
        clickDisabledAction(key);
        disabledActionIndex++;
        return false;
    }

    private void clickDisabledAction(String key) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        HologramMuiProbeInput.nativeDisabledTarget(screen, key, input);
        record("grey-action-native-input", input);
    }

    private int glassSignal() {
        for (var glass : gregtech.api.util.GlassTier.getGlassList()) {
            if (glass == null) continue;
            Integer tier = gregtech.api.util.GlassTier.getGlassBlockTier(glass.getLeft(), glass.getRight());
            if (tier != null && tier >= 4) {
                int value = gregtech.api.util.GlassTier.getGlassChannelValue(glass.getLeft(), glass.getRight());
                require(value > 0, "Live EV glass channel unavailable");
                return value;
            }
        }
        throw new IllegalStateException("Registered .265 glass list contains no real EV glass");
    }

    private boolean initialGlass() throws Exception {
        if (editPhase == 0) {
            if (!present("control.60")) {
                click("launcher.3");
                return false;
            }
            click("control.60");
            editPhase++;
            return false;
        }
        if (editPhase == 1) {
            if (!present("control.67")) return false;
            screen.ui.config.channelNameField.setText("glass");
            screen.ui.config.channelValueField.setText(Integer.toString(glassSignal()));
            editPhase++;
            return false;
        }
        if (editPhase == 2) {
            click("control.67");
            editPhase++;
            return false;
        }
        if (editPhase == 3) {
            if (!targetReady("UNFORMED")) return false;
            click("config.channels.close");
            editPhase++;
            return false;
        }
        return !screen.ui.shell.hasModalPanel();
    }

    private List<String[]> changedChannels() {
        List<String[]> result = new ArrayList<>();
        if (current().spec == HologramFourMachineSpec.EBF || current().spec == HologramFourMachineSpec.FLUID_EXTRACTOR)
            result.add(new String[] { "coil", "3" });
        if (current().spec == HologramFourMachineSpec.FLUID_EXTRACTOR) {
            result.add(new String[] { "solenoid", "2" });
            result.add(new String[] { "glass", Integer.toString(glassSignal()) });
        }
        if (current().spec == HologramFourMachineSpec.PRECISE_ASSEMBLER) {
            result.add(new String[] { "unit_casing", "3" });
            result.add(new String[] { "machine_casing", "4" });
            result.add(new String[] { "glass", Integer.toString(glassSignal()) });
        }
        return result;
    }

    private boolean changedTarget() throws Exception {
        switch (editPhase) {
            case 0:
                if (!present("control.60")) {
                    click("launcher.3");
                    return false;
                }
                click("control.60");
                editPhase++;
                return false;
            case 1:
                if (!present("control.30")) return false;
                screen.ui.config.mainField.setText("2");
                editPhase++;
                return false;
            case 2:
                click("control.30");
                editPhase++;
                return false;
            case 3:
                if (!targetReady("FORMED") || screen.ui.session.state().data.getInteger("main") != 2) return false;
                if (channelIndex >= changedChannels().size()) {
                    click("config.channels.close");
                    editPhase = 6;
                    return false;
                }
                String[] signal = changedChannels().get(channelIndex);
                screen.ui.config.channelNameField.setText(signal[0]);
                screen.ui.config.channelValueField.setText(signal[1]);
                editPhase++;
                return false;
            case 4:
                click("control.67");
                editPhase++;
                return false;
            case 5:
                if (!targetReady("FORMED") || screen.ui.session.state().data.getCompoundTag("channels")
                    .getInteger(changedChannels().get(channelIndex)[0])
                    != Integer.parseInt(changedChannels().get(channelIndex)[1])) return false;
                channelIndex++;
                editPhase = 3;
                return false;
            case 6:
                if (screen.ui.shell.hasModalPanel()) return false;
                if (!present("control.94")) {
                    click("launcher.4");
                    return false;
                }
                click("control.94");
                editPhase++;
                return false;
            case 7:
                if (!selectBasePreset(2)) return false;
                editPhase++;
                return false;
            case 8:
                if (!present("control.106")) return false;
                if (!allowPresetDowngrade()) return false;
                click("control.106");
                editPhase++;
                return false;
            default:
                return !screen.ui.shell.hasModalPanel();
        }
    }

    private boolean allowPresetDowngrade() throws Exception {
        if (!screen.ui.config.nativePresetDowngrade()) {
            click("control.105");
            return false;
        }
        require(screen.ui.config.nativePresetDowngrade(), "Native preset downgrade toggle did not remain enabled");
        record("mv-preset-ui-downgrade", "tier=2; actual native preset UI downgrade=true; normal control.106 follows");
        return true;
    }

    private void rejectFailedNativeTarget(String operation) {
        NBTTagCompound state = screen.ui.session.state().data;
        String reason = state.getString("nativeTargetReason");
        require(
            state.getBoolean("capturePending") || state.getBoolean("nativeTargetReady") || reason.isEmpty(),
            operation + " target rejected by native validation: " + reason);
    }

    private void requireMixedMvHatches(List<Target> targets) {
        boolean maintenance = false;
        for (Target cell : targets) if (cell.hatch()) {
            int id = cell.item.getItemDamage();
            int tier = ((MTEHatch) GregTechAPI.METATILEENTITIES[id]).mTier;
            if (id == 90) {
                require(tier == 1, "Native maintenance90 is not the reviewed fixed LV device");
                maintenance = true;
            } else require(
                tier == 2 && (id == 42 || id == 52 || id == 62 || id == 72 || id == 82 || id == 92),
                "Allowed downgrade selected a non-MV standard hatch instead of fixed LV maintenance: " + id);
        }
        require(maintenance, "MV mixed native target omitted required maintenance90");
    }

    static Map<NBTTagCompound, Long> readCounts(NBTTagList rows) {
        Map<NBTTagCompound, Long> result = new LinkedHashMap<>();
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound key = (NBTTagCompound) rows.getCompoundTagAt(i)
                .copy();
            long amount = key.getLong("amount");
            key.removeTag("amount");
            result.merge(key, amount, Long::sum);
        }
        return result;
    }

    static Map<String, NBTTagCompound> actualCells(NBTTagCompound audit) {
        Map<String, NBTTagCompound> result = new LinkedHashMap<>();
        NBTTagList cells = audit.getTagList("cells", 10);
        for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound n = cells.getCompoundTagAt(i);
            result.put(java.util.Arrays.toString(n.getIntArray("position")), n);
        }
        return result;
    }

    private static void sameWorld(NBTTagCompound before, NBTTagCompound after) {
        sameWorldExcept(before, after, java.util.Collections.emptySet());
    }

    private static void sameWorldExcept(NBTTagCompound before, NBTTagCompound after, Set<String> allowedChanges) {
        Map<String, NBTTagCompound> a = actualCells(before), b = actualCells(after);
        require(
            a.keySet()
                .equals(b.keySet()),
            "Configuration changed actual footprint");
        for (var entry : a.entrySet())
            if (!allowedChanges.contains(entry.getKey())) requireStableCell(entry.getValue(), b.get(entry.getKey()));
    }

    private static void requireStableCell(NBTTagCompound before, NBTTagCompound after) {
        NBTTagCompound first = (NBTTagCompound) before.copy(), second = (NBTTagCompound) after.copy();
        first.removeTag("worldTick");
        second.removeTag("worldTick");
        require(
            first.equals(second),
            "Native operation changed an unrelated cell: " + Arrays.toString(before.getIntArray("position")));
    }

    private static void retainedTiles(NBTTagCompound before, NBTTagCompound after) {
        Map<String, NBTTagCompound> b = actualCells(after);
        for (var entry : actualCells(before).entrySet()) {
            NBTTagCompound first = entry.getValue();
            if (first.getString("tileClass")
                .isEmpty()) continue;
            NBTTagCompound second = b.get(entry.getKey());
            require(
                second != null && first.getInteger("liveTileIdentity") == second.getInteger("liveTileIdentity"),
                "BUILD replaced matching native TE at " + entry.getKey());
            require(
                first.getTagList("nativeInventory", 10)
                    .equals(second.getTagList("nativeInventory", 10))
                    && first.getLong("storedEU") == second.getLong("storedEU"),
                "BUILD overwrote native inventory/energy");
        }
    }

    private void firstHatchSkins(NBTTagCompound audit, List<Target> targets, List<Target> previous) {
        NBTTagCompound trace = audit.getCompoundTag("worldWrites");
        require(trace.getBoolean("complete"), "Physical write trace incomplete: " + trace);
        Map<String, Target> old = new LinkedHashMap<>();
        for (Target cell : previous) old.put(cell.key(), cell);
        NBTTagList writes = trace.getTagList("writes", 10);
        for (Target cell : targets) if (cell.hatch()) {
            int palette = HologramFourMachinePalette
                .texture(current().spec, current().facing, cell.dx, cell.dy, cell.dz, screen.ui.session.state().data);
            Target before = old.get(cell.key());
            if (before != null && before.same(cell) && before.display.equals(cell.display)) continue;
            boolean found = false;
            for (int i = 0; i < writes.tagCount(); i++) {
                NBTTagCompound written = writes.getCompoundTagAt(i);
                if (!java.util.Arrays.equals(cell.position(), written.getIntArray("position"))) continue;
                if (written.getInteger("metaTileId") == cell.item.getItemDamage()
                    && written.getInteger("front") == cell.facing
                    && written.getInteger("texturePage") == (palette >> 7)
                    && written.getInteger("textureIndex") == (palette & 127)) found = true;
            }
            require(found, "No actual first-write hatch ID/facing/skin witness at " + cell.key());
        }
    }

    private void controllerLast(NBTTagCompound audit) {
        NBTTagCompound trace = audit.getCompoundTag("worldWrites");
        require(trace.getBoolean("complete"), "Demolition physical write evidence incomplete");
        NBTTagList writes = trace.getTagList("writes", 10);
        long anchorSequence = -1, bodySequence = -1;
        for (int i = 0; i < writes.tagCount(); i++) {
            NBTTagCompound cell = writes.getCompoundTagAt(i);
            if (!"minecraft:air".equals(cell.getString("block"))) continue;
            if (java.util.Arrays.equals(fixture.anchor(), cell.getIntArray("position")))
                anchorSequence = cell.getLong("writeSequence");
            else bodySequence = Math.max(bodySequence, cell.getLong("writeSequence"));
        }
        require(
            anchorSequence > bodySequence && bodySequence > 0,
            "Controller was not physically removed after every body cell");
    }

}
