// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiCanvas.*;

import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.miaokatzecore.api.ui.CanvasTransform;

/** Internal router workflow; composed by the workstation, never part of the mod extension API. */
final class HologramUiRouter {

    private final HologramProgress.Tracker importProgress = new HologramProgress.Tracker();
    private long wheelEvent = Long.MIN_VALUE;

    private final HologramUiModules ui;

    HologramUiRouter(HologramUiModules ui) {
        this.ui = ui;
    }

    void initGui() {
        ui.shortcuts.activity();
        if (!ui.session.state().data.getBoolean("localStandardController") && !ui.session.localDocument())
            ui.library.prepareInitialization();
        Keyboard.enableRepeatEvents(true);
        long bindings = HologramRuntimeMetrics.start();
        try {
            ui.shortcuts.loadBindings();
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_ROUTER_BINDINGS, bindings);
        }
        ui.canvas.resize();
        long fields = HologramRuntimeMetrics.start();
        try {
            ui.config.initializeFields();
            ui.position.initializeFields();
            ui.library.initializeFields();
            ui.annotations.initializeFields();
            ui.bindings.initializeFields();
            ui.review.initializeReview();
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKBENCH_ROUTER_FIELDS, fields);
        }
    }

    boolean doesGuiPauseGame() {
        return false;
    }

    void onGuiClosed() {
        ui.tutorial.closeWithoutProgress();
        ui.tools.closeTransient();
        if (ui.workspaces.hasProjectionContent()) ui.review.dismissConfirmation();
        ui.canvas.layout()
            .release();
        if (HologramBackgroundTasks.busy() && !ui.diagnostics.captureRenderSmokeAction()) {
            ui.memory.rememberUi();
            HologramBackgroundTasks.rememberUi(ui);
            HologramBackgroundTasks.detach();
            Keyboard.enableRepeatEvents(false);
            return;
        }
        ui.library.cancelLibraryNavigation();
        ui.memory.rememberUi();
        if (ui.ae.aeReview() != null && ui.ae.aeReview().review) ui.ae.activateAeReview(182);
        if (ui.ae.aePreviewTransition()) {
            ui.ae.aePreviewTransition(false);
            Keyboard.enableRepeatEvents(false);
            return;
        }
        if (ui.session.state().data.getBoolean("presetBrowseForPlacement"))
            ui.session.send("dismissPresetBrowse", null, false);
        ui.preview.editQueue()
            .clear();
        ui.preview.queuedDispatchSequence(-1);
        Keyboard.enableRepeatEvents(false);
    }

    void closeRoot() {
        HologramScreen root = ui.host.parent();
        if (root != null && (root.localControllerStandard() || ui.session.localDocument())) {
            ui.host.minecraft()
                .displayGuiScreen(null);
            return;
        }
        if (ui.session.controllerOpening() && root != null && root.closeControllerOpening()) return;
        if (ui.workspaces.hasProjectionContent()) ui.review.dismissConfirmation();
        if (HologramBackgroundTasks.busy() && !ui.diagnostics.captureRenderSmokeAction()) {
            ui.memory.rememberUi();
            HologramBackgroundTasks.rememberUi(ui);
            HologramBackgroundTasks.detach();
            ui.host.minecraft()
                .displayGuiScreen(null);
            return;
        }
        if (!ui.diagnostics.captureRenderSmokeAction()) HologramLibraryClient.INSTANCE.cancelQuickPlacement();
        if (!ui.diagnostics.captureRenderSmokeAction()) HologramLibraryClient.INSTANCE.cancel();
        ui.memory.rememberUi();
        ui.ae.cancelAeReviewNavigation();
        if (!ui.diagnostics.captureRenderSmokeAction())
            HologramClient.dismissRootView(ui.session.state().session, ui.session.sequence() + 1);
        ui.session.send("close", null, false);
        ui.host.minecraft()
            .displayGuiScreen(null);
    }

    void drawImportBusy(int mx, int my) {
        boolean importing = ui.session.areaImporting();
        boolean validating = ui.session.state().data.getBoolean("placementValidating");
        ui.canvas.text(validating ? "正在核对放置位置与材料" : importing ? "正在导入框选区域" : "正在准备蓝图快照", 142, 13, 360, 0xf5e4b9);
        ui.canvas.skin("panel", 30, 62, 620, 220);
        ui.canvas
            .text(validating ? "放置校验 · 完成后显示材料核算" : importing ? "正在导入区域 · 请稍候" : "正在读取蓝图 · 请稍候", 50, 78, 580, 0xffe59b);
        ui.canvas.text("准备完成前，暂不能编辑、保存或放置蓝图。", 50, 123, 580, 0xe5c28d);
        ui.canvas.text(importing ? "取消后保留导入前的蓝图。" : "可以先返回世界，快照准备会继续。", 50, 141, 580, 0xa9d6cf);
        HologramProgress progress = preparationProgress();
        ui.canvas.text(HologramProgressView.phase(progress.phase), 50, 105, 580, 0x8bdddf);
        HologramProgressView.draw(ui.host.font(), progress, 50, 165, 580, 9, false);
        ui.canvas.text(HologramProgressView.detail(progress), 50, 192, 580, 0x8bdddf);
        ui.canvas.text(ui.session.state().data.getString("status"), 50, 204, 580, 0xe5c28d);
        ui.canvas.button(
            193,
            218,
            239,
            244,
            20,
            importing && !HologramBackgroundTasks.busy() ? "取消导入并返回世界 · Esc / E" : "返回世界，后台继续 · Esc / E",
            true,
            mx,
            my);
    }

    HologramProgress preparationProgress() {
        boolean importing = ui.session.areaImporting();
        String stage = ui.session.state().data.getString("areaImportStage");
        if (stage.isEmpty()) stage = "blocks";
        HologramProgress progress = ui.session.progress();
        if (progress == null || progress.complete) progress = importProgress.update(
            ui.session.state().session,
            importing ? "area." + stage : "snapshot.prepare",
            ui.session.state().data.getString("areaImportDetail"),
            ui.session.state().data.getLong("areaImportDone"),
            ui.session.state().data.getLong("areaImportTotal"),
            ui.session.state().data.getString("areaImportUnit"),
            false,
            System.nanoTime());
        return progress;
    }

    void updateScreen() {
        ui.review.tickMaterialDialog();
        ui.library.maybeShowSaveGuidance();
        ui.library.tickStatus();
        ui.config.tickMainField();
        ui.library.tickNameField();
        ui.annotations.tickField();
        ui.nbt.tickField();
        ui.processing.tickField();
        ui.bindings.tickField();
        ui.config.tickChannelFields();
        ui.position.tickFields();
        ui.tutorial.tick();
    }

    private boolean modalVisible() {
        return (!ui.preview.previewInteractive() || ui.library.libraryAdminDrawer() || ui.bindings.networkDrawer())
            && !ui.session.areaImporting();
    }

    private CanvasTransform overlaySpace() {
        return modalVisible() ? ui.canvas.layout()
            .modal() : CanvasTransform.identity();
    }

    void mouseClicked(int x, int y, int button) {
        if (ui.tutorial.blockInput()) return;
        ui.shortcuts.activity();
        int rootX = ui.canvas.localX(x), rootY = ui.canvas.localY(y);
        if (!modalVisible() && !ui.library.libraryDrawer()
            && ui.canvas.layout()
                .press(rootX, rootY, button))
            return;
        try (HologramUiCanvas.PointerSpace ignored = ui.canvas.pointerSpace(overlaySpace())) {
            int mx = ui.canvas.localX(x), my = ui.canvas.localY(y);
            if (HologramBackgroundTasks.busy() && !ui.diagnostics.captureRenderSmokeAction()) {
                if (button == 0) for (Control control : ui.canvas.controls())
                    if (control.enabled && control.contains(mx, my)) activate(control.id);
                return;
            }
            if (ui.library.consumeSwitchReviewMouse(mx, my, button)) return;
            if (ui.processing.consumeAuthoringModalMouse(mx, my, button)) return;
            if (button >= 0 && (ui.canvas.inViewport(mx, my) || ui.canvas.controls()
                .stream()
                .anyMatch(control -> control.enabled && control.contains(mx, my))))
                ui.memory.initialEditHint(ui.memory.savedEditHint(false));
            ui.memory.rememberGuidance();
            // The visible modal owns input, including disabled controls and empty panel space.
            if (HologramUiInputChain.consume(
                () -> ui.identity.consumeIdentityMouse(mx, my, button),
                () -> ui.library.consumeAdminMouse(mx, my, button),
                () -> ui.bindings.consumeBindingsMouse(mx, my, button),
                () -> ui.preview.consumeImportMouse(mx, my, button),
                () -> ui.ae.consumeNavigationMouse(mx, my, button),
                () -> ui.ae.consumeReviewMouse(mx, my, button),
                () -> ui.review.consumeConfirmationMouse(mx, my, button),
                () -> ui.library.consumeDeleteReviewMouse(mx, my, button),
                () -> ui.nbt.consumeEditorMouse(mx, my, button),
                () -> ui.annotations.consumeAnnotationModalMouse(mx, my, button),
                () -> ui.config.consumeRoleDropdownMouse(mx, my, button))) return;
            if (ui.library.libraryDrawer() && !ui.config.resetReview()) ui.library.presetNameField()
                .mouseClicked(mx, my, button);
            if (button == 0 && ui.annotations.annotationInteractive() && ui.annotations.toggleAnnotationAt(mx, my))
                return;
            if (ui.library.consumeBrowserChooserMouse(mx, my, button)) return;
            if (ui.config.drawer() && !ui.review.confirmation()
                && ui.config.optionChannel()
                    .isEmpty()) {
                ui.config.mainField()
                    .mouseClicked(mx, my, button);
                ui.config.channelNameField()
                    .mouseClicked(mx, my, button);
                ui.config.channelValueField()
                    .mouseClicked(mx, my, button);
            }
            if (!ui.config.optionChannel()
                .isEmpty() && !ui.review.confirmation()) ui.config.optionValueField()
                    .mouseClicked(mx, my, button);
            if (ui.position.positionDrawer() && !ui.review.confirmation()) {
                ui.position.positionXField()
                    .mouseClicked(mx, my, button);
                ui.position.positionYField()
                    .mouseClicked(mx, my, button);
                ui.position.positionZField()
                    .mouseClicked(mx, my, button);
            }
            if (ui.preview.consumeViewportNavigationMouse(mx, my, button)) return;
            if (ui.tools.consumeMouse(mx, my, button)) return;
            if (ui.preview.consumeViewportRightMouse(mx, my, button)) return;
            if (ui.preview.consumeViewportLeftMouse(mx, my, button)) return;
            ui.preview.consumeViewportMiddleMouse(mx, my, button);
        }
    }

    void mouseClickMove(int x, int y, int button, long elapsed) {
        if (ui.tutorial.blockInput()) return;
        ui.shortcuts.activity();
        if (ui.tools.consumeDrag(ui.canvas.localX(x), ui.canvas.localY(y), button)) return;
        if (HologramBackgroundTasks.busy()) return;
        if (ui.canvas.layout()
            .drag(ui.canvas.localX(x), ui.canvas.localY(y))) return;
        ui.preview.mouseClickMove(x, y, button, elapsed);
    }

    void mouseMovedOrUp(int x, int y, int button) {
        if (ui.tutorial.blockInput()) return;
        ui.shortcuts.activity();
        if (ui.tools.consumeRelease(ui.canvas.localX(x), ui.canvas.localY(y), button)) return;
        if (ui.canvas.layout()
            .dragging()) {
            ui.canvas.layout()
                .release();
            return;
        }
        if (HologramBackgroundTasks.busy()) return;
        ui.preview.mouseMovedOrUp(x, y, button);
    }

    void handleMouseInput() {
        if (ui.tutorial.blockInput()) return;
        int eventWheel = Mouse.getEventDWheel();
        if (eventWheel == 0) return;
        long event = Mouse.getEventNanoseconds();
        if (wheelEvent == event) return;
        wheelEvent = event;
        try (HologramUiCanvas.PointerSpace ignored = ui.canvas.pointerSpace(overlaySpace())) {
            if (ui.review.materialDialogOpen()) return;
            ui.shortcuts.activity();
            if (HologramBackgroundTasks.busy()) return;

            if (ui.bindings.networkDrawer()) return;
            if (ui.session.areaImporting() || ui.ae.aeReviewNavigation() != null
                || ui.identity.deidentificationDrawer()) return;
            int wheel = Mouse.getEventDWheel();
            if (wheel == 0) return;
            if (ui.processing.consumeProcessingWheel(wheel)) return;
            if (ui.library.discardReview() || ui.library.overwriteReview()
                || ui.processing.processingPresetSaveReview()) return;
            if (ui.ae.consumeReviewWheel(wheel)) return;
            if (ui.nbt.consumeEditorWheel(wheel)) return;
            if (ui.annotations.consumeVersionsWheel(wheel)) return;
            if (ui.annotations.promptDrawer()) return;
            if (ui.config.resetReview()) return;
            int mx = ui.canvas.localX(Mouse.getEventX() * ui.host.screenWidth() / ui.host.minecraft().displayWidth),
                my = ui.canvas.localY(
                    ui.host.screenHeight()
                        - Mouse.getEventY() * ui.host.screenHeight() / ui.host.minecraft().displayHeight
                        - 1);
            if (ui.tools.consumeWheel(mx, my, wheel)) return;
            if (ui.annotations.consumePinnedAnnotationWheel(wheel, mx, my)) return;
            if (ui.config.consumeRoleDropdownWheel(wheel)) return;
            if (ui.library.consumeBrowserWheel(wheel, mx, my)) return;
            if (ui.position.positionDrawer() || ui.config.sourceDrawer()
                || ui.config.presetDrawer()
                || ui.shortcuts.shortcutsDrawer()) return;
            if (ui.preview.consumeCompactCandidatesWheel(wheel, mx, my)) return;
            if (ui.config.consumeHatchWheel(wheel)) return;
            if (ui.review.confirmation()) {
                int reviewRows = HologramPlacementConfirmation.cacheResources(ui.session.state().data)
                    .tagCount() > 0 ? 2 : 3;
                ui.review
                    .materialOffset(
                        Math.max(
                            0,
                            Math.min(
                                Math.max(
                                    0,
                                    (ui.review.resourceReview()
                                        ? ui.session.state().data.getTagList("blueprintResources", 10)
                                            .tagCount()
                                        : ui.session.state().materials.size()) - reviewRows),
                                ui.review.materialOffset() + (wheel > 0 ? -1 : 1))));
            } else if (ui.preview.inventory() && ui.preview.sourceTargets() && mx >= 157) {
                int count = ui.session.state().data.getTagList("materialChoices", 10)
                    .tagCount();
                int maxOffset = Math.max(0, (count - 36 + 8) / 9 * 9);
                ui.preview
                    .sourceOffset(Math.max(0, Math.min(maxOffset, ui.preview.sourceOffset() + (wheel > 0 ? -9 : 9))));
            } else if (!ui.config.optionChannel()
                .isEmpty()) {
                    NBTTagCompound cap = ui.config.capability(ui.config.optionChannel());
                    ui.config.drawerOffset(
                        Math.max(
                            0,
                            Math.min(
                                Math.max(
                                    0,
                                    cap == null ? 0
                                        : cap.getTagList("options", 10)
                                            .tagCount() - 7),
                                ui.config.drawerOffset() + (wheel > 0 ? -1 : 1))));
                } else if (ui.config.drawer()) {
                    ui.config.drawerOffset(
                        Math.max(
                            0,
                            Math.min(
                                Math.max(
                                    0,
                                    ui.config.capabilities()
                                        .tagCount() - 4),
                                ui.config.drawerOffset() + (wheel > 0 ? -1 : 1))));
                } else if (ui.canvas.inViewport(mx, my) && !ui.preview.previewBlockedAt(mx, my)) {
                    if (ui.library.openingLocalSource()) ui.preview.scrollNativeScene(wheel);
                    else ui.preview.zoom(ui.preview.zoom() * (wheel > 0 ? 1.1 : 1 / 1.1));
                }
        }
    }

    /** The host consumes the physical return key before MUI's world-wide Escape fallback. */
    void back() {
        if (ui.tutorial.active()) {
            ui.tutorial.closeWithoutProgress();
            return;
        }
        if (ui.shell.hasModalPanel() && ui.shell.consumeBackLayer()) return;
        if (ui.preview.inventory()) {
            activate(64);
            return;
        }
        keyTyped('\0', Keyboard.KEY_ESCAPE);
    }

    void keyTyped(char c, int key) {
        if (ui.tutorial.blockInput()) return;
        ui.shortcuts.activity();
        if (ui.textBoxes.key(key)) return;
        if (ui.review.consumeMaterialDialogKey(key)) return;
        if (ui.library.consumeSaveGuidanceKey(key)) return;
        if (HologramBackgroundTasks.busy() && !ui.diagnostics.captureRenderSmokeAction()) {
            if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_E) closeRoot();
            return;
        }
        if (ui.processing.consumeProcessingKey(c, key)) return;
        if (ui.library.consumeSwitchReviewKey(c, key)) return;
        ui.memory.initialEditHint(ui.memory.savedEditHint(false));
        ui.memory.rememberGuidance();
        if (ui.identity.consumeIdentityKey(c, key)) return;
        if (ui.library.consumeAdminKey(c, key)) return;
        if (ui.bindings.consumeBindingsKey(c, key)) return;
        if (ui.preview.consumeImportKey(c, key)) return;
        if (ui.ae.consumeNavigationKey(c, key)) return;
        if (ui.ae.consumeReviewKey(c, key)) return;
        if (key == Keyboard.KEY_E && !ui.router.textFieldFocused()) key = Keyboard.KEY_ESCAPE;
        if (ui.library.consumeDeleteReviewKey(c, key)) return;
        if (ui.nbt.consumeEditorKey(c, key)) return;
        if (ui.annotations.consumeAnnotationModalKey(c, key)) return;
        if (ui.shortcuts.consumeBindingKey(c, key)) return;
        if (key == Keyboard.KEY_ESCAPE && ui.hatchPlacement.cancel()) return;
        if (!ui.router.textFieldFocused() && ui.tools.consumeKey(c, key)) return;
        if (key == Keyboard.KEY_ESCAPE) {
            if (!ui.annotations.pinnedAnnotation()
                .isEmpty() && ui.annotations.annotationInteractive()) {
                ui.annotations.pinnedAnnotation("");
                return;
            }
            if (ui.preview.gizmo()
                .axis() >= 0) {
                ui.preview.gizmo()
                    .cancel();
                return;
            }
            if (!ui.preview.editQueue()
                .isEmpty()) {
                ui.preview.cancelQueuedEdits("已取消等待中的编辑");
                return;
            }
            if (ui.host.parent()
                .getScreen()
                .getContext()
                .hasDraggable()) {
                ui.host.parent()
                    .getScreen()
                    .getContext()
                    .dropDraggable(true);
                return;
            }
            if (ui.config.roleDropdown()) {
                ui.config.roleDropdown(false);
                return;
            }
            if (ui.config.resetReview()) {
                ui.config.resetReview(false);
                return;
            }
            if (ui.shortcuts.shortcutsDrawer()) {
                ui.shortcuts.shortcutsDrawer(false);
                return;
            }
            if (ui.shell.consumeBackLayer()) return;
            if (ui.preview.inventoryDragging() || ui.preview.inventorySlot() >= 0 || ui.preview.sourceChoice() >= 0) {
                ui.preview.inventoryDragging(false);
                ui.preview.inventorySlot(ui.preview.sourceChoice(-1));
            } else if (ui.preview.inventory()) ui.preview.inventory(false);
            else if (ui.config.hatchDrawer()) ui.config.hatchDrawer(false);
            else if (ui.config.presetDrawer()) ui.config.presetDrawer(false);
            else if (ui.review.confirmation()) ui.review.dismissConfirmation();
            else if (ui.position.positionDrawer()) ui.position.positionDrawer(false);
            else if (ui.config.sourceDrawer()) ui.config.sourceDrawer(false);
            else if (!ui.config.optionChannel()
                .isEmpty()) ui.config.optionChannel("");
            else if (ui.config.drawer()) ui.config.drawer(false);
            else ui.router.closeRoot();
            return;
        }
        if (ui.config.resetReview()) return;
        if (ui.library.consumeBrowserKey(c, key)) return;
        if (ui.preview.consumeCameraKey(c, key)) return;

        if (key == Keyboard.KEY_T && !ui.router.textFieldFocused()) return;
        if (ui.position.positionDrawer() && !ui.review.confirmation()) {
            if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) ui.router.activate(76);
            else {
                ui.position.positionXField()
                    .textboxKeyTyped(c, key);
                ui.position.positionYField()
                    .textboxKeyTyped(c, key);
                ui.position.positionZField()
                    .textboxKeyTyped(c, key);
            }
        } else if (!ui.config.optionChannel()
            .isEmpty() && !ui.review.confirmation()) {
                if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) ui.router.activate(68);
                else ui.config.optionValueField()
                    .textboxKeyTyped(c, key);
            } else if (ui.config.drawer() && !ui.review.confirmation()) {
                if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) ui.router.activate(
                    (ui.config.channelNameField()
                        .isFocused()
                        || ui.config.channelValueField()
                            .isFocused()) ? 67 : 30);
                else if (ui.config.channelNameField()
                    .isFocused())
                    ui.config.channelNameField()
                        .textboxKeyTyped(c, key);
                else if (ui.config.channelValueField()
                    .isFocused())
                    ui.config.channelValueField()
                        .textboxKeyTyped(c, key);
                else ui.config.mainField()
                    .textboxKeyTyped(c, key);
            }
    }

    void activate(int id) {
        if (id == 64) {
            ui.preview.activateControl(id);
            return;
        }
        if (ui.tutorial.activate(id) || ui.guide.activate(id) || ui.tools.activateControl(id)) return;
        if (id == HologramEditorControlIds.LIBRARY) {
            ui.library.activateControl(id);
            return;
        }
        if (id >= HologramEditorControlIds.SHELL && id < HologramEditorControlIds.LIBRARY + 1000) return;
        if (id == 331 || id == 332) {
            ui.textBoxes.activate(id == 332);
            return;
        }
        if (id == 330) {
            ui.session.send("clearWorkspace", null, true);
            return;
        }
        if (id == 193 && (ui.session.areaImporting() || ui.session.state().data.getBoolean("snapshotPending"))) {
            closeRoot();
            return;
        }
        if (HologramBackgroundTasks.busy() && !ui.diagnostics.captureRenderSmokeAction()) {
            if (id == 990) closeRoot();
            else if (id == 991) HologramBackgroundTasks.cancel();

            else if (HologramBackgroundTasks.awaitingSourceReview()) {
                if (id == 224) ui.library.confirmDiscard(id);
                else if (id == 225) ui.library.cancelSwitchReview(id);
            } else if (HologramBackgroundTasks.awaitingReview() && HologramBackgroundTasks.reviewControl(id))
                ui.ae.activateAeReview(id);
            return;
        }
        if (id == HologramEditorControlIds.BLUEPRINT_ROTATE) {
            ui.shell.rotateBlueprint();
            return;
        }
        if (id == 166 || id == 146) ui.memory.cellEditHint(false);
        if (ui.library.cancelSwitchReview(id)) return;
        if (ui.processing.confirmPresetSave(id)) return;
        if (ui.library.confirmOverwrite(id)) return;
        if (ui.library.confirmDiscard(id)) return;
        if (ui.processing.prepareProcessingSave(id)) return;
        if (ui.library.toggleOverwriteMode(id)) return;
        if (ui.preview.rotateCameraControl(id)) return;
        if (ui.processing.activateProcessing(id)) return;
        if (ui.library.prepareLibraryNavigation(id)) return;
        if (ui.identity.activateDeidentification(id)) return;
        if (ui.bindings.consumeNativeControl(id)) return;
        if (ui.library.activateClientLibrary(id)) return;
        if (ui.nbt.resetNetworksControl(id)) return;
        if (ui.bindings.openBindingsControl(id)) return;
        if (ui.preview.consumeImportControl(id)) return;
        if (ui.ae.consumeNavigationControl(id)) return;
        if (ui.ae.consumeReviewControl(id)) return;
        if (ui.ae.inspectControl(id)) return;
        ui.session.notice("");
        if (ui.ae.openPreviewControl(id)) return;
        if (ui.nbt.selectEntryControl(id)) return;
        if (ui.config.selectRoleControl(id)) return;
        if (ui.shortcuts.captureBindingControl(id)) return;
        if (ui.library.selectServerPresetRow(id)) return;
        if (ui.preview.pinCandidateControl(id)) return;
        if (ui.config.chooseOptionControl(id)) return;
        if (ui.config.openOptionControl(id)) return;
        if (ui.config.selectScopeControl(id)) return;
        if (ui.config.selectModeControl(id)) return;
        if (ui.nbt.activateControl(id)) return;
        if (ui.preview.activateControl(id)) return;
        if (ui.review.activateControl(id)) return;
        if (ui.processing.activateControl(id)) return;
        if (ui.config.activateControl(id)) return;
        if (ui.library.activateControl(id)) return;
        if (ui.annotations.activateControl(id)) return;
        if (ui.shortcuts.activateControl(id)) return;
        if (ui.position.activateControl(id)) return;
    }

    boolean textFieldFocused() {
        if (ui.shell.built()) return ui.shell.fieldFocused();
        return ui.nbt.nbtDrawer() && ui.nbt.nbtValueField() != null
            && ui.nbt.nbtValueField()
                .isFocused()
            || ui.processing.processingFlow() != null && ui.processing.processingPresetField() != null
                && ui.processing.processingPresetField()
                    .isFocused()
            || ui.bindings.networkDrawer() && ui.bindings.networkHintField() != null
                && ui.bindings.networkHintField()
                    .isFocused()
            || ui.library.libraryAdminDrawer() && ui.library.adminFieldFocused()
            || ui.processing.processingPresetSaveReview() && ui.processing.processingPresetField() != null
                && ui.processing.processingPresetField()
                    .isFocused()
            || ui.annotations.promptDrawer() && ui.annotations.promptField()
                .isFocused()
            || ui.library.libraryDrawer() && ui.library.presetNameField()
                .isFocused()
            || ui.config.drawer() && (ui.config.mainField()
                .isFocused()
                || ui.config.channelNameField()
                    .isFocused()
                || ui.config.channelValueField()
                    .isFocused())
            || !ui.config.optionChannel()
                .isEmpty() && ui.config.optionValueField()
                    .isFocused()
            || ui.position.positionDrawer() && (ui.position.positionXField()
                .isFocused()
                || ui.position.positionYField()
                    .isFocused()
                || ui.position.positionZField()
                    .isFocused());
    }
}
