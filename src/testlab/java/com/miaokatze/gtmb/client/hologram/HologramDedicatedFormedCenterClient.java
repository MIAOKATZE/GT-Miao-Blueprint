// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedPreviewSpec;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Continuation of the paid center-full TCP fixture. The automation uses only the player's normal controls. */
final class HologramDedicatedFormedCenterClient {

    private static final String PREVIEW_CONTROL = "control.1723";
    private static final String REVISION = "centerRebuildSourceRevision";
    private static final String KNOWN_PORTS = "centerRebuildKnownPorts";
    private static final String OPEN_IMAGE = "gtmb-center-formed-six-default.png";
    private static final String PREVIEW_IMAGE = "gtmb-center-formed-six-to-five.png";
    private static final int DIFF_CELLS = 26_659, MAX_NATIVE_PROOF_BYTES = 4_096;
    private static final int[] FILTER_ORDER = { 1, 2, 3, 0 };
    private static final int[] FILTER_CELLS = { DIFF_CELLS, 25_154, 1_003, 502 };

    private final Minecraft mc;
    private final Path output;
    private final String run;
    private final HologramFourMachineWireAudit wire;
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();
    private final JsonObject receipt = new JsonObject();
    private final JsonArray filterFrames = new JsonArray();
    private final RenderSegment opening = new RenderSegment(), preview = new RenderSegment();
    private JsonArray expectedPorts;
    private int[] anchor;
    private int siteId, toolSlot, beforeReopen, begins;
    private HologramScreen screen;
    private HologramState provenFrame;
    private long formation, started, filterPressedAt;
    private int filterStep, previewAnchors;
    private JsonObject filterInput;
    private UUID previewRequest;
    private boolean launcherPressed, dismissSent, published;

    HologramDedicatedFormedCenterClient(Minecraft mc, Path output, String run, HologramFourMachineWireAudit wire) {
        this.mc = mc;
        this.output = output;
        this.run = run;
        this.wire = wire;
    }

