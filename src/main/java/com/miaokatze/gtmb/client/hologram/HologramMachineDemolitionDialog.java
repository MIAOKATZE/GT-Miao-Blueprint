// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.Rectangle;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.Dialog;

/** Compact review for the machine selected in the projection workbench. */
final class HologramMachineDemolitionDialog {

    static final int CONFIRM = 1730, BACK = 1731, INVENTORY = 1732, AE = 1733, BACKPACK = 1734;

    private static final int WIDTH = 306, HEIGHT = 202;

    private HologramMachineDemolitionDialog() {}

    static ModularPanel build(String controller, Supplier<String> scope, Supplier<String> status,
        IntSupplier destination, IntConsumer selectDestination, Runnable close, Runnable confirm,
        BooleanSupplier confirmable, HologramEditorShell shell) {
        var panel = new Dialog<Object>("gtmb_machine_demolition").setCloseOnOutOfBoundsClick(false)
            .onCloseAction(close);
        panel.size(WIDTH, HEIGHT)
            .background(HologramMuiTheme.CLOTH);
        HologramMuiTheme.header(panel, () -> projectorOr("native.demolition.action", "整机拆除"), WIDTH);
        panel.child(
            new Rectangle().color(0x16a56f36)
                .asWidget()
                .pos(12, 39)
                .size(282, 35));
        panel.child(HologramMuiTheme.label(() -> controller, 18, 40, 270, 16, HologramMuiTheme.TITLE));
        panel.child(
            HologramMuiTheme.label(scope, 18, 56, 270, 16, HologramMuiTheme.TEXT)
                .name("machine_demolition_scope"));
        panel.child(
            new Rectangle().color(0x2ca64824)
                .asWidget()
                .pos(12, 81)
                .size(282, 28));
        panel.child(
            new Rectangle().color(0xff9d4830)
                .asWidget()
                .pos(12, 81)
                .size(2, 28));
        panel.child(
            HologramMuiTheme.label(
                () -> projectorOr("native.demolition.shared_warning", "共用部件也会拆掉，相邻机器可能失去成型。"),
                18,
                81,
                268,
                28,
                HologramEditorTheme.PAPER_WARNING));
        panel.child(
            HologramMuiTheme.label(
                () -> projectorOr("native.demolition.destination", "回收至"),
                14,
                112,
                278,
                15,
                HologramMuiTheme.TITLE));
        var inventory = destination(
            0,
            "confirmDemolitionInventory",
            "machine_demolition_inventory",
            destination,
            selectDestination);
        var ae = destination(1, "confirmDemolitionAe", "machine_demolition_ae", destination, selectDestination);
        var backpack = destination(
            2,
            "confirmDemolitionBackpack",
            "machine_demolition_backpack",
            destination,
            selectDestination);
        panel.child(inventory)
            .child(ae)
            .child(backpack);
        panel.child(
            HologramMuiTheme.label(status, 14, 150, 278, 22, HologramMuiTheme.MUTED)
                .name("machine_demolition_status"));
        var back = HologramMuiTheme
            .button(() -> projectorOr("native.demolition.back", "返回"), 12, 174, 100, 22, panel::closeIfOpen)
            .name("machine_demolition_back");
        Supplier<String> confirmLabel = () -> projectorOr("native.demolition.confirm", "确认拆除");
        var submit = HologramMuiTheme.primaryButton(confirmLabel, 120, 174, 174, 22, confirm)
            .setEnabledIf(w -> confirmable.getAsBoolean())
            .overlay(
                IKey.dynamic(confirmLabel)
                    .color(() -> confirmable.getAsBoolean() ? HologramMuiTheme.TEXT : HologramEditorTheme.TEXT)
                    .shadow(false))
            .name("machine_demolition_confirm");
        panel.child(back)
            .child(submit);
        if (shell != null) {
            shell.registerTarget("modal.close", back);
            shell.registerControl(BACK, back);
            shell.registerControl(CONFIRM, submit);
            shell.registerControl(INVENTORY, inventory);
            shell.registerControl(AE, ae);
            shell.registerControl(BACKPACK, backpack);
        }
        return panel;
    }

    private static ButtonWidget<?> destination(int target, String key, String name, IntSupplier current,
        IntConsumer select) {
        return HologramEditorNativeTheme
            .button(
                () -> (current.getAsInt() == target ? "✓ " : "") + HologramCutClient.text(key),
                null,
                () -> select.accept(target),
                () -> true,
                () -> current.getAsInt() == target,
                false)
            .pos(12 + target * 96, 128)
            .size(90, 22)
            .name(name);
    }
}
