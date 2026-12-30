// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.IntValue;
import com.cleanroommc.modularui.value.StringValue;
import com.miaokatze.gtmb.hologram.HologramCutNaming;
import com.miaokatze.miaoui.widget.MiaoControls.MiaoSegmentedControl;

import codegt.mui2.v7.modules.CompactStudioFrame;
import codegt.mui2.v7.modules.ConsequenceTelemetryBar;
import codegt.mui2.v7.modules.V7ModuleSkinAssets;

/** The normal cut screens and isolated lessons share the same visible controls and callback boundaries. */
final class HologramCutDialogContent {

    private static final String[] DEMOLITION_TARGETS = { "inventory", "ae", "backpack" };

    private HologramCutDialogContent() {}

    static void name(ModularPanel panel, StringValue draft, Supplier<String> detail, Supplier<String> error,
        BiConsumer<Boolean, Boolean> finish) {
        HologramMuiTheme.header(panel, () -> text("name.title"), 306);
        panel.child(HologramMuiTheme.label(detail, 14, 39, 278, 35, HologramMuiTheme.TEXT))
            .child(HologramMuiTheme.label(() -> text("name.label"), 14, 80, 278, 12, HologramMuiTheme.MUTED))
            .child(
                HologramMuiTheme.textField(draft, 12, 96, 282, 22, HologramCutNaming.MAX_LENGTH)
                    .name("cut_name_draft"))
            .child(HologramMuiTheme.label(() -> text("name.hint"), 14, 124, 278, 20, HologramMuiTheme.MUTED))
            .child(HologramMuiTheme.label(error, 14, 147, 278, 18, HologramMuiTheme.ERROR))
            .child(
                HologramMuiTheme.button(() -> text("name.cancel"), 12, 168, 56, 22, () -> finish.accept(false, false))
                    .name("cut_name_cancel"))
            .child(
                HologramMuiTheme
                    .primaryButton(() -> text("name.save"), 74, 168, 56, 22, () -> finish.accept(true, false))
                    .name("cut_name_save"))
            .child(
                HologramMuiTheme
                    .button(() -> text("name.saveWithoutPrompt"), 136, 168, 158, 22, () -> finish.accept(true, true))
                    .name("cut_name_skip"));
    }

    static void confirmation(ModularPanel panel, Supplier<String> title, Supplier<String> detail, boolean allowSkip,
        BiConsumer<Boolean, Boolean> finish) {
        confirmation(panel, title, detail, allowSkip, () -> text("placement.confirmWithoutPrompt"), finish);
    }

    static void confirmation(ModularPanel panel, Supplier<String> title, Supplier<String> detail, boolean allowSkip,
        Supplier<String> skipLabel, BiConsumer<Boolean, Boolean> finish) {
        HologramMuiTheme.header(panel, title, 306);
        panel.child(HologramMuiTheme.label(detail, 14, 41, 278, 66, HologramMuiTheme.TEXT));
        confirmationActions(panel, allowSkip, 120, "confirm", skipLabel, finish);
    }

