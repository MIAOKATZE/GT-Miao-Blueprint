// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import com.cleanroommc.modularui.widgets.layout.Flow;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.core.UiBehaviors.ResponsivePane;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoNavigation.MiaoScrollList;

import codegt.mui2.v7.modules.StatusFooterDock;

final class HologramHatchPlacementPane {

    private static final int ACTION_HEIGHT = 22, STATUS_HEIGHT = 18, GAP = 4;

    private HologramHatchPlacementPane() {}

    static ResponsivePane build(List<String> models, IntSupplier selected, IntConsumer choose, Supplier<String> status,
        BooleanSupplier canApply, Consumer<Runnable> defer, Runnable apply, Runnable cancel) {
        var skin = HologramEditorTheme.SKIN;
        var list = new MiaoScrollList(skin);
        list.name("hatch-placement.models");
        for (int i = 0; i < models.size(); i++) {
            int index = i;
            String label = models.get(i);
            list.addRow(
                new MiaoButton(skin).variant(MiaoButton.Variant.ROW)
                    .label(label)
                    .selectedIf(() -> selected.getAsInt() == index)
                    .action(() -> defer.accept(() -> choose.accept(index)))
                    .tooltipBuilder(lines -> lines.addLine(label))
                    .name("hatch-placement.model." + i)
                    .height(22));
        }
        var actions = Flow.row()
            .widthRel(1f)
            .height(ACTION_HEIGHT)
            .childPadding(GAP);
        actions.child(
            new MiaoButton(skin).variant(MiaoButton.Variant.DEFAULT)
                .label(() -> projectorOr("dialog.cancel", "取消"))
                .action(() -> defer.accept(cancel))
                .name("hatch-placement.cancel")
                .height(ACTION_HEIGHT)
                .expanded());
        actions.child(
            new MiaoButton(skin).variant(MiaoButton.Variant.PRIMARY)
                .label(() -> projectorOr("native.hatch_presets.apply", "应用"))
                .availableIf(canApply)
                .action(() -> defer.accept(apply))
                .name("hatch-placement.apply")
                .height(ACTION_HEIGHT)
                .expanded());
        var message = new StatusFooterDock(skin, "hatch-placement.status").message(status);
        return new ResponsivePane().layout((width, height) -> {
            int actionY = Math.max(0, height - ACTION_HEIGHT);
            int statusY = Math.max(0, actionY - GAP - STATUS_HEIGHT);
            UiBehaviors.place(list, 0, 0, width, Math.max(0, statusY - GAP));
            UiBehaviors.place(message, 0, statusY, width, STATUS_HEIGHT);
            UiBehaviors.place(actions, 0, actionY, width, ACTION_HEIGHT);
        })
            .name("hatch-placement.pane")
            .sizeRel(1f)
            .child(list)
            .child(message)
            .child(actions);
    }
}
