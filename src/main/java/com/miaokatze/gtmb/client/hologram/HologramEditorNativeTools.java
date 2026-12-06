// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.GuiAxis;
import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.Dialog;
import com.cleanroommc.modularui.widgets.ListWidget;
import com.cleanroommc.modularui.widgets.layout.Flow;

/** Permanent native trees and stable local handlers, independent of scene rendering. */
final class HologramEditorNativeTools {

    private static final int BASE = HologramEditorControlIds.TOOLS;
    private static final int FLOAT_PANEL = BASE + 950, CONTEXT_PANEL = BASE + 951, KEYS_PANEL = BASE + 952,
        VIEW_PANEL = BASE + 953;
    private static final String[] RAIL = { "selectAll", "moveHandles", "rotateCell", "text", "image" };
    private static final String[] FLOATING = { "viewWorkspace", "editCut", "editCopy", "editPaste", "restoreCell",
        "rotateCell", "hatchFacing", "candidates", "inventory", "hatchPreset", "channels", "structure", "overview" };
    private static final String[] SELECTED = { "editCopy", "editPaste", "restoreCell", "hatchFacing", "candidates",
        "inventory", "clearSelection" };
    private static final String[] CONTEXT = { "viewWorkspace", "editCut", "editCopy", "editPaste", "restoreCell",
        "rotateCell", "hatchFacing", "rotateTextVertical", "candidates", "inventory", "hatchPreset", "channels",
        "structure", "overview", "editUndo", "editRedo", "selectAll", "sameType", "clearSelection", "resetView",
        "floatingTools" };
    private final HologramUiModules ui;
    private ModularPanel host;
    private IPanelHandler floating, context, shortcuts, viewWorkspace;
    private ModularPanel viewWorkspacePanel;
    private int contextX, contextY;
    private Flow toolRail;
    private boolean railExpanded, railCompact;

    HologramEditorNativeTools(HologramUiModules ui) {
        this.ui = ui;
    }

    private HologramEditorCommands commands() {
        return ui.tools.commands();
    }

    void attach(ModularPanel panel) {
        if (host == panel) return;
        if (host != null) throw new IllegalStateException("Native tools already attached to another graph");
        host = panel;
        floating = IPanelHandler.simple(host, (parent, player) -> buildFloating(), true);
        context = IPanelHandler.simple(host, (parent, player) -> buildContext(), true);
        shortcuts = IPanelHandler.simple(host, (parent, player) -> buildShortcuts(), true);
        viewWorkspace = IPanelHandler.simple(host, (parent, player) -> buildViewWorkspace(), true);
    }

    IWidget buildModeBar() {
        Flow row = Flow.row()
            .name("editor_native_mode_bar")
            .width(132)
            .height(18)
            .childPadding(3);
        row.child(
            local(
                HologramEditorTools.PROJECTION_MODE,
                () -> ui.host.parent()
                    .ordinaryOpening() ? HologramControllerPicker.word("tab")
                        : projectorOr("native_common.tab.projection", "投影"),
                null,
                () -> !ui.workspaces.switching(),
                ui.workspaces::projection,
                () -> ui.host.parent()
                    .ordinaryOpening() ? HologramControllerPicker.word("hint")
                        : projectorOr("native_common.tab.projection_help", "真实控制器投影；与蓝图草稿独立"),
                false).size(42, 18));
        row.child(
            local(
                HologramEditorTools.BLUEPRINT_MODE,
                () -> projectorOr("native_common.tab.blueprint", "蓝图"),
                null,
                () -> !ui.workspaces.switching(),
                ui.workspaces::blueprint,
                () -> projectorOr("native_common.tab.blueprint_help", "独立蓝图草稿；保留投影设置"),
                false).size(42, 18));
        row.child(
            local(
                HologramEditorTools.CUT_MODE,
                () -> projectorOr("native_common.tab.cut", "剪切"),
                null,
                () -> !ui.workspaces.switching(),
                ui.workspaces::isCut,
                () -> projectorOr("native_common.tab.cut_help", "同工作台内查看独立剪切列表"),
                false).size(42, 18));
        return row;
    }