    static void demolitionConfirmation(ModularPanel panel, int width, boolean wide, int[] bounds, IntValue destination,
        BiConsumer<Boolean, Boolean> finish) {
        var skin = HologramEditorTheme.SKIN;
        int ink = V7ModuleSkinAssets.tokens(skin).textPrimary;
        int height = wide ? 153 : 209;
        int bodyWidth = width - 12;
        int boundsWidth = wide ? bodyWidth / 2 - 5 : bodyWidth;
        int destinationX = wide ? 11 + boundsWidth : 6;
        int destinationY = wide ? 26 : 86;
        int destinationWidth = width - destinationX - 6;
        String range = point(bounds, 0) + " → " + point(bounds, 3);
        String size = (1L + bounds[3] - bounds[0]) + " × "
            + (1L + bounds[4] - bounds[1])
            + " × "
            + (1L + bounds[5] - bounds[2]);

        panel.size(width, height)
            .disableThemeBackground(true)
            .background(CompactStudioFrame.attachedBackdrop(skin));
        panel.child(
            new ConsequenceTelemetryBar(skin, "demolition-size").primaryTag(() -> text("confirmDemolition"))
                .consequence(() -> size)
                .tone(() -> ConsequenceTelemetryBar.Tone.DRAFT_CHANGE)
                .pos(6, 4)
                .size(bodyWidth, 18));
        panel.child(
            CompactStudioFrame.sectionMat(skin, "demolition-bounds", () -> text("confirmDemolitionRange"), null)
                .pos(6, 26)
                .size(boundsWidth, wide ? 95 : 56));
        panel.child(
            IKey.str(range)
                .asWidget()
                .name("demolition_range")
                .color(ink)
                .textAlign(Alignment.CenterLeft)
                .pos(11, 43)
                .size(boundsWidth - 10, 15));
        panel.child(
            IKey.dynamic(() -> text("confirmDemolitionProtection"))
                .asWidget()
                .name("demolition_protection")
                .color(ink)
                .textAlign(Alignment.TopLeft)
                .pos(11, 61)
                .size(boundsWidth - 10, wide ? 34 : 18));
        panel.child(
            CompactStudioFrame
                .sectionMat(
                    skin,
                    "demolition_destination_label",
                    () -> text("confirmDemolitionDestination"),
                    () -> destinationText(DEMOLITION_TARGETS[destination.getIntValue()]))
                .pos(destinationX, destinationY)
                .size(destinationWidth, wide ? 95 : 90));
        MiaoSegmentedControl choices = new MiaoSegmentedControl(
            skin,
            destination::getIntValue,
            destination::setIntValue).name("demolition_destinations");
        for (String target : DEMOLITION_TARGETS) {
            choices.option("demolition_destination_" + target, destinationText(target), null);
        }
        panel.child(
            choices.pos(destinationX + 4, destinationY + 17)
                .size(destinationWidth - 8, 21));
        panel.child(
            IKey.dynamic(
                () -> text(destination.getIntValue() == 1 ? "confirmDemolitionAeOffline" : "confirmDemolitionDrops"))
                .asWidget()
                .name("demolition_destination")
                .color(ink)
                .textAlign(Alignment.TopLeft)
                .pos(destinationX + 6, destinationY + 42)
                .size(destinationWidth - 12, 26));
        panel.child(
            IKey.dynamic(() -> text("confirmDemolitionOverflow"))
                .asWidget()
                .name("demolition_overflow")
                .color(ink)
                .textAlign(Alignment.TopLeft)
                .pos(destinationX + 6, destinationY + 68)
                .size(destinationWidth - 12, 20));

        int buttonWidth = wide ? 76 : 67;
        int actionY = height - 26;
        panel.child(
            IKey.dynamic(() -> text("confirmDemolitionDetail"))
                .asWidget()
                .name("demolition_action")
                .color(ink)
                .textAlign(Alignment.CenterLeft)
                .pos(8, actionY)
                .size(width - 2 * buttonWidth - 26, 20));
        panel.child(
            HologramMuiTheme
                .button(
                    () -> text("cancel"),
                    width - 2 * buttonWidth - 10,
                    actionY,
                    buttonWidth,
                    20,
                    () -> finish.accept(false, false))
                .name("cut_cancel"));
        panel.child(
            HologramMuiTheme
                .destructiveButton(
                    () -> text("confirmDemolitionAction"),
                    width - buttonWidth - 6,
                    actionY,
                    buttonWidth,
                    20,
                    () -> finish.accept(true, false))
                .name("cut_confirm"));
    }

    private static String point(int[] bounds, int start) {
        return "(" + bounds[start] + "," + bounds[start + 1] + "," + bounds[start + 2] + ")";
    }

    private static String destinationText(String target) {
        return switch (target) {
            case "ae" -> text("confirmDemolitionAe");
            case "backpack" -> text("confirmDemolitionBackpack");
            default -> text("confirmDemolitionInventory");
        };
    }

    private static void confirmationActions(ModularPanel panel, boolean allowSkip, int y, String confirmKey,
        BiConsumer<Boolean, Boolean> finish) {
        confirmationActions(panel, allowSkip, y, confirmKey, () -> text("placement.confirmWithoutPrompt"), finish);
    }

    private static void confirmationActions(ModularPanel panel, boolean allowSkip, int y, String confirmKey,
        Supplier<String> skipLabel, BiConsumer<Boolean, Boolean> finish) {
        if (!allowSkip) {
            panel.child(
                HologramMuiTheme
                    .primaryButton(() -> text(confirmKey), 162, y, 132, 22, () -> finish.accept(true, false))
                    .name("cut_confirm"));
            panel.child(
                HologramMuiTheme.button(() -> text("cancel"), 12, y, 132, 22, () -> finish.accept(false, false))
                    .name("cut_cancel"));
        } else {
            panel.child(
                HologramMuiTheme.button(() -> text("cancel"), 12, y, 56, 22, () -> finish.accept(false, false))
                    .name("cut_cancel"));
            panel.child(
                HologramMuiTheme.primaryButton(() -> text(confirmKey), 74, y, 56, 22, () -> finish.accept(true, false))
                    .name("cut_confirm"));
            panel.child(
                HologramMuiTheme.button(skipLabel, 136, y, 158, 22, () -> finish.accept(true, true))
                    .name("cut_confirm_skip"));
        }
    }

    private static String text(String key) {
        return HologramCutClient.text(key);
    }
}
