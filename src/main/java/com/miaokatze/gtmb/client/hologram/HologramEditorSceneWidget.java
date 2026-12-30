// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.screen.viewport.LocatedWidget;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.screen.viewport.TransformationMatrix;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.widget.Widget;
import com.miaokatze.miaokatzecore.api.camera.ViewportCoordinates;

/** MUI owns the viewport area and event routing; the renderer and its rays both consume widget-local pixels. */
final class HologramEditorSceneWidget extends Widget<HologramEditorSceneWidget> implements Interactable {

    private final HologramUiModules ui;
    private boolean presented;
    private Object presentedIdentity;
    private ViewportCoordinates presentedArea;

    HologramEditorSceneWidget(HologramUiModules ui) {
        this.ui = ui;
        ui.preview.scene = this;
        tooltipBuilder(tooltip -> {
            HologramEditorAnnotationOverlay annotations = ui.shell.annotations();
            if (annotations != null) for (String line : annotations.tooltipLines()) tooltip.addLine(line);
        }).tooltipAutoUpdate(true);
    }

    @Override
    public boolean canHover() {
        return ui.session.workbenchModelVisible();
    }

    @Override
    public boolean canClickThrough() {
        return false;
    }

    ViewportCoordinates openingBounds() {
        if (!isValid() || getArea().width <= 0 || getArea().height <= 0) return null;
        TransformationMatrix matrix = LocatedWidget.of(this)
            .getTransformationMatrix();
        double x = matrix.transformX(0, 0), y = matrix.transformY(0, 0);
        double width = matrix.transformX(getArea().width, 0) - x;
        double height = matrix.transformY(0, getArea().height) - y;
        return width > 0 && height > 0 ? new ViewportCoordinates(x, y, width, height) : null;
    }

    private HologramUiCanvas.NativeSceneSpace space() {
        return space(openingBounds());
    }

    private HologramUiCanvas.NativeSceneSpace space(ViewportCoordinates bounds) {
        return ui.canvas.nativeSceneSpace(getArea().width, getArea().height, bounds);
    }

    void invalidatePresentation() {
        presented = false;
        presentedIdentity = null;
        presentedArea = null;
        ui.preview.invalidateOpeningFrame();
        ui.preview.releasePointerCapture();
        HologramRenderer.sceneClosed();
    }

    @Override
    public void dispose() {
        invalidatePresentation();
        if (ui.preview.scene == this) ui.preview.scene = null;
        super.dispose();
    }

    private Object snapshotIdentity() {
        HologramState state = ui.library.browsePreviewActive() ? HologramLibraryClient.INSTANCE.browsePreviewState()
            : ui.session.state();
        return state == null ? null : state.identity;
    }

    private boolean frameValid() {
        if (!ui.session.workbenchModelVisible() || !presented
            || presentedArea == null
            || presentedIdentity != snapshotIdentity()
            || ui.preview.sourcePreparing()) return false;
        ViewportCoordinates current = openingBounds();
        return current != null && current.x() == presentedArea.x()
            && current.y() == presentedArea.y()
            && current.width() == presentedArea.width()
            && current.height() == presentedArea.height();
    }

    private boolean pointerFrameReady() {
        return ui.library.openingLocalSource() ? ui.shell.sceneNavigable() : frameValid();
    }

    /** Geometry commands use the current widget area and live UI pose; navigation keeps its separate frame gate. */
    boolean editFrameReady() {
        return frameValid() && ui.preview.previewFrameReady(0, 0, getArea().width, getArea().height);
    }

