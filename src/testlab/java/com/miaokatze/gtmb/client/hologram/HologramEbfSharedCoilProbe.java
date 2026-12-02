// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramEbfSharedCoilFixture;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

/** Drives only the native replacement controls and verifies the real PREPARE refusal. */
final class HologramEbfSharedCoilProbe {

    @FunctionalInterface
    interface Click {

        void at(String control) throws Exception;
    }

    private final HologramFourMachineWorldFixture fixture;
    private final HologramEbfSharedCoilFixture pair;
    private final HologramFourMachineWireAudit wire;
    private final Map<String, Object> report;
    private CompletableFuture<NBTTagCompound> pending;
    private int phase, eventStart, beginsBefore;
    private boolean dockClicked, replacementClicked, channelsClicked, tierClicked;
    private long sourceTierRevision;
    private String request;

    HologramEbfSharedCoilProbe(HologramFourMachineWorldFixture fixture, HologramEbfSharedCoilFixture pair,
        HologramFourMachineWireAudit wire, int[][] nativePositions, Map<String, Object> report) {
        this.fixture = fixture;
        this.pair = pair;
        this.wire = wire;
        this.report = report;
        pending = fixture.request(() -> {
            pair.stageNeighbor(nativePositions);
            return null;
        });
    }

    boolean advance(HologramScreen screen, Predicate<String> present, Click click) throws Exception {
        switch (phase) {
            case 0 -> {
                if (!pending.isDone()) return false;
                pending.join();
                pending = fixture.request(pair::armWhenFormed);
            }
            case 1 -> {
                if (!pending.isDone()) return false;
                var before = pending.join();
                if (before == null) {
                    pending = fixture.request(pair::armWhenFormed);
                    return false;
                }
                report.put("sharedCoilOriginal", before.toString());
                beginsBefore = wire.beginCount();
            }
            case 2 -> {
                var operation = HologramStockNativeWire.Operation.REPLACE;
                if (!replacementClicked) {
                    if (!present.test("control.1721")) {
                        if (!dockClicked) {
                            click.at("launcher.3");
                            dockClicked = true;
                        }
                        return false;
                    }
                    String blocker = screen.nativeActionSelectionBlocker(operation);
                    if (!blocker.isEmpty()) {
                        report.put("sharedCoilActionBlocker", blocker);
                        return false;
                    }
                    report.remove("sharedCoilActionBlocker");
                    click.at("control.1721");
                    replacementClicked = true;
                    return false;
                }
                if (screen.nativeControllerState()
                    .action() != operation) return false;
            }
            case 3 -> {
                if (!present.test("config.channels.close")) {
                    if (!channelsClicked && present.test("control.60")) {
                        click.at("control.60");
                        channelsClicked = true;
                    }
                    return false;
                }
                int slot = HologramFourMachineRuntimeProbe.visibleCoilSlot(
                    screen.ui.config.capabilities(),
                    screen.ui.config.drawerOffset(),
                    4,
                    row -> "coil".equals(row.getString("id")));
                if (slot < 0 || !present.test("config.capability.row." + slot)) return false;
                click.at("config.capability.row." + slot);
            }
            case 4 -> {
                if (!tierClicked) {
                    if (!"coil".equals(screen.ui.config.optionChannel())) return false;
                    var options = screen.ui.config.capability("coil")
                        .getTagList("options", 10);
                    int slot = HologramFourMachineRuntimeProbe.visibleCoilSlot(
                        options,
                        screen.ui.config.drawerOffset(),
                        7,
                        row -> row.getBoolean("present") && row.getInteger("value") == 2);
                    if (slot < 0 || !present.test("config.option.row." + slot)) return false;
                    sourceTierRevision = screen.nativeControllerState()
                        .targetRevision();
                    eventStart = wire.eventCount();
                    click.at("config.option.row." + slot);
                    tierClicked = true;
                    return false;
                }
                if (screen.nativeControllerState()
                    .targetRevision() == sourceTierRevision) return false;
                require(
                    screen.ui.session.state().data.getCompoundTag("channels")
                        .getInteger("coil") == 2,
                    "The real native tier control did not choose MV");
            }
            case 5 -> {
                String refusal = sharedRefusal();
                if (refusal == null) return false;
                require(
                    !screen.ui.session.state().data.getBoolean("nativeTargetReady") && !screen.stockNativePending()
                        && !screen.ui.review.materialDialogOpen()
                        && !screen.nativeActionBlocker(HologramStockNativeWire.Operation.REPLACE)
                            .isEmpty(),
                    "Refused shared coils remained available for construction");
                require(wire.beginCount() == beginsBefore, "Refused shared coil request sent a business BEGIN");
                report.put("sharedCoilPrepareRequest", request);
                report.put("sharedCoilRefusal", refusal);
                report.put("sharedCoilBeginCount", 0);
                pending = fixture.request(pair::verifyRefusal);
            }
            case 6 -> {
                if (!pending.isDone()) return false;
                var after = pending.join();
                report.put("sharedCoilAfterRefusal", after.toString());
                report.put("sharedCoilWorldWrites", 0);
                report.put("sharedCoilInventoryChanged", false);
                report.put("ebfSharedCoilRefusalPassed", true);
                return true;
            }
            default -> throw new IllegalStateException("Unexpected shared EBF test phase");
        }
        phase++;
        return false;
    }

    private String sharedRefusal() {
        var events = wire.snapshot();
        String observedRefusal = null;
        String prepared = null;
        for (var event : events.subList(eventStart, events.size())) {
            if ("C2S".equals(event.get("direction"))
                && Integer.valueOf(HologramStockNativeWire.Command.PREPARE.ordinal())
                    .equals(event.get("nativeCommand"))) {
                require(prepared == null, "The native tier control sent more than one PREPARE");
                prepared = (String) event.get("request");
            }
            if (prepared != null && "S2C".equals(event.get("direction")) && prepared.equals(event.get("request"))) {
                var phase = event.get("phase");
                require(!"CAPABLE".equals(phase), "Server accepted a target with shared coil membership");
                if ("REFUSED".equals(phase)) {
                    var reason = (String) event.get("reason");
                    require(
                        reason.contains("共用这些线圈") && Integer.valueOf(0)
                            .equals(event.get("placed")),
                        "Wrong native refusal for two formed idle EBFs: " + event);
                    observedRefusal = reason;
                }
            }
        }
        request = prepared;
        return observedRefusal;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