    IWidget buildTopTools() {
        Flow row = HologramEditorNativeTheme.collapsingFlow(GuiAxis.X)
            .coverChildrenWidth()
            .height(16)
            .childPadding(4)
            .setEnabledIf(w -> !ui.workspaces.isCut());
        for (String name : new String[] { "editUndo", "editRedo", "viewWorkspace", "shortcuts" })
            row.child(command(0, name, true).size(HologramEditorNativeTheme.ICON_BUTTON));
        return row;
    }

    Flow buildViewPresets() {
        Flow row = Flow.row()
            .coverChildrenWidth()
            .height(18)
            .childPadding(2);
        String[] labels = { projectorOr("native_common.view.iso", "等距"), projectorOr("native_common.view.front", "前"),
            projectorOr("native_common.view.top", "顶"), projectorOr("native_common.view.side", "侧") };
        String[] names = { "resetView", "frontView", "topView", "rightView" };
        for (int i = 0; i < names.length; i++) {
            final String name = names[i], label = labels[i];
            row.child(
                HologramEditorNativeTheme.button(() -> label, () -> execute(name))
                    .size(28, 18)
                    .tooltipBuilder(t -> t.addLine(commands().help(name)))
                    .tooltipAutoUpdate(true));
        }
        return row;
    }

    IWidget buildToolRail() {
        Flow rail = HologramEditorNativeTheme.collapsingFlow(GuiAxis.Y)
            .name("editor_native_tool_rail")
            .width(railWidth())
            .heightRel(1f)
            .padding(2, 4)
            .childPadding(4)
            .background(HologramEditorNativeTheme.PANEL);
        rail.child(
            HologramEditorNativeTheme
                .toolButton(
                    () -> projectorOr("native_common.structure_list_short", "结构列表"),
                    "structure",
                    ui.shell::toggleStructures,
                    () -> true,
                    () -> false,
                    this::railLabels)
                .widthRel(1f)
                .height(HologramEditorNativeTheme.ICON_BUTTON));
        ListWidget<IWidget, ?> list = new ListWidget<>().name("editor_native_tool_rail_list")
            .sizeRel(1f)
            .expanded();
        for (String name : RAIL) {
            ButtonWidget<?> button = railCommand(name).widthRel(1f)
                .height(HologramEditorNativeTheme.ICON_BUTTON)
                .marginBottom(4);
            com.cleanroommc.modularui.widget.ParentWidget<?> slot = new com.cleanroommc.modularui.widget.ParentWidget<>()
                .widthRel(1f)
                .height(20)
                .child(button);
            if ("text".equals(name) || "image".equals(name) || "moveHandles".equals(name))
                slot.setEnabledIf(w -> ui.workspaces.blueprint());
            list.child(slot);
        }
        rail.child(list);
        rail.child(
            railCommand("resetView").widthRel(1f)
                .height(HologramEditorNativeTheme.ICON_BUTTON));
        rail.child(
            HologramEditorNativeTheme
                .railPresentation(
                    local(
                        HologramEditorTools.TOGGLE_FLOATING,
                        () -> projectorOr("native_common.floating_tools", "浮动工具"),
                        "detach",
                        () -> true,
                        this::floatingOpen,
                        () -> commands().help("floatingTools"),
                        true),
                    this::railLabels)
                .widthRel(1f)
                .height(HologramEditorNativeTheme.ICON_BUTTON));
        ButtonWidget<?> collapse = HologramEditorNativeTheme.button(() -> railLabels() ? "<" : ">", () -> {
            railExpanded = !railExpanded;
            ui.shell.refreshRailLayout();
        })
            .widthRel(1f)
            .height(HologramEditorNativeTheme.ICON_BUTTON);
        collapse.overlay(HologramEditorNativeTheme.light((context, x, y, width, height, theme) -> {
            String icon = railLabels() ? "collapse-left" : "collapse-right";
            int size = HologramEditorNativeTheme.ICON_SIZE;
            HologramEditorIcons.draw(
                icon,
                x + (width - size) / 2,
                y + (height - size) / 2,
                size,
                false,
                true,
                false,
                collapse.isHovering());
        }, this::railAccent, () -> true));
        rail.child(collapse);
        toolRail = rail;
        ui.shell.registerTarget("rail.left", rail);
        ui.shell.registerTarget("rail.left.toggle", collapse);
        return rail;
    }

