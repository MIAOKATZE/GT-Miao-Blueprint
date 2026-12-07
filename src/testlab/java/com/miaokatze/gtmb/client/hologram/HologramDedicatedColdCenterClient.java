// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedPreviewSpec;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Measures repeated native right-clicks on the exact controller armed by the dedicated fixture. */
final class HologramDedicatedColdCenterClient {

    private static final long BASELINE_VISIT_NANOS = 20_000_000_000L;
    private static final long CANDIDATE_VISIT_NANOS = 90_000_000_000L;
    private static final long DISMISS_NANOS = 5_000_000_000L;
    private static final String PROOF = "cachedFormationParameters";
    private static final String CHANNEL = HologramDedicatedPreviewSpec.SECTOR_CHANNEL;

    private final Minecraft mc;
    private final Path output;
    private final String run, action, expectedStage;
    private final HologramFourMachineWireAudit wire;
    private final JsonArray visits = new JsonArray();
    private final Gson gson = new Gson();
    private final boolean baseline;
    private final int expectedVisits;

    private int[] anchor;
    private int metaId, slot, main, sourceSectors, sectors, expectedCells, begins, passedVisits;
    private long formationRevision, armedAt, worldProjectionDraws;
    private String freshToolId, failure = "";
    private HologramScreen screen;
    private Visit current;
    private boolean published;

    HologramDedicatedColdCenterClient(Minecraft mc, Path output, String run, HologramFourMachineWireAudit wire,
        String action) {
        require(supportsAction(action), "Unsupported cold center action " + action);
        this.mc = mc;
        this.output = output;
        this.run = run;
        this.wire = wire;
        this.action = action;
        baseline = "cold-baseline".equals(action);
        expectedStage = "cold-unformed".equals(action) ? "UNFORMED" : "FORMED";
        expectedVisits = baseline || "cold".equals(action) ? 4 : 1;
    }

    static boolean supportsAction(String action) {
        return "cold-baseline".equals(action) || "cold".equals(action)
            || "cold-one".equals(action)
            || "cold-unformed".equals(action);
    }

    boolean published() {
        return published;
    }

    void advance() throws Exception {
        if (published || anchor == null && !readReady()) return;
        require(
            wire.failure()
                .isEmpty(),
            wire.failure());
        require(wire.beginCount() == begins, "Cold observation started a native write");
        if (screen == null) {
            require(System.nanoTime() - armedAt <= CANDIDATE_VISIT_NANOS, "Cold fixture was not synchronized");
            reopen();
            return;
        }
        long now = System.nanoTime();
        if (current.closing != 0) {
            if (mc.currentScreen == screen) {
                require(now - current.closing < DISMISS_NANOS, "The native workbench did not close");
                return;
            }
            require(mc.currentScreen == null, "An unrelated GUI replaced the cold workbench");
            finishVisit();
            return;
        }
        require(mc.currentScreen == screen, "The initial right-click must own the model until observation ends");
        long timeout = baseline ? BASELINE_VISIT_NANOS : CANDIDATE_VISIT_NANOS;
        if (screen.ui.tutorial.active()) {
            require(now - current.clicked < timeout, "The tutorial did not return to the same workbench");
            skipTutorial();
            return;
        }
        require(!screen.stockNativePending(), "The cold workbench owns a native construction request");
        if (current.complete == 0 && now - current.clicked < timeout) return;
        current.timedOut = current.complete == 0;
        if (current.timedOut && !baseline) failure = "No correct complete model in this window";
        current.closing = now;
        String back = "header.back";
        if (screen.ui.shell.targetBounds(back) == null) {
            HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
        } else {
            var input = new LinkedHashMap<String, Object>();
            HologramMuiProbeInput.nativeTarget(screen, back, input);
            require(Boolean.TRUE.equals(input.get("pressHandled")), "The native workbench exit was not handled");
        }
    }

