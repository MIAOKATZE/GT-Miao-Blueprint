// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.StatCollector;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.widget.WidgetTree;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.TextWidget;
import com.github.bsideup.jabel.Desugar;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Drives the attached workbench and observes its real native replies for formed shape changes. */
final class HologramDedicatedTopologyClient {

    private static final String ROUNDTRIP = "shape-center-roundtrip";
    private static final String MAIN = "shape-center-main";
    private static final String TOWER = "shape-tower";
    private static final String SECTORS = "ore_center_sectors";
    private static final String HEIGHT = "height";
    private static final String INHERIT_SITE = "gtmb.hologram.projector.native.replace.inherit_site";
    private static final String DIFF = "nativeReplacementDiff";
    private static final String FILTER = "nativeDifferenceFilter";
    private static final String REVISION = "nativeTargetRevision";
    private static final String[] SOURCE_KEYS = { "materialMain", "materialContainers", "materialMe" };
    private static final int AE_SOURCE = 4;
    private static final long PREVIEW_TIMEOUT = 240_000_000_000L;
    private static final long JOB_TIMEOUT = 900_000_000_000L;
    private static final double[][] FACE_POINTS = { { 0, 0, 0 }, { .48, 0, 0 }, { -.48, 0, 0 }, { 0, .48, 0 },
        { 0, -.48, 0 }, { 0, 0, .48 }, { 0, 0, -.48 } };

    private enum Step {
        ARM,
        OPEN,
        BASELINE,
        SOURCES,
        CHANNELS,
        CAPABILITY,
        OPTION,
        TARGET,
        FILTER,
        PICK,
        SELECTION,
        WHOLE,
        MATERIALS,
        CANCEL,
        CONFIRM,
        COMPLETE,
        RETURN
    }

    private enum Category {

        REMOVE("native_remove"),
        ADD("native_add"),
        CHANGE("native_change");

        private final String status;

        Category(String status) {
            this.status = status;
        }

        int filter() {
            return ordinal() + 1;
        }

        int count(Counts counts) {
            return switch (this) {
                case REMOVE -> counts.removed;
                case ADD -> counts.added;
                case CHANGE -> counts.swapped + counts.turned;
            };
        }
    }

    private enum Expected {

        COMPLETE("complete"),
        SHORT("insufficient-stock"),
        BLOCKED("blocked-add"),
        CANCELED("cancel-after-harvest");

        private final String tag;

        Expected(String tag) {
            this.tag = tag;
        }

        void verify(HologramStockNativeWire.Reply reply, boolean accepted, Counts measured) {
            boolean valid = switch (this) {
                case COMPLETE -> accepted && reply.phase() == Phase.COMPLETE
                    && reply.placed() == measured.added + measured.removed + measured.swapped + measured.turned;
                case CANCELED -> accepted && reply.phase() == Phase.STOPPED && reply.placed() == 1;
                case SHORT, BLOCKED -> (reply.phase() == Phase.REFUSED || reply.phase() == Phase.STOPPED)
                    && reply.placed() == 0;
            };
            require(valid, "The actual native response for " + tag + " was " + reply);
        }
    }

    @Desugar
    private record Counts(int added, int removed, int swapped, int turned) {

        boolean matches(NBTTagCompound summary, Fixture fixture) {
            for (String key : new String[] { "added", "removed", "changed", "sourceCells", "targetCells" })
                if (!summary.hasKey(key, 3)) return false;
            return summary.getInteger("added") == added && summary.getInteger("removed") == removed
                && summary.getInteger("changed") == swapped + turned
                && summary.getInteger("sourceCells") == fixture.sourceCells
                && summary.getInteger("targetCells") == fixture.targetCells;
        }

        void write(JsonObject report) {
            report.addProperty("added", added);
            report.addProperty("removed", removed);
            report.addProperty("swapped", swapped);
            report.addProperty("turned", turned);
        }
    }

    @Desugar
    private record Fixture(String actor, int[] anchor, int slot, int metaId, int facing, int sourceMain, int targetMain,
        JsonObject sourceChannels, JsonObject targetChannels, int sourceCells, int targetCells, int sourceHeight,
        Counts changes, int destination, long readyFormationRevision) {}

    @Desugar
    private record Prepared(UUID request, long sequence, long revision, long packetFormationRevision) {}

    @Desugar
    private record Observed(HologramStockNativeWire.Key key, HologramStockNativeWire.ServerObservation observation) {

        long revision() {
            return observation.siteSettings()
                .getLong(HologramStockNativeWire.FORMATION_REVISION);
        }
    }

    @Desugar
    private record Pick(int[] position, int index, int[] point) {}

    private final Minecraft mc;
    private final Path output;
    private final String run, action, channel;
    private final int armCount;
    private final HologramFourMachineWireAudit wire;
    private final Gson gson = new Gson();
    private final JsonArray reports = new JsonArray();

    private Step step = Step.ARM;
    private long stepAt = System.nanoTime();
    private int arm = 1, naturalFrames, inputFrame, firstWire, editWire, firstBegins, filterIndex;
    private long openedAt, worldDraws, sourceTargetRevision, changedAt;
    private boolean sourcePanelRequested, sourcePanelVisited, candidateOpened, previewCanceled, published;
    private String screenshot;
    private HologramScreen screen;
    private Fixture fixture, previous;
    private Expected expected;
    private String toolId;
    private MiaoVisonLiteRenderer.MaterialPresentation model;
    private Counts measured;
    private final Map<String, Integer> renderedRowStatuses = new LinkedHashMap<>();
    private JsonObject changedSample;
    private boolean materialDockPressed;
    private long materialControlPressed;
    private int lastRecoveryChoice = -1;
    private Prepared prepared;
    private Observed sourceObservation;
    private Pick picked;
    private JsonArray inputs, picks;
    private JsonObject frames, quote;
    private HologramFourMachineWireAudit.Begin begin;

    HologramDedicatedTopologyClient(Minecraft mc, Path output, String run, HologramFourMachineWireAudit wire,
        String action) {
        require(supportsAction(action), "Unsupported topology scenario " + action);
        this.mc = mc;
        this.output = output;
        this.run = run;
        this.wire = Objects.requireNonNull(wire, "Topology scenario must use the dedicated native wire audit");
        this.action = action;
        armCount = TOWER.equals(action) ? 4 : ROUNDTRIP.equals(action) ? 2 : 1;
        channel = switch (action) {
            case MAIN -> "main";
            case TOWER -> HEIGHT;
            default -> SECTORS;
        };
    }

    static boolean supportsAction(String action) {
        return ROUNDTRIP.equals(action) || MAIN.equals(action) || TOWER.equals(action);
    }

    boolean published() {
        return published;
    }