    private ButtonWidget<?> railCommand(String name) {
        return HologramEditorNativeTheme.railPresentation(command(0, name, true), this::railLabels);
    }

    boolean railLabels() {
        return railExpanded && !railCompact;
    }

    int requestedRailWidth() {
        return railExpanded ? 104 : HologramEditorNativeTheme.TOOL_RAIL_WIDTH;
    }

    int railWidth() {
        return railLabels() ? 104 : HologramEditorNativeTheme.TOOL_RAIL_WIDTH;
    }

    void compactRail(boolean compact) {
        railCompact = compact;
        if (toolRail != null && toolRail.getArea().width != railWidth()) toolRail.width(railWidth())
            .scheduleResize();
    }

    private int railAccent() {
        int accent = 0;
        for (String name : RAIL) {
            HologramEditorCommands.Command command = commands().get(name);
            if (command.control >= 0 && commands().available(name))
                accent = HologramEditorShell.strongerAccent(accent, ui.canvas.controlAccent(command.control));
        }
        return accent;
    }

    IWidget buildSelectedBar() {
        ListWidget<IWidget, ?> row = new ListWidget<>().name("editor_native_selected_actions")
            .scrollDirection(GuiAxis.X)
            .widthRel(1f)
            .height(20)
            .background(HologramEditorNativeTheme.PANEL)
            .padding(2)
            .setEnabledIf(ignored -> ui.session.selectedCell() != null);
        row.setEnabled(ui.session.selectedCell() != null);
        for (String name : SELECTED) row.child(
            command(2, name, true).size(HologramEditorNativeTheme.ICON_BUTTON)
                .marginRight(3));
        return row;
    }

    private ButtonWidget<?> command(int surface, String name, boolean iconOnly) {
        HologramEditorCommands.Command command = commands().get(name);
        int id = BASE + surface * 100 + commands().index(name);
        BooleanSupplier enabled = () -> commands().available(name);
        ButtonWidget<?> button = action(
            id,
            () -> commandLabel(name),
            command.icon,
            enabled,
            () -> "moveHandles".equals(name) && ui.preview.moveHandles(),
            () -> commandHelp(name),
            iconOnly,
            () -> execute(name));
        if (command.control >= 0)
            HologramEditorNativeTheme.guided(button, () -> ui.canvas.controlAccent(command.control), enabled);
        button.onUpdateListener(w -> w.setEnabled(commands().visible(name)), true);
        return button;
    }

    private String commandHelp(String name) {
        String help = commands().help(name);
        return "selectAll".equals(name)
            ? help + "\n" + projectorOr("native_common.selection_help", "画布点选单格；Shift 拖动框选；拖动鼠标调整视角，滚轮缩放。")
            : help;
    }

    private String commandLabel(String name) {
        int control = commands().get(name).control;
        if (control >= 10 && control <= 15) {
            String label = ui.preview.viewControlLabel(control);
            return control == 10 ? projectorOr("native_common.display_prefix", "显示：%s", label) : label;
        }
        if (control == 196) return ui.bindings.selectedNetworkGroup()
            .isEmpty()
                ? projectorOr(
                    "native_common.quantum_prefix",
                    "量子绑定 · %s",
                    ui.bindings.networkGroups()
                        .tagCount())
                : projectorOr("native_common.network_prefix", "网络组 %s", ui.bindings.selectedNetworkGroup());
        return commands().get(name).label;
    }

    private ButtonWidget<?> local(int id, Supplier<String> label, String icon, BooleanSupplier enabled,
        BooleanSupplier selected, Supplier<String> tooltip, boolean iconOnly) {
        ButtonWidget<?> button = action(
            id,
            label,
            icon,
            enabled,
            selected,
            tooltip,
            iconOnly,
            () -> ui.tools.activateControl(id));
        if (id == HologramEditorTools.LIBRARY_BUTTON)
            HologramEditorNativeTheme.guided(button, () -> ui.canvas.controlAccent(149), enabled);
        return button;
    }

