// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedPreviewSpec;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Takes the real formed workbench through Demolish, its selected destination and Confirm over TCP. */
final class HologramDedicatedCenterDemolitionClient {

    private static final String DEMOLISH = "control.1722", CONFIRM = "control.1730", ACTIONS = "launcher.3";

    private final Minecraft mc;
    private final Path output;
    private final String run, action;
    private final HologramFourMachineWireAudit wire;
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();
    private final JsonObject receipt = new JsonObject();
    private final boolean baseline;
    private JsonObject ready;
    private HologramScreen screen;
    private int[] anchor;
    private int body, destination, controller, slot, opensAt, beginsAt;
    private long started, worldDrawStart, confirmationFrame, preparedRevision;
    private boolean actionsOpened, selected, destinationPressed, confirmed, published;

    HologramDedicatedCenterDemolitionClient(Minecraft mc, Path output, String run, HologramFourMachineWireAudit wire,
        String action) {
        this.mc = mc;
        this.output = output;
        this.run = run;
        this.wire = wire;
        this.action = action;
        baseline = "creative-baseline".equals(action);
    }

    void advance() throws Exception {
        if (published || ready == null && !loadReady()) return;
        require(System.nanoTime() - started < 600_000_000_000L, "Timed out waiting for owned center demolition");
        if (screen == null) {
            open();
            return;
        }
        if (confirmed) {
            finish();
            return;
        }
        require(
            mc.currentScreen == screen && wire.beginCount() == beginsAt,
            "A native BEGIN left before the real Confirm control");
        if (screen.ui.tutorial.active()) {
            if (visit.takeTutorialExit(screen, true)) HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
            return;
        }
        if (!selected) {
            if (!screen.nativeActionSelectionBlocker(Operation.DEMOLISH)
                .isEmpty()) return;
            if (!present(DEMOLISH)) {
                if (!actionsOpened && present(ACTIONS)) {
                    click(ACTIONS, "openActions");
                    actionsOpened = true;
                }
                return;
            }
            click(DEMOLISH, "selectDemolition");
            selected = true;
            return;
        }
        var modal = screen.smokeDemolitionPreview();
        if (!modal.getBoolean("open")) return;
        if (modal.getInteger("destination") != destination) {
            String choice = "control." + (1732 + destination);
            if (!destinationPressed && present(choice)) {
                click(choice, "selectDestination");
                destinationPressed = true;
            }
            return;
        }
        if (!modal.getBoolean("ready") || !modal.getBoolean("canConfirm") || confirmationFrame == 0) return;
        require(scope(modal), "The visible confirmation disagrees with the server's native scope");
        if (!findPreparedReply()) return;
        require(present(CONFIRM), "The authenticated confirmation control is missing");
        click(CONFIRM, "confirmDemolition");
        confirmed = true;
    }

    private boolean loadReady() throws Exception {
        Path file = output.resolve("server-1.json");
        if (!Files.isRegularFile(file)) return false;
        ready = HologramDedicatedConstructionProbe.read(file);
        require(
            run.equals(
                ready.get("runId")
                    .getAsString())
                && action.equals(
                    ready.get("action")
                        .getAsString())
                && mc.thePlayer.getUniqueID()
                    .toString()
                    .equals(
                        ready.get("actor")
                            .getAsString())
                && ready.get("sourceMain")
                    .getAsInt() == 6
                && ready.get("sourceSectors")
                    .getAsInt() == 6
                && ready.get("formationRevision")
                    .getAsLong() > 0,
            "The client continuation is not the exact naturally formed paid 6/6 center");
        anchor = new Gson().fromJson(ready.get("anchor"), int[].class);
        body = ready.get("bodyCells")
            .getAsInt();
        destination = ready.get("destination")
            .getAsInt();
        controller = ready.get("metaId")
            .getAsInt();
        slot = ready.get("slot")
            .getAsInt();
        require(
            anchor.length == 3 && body == HologramDedicatedPreviewSpec.CENTER.expectedCells - 1
                && ready.get("controllerCells")
                    .getAsInt() == 1,
            "Invalid server demolition scope");
        for (String field : new String[] { "runId", "action", "actor", "anchor", "bodyCells", "controllerCells",
            "destination", "creative", "formationRevision" }) receipt.add(field, ready.get(field));
        started = System.nanoTime();
        return true;
    }

    private void open() throws Exception {
        if (mc.thePlayer.capabilities.isCreativeMode != ready.get("creative")
            .getAsBoolean()) return;
        require(mc.currentScreen == null, "Arm zero did not return to the owned client world");
        if (!(mc.theWorld.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity base)
            || base.getMetaTileID() != controller) return;
        require(
            mc.thePlayer.inventory.currentItem == slot && mc.thePlayer.getHeldItem() != null
                && mc.thePlayer.getHeldItem()
                    .getItem() == ProjectorRegistry.projector,
            "The real owned projector is absent");
        opensAt = wire.eventCount();
        beginsAt = wire.beginCount();
        worldDrawStart = HologramRenderer.worldDrawCalls();
        var hit = mc.objectMouseOver;
        try {
            screen = HologramColdOpenTiming.nativeControllerClick(
                mc,
                anchor[0],
                anchor[1],
                anchor[2],
                ForgeDirection.NORTH.ordinal(),
                ignored -> {});
        } finally {
            mc.objectMouseOver = hit;
        }
        require(screen.localControllerStandard(), "Actual right-click did not open the workbench");
        visit.open(screen, () -> {});
        receipt.addProperty("nativeRightClick", true);
    }