    private boolean readReady() throws Exception {
        var file = output.resolve("server-1.json");
        if (!Files.isRegularFile(file)) return false;
        var ready = HologramDedicatedConstructionProbe.read(file);
        require(
            run.equals(
                ready.get("runId")
                    .getAsString())
                && mc.thePlayer.getUniqueID()
                    .toString()
                    .equals(
                        ready.get("actor")
                            .getAsString()),
            "Cold fixture actor or run mismatch");
        anchor = gson.fromJson(ready.get("anchor"), int[].class);
        metaId = ready.get("metaId")
            .getAsInt();
        slot = ready.get("slot")
            .getAsInt();
        main = ready.get("sourceMain")
            .getAsInt();
        sourceSectors = ready.get("sourceSectors")
            .getAsInt();
        sectors = "UNFORMED".equals(expectedStage) && sourceSectors == 0 ? 1 : sourceSectors;
        expectedCells = ready.get("expectedCells")
            .getAsInt();
        formationRevision = ready.get("formationRevision")
            .getAsLong();
        freshToolId = UUID.fromString(
            ready.get("freshToolId")
                .getAsString())
            .toString();
        require(
            anchor.length == 3 && metaId > 0
                && slot >= 0
                && slot < 9
                && expectedCells > 1
                && main == ("UNFORMED".equals(expectedStage) ? 1 : 6)
                && sectors == (expectedVisits == 4 ? 6 : 1)
                && ("FORMED".equals(expectedStage) ? formationRevision > 0 : formationRevision == 0)
                && (expectedVisits != 4 || expectedCells == HologramDedicatedPreviewSpec.CENTER.expectedCells),
            "The cold fixture did not arm the exact expected native layout");
        begins = wire.beginCount();
        armedAt = System.nanoTime();
        return true;
    }

    private void reopen() throws Exception {
        var held = mc.thePlayer.getHeldItem();
        if (mc.thePlayer.inventory.currentItem != slot || held == null
            || held.getItem() != ProjectorRegistry.projector
            || !held.hasTagCompound()
            || !freshToolId.equals(
                held.getTagCompound()
                    .getString("gtitHologramToolId")))
            return;
        int x = anchor[0], y = anchor[1], z = anchor[2];
        if (!(mc.theWorld.getTileEntity(x, y, z) instanceof BaseMetaTileEntity base) || base.getMetaTileID() != metaId)
            return;
        require(mc.currentScreen == null, "The previous owned window has not returned to the world");
        if (visits.size() == 0) HologramControllerPreferences.clear();
        current = new Visit(wire.eventCount(), HologramRenderer.worldDrawCalls());
        var hit = mc.objectMouseOver;
        try {
            screen = HologramColdOpenTiming
                .nativeControllerClick(mc, x, y, z, ForgeDirection.NORTH.ordinal(), at -> current.clicked = at);
        } finally {
            mc.objectMouseOver = hit;
        }
        current.clickReturned = System.nanoTime();
        require(screen.localControllerStandard(), "Native right-click did not open its controller workbench");
    }

    private void skipTutorial() throws ReflectiveOperationException {
        if (current.window == 0 || current.tutorialSkip != null) return;
        Object overlay = HologramTestLabUiDiagnostics.readDiagnosticField(screen.ui.tutorial, "overlay");
        if (overlay == null) return;
        IWidget[] navigation = (IWidget[]) HologramTestLabUiDiagnostics.readDiagnosticField(overlay, "navigation");
        IWidget skip = navigation[2];
        if (skip == null || screen.ui.shell.nativeWidgetBounds(skip) == null) return;
        require("tutorial.skip".equals(skip.getName()), "Unexpected tutorial action in the cold workbench");
        var input = new LinkedHashMap<String, Object>();
        input.put("rightClickToPressNanos", System.nanoTime() - current.clicked);
        HologramMuiProbeInput.nativeAttachedWidget(screen, skip.getName(), skip, input);
        require(Boolean.TRUE.equals(input.get("pressHandled")), "The native tutorial Skip was not handled");
        current.tutorialSkip = gson.toJsonTree(input)
            .getAsJsonObject();
    }