    private ButtonWidget<?> action(int id, Supplier<String> label, String icon, BooleanSupplier enabled,
        BooleanSupplier selected, Supplier<String> tooltip, boolean iconOnly, Runnable action) {
        // Capturing a key is local state only and must be ready for the next input event. All
        // actions which can replace UI content run after the current MUI dispatch has returned.
        boolean binding = id >= HologramUiShortcuts.BINDING_FIRST
            && id < HologramUiShortcuts.BINDING_FIRST + commands().size();
        Runnable invoke = binding ? action
            : () -> ui.host.parent()
                .deferAction(action);
        // A rail can reveal the icon button's label. Keep help exclusively in the tooltip, even when
        // the button was originally constructed compact and is expanded later without rebuilding it.
        ButtonWidget<?> button = (iconOnly
            ? HologramEditorNativeTheme.iconButton(icon, label, invoke, enabled, selected)
            : HologramEditorNativeTheme.button(label, icon, invoke, enabled, selected, false))
                .tooltipBuilder(t -> t.addLine(tooltip.get()))
                .tooltipAutoUpdate(true);
        button.name("editor_native_tool_" + id);
        ui.shell.registerControl(id, button, label, enabled);
        return button;
    }

    void execute(String name) {
        ui.host.parent()
            .deferAction(() -> {
                if (contextOpen()) context.closePanel();
                if (viewWorkspaceOpen() && ("shortcuts".equals(name) || "networkBindings".equals(name)
                    || "aeMarking".equals(name)
                    || "areaSelection".equals(name)
                    || "clearWorkspace".equals(name))) viewWorkspace.closePanel();
                commands().execute(name);
            });
    }

    private ModularPanel buildFloating() {
        ToolDialog panel = new ToolDialog("gtmb_editor_floating_tools", false);
        panel.setDraggable(true)
            .setDisablePanelsBelow(false)
            .setCloseOnOutOfBoundsClick(false);
        int width = Math.min(
            184,
            Math.max(
                120,
                host.getScreen()
                    .getScreenArea().width - 16));
        int height = Math.min(
            240,
            Math.max(
                120,
                host.getScreen()
                    .getScreenArea().height - 20));
        panel.size(width, height)
            .pos(
                Math.max(
                    0,
                    Math.min(
                        72,
                        host.getScreen()
                            .getScreenArea().width - width)),
                Math.max(
                    0,
                    Math.min(
                        80,
                        host.getScreen()
                            .getScreenArea().height - height)))
            .background(HologramEditorNativeTheme.PANEL);
        Flow body = Flow.column()
            .sizeRel(1f)
            .padding(7)
            .childPadding(5);
        body.child(
            HologramEditorNativeTheme.label(() -> projectorOr("native_common.float_title", "编辑工具 · 拖动空白处移动"))
                .widthRel(1f)
                .height(18));
        ListWidget<IWidget, ?> rows = new ListWidget<>().name("editor_native_floating_actions")
            .sizeRel(1f)
            .expanded();
        for (String name : FLOATING) rows.child(
            command(1, name, false).widthRel(1f)
                .height(18));
        body.child(rows);
        body.child(
            local(
                HologramEditorTools.COLLAPSE_FLOATING,
                () -> projectorOr("native_common.collapse_tools", "收起工具"),
                "collapse-down",
                () -> true,
                () -> false,
                () -> commands().help("floatingTools"),
                false).widthRel(1f)
                    .height(18));
        panel.child(body);
        ui.shell.registerControl(
            FLOAT_PANEL,
            panel,
            () -> projectorOr("native_common.floating_tools", "浮动工具"),
            this::floatingOpen);
        return panel;
    }

