// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.widget.Widget;

final class HologramHatchTrayWidget extends Widget<HologramHatchTrayWidget> implements Interactable {

    private final HologramHatchTray tray = new HologramHatchTray();
    private final HologramHatchTrayModel model;

    HologramHatchTrayWidget(HologramHatchTrayModel model) {
        this.model = model;
        name("editor_hatch_tray");
        widthRel(1f);
        height(tray.height(model.records()));
        tooltipBuilder(t -> {
            int slot = tray.hit(getContext().getMouseX() - left(), getContext().getMouseY(), model.records());
            if (slot >= 0) for (String line : HologramHatchTray.tooltip(model, slot)) t.addLine(line);
        }).tooltipAutoUpdate(true);
    }

    private boolean visible;

    @Override
    public void onUpdate() {
        super.onUpdate();
        if (visible) model.tick();
        visible = false;
    }

    private int left() {
        return (getArea().width - HologramHatchTray.WIDTH) / 2;
    }

    @Override
    public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
        visible = true;
        tray.draw(model, left(), 0, context.getMouseX(), context.getMouseY(), context.getCurrentDrawingZ());
    }

    @Override
    public Result onMousePressed(int button) {
        if (button == 1) model.cancel();
        tray.press(model, getContext().getMouseX() - left(), getContext().getMouseY(), button);
        return Result.SUCCESS;
    }

    @Override
    public void onMouseDrag(int button, long elapsed) {
        tray.drag(getContext().getMouseX() - left(), getContext().getMouseY());
    }

    @Override
    public boolean onMouseRelease(int button) {
        tray.release(model, getContext().getMouseX() - left(), getContext().getMouseY(), button);
        return true;
    }

    @Override
    public boolean onMouseScroll(UpOrDown direction, int amount) {
        return model.records() && tray
            .scroll(getContext().getMouseX() - left(), getContext().getMouseY(), direction == UpOrDown.UP ? 1 : -1);
    }

    @Override
    public void dispose() {
        tray.cancel();
        model.close();
        super.dispose();
    }
}
