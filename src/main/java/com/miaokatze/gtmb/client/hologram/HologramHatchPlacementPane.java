// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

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

    private HologramHatchPlacementPane() {}

    static Flow build(List<String> models, IntSupplier selected, IntConsumer choose, Supplier<String> status,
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
        var viewport = new ResponsivePane();
        viewport.layout((width, height) -> UiBehaviors.place(list, 0, 0, width, height))
            .widthRel(1f)
            .expanded()
            .child(list);
        var actions = Flow.row()
            .widthRel(1f)
            .height(22)
            .childPadding(4);
        actions.child(
            new MiaoButton(skin).variant(MiaoButton.Variant.DEFAULT)
                .label(() -> projectorOr("dialog.cancel", "取消"))
                .action(() -> defer.accept(cancel))
                .name("hatch-placement.cancel")
                .height(22)
                .expanded());
        actions.child(
            new MiaoButton(skin).variant(MiaoButton.Variant.PRIMARY)
                .label(() -> projectorOr("native.hatch_presets.apply", "应用"))
                .availableIf(canApply)
                .action(() -> defer.accept(apply))
                .name("hatch-placement.apply")
                .height(22)
                .expanded());
        return Flow.col()
            .sizeRel(1f)
            .childPadding(4)
            .child(viewport)
            .child(
                new StatusFooterDock(skin, "hatch-placement.status").message(status)
                    .widthRel(1f)
                    .height(18))
            .child(actions);
    }
}