    private ModularPanel buildContext() {
        ToolDialog panel = new ToolDialog("gtmb_editor_context_tools", true);
        panel.setDisablePanelsBelow(true)
            .setCloseOnOutOfBoundsClick(true)
            .setDraggable(false);
        int width = Math.min(
            248,
            Math.max(
                180,
                host.getScreen()
                    .getScreenArea().width - 16));
        int height = Math.min(
            276,
            Math.max(
                120,
                host.getScreen()
                    .getScreenArea().height - 20));
        panel.size(width, height)
            .pos(
                Math.max(
                    0,
                    Math.min(
                        contextX,
                        host.getScreen()
                            .getScreenArea().width - width)),
                Math.max(
                    0,
                    Math.min(
                        contextY,
                        host.getScreen()
                            .getScreenArea().height - height)))
            .background(HologramEditorNativeTheme.PANEL);
        Flow body = Flow.column()
            .sizeRel(1f)
            .padding(7)
            .childPadding(4);
        body.child(
            HologramEditorNativeTheme.label(() -> projectorOr("native_common.current_selection", "当前选择"))
                .widthRel(1f)
                .height(16));
        ListWidget<IWidget, ?> entries = new ListWidget<>().name("editor_native_context_actions")
            .sizeRel(1f)
            .expanded();
        for (String name : CONTEXT) {
            Flow item = Flow.row()
                .widthRel(1f)
                .height(20)
                .setEnabledIf(ignored -> commands().available(name));
            item.setEnabled(commands().available(name));
            item.child(
                command(3, name, false).widthRel(1f)
                    .height(20));
            entries.child(item);
        }
        body.child(entries);
        body.child(
            local(
                HologramEditorTools.MENU_CLOSE,
                () -> projectorOr("native_common.return_edit", "返回编辑"),
                "close",
                () -> true,
                () -> false,
                () -> projectorOr("native_common.close_menu_help", "关闭此菜单，保留选择 · Esc / E"),
                false).widthRel(1f)
                    .height(18));
        panel.child(body);
        ui.shell.registerControl(
            CONTEXT_PANEL,
            panel,
            () -> projectorOr("native_common.context_tools", "右键工具"),
            this::contextOpen);
        return panel;
    }

    private ModularPanel buildShortcuts() {
        ToolDialog panel = new ToolDialog("gtmb_editor_shortcut_settings", true);
        panel.setDisablePanelsBelow(true)
            .setCloseOnOutOfBoundsClick(false)
            .setDraggable(true);
        panel.size(
            Math.min(
                462,
                Math.max(
                    250,
                    host.getScreen()
                        .getScreenArea().width - 20)),
            Math.min(
                300,
                Math.max(
                    180,
                    host.getScreen()
                        .getScreenArea().height - 20)))
            .center()
            .background(HologramEditorNativeTheme.PANEL);
        Flow body = Flow.column()
            .sizeRel(1f)
            .padding(8)
            .childPadding(5);
        body.child(
            HologramEditorNativeTheme.label(() -> projectorOr("native_common.shortcut_title", "编辑器快捷键 · 点击条目后按新组合"))
                .widthRel(1f)
                .height(18));
        ListWidget<IWidget, ?> rows = new ListWidget<>().name("editor_native_shortcut_list")
            .sizeRel(1f)
            .expanded();
        for (int i = 0; i < commands().size(); i++) {
            final int index = i;
            HologramEditorCommands.Command command = commands().get(i);
            int id = HologramUiShortcuts.BINDING_FIRST + i;
            rows.child(
                action(
                    id,
                    () -> command.label + "："
                        + (ui.shortcuts.captureBinding() == index
                            ? projectorOr("native_common.shortcut_capture", "请按键（Esc取消）")
                            : commands().shortcut(command.name)),
                    command.icon,
                    () -> true,
                    () -> ui.shortcuts.captureBinding() == index,
                    () -> ui.shortcuts.bindingTooltip(id),
                    false,
                    () -> ui.shortcuts.captureBindingControl(id)).widthRel(1f)
                        .height(18));
        }
        body.child(rows);
        body.child(
            HologramEditorNativeTheme
                .label(() -> projectorOr("native_common.shortcut_priority", "字段焦点优先 · E/Esc逐级返回 · 撤销不回滚世界"))
                .widthRel(1f)
                .height(16));
        Flow footer = Flow.row()
            .widthRel(1f)
            .height(20)
            .childPadding(5);
        footer.child(
            action(
                BASE + 960,
                () -> projectorOr("native_common.restore_defaults", "恢复默认"),
                "reset-view",
                () -> true,
                () -> false,
                () -> projectorOr("native_common.shortcut_restore_help", "恢复全部编辑器命令的默认键位。"),
                false,
                () -> ui.shortcuts.activateControl(115)).width(105)
                    .height(20));
        footer.child(
            action(
                BASE + 961,
                () -> projectorOr("native_common.return_edit", "返回编辑"),
                "close",
                () -> true,
                () -> false,
                () -> projectorOr("native_common.shortcut_close_help", "关闭键位编辑窗口。"),
                false,
                this::closeShortcuts).width(105)
                    .height(20));
        body.child(footer);
        panel.child(body);
        panel.onCloseAction(() -> {
            ui.shortcuts.shortcutsDrawer(false);
            ui.shortcuts.cancelBindingCapture();
        });
        ui.shell.registerControl(
            KEYS_PANEL,
            panel,
            () -> projectorOr("native_common.shortcuts", "快捷键"),
            this::shortcutsOpen);
        return panel;
    }

