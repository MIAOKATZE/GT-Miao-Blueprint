// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

import codegt.mui2.v7.modules.ConsequenceTelemetryBar;
import codegt.mui2.v7.modules.HeroReadoutCard;
import codegt.mui2.v7.modules.InspectorPropertyGrid;

/** Opens on the confirming click, before any server validation or native preview work. */
final class HologramPlacementLoadingScreen extends HologramMuiScreen {

    private final HologramOwnedPlacementProgress.Ticket owned;

    HologramPlacementLoadingScreen(HologramOwnedPlacementProgress.Ticket owned) {
        super("placement_validation", 430, 164);
        this.owned = java.util.Objects.requireNonNull(owned);
    }

    @Override
    protected boolean muiKey(char character, int key) {
        if (key != Keyboard.KEY_ESCAPE) return false;
        if (!HologramBackgroundTasks.cancelOwnedPlacement(owned)) HologramBackgroundTasks.leaveOwnedPlacement(owned);
        Minecraft.getMinecraft()
            .displayGuiScreen(null);
        return true;
    }

    private String placementStatus() {
        String result = HologramBackgroundTasks.ownedPlacementResult(owned);
        if (!result.isEmpty()) return result;
        String progress = HologramBackgroundTasks.ownedPlacementStatus(owned);
        return progress.isEmpty() ? HologramUiText.projector("library.placement_status_unavailable") : progress;
    }

    @Override
    protected void buildPanel() {
        var skin = HologramEditorTheme.SKIN;
        panel().child(
            new ConsequenceTelemetryBar(skin, "placement-phase").primaryTag(() -> text("title"))
                .consequence(this::placementStatus)
                .detailTooltip(this::placementStatus)
                .pos(12, 8)
                .size(406, 26));
        panel().child(
            new HeroReadoutCard(skin, "placement-progress-bar").title(() -> text("progress"))
                .currentText(this::percent)
                .ratio(this::fraction)
                .hoverSummary(this::placementStatus)
                .pos(12, 42)
                .size(150, 70));
        InspectorPropertyGrid readings = new InspectorPropertyGrid(skin, "placement-quantities")
            .addRow(() -> text("count"), this::amount)
            .addRow(() -> text("time"), this::elapsed);
        panel().child(
            readings.pos(168, 42)
                .size(250, 70));
        panel().child(
            HologramMuiTheme.primaryButton(
                () -> text(HologramBackgroundTasks.ownedPlacementContinuing(owned) ? "background" : "return"),
                214,
                126,
                204,
                24,
                () -> {
                    HologramBackgroundTasks.leaveOwnedPlacement(owned);
                    Minecraft.getMinecraft()
                        .displayGuiScreen(null);
                })
                .name("placement-background"));
    }

    private HologramProgress progress() {
        return HologramBackgroundTasks.ownedPlacementView(owned);
    }

    private double fraction() {
        HologramProgress value = progress();
        return value == null || value.percent() < 0 ? Double.NaN : value.percent() / 100d;
    }

    private String percent() {
        HologramProgress value = progress();
        return value == null || value.percent() < 0 ? "—" : value.percent() + "%";
    }

    private String amount() {
        HologramProgress value = progress();
        if (value == null) return "—";
        String detail = HologramProgressView.detail(value);
        if (!detail.isEmpty()) return detail;
        if (value.done <= 0) return "—";
        return value.done + " " + HologramProgressView.phase("unit." + value.unit);
    }

    private String elapsed() {
        HologramProgress value = progress();
        return value == null ? "—" : value.elapsedSeconds(System.nanoTime()) + " s";
    }

    private static String text(String suffix) {
        return HologramUiText.projector("library.placement_" + suffix);
    }
}