    void advance() throws Exception {
        if (published) return;
        require(
            wire.failure()
                .isEmpty(),
            wire.failure());
        require(
            System.nanoTime() - stepAt < (step == Step.COMPLETE ? JOB_TIMEOUT : PREVIEW_TIMEOUT),
            "Timed out waiting for " + step + " in topology arm " + arm);
        switch (step) {
            case ARM -> {
                readFixture();
                return;
            }
            case OPEN -> {
                openController();
                return;
            }
            default -> {}
        }
        require(HologramRenderer.worldDrawCalls() == worldDraws, "The formed action drew a model in the world");
        if (step == Step.COMPLETE) {
            settle();
            return;
        }
        if (step == Step.RETURN) {
            returnToWorld();
            return;
        }
        require(mc.currentScreen == screen, "An unrelated screen replaced the armed controller workbench");
        require(wire.beginCount() == firstBegins, "Preview or material review emitted a BEGIN");
        if (naturalFrames <= inputFrame) return;
        if (screen.ui.tutorial.active()) {
            skipTutorial();
            return;
        }
        switch (step) {
            case BASELINE -> baseline();
            case SOURCES -> sources();
            case CHANNELS -> channels();
            case CAPABILITY -> capability();
            case OPTION -> option();
            case TARGET -> target();
            case FILTER -> filter();
            case PICK -> pick();
            case SELECTION -> selection();
            case WHOLE -> whole();
            case MATERIALS -> materials();
            case CANCEL -> cancel();
            case CONFIRM -> confirm();
            default -> throw new IllegalStateException("Unexpected topology step " + step);
        }
    }