    private ModularPanel buildViewWorkspace() {
        ToolDialog panel = new ToolDialog("gtmb_editor_view_workspace", true);
        panel.setDisablePanelsBelow(true)
            .setCloseOnOutOfBoundsClick(false)
            .setDraggable(true);
        int availableHeight = ui.host.screenHeight()
            - (ui.session.isTutorial() ? HologramEditorTutorialOverlay.RESERVED_HEIGHT : 0);
        int height = Math.min(306, Math.max(ui.session.isTutorial() ? 80 : 170, availableHeight - 20));
        panel.size(
            Math.min(
                324,
                Math.max(
                    220,
                    host.getScreen()
                        .getScreenArea().width - 20)),
            height)
            .center()
            .background(HologramEditorNativeTheme.PANEL);
        if (ui.session.isTutorial()) panel.top(Math.max(6, (availableHeight - height) / 2));
        Flow body = Flow.column()
            .sizeRel(1f)
            .padding(8)
            .childPadding(5);
        body.child(
            HologramEditorNativeTheme.label(() -> projectorOr("native_common.view_workspace", "视图与工作区"))
                .widthRel(1f)
                .height(18));
        ListWidget<IWidget, ?> rows = new ListWidget<>().name("editor_native_view_workspace_list")
            .sizeRel(1f)
            .expanded();
        rows.child(
            HologramEditorNativeTheme.label(() -> projectorOr("native_common.display_slice", "显示与切片"))
                .widthRel(1f)
                .height(19));
        for (String name : new String[] { "viewCycle", "allLayers", "layerDown", "layerUp", "resetView", "frontView",
            "rightView", "topView", "worldPreview" })
            if (!"viewCycle".equals(name) || !ui.preview.controllerTargetOnly()) rows.child(
                command(4, name, false).widthRel(1f)
                    .height(18));
        rows.child(
            HologramEditorNativeTheme.label(() -> projectorOr("native_common.workspace_actions", "现有工作区操作"))
                .widthRel(1f)
                .height(18));
        rows.child(
            command(4, "areaSelection", false).widthRel(1f)
                .height(18));
        rows.child(
            command(4, "clearWorkspace", false).widthRel(1f)
                .height(18));
        Flow networks = Flow.row()
            .widthRel(1f)
            .height(18)
            .setEnabledIf(
                ignored -> ui.bindings.networkGroups()
                    .tagCount() > 0);
        networks.setEnabled(
            ui.bindings.networkGroups()
                .tagCount() > 0);
        networks.child(
            command(4, "networkBindings", false).widthRel(1f)
                .height(18));
        rows.child(networks);
        IWidget noNetworks = HologramEditorNativeTheme
            .label(() -> projectorOr("native_common.no_quantum_groups", "当前蓝图没有已登记的量子类群"))
            .widthRel(1f)
            .height(18)
            .setEnabledIf(
                ignored -> ui.bindings.networkGroups()
                    .tagCount() == 0);
        ui.shell.registerTarget("tools.network.unavailable", noNetworks);
        rows.child(noNetworks);
        rows.child(
            command(4, "aeMarking", false).widthRel(1f)
                .height(18));
        rows.child(
            command(4, "shortcuts", false).widthRel(1f)
                .height(18));
        body.child(rows);
        IWidget closeView = action(
            BASE + 962,
            () -> projectorOr("native_common.return_edit", "返回编辑"),
            "close",
            () -> true,
            () -> false,
            () -> projectorOr("native_common.close_keep_selection", "关闭窗口，保持当前选择。"),
            false,
            this::closeViewWorkspace).widthRel(1f)
                .height(18);
        ui.shell.registerTarget("modal.close", closeView);
        body.child(closeView);
        panel.child(body);
        ui.shell.registerControl(
            VIEW_PANEL,
            panel,
            () -> projectorOr("native_common.view_workspace", "视图与工作区"),
            this::viewWorkspaceOpen);
        viewWorkspacePanel = panel;
        return panel;
    }

