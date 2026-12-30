// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/** Blueprint-only permission, focus and execution routing over the shared client bindings. */
final class HologramEditorCommands extends HologramEditorBindings {

    private final HologramUiModules ui;

    HologramEditorCommands(HologramUiModules ui) {
        this(ui, HologramEditorBindings.forEditor(ui == null));
    }

    HologramEditorCommands(HologramUiModules ui, HologramEditorBindings bindings) {
        super(bindings);
        this.ui = ui;
    }

    void load() {
        refreshLabels();
        if (!load(ui.host.minecraft().mcDataDir)) {
            ui.session.notice = projectorOr(
                "native.ui.invalid_editor_shortcut_file_defaults_restored",
                "编辑器快捷键文件无效，已使用默认键位");
        }
    }

    String help(String name) {
        Command command = get(name);
        if (command == null) return "";
        String unavailable = reason(name);
        return command.label + " · "
            + shortcut(name)
            + "\n"
            + command.help
            + (unavailable.isEmpty() ? "" : (projectorOr("native.ui.unavailable", "\n当前不可用：") + " ") + unavailable);
    }

    /** Polled only by this active editor; focused native text fields always keep their keystrokes. */
    boolean held(String name) {
        Command command = get(name);
        if (command == null || command.key == Keyboard.KEY_NONE
            || ui.host.minecraft().currentScreen != ui.host.parent()
            || ui.shell.fieldFocused()
            || ui.shortcuts.captureBinding() >= 0
            || !(cameraNavigation(name) || "air".equals(name) && !ui.library.openingLocalSource()
                ? ui.shell.sceneNavigable()
                : sceneAvailable())
            || ui.tools.modalOpen()
            || ui.tools.pointerCaptured()
            || ui.preview.inventory
            || HologramBackgroundTasks.busy()
            || ui.library.browsePreviewActive()
            || !org.lwjgl.opengl.Display.isActive()) return false;
        return Keyboard.isKeyDown(command.key)
            && command.modifiers == normalizedModifiers(command.key, HologramKeyBindings.modifiers());
    }

    boolean sceneAvailable() {
        return commandContextAvailable() && !ui.shell.fieldFocused();
    }

    /** A deliberate native button press commits/removes field focus before its deferred command runs. */
    boolean commandContextAvailable() {
        return !HologramBackgroundTasks.busy() && !ui.library.browsePreviewActive()
            && ui.shell.sceneActive()
            && !ui.preview.inventory;
    }

    boolean available(String name) {
        return reason(name).isEmpty();
    }

    boolean visible(String name) {
        if (!ui.config.nativeController()) return true;
        return switch (name) {
            case "editCopy", "editCut", "editPaste", "rotateCell", "rotateTextVertical", "moveHandles", "inventory", "structure", "overview" -> false;
            case "hatchPreset" -> ui.config.presetEditingMode() || ui.config.customPresetManagerAvailable();
            default -> true;
        };
    }

    private boolean historyAvailable(boolean forward) {
        return ui.config.nativeController() ? ui.config.canTravelSample(forward)
            : ui.session.state().data.getBoolean(forward ? "editCanRedo" : "editCanUndo");
    }

    private boolean viewContextAvailable() {
        if (ui.session.areaImporting() || ui.session.state().data.getBoolean("snapshotPending")
            || ui.session.state().data.getBoolean("placementValidating")) return false;
        // The old read-only browse header also exposed its ready mesh's layer controls.
        if (!ui.library.browsePreviewActive()) return commandContextAvailable();
        return !HologramBackgroundTasks.busy() && ui.preview.previewInteractive()
            && !ui.preview.inventory
            && !ui.bindings.networkDrawer
            && !ui.library.libraryAdminDrawer
            && !ui.review.materialDialogOpen()
            && !ui.library.saveGuidanceOpen();
    }

    private boolean legacyViewCommand(String name) {
        return "viewCycle".equals(name) || "allLayers".equals(name)
            || "layerDown".equals(name)
            || "layerUp".equals(name)
            || "resetView".equals(name)
            || "worldPreview".equals(name);
    }