    void draw(GuiScreen gui) throws Exception {
        if (screen == null || gui != screen || current.complete != 0 || current.closing != 0) return;
        long now = System.nanoTime();
        current.frame(now);
        boolean tutorialOverlay = screen.ui.tutorial.active();
        var drawn = HologramRenderer.editorMaterialPresentation();
        if (drawn == null || drawn.drawnAtNanos() < current.clicked
            || drawn.serial() == current.serial
            || drawn.submittedCells() <= 0) return;
        current.serial = drawn.serial();
        var display = drawn.state();
        var tutorialUi = screen.ui.tutorial.renderUi();
        boolean tutorialSample = tutorialOverlay && tutorialUi != screen.ui
            && tutorialUi.session.isTutorial()
            && tutorialUi.session.state()
                .controllerView(tutorialUi.preview.view()) == display;
        var data = display.data;
        var channels = data.getCompoundTag("channels");
        boolean explicit = channels.hasKey(CHANNEL, 3);
        int effectiveSectors = explicit ? channels.getInteger(CHANNEL) : 1;
        boolean partial = data.getBoolean("displayPartial") || data.getBoolean("capturePending");
        int modelCells = display.cells.size();
        boolean sameAnchor = data.getInteger("x") == anchor[0] && data.getInteger("y") == anchor[1]
            && data.getInteger("z") == anchor[2];
        boolean correct = sameAnchor && expectedStage.equals(data.getString("nativeStage"))
            && main == data.getInteger("main")
            && sectors == effectiveSectors
            && (expectedVisits != 4 || explicit)
            && screen.ui.preview.allLayers()
            && screen.ui.preview.view() == 0
            && modelCells <= expectedCells
            && (partial || modelCells == expectedCells)
            && drawn.submittedCells() <= expectedCells;
        boolean complete = correct && drawn.complete()
            && drawn.bodyMaterial()
            && !partial
            && drawn.submittedCells() == expectedCells
            && modelCells == expectedCells;
        var frame = new JsonObject();
        frame.addProperty("rightClickToFrameNanos", now - current.clicked);
        frame.addProperty("rightClickToSubmittedNanos", drawn.drawnAtNanos() - current.clicked);
        frame.addProperty("serial", drawn.serial());
        frame.addProperty("anchorMatchesController", sameAnchor);
        frame.addProperty("nativeStage", data.getString("nativeStage"));
        frame.addProperty("targetRevision", data.getLong("nativeTargetRevision"));
        if (data.hasKey(HologramStockNativeWire.FORMATION_REVISION, 4))
            frame.addProperty("formationRevision", data.getLong(HologramStockNativeWire.FORMATION_REVISION));
        frame.addProperty("main", data.getInteger("main"));
        frame.addProperty("sectors", effectiveSectors);
        frame.addProperty("sectorsExplicit", explicit);
        frame.addProperty("modelCells", modelCells);
        frame.addProperty("submittedCells", drawn.submittedCells());
        frame.addProperty("bodyMaterial", drawn.bodyMaterial());
        frame.addProperty("partial", partial);
        frame.addProperty("rendererComplete", drawn.complete());
        frame.addProperty("expectedLayout", correct);
        frame.addProperty("expectedComplete", complete);
        frame.addProperty("tutorialOverlay", tutorialOverlay);
        frame.addProperty("tutorialSample", tutorialSample);
        if (tutorialSample) {
            if (current.firstTutorialSample == null) {
                current.firstTutorialSample = frame;
                var materials = new TreeSet<String>();
                for (var cell : display.cells) materials
                    .add(cell.wantId.isEmpty() ? cell.id + "@" + cell.meta : cell.wantId + "@" + cell.wantMeta);
                frame.add("tutorialMaterialIdentities", gson.toJsonTree(materials));
                frame.addProperty("tutorialPreset", data.getString("virtualPresetName"));
                saveFrame("tutorial-sandbox", frame);
            }
            return;
        }
        if (tutorialOverlay) {
            if (current.firstTutorialModel == null) current.firstTutorialModel = frame;
            if (!correct && current.firstWrongTutorial == null) {
                current.firstWrongTutorial = frame;
                saveFrame("tutorial-first-wrong", frame);
            }
            return;
        }
        current.models.add(frame);
        if (current.firstModel == 0) current.firstModel = now;
        if (correct && drawn.bodyMaterial() && current.firstCorrect == 0) current.firstCorrect = now;
        if (!correct && current.firstWrong == null) {
            current.firstWrong = frame;
            saveFrame("first-wrong", frame);
        }
        if (!complete) return;
        current.complete = now;
        saveFrame("complete", frame);
    }