    private final class ToolDialog extends Dialog<Void> {

        private final boolean modal;

        ToolDialog(String name, boolean modal) {
            super(ui.panelName(name));
            this.modal = modal;
        }

        @Override
        public boolean onKeyPressed(char character, int key) {
            if (shortcutsOpen() && ui.shortcuts.consumeBindingKey(character, key)) return true;
            if (super.onKeyPressed(character, key)) return true;
            if ((key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_E) && !ui.shell.fieldFocused()) {
                ui.host.parent()
                    .deferAction(this::closeIfOpen);
                return true;
            }
            return modal;
        }
    }

    void toggleFloating() {
        if (floatingOpen()) closeFloating();
        else open(floating, false);
    }

    void contextAtPointer() {
        if (host == null || !commands().commandContextAvailable()) return;
        contextX = host.getContext()
            .getAbsMouseX();
        contextY = host.getContext()
            .getAbsMouseY();
        open(context, true);
    }

    void openShortcuts() {
        ui.shortcuts.shortcutsDrawer(true);
        open(shortcuts, true);
    }

    void openViewWorkspace() {
        open(viewWorkspace, true);
    }

    private void open(IPanelHandler handler, boolean refresh) {
        if (handler == null) {
            ui.session.notice(projectorOr("native_common.not_attached", "原生工具尚未挂接编辑器面板"));
            return;
        }
        ui.host.parent()
            .deferAction(() -> {
                if (handler.isPanelOpen()) return;
                if (refresh) handler.deleteCachedPanel();
                handler.openPanel();
            });
    }

    void closeFloating() {
        close(floating);
    }

    void closeContext() {
        close(context);
    }

    void closeShortcuts() {
        close(shortcuts);
    }

    void closeViewWorkspace() {
        close(viewWorkspace);
    }

    private void close(IPanelHandler handler) {
        if (handler != null && handler.isPanelOpen()) ui.host.parent()
            .deferAction(handler::closePanel);
    }

    private boolean floatingOpen() {
        return floating != null && floating.isPanelOpen();
    }

    private boolean contextOpen() {
        return context != null && context.isPanelOpen();
    }

    private boolean shortcutsOpen() {
        return shortcuts != null && shortcuts.isPanelOpen();
    }

    boolean viewWorkspaceOpen() {
        return viewWorkspace != null && viewWorkspace.isPanelOpen();
    }

    boolean consumeFloatingBack() {
        if (!floatingOpen()) return false;
        closeFloating();
        return true;
    }

    /** Checkpoint restoration already runs outside native input dispatch. */
    boolean restoreViewWorkspace(boolean open) {
        if (viewWorkspace == null) return !open;
        if (open && !viewWorkspace.isPanelOpen()) viewWorkspace.openPanel();
        else if (!open && viewWorkspace.isPanelOpen()) viewWorkspace.closePanel();
        return open ? viewWorkspace.isPanelOpen() && viewWorkspacePanel != null && !viewWorkspacePanel.isClosing()
            : !viewWorkspace.isPanelOpen();
    }

    boolean modalOpen() {
        return contextOpen() || shortcutsOpen() || viewWorkspaceOpen();
    }

    boolean pointerCaptured() {
        return host != null && host.getContext()
            .hasDraggable();
    }

    boolean consumeDialogKey(char character, int key) {
        if (!modalOpen()) return false;
        if (shortcutsOpen() && ui.shortcuts.consumeBindingKey(character, key)) return true;
        if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_E) {
            if (contextOpen()) closeContext();
            else if (viewWorkspaceOpen()) closeViewWorkspace();
            else closeShortcuts();
        }
        return true;
    }

    boolean blocksGuiPoint(int guiX, int guiY) {
        if (modalOpen() || pointerCaptured()) return true;
        if (!floatingOpen()) return false;
        int[] bounds = ui.shell.controlBounds(FLOAT_PANEL);
        return bounds != null && guiX >= bounds[0]
            && guiY >= bounds[1]
            && guiX < bounds[0] + bounds[2]
            && guiY < bounds[1] + bounds[3];
    }
}