    private boolean findPreparedReply() {
        var events = wire.snapshot();
        for (int i = events.size() - 1; i >= opensAt; i--) {
            var event = events.get(i);
            if (!"C2S".equals(event.get("direction")) || !Integer.valueOf(Command.PREPARE.ordinal())
                .equals(event.get("nativeCommand"))
                || !Integer.valueOf(Operation.DEMOLISH.wireId())
                    .equals(event.get("nativeOperation")))
                continue;
            var request = UUID.fromString((String) event.get("request"));
            var reply = wire.latest(request);
            if (reply == null || reply.phase() != Phase.CAPABLE || reply.observation() == null) continue;
            var observation = reply.observation();
            var metadata = observation.siteSettings();
            if (!scope(metadata)) continue;
            require(
                reply.siteSnapshot() == null && observation.controller() == controller
                    && observation.x() == anchor[0]
                    && observation.y() == anchor[1]
                    && observation.z() == anchor[2]
                    && observation.stage() == HologramStockNativeWire.Stage.FORMED
                    && metadata.func_150296_c()
                        .size() == 3,
                "The demolition PREPARE reply did not keep its bounded formed scope");
            preparedRevision = observation.targetRevision();
            receipt.addProperty("prepareRequest", request.toString());
            receipt.addProperty(
                "prepareFields",
                metadata.func_150296_c()
                    .size());
            return true;
        }
        return false;
    }

    private boolean scope(NBTTagCompound metadata) {
        return metadata.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT) == body
            && metadata.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) == 1
            && metadata.hasKey(HologramStockNativeWire.DEMOLITION_DESTINATION, 3)
            && metadata.getInteger(HologramStockNativeWire.DEMOLITION_DESTINATION) == destination;
    }

    void draw(GuiScreen gui) throws Exception {
        if (screen == null || gui != screen || !selected || confirmed || confirmationFrame != 0 || !present(CONFIRM))
            return;
        var modal = screen.smokeDemolitionPreview();
        if (!modal.getBoolean("ready") || !modal.getBoolean("canConfirm") || !scope(modal)) return;
        if (!baseline) require(
            HologramRenderer.previewDisplayState() == null && HologramRenderer.editorMaterialPresentation() == null,
            "The actual demolition confirmation frame submitted a workbench model");
        String file = "gtmb-center-demolition-confirm.png";
        ScreenShotHelper.saveScreenshot(output.toFile(), file, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(file)),
            "Confirmation screenshot is missing");
        confirmationFrame = System.nanoTime();
        receipt.addProperty("confirmationFrame", "screenshots/" + file);
    }

    private void finish() throws Exception {
        var begin = wire.beginAfter(beginsAt);
        if (begin == null) return;
        require(
            wire.beginCount() == beginsAt + 1 && begin.operation == Operation.DEMOLISH.wireId()
                && begin.destination == destination
                && begin.targetRevision == preparedRevision,
            "Actual Confirm sent a different operation, destination or frozen revision");
        var reply = wire.latest(begin.request);
        if (reply == null || reply.phase() == Phase.ACCEPTED || reply.phase() == Phase.ACTIVE) return;
        boolean admitted = wire.admitted(begin.request);
        boolean closed = mc.currentScreen == null;
        boolean expected = admitted && reply.phase() == (baseline ? Phase.STOPPED : Phase.COMPLETE)
            && reply.placed() == (baseline ? 0 : body + 1);
        if (expected && !closed) return;
        // The server owns verification and restoration, including a native partial stop.
        receipt.addProperty("request", begin.request.toString());
        receipt.addProperty("targetRevision", begin.targetRevision);
        receipt.addProperty("count", reply.placed());
        receipt.addProperty(
            "phase",
            reply.phase()
                .name());
        receipt.addProperty("reason", reply.reason());
        receipt.addProperty("admitted", admitted);
        receipt.addProperty("confirmationClosed", closed);
        receipt.addProperty("worldProjectionDraws", HologramRenderer.worldDrawCalls() - worldDrawStart);
        HologramDedicatedConstructionProbe.write(output.resolve("client-1.json"), receipt);
        published = true;
    }

    private boolean present(String key) {
        return screen.ui.shell.targetBounds(key) != null;
    }

    private void click(String key, String evidence) throws Exception {
        var input = new LinkedHashMap<String, Object>();
        HologramMuiProbeInput.nativeTarget(screen, key, input);
        require(Boolean.TRUE.equals(input.get("widgetEnabled")), "Disabled native demolition control " + key);
        receipt.add(evidence, new Gson().toJsonTree(input));
    }

    boolean published() {
        return published;
    }

    JsonObject diagnostics() {
        receipt.addProperty("selected", selected);
        receipt.addProperty("confirmed", confirmed);
        receipt.addProperty("published", published);
        return receipt;
    }
}