    private static boolean cameraNavigation(String name) {
        return switch (name) {
            case "frontView", "rightView", "topView", "resetView", "cameraLeft", "cameraRight", "cameraForward", "cameraBack" -> true;
            default -> false;
        };
    }

    String reason(String name) {
        if (get(name) == null) return projectorOr("native.ui.unknown_editor_command", "未知编辑器命令");
        if (workspaceCommand(name)) return ui.workspaces.switching()
            ? projectorOr("native.ui.switching_workspace_wait_for_the_response", "正在切换工作区，请等待回执")
            : "";
        if (ui.workspaces.emptyProjection() && !(cameraNavigation(name) && ui.library.openingLocalSource()))
            return "shortcuts".equals(name) ? ""
                : projectorOr("native.ui.right_click_a_controller_to_open_projection", "右击控制器开启投影模式");
        if (cameraNavigation(name)) return ui.shell.sceneNavigable() ? ""
            : projectorOr("native.ui.close_the_current_window_or_wait_for", "先关闭当前窗口或等待蓝图显示，再调整视角");
        if ("viewWorkspace".equals(name)) return viewContextAvailable() ? ""
            : projectorOr("native.ui.finish_the_current_window_or_task_before", "先完成当前窗口或任务，再查看视图与工作区");
        if (legacyViewCommand(name)) {
            if (!viewContextAvailable())
                return projectorOr("native.ui.finish_the_current_window_or_task_before_669", "先完成当前窗口或任务，再调整视图");
            int control = get(name).control;
            if (ui.preview.viewControlEnabled(control)) return "";
            if (ui.library.browsePreviewActive()) return control == 11 || control == 12 || control == 13
                ? projectorOr("native.ui.read_only_preview_mesh_is_not_ready", "只读预览网格尚未就绪或已到图层边界")
                : projectorOr("native.ui.read_only_browsing_allows_only_layer_controls", "只读浏览仅开放已就绪网格的图层查看");
            return ui.canvas.disabledReason(control);
        }
        if (ui.library.browsePreviewActive())
            return projectorOr("native.ui.this_action_is_unavailable_in_a_read", "当前为只读蓝图库预览，此操作不开放");
        if (!commandContextAvailable())
            return projectorOr("native.ui.finish_the_current_window_or_task_before_673", "先完成当前窗口或任务，再返回编辑画布");
        if ("hatchPreset".equals(name) && ui.config.customPresetManagerAvailable()) return "";
        if (ui.config.nativeController()) {
            var action = nativeOperation(name);
            if (action != null) return ui.host == null ? ui.session.editingReason()
                : ui.host.parent()
                    .nativeActionSelectionBlocker(action);
            if ("candidates".equals(name) || "restoreCell".equals(name)) return ui.config.targetSelectionReason();
            if ("hatchFacing".equals(name)) return ui.config.hatchFacingReason();
            if ("hatchPreset".equals(name) && !ui.config.presetEditingMode())
                return projectorOr("native.selection.preset_build", "切换到建造以应用整机仓室预设。");
            if ("inventory".equals(name)) return projectorOr("native.selection.edit_tip", "为所选格更换外壳或仓室。");
            if (!visible(name)) return projectorOr("native.selection.blueprint_command", "此快捷键用于蓝图工作区。");
            if ("hatchPreset".equals(name) || "channels".equals(name) || "sources".equals(name))
                return ui.session.configurationEditable() ? "" : ui.session.editingReason();
        }
        HologramState.Cell cell = ui.session.selectedCell();
        boolean editable = ui.session.editable();
        return switch (name) {
            case "frontView", "rightView", "topView", "cameraLeft", "cameraRight", "cameraForward", "cameraBack", "air", "floatingTools", "shortcuts", "library" -> "";
            case "areaSelection", "clearWorkspace" -> editable ? "" : ui.session.editingReason();
            case "networkBindings" -> !editable ? ui.session.editingReason()
                : ui.bindings.networkGroups()
                    .tagCount() > 0 ? ""
                        : projectorOr("native.ui.this_blueprint_has_no_registered_quantum_groups", "当前蓝图没有已登记的量子类群");
            case "aeMarking" -> ui.ae.canOpenAePreview() && !ui.canvas.localPlanBlockedControl(179) ? ""
                : ui.canvas.disabledReason(179);
            case "selectAll" -> ui.session.state().cells.isEmpty()
                ? projectorOr("native.ui.there_are_no_selectable_cells", "当前没有可选择的格")
                : "";
            case "sameType", "sameTypeAdd", "clearSelection" -> cell == null
                ? projectorOr("native.ui.select_a_target_cell_first", "先选择一个目标格")
                : "";
            case "moveHandles" -> ui.preview.canMoveSelection() ? "" : ui.preview.moveHandleReason();
            case "editUndo" -> !editable ? ui.session.editingReason()
                : historyAvailable(false) ? "" : projectorOr("native.ui.no_planning_edit_to_undo", "当前没有可撤销的规划编辑");
            case "editRedo" -> !editable ? ui.session.editingReason()
                : historyAvailable(true) ? "" : projectorOr("native.ui.no_planning_edit_to_redo", "当前没有可重做的规划编辑");
            case "editCopy", "rotateCell" -> !editable ? ui.session.editingReason()
                : cell == null ? projectorOr("native.ui.select_target_cells_first", "先选择目标格") : "";
            case "editCut", "restoreCell" -> !editable ? ui.session.editingReason()
                : cell == null ? projectorOr("native.ui.select_target_cells_first", "先选择目标格")
                    : cell.anchor ? projectorOr("native.ui.the_controller_anchor_is_protected", "控制器锚点受保护") : "";
            case "editPaste" -> !editable ? ui.session.editingReason()
                : cell == null ? projectorOr("native.ui.select_target_cells_first", "先选择目标格")
                    : !ui.session.state().data.getBoolean("editCanPaste")
                        ? projectorOr("native.ui.the_current_clipboard_cannot_be_pasted_here", "当前剪贴板不能粘贴到此目标")
                        : "";
            case "candidates", "inventory" -> !editable ? ui.session.editingReason()
                : ui.preview.canInventoryPin() ? ""
                    : projectorOr("native.ui.select_a_non_anchor_cell_that_accepts", "先选中可指定目标的非锚点格；拆除模式不指定新目标");
            case "hatchFacing" -> !editable ? ui.session.editingReason()
                : cell != null && ui.session.hatchFacings().length > 0 ? ""
                    : projectorOr("native.ui.this_cell_has_no_valid_hatch_facing", "本格没有合法仓室朝向");
            case "hatchPreset" -> !editable ? ui.session.editingReason()
                : ui.session.state().data.getBoolean("virtual")
                    ? projectorOr("native.ui.whole_machine_hatch_quotas_apply_only_to", "整机仓室配额仅适用于真实控制器规划")
                    : ui.session.state().data.getInteger("mode") == 2
                        ? projectorOr("native.ui.demolition_mode_does_not_generate_hatch_presets", "拆除模式不生成仓室预设")
                        : !ui.session.state().data.getBoolean("supported")
                            ? projectorOr("native.ui.this_source_does_not_support_hatch_configuration", "当前来源尚不支持仓室配置")
                            : "";
            case "channels" -> !editable ? ui.session.editingReason()
                : ui.session.state().data.getBoolean("virtual") && ui.session.state().data.getString("activeStructure")
                    .isEmpty() ? projectorOr("native.ui.enter_the_actual_source_structure_first", "先进入实际来源结构") : "";
            case "structure" -> !editable ? ui.session.editingReason()
                : ui.config.selectedStructureId()
                    .isEmpty()
                        ? projectorOr("native.ui.select_a_source_structure_first", "先选中来源结构")
                        : cell != null && cell.sourceMissing
                            ? projectorOr("native.ui.the_structure_source_is_missing", "结构来源缺失")
                            : "";
            case "overview" -> !editable ? ui.session.editingReason()
                : ui.session.state().data.getString("activeStructure")
                    .isEmpty() ? projectorOr("native.ui.already_at_the_area_overview", "当前已是区域总览") : "";
            case "sources" -> editable ? "" : ui.session.editingReason();
            case "modeBuild" -> editable ? "" : ui.session.editingReason();
            case "modeReplace", "modeRemove" -> projectorOr("native.ui.blueprints_build_only", "蓝图使用建造模式。");
            case "process" -> !editable ? ui.session.editingReason()
                : HologramGuidance.authorWorkspace(ui.session.state()) ? ""
                    : projectorOr("native.ui.this_is_not_a_processable_author_blueprint", "当前不是可处理的作者蓝图");
            case "save" -> !editable ? ui.session.editingReason()
                : ui.session.state().cells.isEmpty() ? projectorOr("native.ui.load_blueprint_content_first", "先载入蓝图内容")
                    : "";
            case "text" -> ui.textBoxes.allowed(false) ? ""
                : projectorOr("native.ui.the_current_mode_or_dependencies_do_not", "当前模式或依赖不允许编辑文字附件");
            case "image" -> ui.textBoxes.allowed(true) ? ""
                : projectorOr("native.ui.the_current_mode_or_dependencies_do_not_695", "当前模式或依赖不允许编辑图片附件");
            case "rotateTextVertical" -> !editable ? ui.session.editingReason()
                : ui.textBoxes.selectedDefinition() == null
                    ? projectorOr("native.ui.select_a_text_attachment_first", "先选择文字附件")
                    : "";
            default -> projectorOr("native.ui.this_operation_is_unavailable_in_the_current", "当前状态不支持此操作");
        };
    }

