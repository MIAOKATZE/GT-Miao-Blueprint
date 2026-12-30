// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.widgets.ListWidget;

import codegt.mui2.v7.modules.V7ModuleSkinAssets;
import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** Shared frame over native scroll clipping and native scrollbar hit testing. */
final class HologramRecessedList extends ListWidget<IWidget, HologramRecessedList> {

    private boolean paperEdges;

    HologramRecessedList() {
        showScrollShadows(false);
    }

    @Override
    public void onInit() {
        super.onInit();
        getScrollArea().setScrollBarBackgroundColor(V7ModuleSkinAssets.tokens(HologramEditorTheme.SKIN).insetBg);
        getScrollArea().getScrollY()
            .texture(V8ControlSurfaces.texture(HologramEditorTheme.SKIN, Surface.SCROLLBAR_THUMB));
    }

    HologramRecessedList paperEdges() {
        paperEdges = true;
        return this;
    }

    @Override
    public void postDraw(ModularGuiContext context, boolean transformed) {
        super.postDraw(context, transformed);
        if (!transformed) {
            if (paperEdges) HologramScrollEdges.drawPaper(0, 0, getArea().width, getArea().height);
            else HologramScrollEdges.draw(0, 0, getArea().width, getArea().height);
        }
    }
}