    void advance() throws Exception {
        if (published) return;
        if (anchor == null) {
            var file = output.resolve("server-1.json");
            if (!Files.isRegularFile(file)) return;
            var ready = HologramDedicatedConstructionProbe.read(file);
            require(
                run.equals(
                    ready.get("runId")
                        .getAsString())
                    && mc.thePlayer.getUniqueID()
                        .toString()
                        .equals(
                            ready.get("actor")
                                .getAsString())
                    && ready.get("sourceMain")
                        .getAsInt() == 6
                    && ready.get("sourceSectors")
                        .getAsInt() == 6,
                "Preview must continue the exact formed paid center");
            anchor = new Gson().fromJson(ready.get("anchor"), int[].class);
            siteId = ready.get("metaId")
                .getAsInt();
            toolSlot = ready.get("slot")
                .getAsInt();
            formation = ready.get("formationRevision")
                .getAsLong();
            expectedPorts = ready.getAsJsonArray("knownPorts");
            require(
                anchor.length == 3 && formation > 0 && expectedPorts.size() == 4,
                "Invalid server formation proof or independently bound stock ports");
            started = System.nanoTime();
        }
        require(System.nanoTime() - started < 180_000_000_000L, "Timed out observing the explicit center preview");
        if (screen == null) {
            reopen();
            return;
        }
        require(wire.beginCount() == begins && !screen.stockNativePending(), "Preview started a business BEGIN");
        if (dismissSent) {
            if (mc.currentScreen == screen) return;
            require(mc.currentScreen == null, "Unexpected GUI after dismissing the center preview");
            receipt.addProperty("screenDismissed", true);
            HologramDedicatedConstructionProbe.write(output.resolve("client-1.json"), diagnostics());
            published = true;
            return;
        }
        require(mc.currentScreen == screen, "The same formed center workbench must own the preview");
        if (screen.ui.tutorial.active()) {
            if (visit.takeTutorialExit(screen, true)) HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
            return;
        }
        if (preview.started == 0) {
            require(
                previewRequests() == 0 && !screen.ui.session.state().data.getBoolean("centerRebuildPreview"),
                "World right-click started a rebuild preview before explicit player input");
            if (opening.complete == 0 || !formedWireObservation()) return;
            if (screen.ui.shell.targetBounds(PREVIEW_CONTROL) == null) {
                if (!launcherPressed && screen.ui.shell.targetBounds("launcher.3") != null) {
                    HologramMuiProbeInput.nativeTarget(screen, "launcher.3", new LinkedHashMap<>());
                    launcherPressed = true;
                }
                return;
            }
            var input = new LinkedHashMap<String, Object>();
            HologramMuiProbeInput
                .nativeTarget(screen, PREVIEW_CONTROL, input, () -> preview.started = System.nanoTime());
            require(
                Boolean.TRUE.equals(input.get("widgetEnabled")),
                "Explicit five-sector preview control is disabled");
            receipt.add("previewButton", new Gson().toJsonTree(input));
            receipt.addProperty("nativeFormedProbe", true);
            receipt.addProperty("previewRequestBeforeInput", 0);
            receipt.addProperty("ordinaryOpenGeometryPackets", 0);
            return;
        }
        int requests = previewRequests();
        require(requests <= 1, "Preview resubmitted its native request");
        if (previewRequest == null) return;
        var reply = wire.latest(previewRequest);
        if (reply == null) return;
        var observation = reply.observation();
        require(
            reply.phase() == Phase.CAPABLE && reply.placed() == 0
                && reply.siteSnapshot() == null
                && observation != null
                && "FORMED".equals(
                    observation.stage()
                        .name())
                && observation.controller() == siteId
                && observation.x() == anchor[0]
                && observation.y() == anchor[1]
                && observation.z() == anchor[2],
            "Explicit preview did not return only CAPABLE native proof for the same formed controller: " + reply);
        if (!receipt.has("nativeProofBytes")) {
            var settings = observation.siteSettings();
            require(
                settings.func_150296_c()
                    .size() == 7 && settings.getLong(REVISION) == formation
                    && settings.getInteger("main") == 6
                    && settings.getInteger("centerRebuildSourceSectors") == 6
                    && settings.getInteger("centerRebuildTargetSectors") == 5
                    && settings.getInteger("centerRebuildSourcePortCount") == 4
                    && settings.getCompoundTag("siteChannels")
                        .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL) == 6,
                "CAPABLE proof differs from the bounded native state and 6→5 intent: " + settings);
            receipt.add("knownPorts", verifyKnownPorts(settings.getTagList(KNOWN_PORTS, 10)));
            receipt.addProperty("nativeProofBytes", checkedProofSize(settings));
            receipt.addProperty("serverGeometrySnapshot", false);
        }
        if (provenFrame == null) return;
        if (filterStep < FILTER_ORDER.length) {
            pressNextFilter();
            return;
        }
        require(requests == 1, "Preview sent no explicit native PREPARE");
        receipt.addProperty("previewRequests", requests);
        receipt.addProperty("businessBegins", wire.beginCount() - begins);
        receipt.addProperty("previewRequest", previewRequest.toString());
        var exitInput = new LinkedHashMap<String, Object>();
        HologramMuiProbeInput.nativeTarget(screen, "header.back", exitInput);
        require(
            Boolean.TRUE.equals(exitInput.get("widgetEnabled")) && Boolean.TRUE.equals(exitInput.get("pressHandled")),
            "The native workbench exit button could not be pressed");
        receipt.add("exitButton", new Gson().toJsonTree(exitInput));
        dismissSent = true;
    }

    private void reopen() throws Exception {
        require(mc.currentScreen == null, "Paid fixture did not return to the owned world");
        int x = anchor[0], y = anchor[1], z = anchor[2];
        if (!(mc.theWorld.getTileEntity(x, y, z) instanceof BaseMetaTileEntity base) || base.getMetaTileID() != siteId)
            return;
        require(
            mc.thePlayer.inventory.currentItem == toolSlot && mc.thePlayer.getHeldItem() != null
                && mc.thePlayer.getHeldItem()
                    .getItem() == ProjectorRegistry.projector,
            "Missing owned projector");
        beforeReopen = wire.eventCount();
        begins = wire.beginCount();
        var hit = mc.objectMouseOver;
        try {
            screen = HologramColdOpenTiming
                .nativeControllerClick(mc, x, y, z, ForgeDirection.NORTH.ordinal(), at -> opening.started = at);
        } finally {
            mc.objectMouseOver = hit;
        }
        require(screen.localControllerStandard(), "Native right-click did not open the controller workbench");
        visit.open(screen, () -> {});
        receipt.addProperty("runId", run);
        receipt.addProperty(
            "actor",
            mc.thePlayer.getUniqueID()
                .toString());
        receipt.add("anchor", new Gson().toJsonTree(anchor));
        receipt.addProperty("nativeRightClick", true);
        receipt.addProperty("formationRevision", formation);
        receipt.addProperty("sourceMain", 6);
    }

    private boolean formedWireObservation() throws Exception {
        if (receipt.has("ordinaryOpenProofBytes")) return true;
        for (var event : newEvents())
            if (event.get("serverObservation") instanceof Map<?, ?>observed && "FORMED".equals(observed.get("stage"))
                && Integer.valueOf(siteId)
                    .equals(observed.get("controller"))
                && Integer.valueOf(anchor[0])
                    .equals(observed.get("x"))
                && Integer.valueOf(anchor[1])
                    .equals(observed.get("y"))
                && Integer.valueOf(anchor[2])
                    .equals(observed.get("z"))
                && Integer.valueOf(6)
                    .equals(observed.get("main"))
                && Integer.valueOf(6)
                    .equals(observed.get("sectors"))) {
                        var reply = wire.latest(UUID.fromString((String) event.get("request")));
                        if (reply == null || reply.phase() != Phase.CAPABLE || reply.observation() == null) continue;
                        receipt.addProperty(
                            "ordinaryOpenProofBytes",
                            checkedProofSize(
                                reply.observation()
                                    .siteSettings()));
                        return true;
                    }
        return false;
    }

    private static int checkedProofSize(NBTTagCompound settings) throws Exception {
        var proof = new ByteArrayOutputStream();
        CompressedStreamTools.write(settings, new DataOutputStream(proof));
        require(
            proof.size() > 0 && proof.size() <= MAX_NATIVE_PROOF_BYTES,
            "Server sent more than the bounded native formation proof: " + proof.size() + " bytes");
        return proof.size();
    }

    private int previewRequests() throws Exception {
        int requests = 0;
        for (var event : newEvents()) {
            require(
                !Boolean.TRUE.equals(event.get("siteSnapshot")),
                "Server serialized geometry during the preview visit");
            if (event.get("serverObservation") instanceof Map<?, ?>observed)
                for (String metric : new String[] { "siteNativeCalls", "siteCellReads", "siteTileNbtCaptures" }) {
                    Object count = observed.get(metric);
                    require(
                        count == null || count instanceof Number && ((Number) count).longValue() == 0,
                        "Native preview observation did live geometry work: " + metric + "=" + count);
                }
            if (!"C2S".equals(event.get("direction")) || !Integer.valueOf(Command.PREPARE.ordinal())
                .equals(event.get("nativeCommand"))) continue;
            require(preview.started != 0, "Plain right-click unexpectedly issued a native PREPARE");
            UUID request = UUID.fromString((String) event.get("request"));
            if (!request.equals(previewRequest)) {
                var payload = (NBTTagCompound) JsonToNBT.func_150315_a((String) event.get("payload"));
                var configuration = payload.getCompoundTag("projectionConfiguration");
                require(
                    configuration.hasKey(REVISION, 4) && configuration.getLong(REVISION) == formation
                        && payload.hasKey("projectionOperation", 3)
                        && payload.getInteger("projectionOperation") == Operation.REPLACE.wireId(),
                    "Preview PREPARE did not request the armed native formation revision in REPLACE mode: "
                        + configuration
                        + ", operation="
                        + payload.getInteger("projectionOperation"));
                previewRequest = request;
            }
            requests++;
        }
        return requests;
    }

    private List<Map<String, Object>> newEvents() {
        var snapshot = wire.snapshot();
        return snapshot.subList(beforeReopen, snapshot.size());
    }

    void draw(GuiScreen gui) throws Exception {
        if (screen == null || gui != screen) return;
        if (provenFrame != null) {
            observeFilter();
            return;
        }
        var segment = preview.started == 0 ? opening : preview;
        if (segment.complete != 0) return;
        long now = System.nanoTime();
        long previous = segment.frame(now);
        var state = screen.ui.session.state();
        var data = state.data;
        boolean explicitPreview = data.getBoolean("centerRebuildPreview");
        if ((segment == preview) != explicitPreview || screen.ui.tutorial.active()) return;
        var display = state.controllerView(screen.ui.preview.view());
        var drawn = HologramRenderer.editorMaterialPresentation();
        if (drawn == null || drawn.state() != display
            || drawn.drawnAtNanos() < segment.started
            || drawn.drawnAtNanos() <= previous
            || !drawn.bodyMaterial()) return;
        if (segment.first == 0) segment.first = now;
        if (!drawn.complete() || data.getBoolean("displayPartial") || data.getBoolean("capturePending")) return;
        var inspection = HologramRenderer.editor()
            .lessonInspection(display);
        if (segment == opening) {
            var facts = new JsonObject();
            receipt.add("defaultSixFrame", facts);
            facts.addProperty("nativeTargetReady", data.getBoolean("nativeTargetReady"));
            facts.addProperty("stage", data.getString("nativeStage"));
            if (!data.getBoolean("nativeTargetReady") || !"FORMED".equals(data.getString("nativeStage"))) return;
            int expected = HologramDedicatedPreviewSpec.CENTER.expectedCells;
            int visible = inspection.getInteger("presentedVisibleCellCount");
            var site = screen.stockNativeSite();
            var controller = mc.theWorld.getTileEntity(anchor[0], anchor[1], anchor[2]);
            boolean exactController = site != null && site.controllerId() == siteId
                && site.controller() == controller
                && controller instanceof BaseMetaTileEntity base
                && base.getMetaTileID() == siteId;
            var anchorFacts = anchors(display);
            int anchorCount = anchorFacts.get("count")
                .getAsInt();
            boolean exactAnchor = anchorFacts.get("atController")
                .getAsBoolean();
            boolean standard = screen.localControllerStandard(), allLayers = screen.ui.preview.allLayers();
            int view = screen.ui.preview.view(), main = data.getInteger("main");
            int sectors = data.getCompoundTag("channels")
                .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL);
            var action = screen.nativeControllerState()
                .action();
            boolean presented = inspection.getBoolean("snapshotPresented");
            facts.addProperty("standardController", standard);
            facts.addProperty("exactController", exactController);
            facts.addProperty("allLayers", allLayers);
            facts.addProperty("view", view);
            facts.addProperty("action", action.name());
            facts.addProperty("main", main);
            facts.addProperty("sectors", sectors);
            facts.add("anchors", anchorFacts);
            facts.addProperty("declaredCells", display.cells.size());
            facts.addProperty("submittedCells", drawn.submittedCells());
            facts.addProperty("visibleCells", visible);
            facts.addProperty("snapshotPresented", presented);
            facts.addProperty("anchorMarkers", inspection.getInteger("anchorMarkerCount"));
            require(
                standard && exactController
                    && allLayers
                    && view == 0
                    && action == Operation.BUILD
                    && main == 6
                    && sectors == 6
                    && display.cells.size() == expected
                    && anchorCount == 1
                    && exactAnchor
                    && drawn.submittedCells() == expected
                    && visible == expected
                    && presented,
                "Default formed 6/6 view did not present the exact controller and " + expected + " cells: " + facts);
            opening.complete = now;
            receipt.addProperty("defaultSixVisibleCells", visible);
            receipt.addProperty("defaultSixScreenshot", screenshot(OPEN_IMAGE));
            return;
        }
        var anchorFacts = anchors(display);
        int anchors = anchorFacts.get("count")
            .getAsInt();
        int hull = display.cells.size() - anchors;
        require(
            anchors == 1 && anchorFacts.get("atController")
                .getAsBoolean()
                && hull == DIFF_CELLS
                && drawn.submittedCells() == display.cells.size()
                && inspection.getBoolean("snapshotPresented")
                && inspection.getInteger("presentedVisibleCellCount") == display.cells.size(),
            "Actual preview did not render exactly " + DIFF_CELLS
                + " difference cells and the native anchor: "
                + anchorFacts
                + ", differences="
                + hull
                + ", submitted="
                + drawn.submittedCells()
                + ", drawn="
                + inspection.getInteger("presentedVisibleCellCount"));
        require(
            data.getInteger("centerRebuildFilter") == 0 && data.getLong(REVISION) == formation
                && "FORMED".equals(data.getString("nativeStage"))
                && data.getInteger("centerRebuildSourceSectors") == 6
                && data.getInteger("centerRebuildTargetSectors") == 5
                && data.getInteger("centerRebuildSourcePortCount") == 4
                && data.hasKey("centerRebuildUnknownPorts", 3)
                && data.getInteger("centerRebuildUnknownPorts") == 0
                && data.hasKey("centerRebuildUnknownPortCandidates", 3)
                && data.getInteger("centerRebuildUnknownPortCandidates") >= 0
                && readOnly(data)
                && screen.ui.preview.allLayers(),
            "Formed center display lacks exact read-only sector and unknown-port evidence: " + data);
        receipt.addProperty("sourceSectors", 6);
        receipt.addProperty("previewSectors", 5);
        verifyKnownPorts(data.getTagList(KNOWN_PORTS, 10));
        receipt.addProperty("unknownActualPorts", data.getInteger("centerRebuildUnknownPorts"));
        receipt.addProperty("unknownPortCandidates", data.getInteger("centerRebuildUnknownPortCandidates"));
        receipt.addProperty("removedCells", data.getInteger("centerRebuildRemovedCells"));
        receipt.addProperty("addedCells", data.getInteger("centerRebuildAddedCells"));
        receipt.addProperty("changedCells", data.getInteger("centerRebuildChangedCells"));
        require(
            receipt.get("removedCells")
                .getAsInt() == 25154
                && receipt.get("addedCells")
                    .getAsInt() == 1003
                && receipt.get("changedCells")
                    .getAsInt() == 502,
            "Six-to-five native declaration delta differs: " + receipt);
        receipt.addProperty("submittedPreviewCells", drawn.submittedCells());
        receipt.addProperty("renderedDifferenceCells", hull);
        receipt.addProperty("previewAnchorCells", anchors);
        previewAnchors = anchors;
        receipt.addProperty("confirmAvailable", false);
        receipt.addProperty("previewDrawn", true);
        preview.complete = now;
        receipt.addProperty("screenshot", screenshot(PREVIEW_IMAGE));
        provenFrame = state;
    }

    private JsonObject anchors(HologramState display) {
        int count = 0, index = -1;
        for (int i = 0; i < display.cells.size(); i++) {
            var descriptor = display.compactViewport == null ? display.cells.get(i)
                : display.compactViewport.descriptorAt(i);
            if (!descriptor.anchor) continue;
            count++;
            index = i;
        }
        var positioned = display.regions.at(anchor[0], anchor[1], anchor[2]);
        var result = new JsonObject();
        result.addProperty("count", count);
        result.addProperty("index", index);
        result.addProperty("atController", positioned != null && positioned.anchor && positioned.index == index);
        return result;
    }

    private void pressNextFilter() throws Exception {
        if (filterPressedAt != 0) return;
        String control = "control." + (1726 + FILTER_ORDER[filterStep]);
        if (screen.ui.shell.targetBounds(control) == null) return;
        var input = new LinkedHashMap<String, Object>();
        HologramMuiProbeInput.nativeTarget(screen, control, input, () -> filterPressedAt = System.nanoTime());
        require(Boolean.TRUE.equals(input.get("widgetEnabled")), "Native center filter is disabled: " + control);
        filterInput = new Gson().toJsonTree(input)
            .getAsJsonObject();
    }

    private void observeFilter() {
        if (filterPressedAt == 0 || filterInput == null) return;
        var state = screen.ui.session.state();
        var data = state.data;
        int expectedFilter = FILTER_ORDER[filterStep];
        if (data.getInteger("centerRebuildFilter") != expectedFilter) return;
        var display = state.controllerView(screen.ui.preview.view());
        var drawn = HologramRenderer.editorMaterialPresentation();
        if (drawn == null || drawn.state() != display || drawn.drawnAtNanos() < filterPressedAt || !drawn.complete())
            return;
        var inspection = HologramRenderer.editor()
            .lessonInspection(display);
        int rendered = inspection.getInteger("renderedCellCount") - previewAnchors;
        boolean previewEnabled = data.getBoolean("centerRebuildPreview"), readOnly = readOnly(data);
        boolean allLayers = screen.ui.preview.allLayers();
        boolean sameSession = provenFrame.session.equals(state.session);
        boolean sameGeneration = provenFrame.data.getString("generation")
            .equals(data.getString("generation"));
        boolean presented = inspection.getBoolean("snapshotPresented");
        var facts = new JsonObject();
        facts.addProperty("filter", expectedFilter);
        facts.addProperty("preview", previewEnabled);
        facts.addProperty("sourceRevision", data.getLong(REVISION));
        facts.addProperty("stage", data.getString("nativeStage"));
        facts.addProperty("readOnly", readOnly);
        facts.addProperty("allLayers", allLayers);
        facts.addProperty("sameSession", sameSession);
        facts.addProperty("sameGeneration", sameGeneration);
        facts.addProperty("snapshotPresented", presented);
        facts.addProperty("declaredCells", display.cells.size());
        facts.addProperty("submittedCells", drawn.submittedCells());
        facts.addProperty("renderedDifferenceCells", rendered);
        receipt.add("lastFilterFrame", facts);
        require(
            previewEnabled && data.getLong(REVISION) == formation
                && "FORMED".equals(data.getString("nativeStage"))
                && readOnly
                && allLayers
                && sameSession
                && sameGeneration
                && display.cells.size() == DIFF_CELLS + previewAnchors
                && presented
                && rendered == FILTER_CELLS[expectedFilter],
            "Filtered native frame disagreed with expected " + FILTER_CELLS[expectedFilter] + " differences: " + facts);
        var evidence = new JsonObject();
        evidence.addProperty("filter", expectedFilter);
        evidence.addProperty("renderedDifferenceCells", rendered);
        evidence.addProperty("anchorCells", previewAnchors);
        evidence.addProperty("materialSerial", drawn.serial());
        evidence.addProperty("nativeReadOnly", true);
        evidence.add("input", filterInput);
        filterFrames.add(evidence);
        filterStep++;
        filterPressedAt = 0;
        filterInput = null;
    }

    private boolean readOnly(NBTTagCompound data) {
        return !data.getBoolean("nativeTargetReady") && !data.getBoolean("nativeExecutionSupported")
            && !screen.ui.review.materialDialogOpen()
            && !screen.ui.review.localSubmitAvailable()
            && !screen.nativeActionBlocker(Operation.REPLACE)
                .isEmpty();
    }

    private String screenshot(String filename) {
        ScreenShotHelper
            .saveScreenshot(output.toFile(), filename, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        String relative = "screenshots/" + filename;
        require(Files.isRegularFile(output.resolve(relative)), "Missing actual formed center frame " + relative);
        return relative;
    }

    private JsonArray verifyKnownPorts(NBTTagList nativePorts) {
        require(nativePorts.tagCount() == expectedPorts.size(), "Missing publicly verifiable bound center ports");
        String[] numericFields = { "x", "y", "z", "meta", "facing" };
        var expected = new LinkedHashSet<NBTTagCompound>();
        for (var port : expectedPorts) {
            var recorded = port.getAsJsonObject();
            var typed = new NBTTagCompound();
            for (String key : numericFields) typed.setInteger(
                key,
                recorded.get(key)
                    .getAsInt());
            typed.setString(
                "role",
                recorded.get("role")
                    .getAsString());
            require(expected.add(typed), "Fixture reported a duplicate bound center port: " + recorded);
        }
        var actual = new JsonArray();
        for (int i = 0; i < nativePorts.tagCount(); i++) {
            var tag = nativePorts.getCompoundTagAt(i);
            var row = new JsonObject();
            for (String key : numericFields) {
                require(tag.hasKey(key, 3), "Native bound port uses a noninteger " + key);
                row.addProperty(key, tag.getInteger(key));
            }
            row.addProperty("role", tag.getString("role"));
            require(
                tag.func_150296_c()
                    .size() == 6 && tag.hasKey("role", 8)
                    && expected.remove(tag),
                "Unexpected native bound port " + row + "; still expected " + expected);
            actual.add(row);
        }
        require(expected.isEmpty(), "Native proof omitted fixture-bound standard ports " + expected);
        return actual;
    }

    JsonObject diagnostics() {
        receipt.add("openTiming", opening.evidence());
        receipt.add("previewTiming", preview.evidence());
        receipt.add("filterFrames", filterFrames);
        return receipt;
    }

    private static final class RenderSegment {

        private final ArrayList<Long> before = new ArrayList<>(), after = new ArrayList<>();
        long started, window, previous, first, complete;

        long frame(long now) {
            if (window == 0) window = now;
            long last = previous;
            if (last != 0) (first == 0 ? before : after).add(now - last);
            previous = now;
            return last;
        }

        JsonObject evidence() {
            var result = new JsonObject();
            if (window != 0) result.addProperty("windowNanos", window - started);
            if (first != 0) result.addProperty("firstModelNanos", first - started);
            if (complete != 0) result.addProperty("completeNanos", complete - started);
            HologramColdOpenTiming.writeGaps(result, "BeforeModel", before);
            HologramColdOpenTiming.writeGaps(result, "AfterModel", after);
            return result;
        }
    }

    boolean published() {
        return published;
    }
}