    void draw(GuiScreen gui) throws Exception {
        if (screen == null || gui != screen || published) return;
        naturalFrames++;
        var drawn = HologramRenderer.editorMaterialPresentation();
        model = drawn != null && drawn.drawnAtNanos() >= Math.max(openedAt, stepAt) && !screen.ui.tutorial.active()
            ? drawn
            : null;
        if (screenshot == null) return;
        boolean materials = "cancel-materials".equals(screenshot) || "confirm-materials".equals(screenshot);
        boolean candidates = "added-candidates".equals(screenshot);
        boolean heightOptions = "inherited-height-options".equals(screenshot);
        if (materials ? !screen.ui.review.materialDialogOpen()
            : candidates ? !present("config.candidate.row.0")
                : heightOptions ? !present("config.option.row.0") || !present("config.option.row.1") : !completeModel())
            return;
        var frame = new JsonObject();
        frame.addProperty("drawPost", naturalFrames);
        frame.addProperty("targetRevision", data().getLong(REVISION));
        frame.addProperty("filter", data().getInteger(FILTER));
        if (model != null) {
            frame.addProperty("serial", model.serial());
            frame.addProperty("openToDrawNanos", model.drawnAtNanos() - openedAt);
            frame.addProperty("cells", model.state().cells.size());
            frame.addProperty("submittedCells", model.submittedCells());
            frame.addProperty("bodyMaterial", model.bodyMaterial());
        }
        if ("complete-target".equals(screenshot)) {
            if (!samePresentedTarget()) return;
            var presented = model.state().data;
            frame.addProperty("targetRevision", presented.getLong(REVISION));
            frame.addProperty("fullReplacement", presented.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL));
            var diff = new JsonObject();
            for (String key : new String[] { "sourceCells", "targetCells", "changed", "added", "removed" })
                diff.addProperty(
                    key,
                    presented.getCompoundTag(DIFF)
                        .getInteger(key));
            frame.add("drawnDifference", diff);
        }
        if ("complete-target".equals(screenshot) || screenshot.startsWith("native_")) {
            require(samePresentedTarget(), "The inspected caption did not draw the prepared target");
            recordViewportCaption(frame);
        }
        if ("formed-source".equals(screenshot)) {
            require(
                sourceObservation != null && sourceObservation.revision()
                    == model.state().data.getLong(HologramStockNativeWire.FORMATION_REVISION),
                "The source screenshot did not draw the matched native opening");
            frame.addProperty(
                "observationRequest",
                sourceObservation.key()
                    .request()
                    .toString());
            frame.addProperty("formationRevision", sourceObservation.revision());
            if (TOWER.equals(action)) {
                frame.add("nativePieces", verifyTowerSourceProof(sourceObservation.observation()));
                frame.add("visibleLayers", verifyTowerLayers(model.state(), fixture.sourceHeight, false));
            }
        } else if ("complete-target".equals(screenshot)) {
            frame.addProperty(
                "prepareRequest",
                prepared.request()
                    .toString());
            if (TOWER.equals(action)) frame.add(
                "targetLayers",
                verifyTowerLayers(
                    model.state(),
                    fixture.targetChannels.get(HEIGHT)
                        .getAsInt(),
                    true));
        } else if (heightOptions) {
            frame.addProperty("heightOptionLabel", verifyInheritedHeight());
            frame.addProperty("firstExplicitHeight", 3);
            frame.addProperty(
                "heightSignalUnset",
                !data().getCompoundTag("channels")
                    .hasKey(HEIGHT));
        }
        String image = "gtmb-" + action + "-" + arm + "-" + screenshot + ".png";
        ScreenShotHelper.saveScreenshot(output.toFile(), image, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(image)),
            "Missing natural GUI capture " + image);
        frame.addProperty("image", image);
        frames.add(screenshot, frame);
        screenshot = null;
    }

    private void recordViewportCaption(JsonObject frame) {
        int filter = model.state().data.getInteger(FILTER);
        int count = switch (filter) {
            case 1 -> fixture.changes.removed();
            case 2 -> fixture.changes.added();
            case 3 -> fixture.changes.swapped() + fixture.changes.turned();
            default -> fixture.targetCells;
        };
        String name = switch (filter) {
            case 1 -> "filter_removed";
            case 2 -> "filter_added";
            case 3 -> "filter_changed";
            default -> "filter_all";
        };
        var caption = WidgetTree.findFirstWithName(
            screen.getScreen()
                .getMainPanel(),
            "editor_native_viewport_caption",
            TextWidget.class);
        require(
            caption != null && screen.ui.shell.nativeWidgetBounds(caption) != null,
            "The prepared workbench viewport count was not actually attached");
        String scope = StatCollector.translateToLocal("gtmb.hologram.projector.native.replace." + name);
        String expected = StatCollector
            .translateToLocalFormatted("gtmb.hologram.projector.native.replace.viewport_caption", scope, count);
        String actual = caption.getKey()
            .get();
        require(
            actual.equals(expected) && actual.contains(Integer.toString(count)),
            "The visible workbench viewport count differs from verified geometry: " + actual + " / " + expected);
        frame.addProperty("viewportCaption", actual);
        frame.addProperty("viewportCount", count);
    }

    JsonObject diagnostics() {
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("action", action);
        result.addProperty("arm", arm);
        result.addProperty("step", step.name());
        result.add("arms", reports);
        result.add("inputs", inputs);
        result.add("frames", frames);
        result.add("picks", picks);
        if (measured != null) {
            var observed = new JsonObject();
            var expected = new JsonObject();
            measured.write(observed);
            fixture.changes.write(expected);
            result.add("renderedDifference", observed);
            result.add("expectedDifference", expected);
            result.add("renderedRowStatuses", gson.toJsonTree(renderedRowStatuses));
            result.add("renderedChangedSample", changedSample);
        }
        if (model != null) {
            var rendered = model.state();
            result.addProperty("presentedRevision", rendered.data.getLong(REVISION));
            result.addProperty(
                "presentedFullReplacement",
                rendered.data.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL));
            result.addProperty("presentedCells", rendered.cells.size());
            result.addProperty("presentedSubmittedCells", model.submittedCells());
        }
        if (screen != null) {
            result.addProperty("notice", screen.ui.session.notice());
            result.addProperty("stage", data().getString("nativeStage"));
            result.addProperty("targetRevision", data().getLong(REVISION));
            result.addProperty("sourcePending", data().getBoolean("capturePending"));
            result.addProperty("targetReady", data().getBoolean("nativeTargetReady"));
            result.addProperty("cells", screen.ui.session.state().cells.size());
            result.addProperty("modal", screen.ui.shell.tutorialModalIdentity());
            result.addProperty(
                "delta",
                data().getCompoundTag(DIFF)
                    .toString());
            result.addProperty(
                "material",
                screen.ui.review.materialDialogProbeState()
                    .toString());
            result.addProperty("controllerContext", data().getBoolean("localStandardController"));
            result.addProperty("screenOwnsNativeController", screen.localControllerStandard());
            result.addProperty("materialLocalReview", screen.ui.review.localMaterials() != null);
            result.addProperty("materialSubmitBlocker", screen.ui.review.localSubmitBlocker());
            result.addProperty("nativeActionBlocker", screen.nativeActionBlocker(Operation.REPLACE));
            result.addProperty("dockPage", screen.ui.shell.dockPage());
            result.addProperty("dockExpanded", screen.ui.shell.dockExpanded());
            result.addProperty("differenceFilter", data().getInteger(FILTER));
            result.addProperty("guiView", screen.ui.preview.view());
        }
        var trace = wire.snapshot();
        result.add("wireTail", gson.toJsonTree(trace.subList(Math.max(0, trace.size() - 12), trace.size())));
        return result;
    }

    private void readFixture() throws Exception {
        Path file = output.resolve("server-" + arm + ".json");
        if (!Files.isRegularFile(file)) return;
        var ready = HologramDedicatedConstructionProbe.read(file);
        expected = !TOWER.equals(action) ? Expected.COMPLETE : switch (arm) {
            case 2 -> Expected.SHORT;
            case 3 -> Expected.BLOCKED;
            case 4 -> Expected.CANCELED;
            default -> Expected.COMPLETE;
        };
        require(
            run.equals(
                ready.get("runId")
                    .getAsString())
                && action.equals(
                    ready.get("action")
                        .getAsString())
                && ready.get("arm")
                    .getAsInt() == arm
                && ready.get("armCount")
                    .getAsInt() == armCount
                && expected.tag.equals(
                    ready.get("case")
                        .getAsString())
                && ready.get("sources")
                    .getAsInt() == AE_SOURCE,
            "Mismatched topology fixture owner, arm or material source");
        materialDockPressed = false;
        materialControlPressed = 0;
        lastRecoveryChoice = -1;
        fixture = new Fixture(
            ready.get("actor")
                .getAsString(),
            gson.fromJson(ready.get("anchor"), int[].class),
            ready.get("slot")
                .getAsInt(),
            ready.get("metaId")
                .getAsInt(),
            ready.get("facing")
                .getAsInt(),
            ready.get("sourceMain")
                .getAsInt(),
            ready.get("targetMain")
                .getAsInt(),
            ready.getAsJsonObject("sourceChannels"),
            ready.getAsJsonObject("targetChannels"),
            ready.get("sourceCells")
                .getAsInt(),
            ready.get("targetCells")
                .getAsInt(),
            ready.has("sourceHeight") ? ready.get("sourceHeight")
                .getAsInt() : 0,
            new Counts(
                ready.get("added")
                    .getAsInt(),
                ready.get("removed")
                    .getAsInt(),
                ready.get("swapped")
                    .getAsInt(),
                ready.get("turned")
                    .getAsInt()),
            ready.get("destination")
                .getAsInt(),
            ready.get("fixtureReadyFormationRevision")
                .getAsLong());
        require(
            fixture.anchor.length == 3 && fixture.slot >= 0
                && fixture.slot < 9
                && fixture.metaId > 0
                && fixture.readyFormationRevision > 0
                && fixture.sourceCells > 1
                && fixture.targetCells > 1,
            "Incomplete formed topology fixture");
        var expected = fixture.changes;
        require(
            expected.added >= 0 && expected.removed >= 0
                && expected.swapped >= 0
                && expected.turned >= 0
                && expected.added + expected.removed + expected.swapped + expected.turned > 0
                && fixture.sourceCells + expected.added - expected.removed == fixture.targetCells,
            "Inconsistent independent topology counts");
        verifyParameters();
        if (previous != null) require(
            Arrays.equals(previous.anchor, fixture.anchor) && previous.slot == fixture.slot
                && previous.metaId == fixture.metaId
                && previous.facing == fixture.facing
                && previous.targetMain == fixture.sourceMain
                && previous.targetChannels.equals(fixture.sourceChannels)
                && previous.targetCells == fixture.sourceCells,
            "Round trip did not retain the controller or re-form into the prior target");
        naturalFrames = inputFrame = filterIndex = 0;
        previewCanceled = candidateOpened = sourcePanelVisited = sourcePanelRequested = false;
        model = null;
        begin = null;
        measured = null;
        prepared = null;
        sourceObservation = null;
        picked = null;
        screenshot = null;
        inputs = new JsonArray();
        picks = new JsonArray();
        frames = new JsonObject();
        quote = new JsonObject();
        firstBegins = wire.beginCount();
        next(Step.OPEN);
    }

    private void verifyParameters() {
        if (TOWER.equals(action)) {
            require(
                fixture.sourceHeight == 4 && fixture.sourceMain == 1
                    && fixture.targetMain == 1
                    && fixture.sourceChannels.entrySet()
                        .isEmpty()
                    && fixture.targetChannels.entrySet()
                        .size() == 1
                    && fixture.targetChannels.get(HEIGHT)
                        .getAsInt() == 3
                    && fixture.destination == 0,
                "The tower scenario needs four native layers with no published source height signal and a target of 3");
            return;
        }
        if (MAIN.equals(action)) {
            require(
                fixture.sourceMain == 6 && fixture.targetMain == 5
                    && fixture.sourceChannels.get(SECTORS)
                        .getAsInt() == 6
                    && fixture.sourceChannels.equals(fixture.targetChannels)
                    && fixture.destination == 1,
                "The main-channel scenario needs main 6→5 with six independent sectors");
            return;
        }
        int from = arm == 1 ? 6 : 5, to = arm == 1 ? 5 : 6;
        require(
            fixture.sourceMain == 6 && fixture.targetMain == 6
                && fixture.sourceChannels.get(channel)
                    .getAsInt() == from
                && fixture.targetChannels.get(channel)
                    .getAsInt() == to
                && fixture.destination == 1,
            "The center did not arm the expected native sector values");
        for (var entry : fixture.sourceChannels.entrySet()) if (!channel.equals(entry.getKey())) require(
            entry.getValue()
                .equals(fixture.targetChannels.get(entry.getKey())),
            "Unrelated native channel changed");
        require(
            fixture.sourceChannels.entrySet()
                .size()
                == fixture.targetChannels.entrySet()
                    .size(),
            "The fixture added or removed an unrelated channel");
    }

    private void openController() throws Exception {
        require(
            mc.currentScreen == null && fixture.actor.equals(
                mc.thePlayer.getUniqueID()
                    .toString())
                && !mc.thePlayer.capabilities.isCreativeMode,
            "The armed survival actor does not own the native world");
        ItemStack held = mc.thePlayer.getHeldItem();
        if (mc.thePlayer.inventory.currentItem != fixture.slot || held == null
            || held.getItem() != ProjectorRegistry.projector
            || !held.hasTagCompound()) return;
        String candidateTool = held.getTagCompound()
            .getString("gtitHologramToolId");
        if (candidateTool.isEmpty()) return;
        require(
            !ROUNDTRIP.equals(action) || toolId == null || toolId.equals(candidateTool),
            "The round trip used a different tool");
        int[] p = fixture.anchor;
        if (!(mc.theWorld.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity tile)
            || tile.getMetaTileID() != fixture.metaId
            || !(tile.getMetaTileEntity() instanceof IAlignment alignment)
            || alignment.getExtendedFacing()
                .ordinal() != fixture.facing)
            return;
        firstWire = wire.eventCount();
        var originalHit = mc.objectMouseOver;
        try {
            screen = HologramColdOpenTiming.nativeControllerClick(
                mc,
                p[0],
                p[1],
                p[2],
                tile.getFrontFacing()
                    .ordinal(),
                at -> openedAt = at);
        } finally {
            mc.objectMouseOver = originalHit;
        }
        toolId = candidateTool;
        worldDraws = HologramRenderer.worldDrawCalls();
        require(screen.localControllerStandard(), "Native right click opened a different controller workbench");
        next(Step.BASELINE);
    }

    private void skipTutorial() throws Exception {
        var overlay = HologramTestLabUiDiagnostics.readDiagnosticField(screen.ui.tutorial, "overlay");
        if (overlay == null) return;
        var nav = (IWidget[]) HologramTestLabUiDiagnostics.readDiagnosticField(overlay, "navigation");
        IWidget skip = nav[2];
        if (skip == null || screen.ui.shell.nativeWidgetBounds(skip) == null) return;
        require("tutorial.skip".equals(skip.getName()), "The tutorial has no attached Skip action");
        clickAttached("tutorial.skip", skip);
    }

    private void baseline() throws Exception {
        if (!completeModel() || !data().getBoolean("nativeTargetReady")) return;
        if (sourceObservation == null) sourceObservation = formObservation();
        if (sourceObservation == null) return;
        var proof = sourceObservation.observation();
        if (TOWER.equals(action)) {
            verifyTowerSourceProof(proof);
            verifyInheritedHeight();
        } else require(
            configuration(model.state().data, fixture.sourceMain, fixture.sourceChannels)
                && model.state().cells.size() == fixture.sourceCells
                && model.submittedCells() == fixture.sourceCells,
            "The first complete frame does not represent the independently formed source");
        sourceTargetRevision = data().getLong(REVISION);
        require(!HologramInputContext.allowsWorldModel(model.state()), "The formed source can appear as a world ghost");
        if (!capture("formed-source") || !onDock(3)) return;
        if (click("control.1721")) next(Step.SOURCES);
    }

    private JsonArray verifyTowerSourceProof(HologramStockNativeWire.ServerObservation proof) {
        require(matchingSite(proof), "The displayed tower lacked a matching native formed observation");
        var settings = proof.siteSettings();
        require(
            settings.getLong(HologramStockNativeWire.FORMATION_REVISION) == sourceObservation.revision()
                && !settings.getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS)
                && !settings.getCompoundTag("channels")
                    .hasKey(HEIGHT)
                && !model.state().data.getCompoundTag("channels")
                    .hasKey(HEIGHT),
            "A fallback height was published as the original tower's native signal");
        var pieces = settings.getTagList(HologramStockNativeWire.FORMED_PIECES, 10);
        require(pieces.tagCount() == fixture.sourceHeight, "The original tower lacks four native check pieces");
        var proofRows = new JsonArray();
        for (int i = 0; i < pieces.tagCount(); i++) {
            var piece = pieces.getCompoundTagAt(i);
            String name = piece.getString("name");
            int a = piece.getInteger("a"), b = piece.getInteger("b"), c = piece.getInteger("c");
            require(
                (i == 0 ? "base" : "layer").equals(name) && a == 1 && b == i && c == 0,
                "The protocol did not carry the exact four-layer checked tower pieces");
            var row = new JsonObject();
            row.addProperty("name", name);
            row.add("offset", gson.toJsonTree(new int[] { a, b, c }));
            proofRows.add(row);
        }
        return proofRows;
    }

    private JsonObject verifyTowerLayers(HologramState state, int height, boolean target) {
        var visible = new int[height];
        for (var cell : state.cells) {
            if (!cell.anchor && (!solid(cell.block(false)) || target && Category.REMOVE.status.equals(cell.status)))
                continue;
            require(
                cell.dx >= -1 && cell.dx <= 1 && cell.dz >= 0 && cell.dz <= 2 && cell.dy >= 0 && cell.dy < height,
                "A drawn tower member lies outside the proved floors");
            int bit = 1 << (cell.dx + 1 + 3 * cell.dz);
            require((visible[cell.dy] & bit) == 0, "Duplicate tower member in the drawn geometry");
            visible[cell.dy] |= bit;
        }
        int full = (1 << 9) - 1, perimeter = full ^ (1 << 4);
        var layerYs = new int[height];
        var visibleCounts = new int[height];
        for (int y = 0; y < height; y++) {
            if (y == 0 || y == height - 1) require(visible[y] == full, "The tower base or roof was not drawn");
            else {
                require((visible[y] & perimeter) == perimeter, "The expected tower layer perimeter was not drawn");
                // A bare old check declaration may render the solid alternative for its interior air.
                if (target) require(visible[y] == perimeter, "The constructed tower obscured its known interior air");
            }
            layerYs[y] = y;
            visibleCounts[y] = Integer.bitCount(visible[y]);
        }
        var layers = new JsonObject();
        layers.add("relativeY", gson.toJsonTree(layerYs));
        layers.add("solidCells", gson.toJsonTree(visibleCounts));
        return layers;
    }

    private String verifyInheritedHeight() {
        var cap = screen.ui.config.capability(HEIGHT);
        require(
            cap != null && cap.getBoolean("editable")
                && !cap.getBoolean("explicit")
                && !data().getCompoundTag("channels")
                    .hasKey(HEIGHT)
                && screen.ui.config.optionIndex(cap) == 0,
            "The formed tower should inherit its actual structure before the first height selection");
        var options = cap.getTagList("options", 10);
        require(
            options.tagCount() == 11 && !options.getCompoundTagAt(0)
                .getBoolean("present"),
            "The tower height chooser did not offer native 3–12 plus one inheritance option");
        for (int i = 1; i < options.tagCount(); i++) {
            var option = options.getCompoundTagAt(i);
            require(
                option.getBoolean("present") && option.getInteger("value") == i + 2,
                "The formed height chooser does not use the declared native options");
        }
        String shown = screen.ui.config.optionLabel(cap);
        require(
            !INHERIT_SITE.equals(shown) && StatCollector.translateToLocal(INHERIT_SITE)
                .equals(shown),
            "The unset tower height did not display the localized inherited site");
        return shown;
    }

    private void verifyNoReplacementBeforeOption() {
        var events = wire.snapshot();
        for (int i = firstWire; i < events.size(); i++) {
            var event = events.get(i);
            require(
                !(Integer.valueOf(Command.PREPARE.ordinal())
                    .equals(event.get("nativeCommand"))
                    && Integer.valueOf(Operation.REPLACE.wireId())
                        .equals(event.get("nativeOperation"))),
                "The tower started replacement preparation before its first explicit height selection");
        }
    }

    private Observed formObservation() {
        long drawnRevision = model.state().data.getLong(HologramStockNativeWire.FORMATION_REVISION);
        if (drawnRevision <= 0) return null;
        var events = wire.snapshot();
        for (int i = firstWire; i < events.size(); i++) {
            var event = events.get(i);
            if (!Integer.valueOf(Command.PROBE.ordinal())
                .equals(event.get("nativeCommand"))) continue;
            var reply = wire.latest(UUID.fromString((String) event.get("request")));
            if (reply == null || reply.phase() != Phase.CAPABLE || !matchingSite(reply.observation())) continue;
            var candidate = new Observed(reply.key(), reply.observation());
            if (candidate.revision() == drawnRevision) return candidate;
        }
        return null;
    }

    private void sources() throws Exception {
        require(
            data().getInteger("nativeAction") == Operation.REPLACE.uiIndex(),
            "The actual Replace control did not select the formed action");
        if (!present("config.sources.close")) {
            if (sourcePanelVisited) {
                next(Step.CHANNELS);
            } else if (!sourcePanelRequested && onDock(4) && click("control.78")) {
                sourcePanelRequested = true;
            }
            return;
        }
        sourcePanelVisited = true;
        for (int i = 0; i < SOURCE_KEYS.length; i++) if (screen.ui.config.sourceEnabled(SOURCE_KEYS[i]) != (i == 2)) {
            click("control." + (84 + i));
            return;
        }
        click("config.sources.close");
    }

    private void channels() throws Exception {
        if (onDock(3) && click("control.60")) next(Step.CAPABILITY);
    }

    private void capability() throws Exception {
        if (!present("config.channels.close")) return;
        int row = row(screen.ui.config.capabilities(), value -> channel.equals(value.getString("id")));
        require(row >= 0, "No declared native capability " + channel);
        if (clickPaged("config.capability.row.", "config.channels.rows", row, 4)) next(Step.OPTION);
    }

    private void option() throws Exception {
        if (!channel.equals(screen.ui.config.optionChannel()) || !present("config.options.close")) return;
        int value = "main".equals(channel) ? fixture.targetMain
            : fixture.targetChannels.get(channel)
                .getAsInt();
        var cap = screen.ui.config.capability(channel);
        require(cap != null, "The selected capability disappeared");
        int row = row(
            cap.getTagList("options", 10),
            entry -> entry.getBoolean("present") && entry.getInteger("value") == value);
        if (TOWER.equals(action)) {
            verifyNoReplacementBeforeOption();
            require(row == 1, "Height 3 should be the first enabled native choice after inheritance");
            if (!capture("inherited-height-options")) return;
        }
        if (row >= 0) {
            editWire = wire.eventCount();
            if (!clickPaged("config.option.row.", "config.options.rows", row, 7)) return;
        } else {
            if (!present("control.68") || !click("config.option.value")) return;
            HologramMuiProbeInput.key(screen, (char) 1, Keyboard.KEY_A);
            for (char digit : Integer.toString(value)
                .toCharArray())
                HologramMuiProbeInput.key(screen, digit, Keyboard.getKeyIndex(Character.toString(digit)));
            editWire = wire.eventCount();
            require(click("control.68"), "The typed native option was not submitted");
        }
        changedAt = System.nanoTime();
        next(Step.TARGET);
    }

    private static int row(NBTTagList rows, Predicate<NBTTagCompound> desired) {
        for (int i = 0; i < rows.tagCount(); i++) if (desired.test(rows.getCompoundTagAt(i))) return i;
        return -1;
    }

    private boolean clickPaged(String prefix, String listName, int index, int page) throws Exception {
        int offset = screen.ui.config.drawerOffset();
        int within = index - offset;
        if (within >= 0 && within < page) return click(prefix + within);
        IWidget list = HologramMuiProbeInput.nativeVisibleWidget(screen, prefix + "0");
        while (list != null && !listName.equals(list.getName())) list = list.hasParent() ? list.getParent() : null;
        if (list == null) return false;
        var siblings = list.getParent()
            .getChildren();
        int pagerPosition = siblings.indexOf(list) + 1;
        require(pagerPosition > 0 && pagerPosition < siblings.size(), "The attached " + listName + " pager is missing");
        var pager = siblings.get(pagerPosition)
            .getChildren();
        require(
            pager.size() == 3 && pager.get(0) instanceof ButtonWidget && pager.get(2) instanceof ButtonWidget,
            "The native pager has no previous/next controls");
        boolean next = within >= page;
        clickAttached(listName + (next ? ".next" : ".previous"), pager.get(next ? 2 : 0));
        return false;
    }

    private void target() throws Exception {
        if (screen.ui.shell.hasModalPanel()) {
            if (screen.ui.config.optionChannel()
                .isEmpty()) click("config.channels.close");
            return;
        }
        if (!completeModel() || !samePresentedTarget()
            || data().getLong(REVISION) <= sourceTargetRevision
            || !configuration(data(), fixture.targetMain, fixture.targetChannels)
            || !data().getBoolean("nativeTargetReady")
            || !data().hasKey(DIFF, 10)) return;
        prepared = findPreparation();
        if (prepared == null) return;
        if (measured == null) measured = measure(model.state());
        require(
            measured.equals(fixture.changes) && measured.matches(data().getCompoundTag(DIFF), fixture),
            "The drawn differences, native summary and independent shape counts disagree: drawn " + measured
                + ", expected "
                + fixture.changes);
        require(
            model.state().data.getInteger(FILTER) == 0 && screen.ui.preview.view() == 0
                && screen.ui.preview.allLayers()
                && model.submittedCells() >= fixture.targetCells
                && model.submittedCells() <= fixture.sourceCells + measured.added
                && !HologramInputContext.allowsWorldModel(model.state()),
            "The first completed topology frame omitted the target");
        if (capture("complete-target")) next(Step.FILTER);
    }

    private Prepared findPreparation() {
        var events = wire.snapshot();
        long revision = data().getLong(REVISION);
        for (int i = events.size() - 1; i >= editWire; i--) {
            var event = events.get(i);
            if (!Integer.valueOf(Command.PREPARE.ordinal())
                .equals(event.get("nativeCommand"))
                || !Integer.valueOf(Operation.REPLACE.wireId())
                    .equals(event.get("nativeOperation")))
                continue;
            UUID id = UUID.fromString((String) event.get("request"));
            var reply = wire.latest(id);
            if (reply == null || reply.phase() != Phase.CAPABLE
                || !matchingSite(reply.observation())
                || reply.observation()
                    .targetRevision() != revision)
                continue;
            var summary = reply.observation()
                .siteSettings()
                .getCompoundTag(DIFF);
            if (fixture.changes.matches(summary, fixture)) return new Prepared(
                id,
                reply.key()
                    .sequence(),
                revision,
                reply.observation()
                    .siteSettings()
                    .getLong(HologramStockNativeWire.FORMATION_REVISION));
        }
        return null;
    }

    private boolean matchingSite(HologramStockNativeWire.ServerObservation site) {
        return site != null && site.stage() == Stage.FORMED
            && site.controller() == fixture.metaId
            && site.x() == fixture.anchor[0]
            && site.y() == fixture.anchor[1]
            && site.z() == fixture.anchor[2];
    }

    private Counts measure(HologramState state) {
        int added = 0, removed = 0, swapped = 0, turned = 0, anchors = 0;
        renderedRowStatuses.clear();
        changedSample = null;
        for (var cell : state.cells) {
            renderedRowStatuses.merge(cell.status, 1, Integer::sum);
            if (cell.anchor) {
                anchors++;
                require(
                    Arrays.equals(position(cell), fixture.anchor),
                    "The model did not retain the controller anchor");
                require(
                    !Category.REMOVE.status.equals(cell.status) && !Category.CHANGE.status.equals(cell.status)
                        && !Category.ADD.status.equals(cell.status),
                    "The controller was counted as a changed cell");
            }
            switch (cell.status) {
                case "native_add" -> added++;
                case "native_remove" -> removed++;
                case "native_change" -> {
                    if (changedSample == null) {
                        changedSample = new JsonObject();
                        changedSample.add("position", gson.toJsonTree(position(cell)));
                        changedSample.addProperty("actual", cell.id + "@" + cell.meta);
                        changedSample.addProperty("target", cell.wantId + "@" + cell.wantMeta);
                        changedSample.addProperty("actualFacing", cell.actualFacing);
                        changedSample.addProperty("targetFacing", cell.targetFacing);
                    }
                    if (cell.actualFacing >= 0 && cell.targetFacing >= 0
                        && cell.actualFacing != cell.targetFacing
                        && cell.id.equals(cell.wantId)
                        && cell.meta == cell.wantMeta
                        && sameItem(cell.actualStack, cell.targetStack)) turned++;
                    else swapped++;
                }
                default -> {}
            }
        }
        require(
            anchors == 1 && state.cells.size() == fixture.sourceCells + added,
            "The compared model lost the anchor or coordinates from the union");
        return new Counts(added, removed, swapped, turned);
    }

    private static boolean sameItem(ItemStack previous, ItemStack next) {
        return previous == null ? next == null
            : next != null && previous.getItem() == next.getItem() && previous.getItemDamage() == next.getItemDamage();
    }

    private void filter() throws Exception {
        if (filterIndex == Category.values().length) {
            next(Step.WHOLE);
            return;
        }
        Category category = Category.values()[filterIndex];
        if (category.count(measured) == 0) {
            var empty = new JsonObject();
            empty.addProperty("status", category.status);
            empty.addProperty("cells", 0);
            picks.add(empty);
            filterIndex++;
        } else if (onDock(3) && click("control." + (1726 + category.filter()))) {
            next(Step.PICK);
        }
    }

    private void pick() throws Exception {
        Category category = Category.values()[filterIndex];
        if (!completeModel() || model.state().data.getInteger(FILTER) != category.filter()
            || !(screen.ui.shell.scene() instanceof HologramEditorSceneWidget scene)
            || !scene.editFrameReady()
            || !screen.ui.preview.previewInteractive()) return;
        require(!screen.ui.shell.hasModalPanel(), "A modal blocked the difference viewport");
        for (var cell : model.state().cells) {
            if (!category.status.equals(cell.status)) continue;
            if (category == Category.ADD && cell.targetStack == null) continue;
            int[] point = visiblePoint(scene, cell);
            if (point == null) continue;
            picked = new Pick(position(cell), cell.index, point);
            var event = input("viewport." + category.status);
            event.put("pointer", point);
            event.put("worldPosition", picked.position);
            event.put("pickedIndex", picked.index);
            try {
                HologramMuiProbeInput.click(screen, point[0], point[1], 0);
            } finally {
                inputs.add(gson.toJsonTree(event));
            }
            inputFrame = naturalFrames;
            next(Step.SELECTION);
            return;
        }
        throw new IllegalStateException("No actual viewport hit for nonempty difference " + category.status);
    }

    private int[] visiblePoint(HologramEditorSceneWidget scene, HologramState.Cell cell) {
        int[] clip = screen.ui.shell.nativeWidgetBounds(scene);
        for (double[] face : FACE_POINTS) {
            double[] p = HologramRenderer.project(cell.dx + face[0], cell.dy + face[1], cell.dz + face[2]);
            int[] point = screen.ui.shell.sceneToScreen((int) Math.round(p[0]), (int) Math.round(p[1]));
            if (point == null || !HologramEbfHatchClickLedger.inside(clip, point[0], point[1])) continue;
            int[] local = screen.ui.shell.sceneLocalPoint(point[0], point[1]);
            if (local == null || HologramRenderer.pick(local[0], local[1]) != cell.index
                || !HologramRenderer.pickStructure(local[0], local[1])
                    .isEmpty())
                continue;
            var mui = screen.getScreen();
            mui.getContext()
                .updateState(point[0], point[1], 0);
            mui.onFrameUpdate();
            for (var hit : scene.getPanel()
                .getHovering()) if (hit.getElement() == scene) return point;
        }
        return null;
    }

    private void selection() throws Exception {
        var selected = screen.ui.session.selectedCell();
        Category category = Category.values()[filterIndex];
        require(
            selected != null && Arrays.equals(picked.position, position(selected))
                && category.status.equals(selected.status),
            "The real click selected a different difference cell");
        boolean oldBlock = solid(selected.block(true)), targetBlock = solid(selected.block(false));
        require(
            oldBlock == (category != Category.ADD) && targetBlock == (category != Category.REMOVE),
            "The selected difference does not describe the original and target material at this coordinate");
        if (category == Category.ADD && !reviewCandidates()) return;
        if (!capture(category.status)) return;
        var evidence = new JsonObject();
        evidence.addProperty("status", category.status);
        evidence.addProperty("cells", category.count(measured));
        evidence.add("worldPosition", gson.toJsonTree(picked.position));
        evidence.add("point", gson.toJsonTree(picked.point));
        evidence.addProperty("oldBlock", selected.id);
        evidence.addProperty("oldMeta", selected.meta);
        evidence.addProperty("oldFacing", selected.actualFacing);
        evidence.addProperty("targetBlock", selected.wantId);
        evidence.addProperty("targetMeta", selected.wantMeta);
        evidence.addProperty("targetFacing", selected.targetFacing);
        picks.add(evidence);
        filterIndex++;
        next(Step.FILTER);
    }

    private boolean reviewCandidates() throws Exception {
        if (!candidateOpened) {
            if (onDock(0) && click("control.95")) candidateOpened = true;
            return false;
        }
        if (!frames.has("added-candidates")) {
            if (present("config.candidates.close") && present("config.candidate.row.0")) capture("added-candidates");
            return false;
        }
        if (!screen.ui.shell.hasModalPanel()) return true;
        click("config.candidates.close");
        return false;
    }

    private void whole() throws Exception {
        if (data().getInteger(FILTER) != 0) {
            if (onDock(3)) click("control.1726");
            return;
        }
        if (!completeModel() || model.state().data.getInteger(FILTER) != 0) return;
        require(data().getLong(REVISION) == prepared.revision, "Selecting differences revised the planned operation");
        next(Step.MATERIALS);
    }

    private void materials() throws Exception {
        if (!screen.ui.review.materialDialogOpen()) {
            if (materialControlPressed != 0) {
                require(
                    System.nanoTime() - materialControlPressed < 40_000_000_000L,
                    "The single real Materials click did not open a review for the presented native target");
                return;
            }
            if (!samePresentedTarget() || !completeModel()) return;
            if (click("control.50")) materialControlPressed = System.nanoTime();
            else if (!materialDockPressed && click("launcher.8")) materialDockPressed = true;
            return;
        }
        int destination = screen.ui.review.nativeRecoveryDestination();
        if (destination != fixture.destination) {
            if (destination != lastRecoveryChoice && click("materials.control.252")) lastRecoveryChoice = destination;
            return;
        }
        var actual = readVisibleQuote();
        if (actual == null || !capture(previewCanceled ? "confirm-materials" : "cancel-materials")) return;
        quote = actual;
        if (previewCanceled) next(Step.CONFIRM);
        else if (click("materials.control.54")) next(Step.CANCEL);
    }

    private JsonObject readVisibleQuote() {
        var modal = screen.ui.review.materialDialogProbeState();
        if (modal.getLong("drawnFrames") <= 0 || !present("materials.control.252")
            || !present("materials.control.55")
            || !screen.ui.review.materialControlEnabled(55)) return null;
        var review = screen.ui.review.localFrame();
        if (review == null || !review.ready()) return null;
        var rows = review.rows()
            .getTagList("rows", 10);
        long required = 0, recovered = 0, knownMissing = 0;
        var items = new JsonArray();
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            long needs = Long.parseLong(HologramMaterialReview.amount(row, "required"));
            long returns = row.getLong("recovered");
            if (needs == 0 && returns == 0) continue;
            var item = HologramMaterialQuote.readItem(row);
            require(item != null, "A material row has no real payable or recoverable item");
            var line = new JsonObject();
            line.addProperty("item", Item.itemRegistry.getNameForObject(item.getItem()));
            line.addProperty("meta", item.getItemDamage());
            line.addProperty("required", needs);
            line.addProperty("recovered", returns);
            if (row.getBoolean("availableKnown")) {
                long missing = Long.parseLong(HologramMaterialReview.amount(row, "missing"));
                line.addProperty("missing", missing);
                knownMissing += missing;
            }
            items.add(line);
            required += needs;
            recovered += returns;
        }
        require(
            required == (long) measured.added + measured.swapped
                && (measured.removed + measured.swapped == 0 ? recovered == 0 : recovered > 0),
            "The attached material review did not cover new parts and recovery from the original structure");
        var evidence = new JsonObject();
        evidence.addProperty("visibleRows", modal.getInteger("rows"));
        evidence.addProperty("required", required);
        evidence.addProperty("recovered", recovered);
        evidence.addProperty("knownMissing", knownMissing);
        evidence.addProperty("destination", screen.ui.review.nativeRecoveryDestination());
        evidence.addProperty("scope", review.scope());
        evidence.add("items", items);
        return evidence;
    }

    private void cancel() throws Exception {
        if (screen.ui.shell.hasModalPanel() || screen.ui.review.materialDialogOpen() || !completeModel()) return;
        require(
            wire.beginCount() == firstBegins && data().getInteger(FILTER) == 0
                && configuration(data(), fixture.targetMain, fixture.targetChannels),
            "Cancel began or discarded the target");
        if (!capture("returned-from-materials")) return;
        previewCanceled = true;
        materialDockPressed = false;
        materialControlPressed = 0;
        lastRecoveryChoice = -1;
        next(Step.MATERIALS);
    }

    private void confirm() throws Exception {
        require(previewCanceled && wire.beginCount() == firstBegins, "The material cancellation was not observed");
        if (!screen.ui.review.materialDialogOpen() || !screen.ui.review.materialControlEnabled(55)) return;
        var exact = findPreparation();
        if (exact == null) return;
        prepared = exact;
        if (click("materials.control.55")) next(Step.COMPLETE);
    }

    private void settle() throws Exception {
        if (begin == null) begin = wire.beginAfter(firstBegins);
        if (begin == null) return;
        require(
            wire.beginCount() == firstBegins + 1 && begin.operation == Operation.REPLACE.wireId()
                && begin.destination == fixture.destination
                && (begin.sources & 7) == AE_SOURCE
                && begin.targetRevision == prepared.revision
                && !begin.request.equals(prepared.request)
                && !begin.hasTargetConfiguration,
            "Actual BEGIN did not match the prepared revision, source or recovery");
        var reply = wire.latest(begin.request);
        if (reply == null || reply.phase() == Phase.ACCEPTED || reply.phase() == Phase.ACTIVE) return;
        var events = wire.snapshot();
        boolean accepted = events.stream()
            .anyMatch(
                event -> begin.request.toString()
                    .equals(event.get("request")) && "ACCEPTED".equals(event.get("phase")));
        expected.verify(reply, accepted, measured);
        var report = new JsonObject();
        report.addProperty("runId", run);
        report.addProperty("action", action);
        report.addProperty("arm", arm);
        report.addProperty("case", expected.tag);
        report.addProperty("actor", fixture.actor);
        report.add("anchor", gson.toJsonTree(fixture.anchor));
        report.addProperty("destination", fixture.destination);
        report.addProperty("fixtureReadyFormationRevision", fixture.readyFormationRevision);
        report.addProperty(
            "observationRequest",
            sourceObservation.key()
                .request()
                .toString());
        report.addProperty(
            "observationSequence",
            sourceObservation.key()
                .sequence());
        report.addProperty(
            "observationTargetRevision",
            sourceObservation.observation()
                .targetRevision());
        report.addProperty("observedFormationRevision", sourceObservation.revision());
        report.addProperty("request", begin.request.toString());
        report.addProperty(
            "beginSequence",
            reply.key()
                .sequence());
        report.addProperty("prepareRequest", prepared.request.toString());
        report.addProperty("prepareSequence", prepared.sequence());
        report.addProperty("preparedPacketFormationRevision", prepared.packetFormationRevision());
        report.addProperty("targetRevision", begin.targetRevision);
        report.addProperty(
            "phase",
            reply.phase()
                .name());
        report.addProperty("terminalReason", reply.reason());
        report.addProperty("placed", reply.placed());
        report.addProperty("accepted", accepted);
        report.addProperty("previewCanceledBeforeBegin", previewCanceled);
        report.addProperty("beginsBeforeConfirm", 0);
        report.addProperty("sourceCells", fixture.sourceCells);
        report.addProperty("targetCells", fixture.targetCells);
        report.addProperty("channel", channel);
        report.addProperty("editTime", changedAt);
        report.addProperty("worldProjectionDraws", HologramRenderer.worldDrawCalls() - worldDraws);
        measured.write(report);
        report.add("inputs", inputs);
        report.add("frames", frames);
        report.add("picks", picks);
        report.add("materialReview", quote);
        report.add("wire", gson.toJsonTree(events.subList(firstWire, events.size())));
        HologramDedicatedConstructionProbe.write(output.resolve("client-" + arm + ".json"), report);
        reports.add(report);
        if (arm == armCount) {
            published = true;
            return;
        }
        next(Step.RETURN);
    }

    private void returnToWorld() throws Exception {
        if (mc.currentScreen == screen) {
            if (naturalFrames <= inputFrame) return;
            if (screen.ui.review.materialDialogOpen()) {
                click("materials.control.54");
                return;
            }
            if (!click("header.back")) {
                var event = input("native-escape");
                HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
                inputs.add(gson.toJsonTree(event));
                inputFrame = naturalFrames;
            }
            return;
        }
        require(mc.currentScreen == null, "Round trip left the controller for an unrelated screen");
        if (ROUNDTRIP.equals(action)) previous = fixture;
        screen = null;
        arm++;
        next(Step.ARM);
    }

    private boolean samePresentedTarget() {
        if (model == null) return false;
        var selected = screen.ui.session.state();
        var drawn = model.state();
        String full = HologramStockNativeWire.REPLACEMENT_FULL;
        return drawn.cells == selected.cells && drawn.data.getBoolean(full)
            && selected.data.getBoolean(full)
            && drawn.data.getLong(REVISION) == selected.data.getLong(REVISION)
            && drawn.data.getCompoundTag(DIFF)
                .equals(selected.data.getCompoundTag(DIFF));
    }

    private boolean completeModel() {
        return model != null && model.complete()
            && (model.bodyMaterial() || model.state().data.getInteger(FILTER) > 0)
            && model.state().data.getLong(REVISION) == data().getLong(REVISION)
            && "FORMED".equals(model.state().data.getString("nativeStage"))
            && !model.state().data.getBoolean("displayPartial")
            && !model.state().data.getBoolean("capturePending");
    }

    private boolean capture(String name) {
        if (frames.has(name)) return true;
        require(screenshot == null || name.equals(screenshot), "Another DrawPost capture is still pending");
        screenshot = name;
        return false;
    }

    private static boolean configuration(NBTTagCompound data, int main, JsonObject expectedChannels) {
        if (data.getInteger("main") != main) return false;
        var actual = data.getCompoundTag("channels");
        for (var entry : expectedChannels.entrySet()) {
            String key = entry.getKey();
            if (!actual.hasKey(key, 3) || actual.getInteger(key) != entry.getValue()
                .getAsInt()) return false;
        }
        return true;
    }

    private NBTTagCompound data() {
        return screen.ui.session.state().data;
    }

    private boolean onDock(int page) throws Exception {
        if (screen.ui.shell.dockExpanded() && screen.ui.shell.dockPage() == page) return true;
        click("launcher." + page);
        return false;
    }

    private boolean present(String control) {
        return screen.ui.shell.targetBounds(control) != null;
    }

    private boolean click(String control) throws Exception {
        if (!present(control)) return false;
        var event = input(control);
        try {
            HologramMuiProbeInput.nativeTarget(screen, control, event);
        } finally {
            inputs.add(gson.toJsonTree(event));
        }
        inputFrame = naturalFrames;
        return true;
    }

    private void clickAttached(String control, IWidget widget) throws Exception {
        var event = input(control);
        try {
            HologramMuiProbeInput.nativeAttachedWidget(screen, control, widget, event);
        } finally {
            inputs.add(gson.toJsonTree(event));
        }
        inputFrame = naturalFrames;
    }

    private Map<String, Object> input(String control) {
        var event = new LinkedHashMap<String, Object>();
        event.put("control", control);
        event.put("drawPost", naturalFrames);
        event.put("phase", step.name());
        return event;
    }

    private void next(Step next) {
        step = next;
        stepAt = System.nanoTime();
    }

    private static boolean solid(Block block) {
        return block != null && block != Blocks.air;
    }

    private static int[] position(HologramState.Cell cell) {
        return new int[] { cell.x, cell.y, cell.z };
    }
}