    boolean canDropInventorySample(int screenX, int screenY) {
        int[] point = ui.shell.sceneLocalPoint(screenX, screenY);
        if (point == null || !editFrameReady()
            || !ui.preview.inventory
            || !ui.session.editable()
            || ui.preview.pickedTarget() == null) return false;
        try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
            int target = HologramRenderer.pick(point[0], point[1]);
            return target >= 0 && target < ui.session.state().cells.size();
        }
    }

    boolean dropInventorySample(int screenX, int screenY) {
        if (!canDropInventorySample(screenX, screenY)) return false;
        int[] point = ui.shell.sceneLocalPoint(screenX, screenY);
        try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
            ui.preview.pinInventory(HologramRenderer.pick(point[0], point[1]));
        }
        return true;
    }

    @Override
    public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
        presented = false;
        if (!ui.session.workbenchModelVisible()) return;
        ViewportCoordinates bounds = openingBounds();
        if (bounds == null) {
            HologramRenderer.sceneClosed();
            return;
        }
        try (HologramUiCanvas.NativeSceneSpace ignored = space(bounds)) {
            boolean waiting = ui.preview.sourcePreparing();
            if (!ui.session.isTutorial()) ui.preview.movePreviewCamera();
            ui.canvas.tooltip = null;
            ui.preview.drawNativeScene(context.getMouseX(), context.getMouseY());
            if (!waiting && !ui.hatchPlacement.active()) ui.shell.annotations()
                .drawScene(context.getMouseX(), context.getMouseY());
            ui.canvas.incrementRenderGeneration(1, false);
            presentedIdentity = snapshotIdentity();
            presentedArea = bounds;
            presented = !waiting;
            ui.shell.presentationDrawn();
        }
    }

    @Override
    public Result onMousePressed(int button) {
        if (ui.library.openingLocalSource()) {
            if (!ui.shell.sceneNavigable()) return Result.STOP;
            try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
                return ui.preview
                    .consumeViewportNavigationMouse(getContext().getMouseX(), getContext().getMouseY(), button)
                        ? Result.SUCCESS
                        : Result.STOP;
            }
        }
        if (!frameValid()) return Result.STOP;
        if (!ui.shell.sceneNavigable() && !ui.library.browsePreviewActive()) return Result.STOP;
        int x = getContext().getMouseX(), y = getContext().getMouseY();
        try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
            if (ui.preview.consumeViewportNavigationMouse(x, y, button)) return Result.SUCCESS;
        }
        if (!ui.library.browsePreviewActive() && !ui.preview.previewInteractive()) return Result.STOP;
        if (!ui.hatchPlacement.active() && button == 1
            && ui.tools.consumeMouse(getContext().getAbsMouseX(), getContext().getAbsMouseY(), button))
            return Result.SUCCESS;
        try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
            if (!ui.hatchPlacement.active() && button == 0
                && ui.shell.annotations()
                    .consumeSceneMouse(x, y, button))
                return Result.SUCCESS;
            if (button == 0) ui.preview.consumeViewportLeftMouse(x, y, button);
            else if (button == 1) ui.preview.consumeViewportRightMouse(x, y, button);
            else if (button == 2) ui.preview.consumeViewportMiddleMouse(x, y, button);
        }
        return Result.SUCCESS;
    }

    @Override
    public void onMouseDrag(int button, long elapsed) {
        if (!pointerFrameReady()) {
            ui.preview.releasePointerCapture();
            return;
        }
        try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
            ui.preview.mouseClickMove(getContext().getMouseX(), getContext().getMouseY(), button, elapsed);
        }
    }

    @Override
    public boolean onMouseRelease(int button) {
        if (!pointerFrameReady()) {
            ui.preview.releasePointerCapture();
            return true;
        }
        try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
            ui.preview.mouseMovedOrUp(getContext().getMouseX(), getContext().getMouseY(), button);
        }
        return true;
    }

    @Override
    public boolean onMouseScroll(UpOrDown direction, int amount) {
        if (!pointerFrameReady()) return true;
        try (HologramUiCanvas.NativeSceneSpace ignored = space()) {
            ui.preview.scrollNativeScene(direction == UpOrDown.UP ? 1 : -1);
        }
        return true;
    }
}