    private void saveFrame(String suffix, JsonObject frame) throws Exception {
        String name = "gtmb-center-" + action + "-" + (visits.size() + 1) + "-" + suffix + ".png";
        long started = System.nanoTime();
        ScreenShotHelper.saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(name)),
            "No submitted-frame image " + name);
        frame.addProperty("image", name);
        frame.addProperty("screenshotNanos", System.nanoTime() - started);
    }

    private void finishVisit() throws Exception {
        var trace = wire.snapshot();
        var events = trace.subList(current.wireStart, trace.size());
        long probes = events.stream()
            .filter(
                event -> Integer.valueOf(Command.PROBE.ordinal())
                    .equals(event.get("nativeCommand")))
            .count();
        long prepares = events.stream()
            .filter(
                event -> Integer.valueOf(Command.PREPARE.ordinal())
                    .equals(event.get("nativeCommand")))
            .count();
        long observed = 0;
        for (var event : events) {
            if (!"CAPABLE".equals(event.get("phase")) || !(event.get("serverObservation") instanceof Map<?, ?>site)
                || !expectedStage.equals(site.get("stage"))
                || !Integer.valueOf(metaId)
                    .equals(site.get("controller"))
                || !Integer.valueOf(anchor[0])
                    .equals(site.get("x"))
                || !Integer.valueOf(anchor[1])
                    .equals(site.get("y"))
                || !Integer.valueOf(anchor[2])
                    .equals(site.get("z")))
                continue;
            if ("FORMED".equals(expectedStage) && (!Boolean.TRUE.equals(site.get(PROOF)) || !Integer.valueOf(main)
                .equals(site.get("main"))
                || !Integer.valueOf(sectors)
                    .equals(site.get("sectors"))))
                continue;
            if (event.get("nanoTime") instanceof Number time && time.longValue() >= current.clicked) {
                observed = time.longValue();
                break;
            }
        }
        long visitWorldDraws = HologramRenderer.worldDrawCalls() - current.worldDrawsAtClick;
        worldProjectionDraws += visitWorldDraws;
        boolean unformedLocal = "UNFORMED".equals(expectedStage);
        boolean correctVisit = current.complete != 0 && current.firstWrong == null
            && current.firstWrongTutorial == null
            && (unformedLocal ? probes == 0 && prepares == 0 && observed == 0
                : observed != 0 && prepares == 0 && (baseline || visitWorldDraws == 0));
        var report = current.report();
        report.addProperty("passed", correctVisit);
        report.addProperty("confirmedObservation", observed != 0);
        report.addProperty("nativeProbeCount", probes);
        report.addProperty("nativePrepareCount", prepares);
        report.addProperty("worldProjectionDraws", visitWorldDraws);
        report.addProperty("rightClickToConfirmedObservationNanos", elapsed(current.clicked, observed));
        report.addProperty("observationToFirstCorrectModelNanos", elapsed(observed, current.firstCorrect));
        report.add("wire", gson.toJsonTree(events));
        visits.add(report);
        if (correctVisit) passedVisits++;
        screen = null;
        current = null;
        armedAt = System.nanoTime();
        if (visits.size() < expectedVisits && failure.isEmpty()) return;
        if (!baseline && passedVisits != expectedVisits && failure.isEmpty())
            failure = "A window displayed an unexpected initial model or lacked its native observation";
        HologramDedicatedConstructionProbe.write(output.resolve("client-1.json"), diagnostics());
        published = true;
    }

    JsonObject diagnostics() {
        var report = new JsonObject();
        boolean acceptance = visits.size() == expectedVisits && passedVisits == expectedVisits;
        report.addProperty("schema", "gtmb-formed-center-cold-v1");
        report.addProperty("runId", run);
        report.addProperty("action", action);
        if (mc.thePlayer != null) report.addProperty(
            "actor",
            mc.thePlayer.getUniqueID()
                .toString());
        if (anchor != null) report.add("anchor", gson.toJsonTree(anchor));
        report.addProperty("freshToolId", freshToolId);
        report.addProperty("formationRevision", formationRevision);
        report.addProperty("sourceMain", main);
        report.addProperty("sourceSectors", sourceSectors);
        report.addProperty("expectedEffectiveSectors", sectors);
        report.addProperty("expectedCells", expectedCells);
        report.addProperty("expectedStage", expectedStage);
        report.addProperty("expectedVisits", expectedVisits);
        report.addProperty("correctVisits", passedVisits);
        report.addProperty("businessBegins", wire.beginCount() - begins);
        report.addProperty(
            "worldProjectionDraws",
            worldProjectionDraws
                + (current == null ? 0 : HologramRenderer.worldDrawCalls() - current.worldDrawsAtClick));
        report.addProperty("nativeRightClick", visits.size() > 0 || current != null && current.clicked != 0);
        report.addProperty("screenDismissed", visits.size() > 0 && screen == null);
        report.addProperty("qualificationPassed", acceptance);
        report.addProperty("passed", baseline ? visits.size() == expectedVisits : acceptance);
        report.addProperty("failure", failure);
        report.add("visits", visits);
        if (current != null) report.add("currentVisit", current.report());
        return report;
    }

    /** -1 denotes an unobserved landmark. */
    private static long elapsed(long start, long end) {
        return start == 0 || end == 0 || end < start ? -1 : end - start;
    }

    private static final class Visit {

        private final int wireStart;
        private final long worldDrawsAtClick;
        private final ArrayList<Long> frameGaps = new ArrayList<>();
        private final JsonArray models = new JsonArray();
        private JsonObject firstWrong, firstTutorialModel, firstWrongTutorial, firstTutorialSample, tutorialSkip;
        private long clicked, clickReturned, window, lastFrame, firstModel, firstCorrect, complete, closing, serial;
        private boolean timedOut;

        private Visit(int wireStart, long worldDrawsAtClick) {
            this.wireStart = wireStart;
            this.worldDrawsAtClick = worldDrawsAtClick;
        }

        private void frame(long at) {
            if (window == 0) window = at;
            if (lastFrame != 0) frameGaps.add(at - lastFrame);
            lastFrame = at;
        }

        private JsonObject report() {
            var report = new JsonObject();
            report.addProperty("rightClickReturnedNanos", elapsed(clicked, clickReturned));
            report.addProperty("rightClickToWindowNanos", elapsed(clicked, window));
            report.addProperty("windowToFirstNonEmptyModelNanos", elapsed(window, firstModel));
            report.addProperty("windowToFirstCorrectModelNanos", elapsed(window, firstCorrect));
            report.addProperty("firstCorrectToCompleteNanos", elapsed(firstCorrect, complete));
            report.addProperty("rightClickToCompleteNanos", elapsed(clicked, complete));
            report.addProperty("timedOut", timedOut);
            report.addProperty("measuredIntervals", frameGaps.size());
            if (!frameGaps.isEmpty()) {
                var ranked = new ArrayList<>(frameGaps);
                Collections.sort(ranked);
                int p95 = (int) Math.ceil(ranked.size() * .95) - 1;
                report.addProperty("frameIntervalP95Nanos", ranked.get(p95));
                report.addProperty("frameIntervalMaxNanos", ranked.get(ranked.size() - 1));
            }
            if (models.size() > 0) report.add("firstNonEmptyModel", models.get(0));
            if (firstWrong != null) report.add("firstWrongModel", firstWrong);
            if (firstTutorialSample != null) report.add("firstTutorialSample", firstTutorialSample);
            if (firstTutorialModel != null) report.add("firstNonEmptyUnderTutorial", firstTutorialModel);
            if (firstWrongTutorial != null) report.add("firstWrongUnderTutorial", firstWrongTutorial);
            if (tutorialSkip != null) report.add("tutorialSkip", tutorialSkip);
            report.add("models", models);
            return report;
        }
    }
}
