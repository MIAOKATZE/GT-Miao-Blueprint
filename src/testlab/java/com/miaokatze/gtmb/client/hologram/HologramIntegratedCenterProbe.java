// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import net.minecraft.client.Minecraft;

import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.testlab.GtmbIntegratedCenterScenario;

/** Runs both native center witnesses inside the host's already owned single-player world. */
final class HologramIntegratedCenterProbe {

    private static final int FRAME_LIMIT = 30;
    private final Path directory;
    private final Map<String, Object> report;
    private final String run;
    private boolean clientStarted;
    private volatile boolean startRequested;
    private boolean serverStarted;
    private String cancelReason;
    private int originalFrameLimit;

    static HologramIntegratedCenterProbe create(Path output, Map<String, Object> report) {
        String action = GtmbIntegratedCenterScenario.action();
        return action.isEmpty() ? null : new HologramIntegratedCenterProbe(output, report, action);
    }

    private HologramIntegratedCenterProbe(Path output, Map<String, Object> report, String action) {
        directory = output;
        this.report = report;
        run = System.getProperty("miaotest.host.runId");
        report.put("scope", "Owned integrated center, native paid construction and actual controller workbench frames");
        report.put("transport", "integrated");
        report.put("formedAction", action);
    }

    void server() throws Exception {
        String reason;
        synchronized (this) {
            reason = cancelReason;
            if (reason == null && startRequested && !serverStarted) {
                HologramDedicatedConstructionProbe.installIntegrated();
                serverStarted = true;
            }
        }
        if (reason != null && serverStarted) HologramDedicatedConstructionProbe.abortIntegrated(reason);
    }

    boolean client(Minecraft mc) throws Exception {
        if (!clientStarted) {
            require(
                mc.isIntegratedServerRunning() && mc.displayWidth == 1280
                    && mc.displayHeight == 720
                    && !mc.isFullScreen(),
                "The private integrated client must be windowed at 1280x720");
            originalFrameLimit = mc.gameSettings.limitFramerate;
            mc.gameSettings.limitFramerate = FRAME_LIMIT;
            report.put("frameLimit", mc.gameSettings.limitFramerate);
            report.put("displayWidth", mc.displayWidth);
            report.put("displayHeight", mc.displayHeight);
            report.put("fullscreen", mc.isFullScreen());
            clientStarted = true;
            HologramDedicatedConstructionClient.installIntegrated();
            startRequested = true;
        }
        require(
            mc.displayWidth == 1280 && mc.displayHeight == 720 && mc.gameSettings.limitFramerate == FRAME_LIMIT,
            "The comparative window size or frame limit changed");
        var client = receipt("client-result.json");
        if (client == null) return false;
        require(
            client.get("passed")
                .getAsBoolean(),
            "Native integrated client witness failed: " + client.get("error"));
        var server = receipt("server-result.json");
        require(
            server != null && server.get("passed")
                .getAsBoolean(),
            "Missing successful integrated server witness");
        require(
            client.get("artifact")
                .equals(server.get("artifact")),
            "Client and server artifact identity differs");
        require(
            server.getAsJsonArray("samples")
                .size() == 1,
            "Expected the exact one paid center fixture");
        var sample = server.getAsJsonArray("samples")
            .get(0)
            .getAsJsonObject();
        require(
            sample.get("recoveryClear")
                .getAsBoolean()
                && sample.get("inventoryAndSlotRestored")
                    .getAsBoolean()
                && sample.get("positionAndRotationRestored")
                    .getAsBoolean()
                && sample.get("temporaryAeNetworkRemoved")
                    .getAsBoolean(),
            "Original actor or stock network did not restore");
        var display = HologramDedicatedConstructionProbe.read(directory.resolve("client-1.json"));
        String action = (String) report.get("formedAction");
        require(
            run.equals(
                display.get("runId")
                    .getAsString())
                && action.equals(
                    display.get("action")
                        .getAsString()),
            "Native right-click and draw evidence belongs to a different scenario");
        if (GtmbIntegratedCenterScenario.isDemolition(action)) {
            boolean baseline = "creative-baseline".equals(action);
            var demolition = sample.getAsJsonObject("formedCenterDemolition");
            require(
                demolition != null && display.equals(demolition.getAsJsonObject("client"))
                    && (baseline ? "STOPPED" : "COMPLETE").equals(
                        display.get("phase")
                            .getAsString())
                    && display.get("count")
                        .getAsInt() == (baseline ? 0 : 160_544),
                "The native demolition receipt differs from the expected terminal branch");
        } else require(
            display.get("passed")
                .getAsBoolean(),
            "Missing exact cold workbench draw witness");
        report.put("nativeServerReceipt", "server-result.json");
        report.put("nativeClientReceipt", "client-result.json");
        report.put("nativeFrameReceipt", "client-1.json");
        report.put("centerConstructionTimingPassed", true);
        return true;
    }

    boolean finish(Minecraft mc) throws Exception {
        if (report.containsKey("failure")) {
            var context = HologramClientStockNative.context(mc);
            if (HologramClientStockNative.OWNER.pendingHere(context)) {
                HologramClientStockNative.OWNER.cancelHere(context, System.nanoTime());
                return false;
            }
        }
        boolean started;
        synchronized (this) {
            cancelReason = (String) report.get("failure");
            started = serverStarted;
        }
        var server = receipt("server-result.json");
        if (started && (server == null || !server.get("restored")
            .getAsBoolean())) return false;
        if (clientStarted) mc.gameSettings.limitFramerate = originalFrameLimit;
        report.put("recoveryClear", true);
        report.put("restored", true);
        report.put("cleanupPending", false);
        report.put(
            "passed",
            !report.containsKey("failure") && Boolean.TRUE.equals(report.get("centerConstructionTimingPassed")));
        return true;
    }

    void fail(String failure) {
        report.putIfAbsent("failure", failure);
        report.put("passed", false);
    }

    private JsonObject receipt(String name) throws Exception {
        Path file = directory.resolve(name);
        if (!Files.isRegularFile(file)) return null;
        var receipt = HologramDedicatedConstructionProbe.read(file);
        require(
            run.equals(
                receipt.get("runId")
                    .getAsString())
                && "integrated".equals(
                    receipt.get("transport")
                        .getAsString()),
            "Unexpected evidence owner or transport: " + name);
        return receipt;
    }
}