    boolean workspaceCommand(String name) {
        return "projectionWorkspace".equals(name) || "blueprintWorkspace".equals(name) || "cutWorkspace".equals(name);
    }

    private static Operation nativeOperation(String name) {
        return switch (name) {
            case "modeBuild" -> Operation.BUILD;
            case "modeReplace" -> Operation.REPLACE;
            case "modeRemove" -> Operation.DEMOLISH;
            default -> null;
        };
    }

    boolean execute(String name) {
        Command command = get(name);
        if (command == null) return false;
        String reason = reason(name);
        if (!reason.isEmpty()) {
            ui.session.notice = reason;
            return true;
        }
        if (ui.config.nativeController()) {
            var action = nativeOperation(name);
            if (action != null) {
                ui.host.parent()
                    .selectNativeAction(action.uiIndex());
                return true;
            }
        }
        switch (name) {
            case "projectionWorkspace" -> ui.workspaces.activateProjection();
            case "blueprintWorkspace" -> ui.workspaces.activateBlueprint();
            case "cutWorkspace" -> ui.workspaces.activateCut();
            case "library" -> {
                if (ui.workspaces.blueprint()) ui.shell.toggleLibrary();
                else ui.workspaces.activateBlueprint();
            }
            case "save" -> ui.library.saveCurrentBlueprint();
            case "editCut", "editPaste", "rotateTextVertical" -> ui.preview.editAction(name);
            case "selectAll" -> {
                ui.preview.selection()
                    .all(ui.session.state());
                ui.preview.selectionChangedByPlayer();
            }
            case "sameType", "sameTypeAdd" -> {
                ui.preview.selection()
                    .selectRelated(ui.session.state(), "sameTypeAdd".equals(name));
                ui.preview.selectionChangedByPlayer();
            }
            case "frontView" -> ui.preview.fixedCamera(-Math.PI / 4, 0);
            case "rightView" -> ui.preview.fixedCamera(Math.PI / 4, 0);
            case "topView" -> ui.preview.fixedCamera(0, Math.PI / 2);
            case "floatingTools" -> ui.tools.toggleFloating();
            case "viewWorkspace" -> ui.tools.openViewWorkspace();
            case "air", "cameraLeft", "cameraRight", "cameraForward", "cameraBack" -> { /* held gesture */ }
            default -> {
                if (command.control >= 0) ui.router.activate(command.control);
            }
        }
        return true;
    }
}
