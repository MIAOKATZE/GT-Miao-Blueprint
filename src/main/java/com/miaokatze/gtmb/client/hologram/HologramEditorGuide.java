// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widgets.Dialog;
import com.cleanroommc.modularui.widgets.ListWidget;
import com.cleanroommc.modularui.widgets.layout.Flow;

/** Persistent native guidance. It owns no editor value or production command handler. */
final class HologramEditorGuide {

    private static final int BASE = HologramEditorControlIds.GUIDE;
    private final HologramUiModules ui;
    private Flow bar, chip;
    private ModularPanel host;
    private IPanelHandler reference;

    HologramEditorGuide(HologramUiModules ui) {
        this.ui = ui;
    }

    private HologramEditorPreferences preferences() {
        return HologramEditorPreferences.get(ui.host.minecraft().mcDataDir);
    }

    IWidget buildBar() {
        if (bar != null) return bar;
        bar = Flow.row()
            .name("guide.bar")
            .widthRel(1f)
            .height(26)
            .padding(6, 0)
            .childPadding(6)
            .background(HologramEditorNativeTheme.PAPER)
            .disableThemeBackground(true);
        if (ui.session.isTutorial()) {
            // Keep the normal workspace geometry while the lesson owns all guidance.
            bar.background(IDrawable.NONE);
            refreshCollapsed();
            return bar;
        }
        bar.child(
            Flow.col()
                .name("guide.message")
                .expanded()
                .coverChildrenHeight()
                .childPadding(1)
                .child(
                    HologramEditorNativeTheme.label(this::instruction)
                        .widthRel(1f)
                        .height(11)
                        .name("guide.instruction"))
                .child(
                    HologramEditorNativeTheme.label(this::keys, HologramEditorNativeTheme.MUTED)
                        .widthRel(1f)
                        .height(10)
                        .name("guide.keys")));
        bar.child(
            HologramEditorNativeTheme
                .iconButton(
                    "collapse-up",
                    () -> projectorOr("native_common.guide.collapse", "收纳智能指引"),
                    this::toggleCollapsed,
                    () -> true,
                    () -> false)
                .size(HologramEditorNativeTheme.ICON_BUTTON)
                .name("guide.collapse"));
        bar.child(
            HologramEditorNativeTheme
                .iconButton(
                    "help-circle",
                    () -> projectorOr("native_common.guide.help", "完整说明与独立教程"),
                    this::toggleReference,
                    () -> true,
                    () -> false)
                .size(HologramEditorNativeTheme.ICON_BUTTON)
                .name("guide.help"));
        refreshCollapsed();
        return bar;
    }

    void attach(ModularPanel panel) {
        if (ui.session.isTutorial() || host != null) return;
        host = panel;
        reference = IPanelHandler.simple(panel, (ignored, player) -> buildReference(), true);
        refreshCollapsed();
    }

    IWidget buildChip() {
        if (chip != null) return chip;
        chip = Flow.row()
            .coverChildren()
            .height(20)
            .childPadding(3)
            .name("guide.collapsed")
            .background(IDrawable.NONE)
            .disableThemeBackground(true);
        if (ui.session.isTutorial()) {
            chip.setEnabled(false);
            return chip;
        }
        chip.child(
            HologramEditorNativeTheme
                .button(() -> projectorOr("native_common.guide.title", "指引"), "collapse-down", this::toggleCollapsed)
                .size(56, 20)
                .name("guide.expand"));
        chip.child(
            HologramEditorNativeTheme
                .iconButton(
                    "help-circle",
                    () -> projectorOr("native_common.guide.full_help", "完整说明"),
                    this::toggleReference,
                    () -> true,
                    () -> false)
                .size(HologramEditorNativeTheme.ICON_BUTTON)
                .name("guide.collapsed.help"));
        refreshCollapsed();
        return chip;
    }

    /** Compatibility with the retired canvas route; the native shell owns all guide widgets. */
    void draw(int mouseX, int mouseY) {}

    private void toggleCollapsed() {
        preferences().collapsed(!preferences().collapsed());
        refreshCollapsed();
    }

    private void refreshCollapsed() {
        boolean collapsed = preferences().collapsed();
        if (bar != null) {
            bar.height(collapsed ? 0 : 26);
            bar.setEnabled(!collapsed);
            bar.scheduleResize();
        }
        if (chip != null) chip.setEnabled(collapsed && !ui.session.isTutorial());
    }

    private void toggleReference() {
        if (reference == null) return;
        ui.host.parent()
            .deferAction(() -> {
                if (reference.isPanelOpen()) reference.closePanel();
                else reference.openPanel();
            });
    }

    void openLessons() {
        if (reference == null) return;
        ui.host.parent()
            .deferAction(() -> { if (!reference.isPanelOpen()) reference.openPanel(); });
    }

    private ModularPanel buildReference() {
        ModularPanel panel = new Dialog<Void>(ui.panelName("gtmb_editor_reference")).setDisablePanelsBelow(true)
            .setCloseOnOutOfBoundsClick(false)
            .size(Math.min(520, ui.host.screenWidth() - 16), Math.min(330, ui.host.screenHeight() - 16))
            .background(HologramEditorNativeTheme.PANEL);
        Flow column = Flow.col()
            .sizeRel(1f)
            .padding(9)
            .childPadding(7)
            .name("guide.reference.content");
        column.child(
            HologramEditorNativeTheme
                .label(
                    () -> projectorOr("native_common.guide.reference_title", "现场教程与操作说明"),
                    HologramEditorNativeTheme.TITLE)
                .widthRel(1f)
                .height(17));
        ListWidget<IWidget, ?> details = new ListWidget<>().sizeRel(1f)
            .expanded()
            .name("guide.reference.details")
            .background(IDrawable.NONE)
            .disableThemeBackground(true);
        String[] commands = { "sameType", "moveHandles", "channels", "candidates", "hatchPreset", "library" };
        String[] explanations = { projectorOr("native_common.guide.select_help", "点一格选择，Ctrl 增减；点结构轮廓整选。"),
            projectorOr("native_common.guide.move_help", "轴线改单轴，平面同时改两轴；Ctrl 起拖复制。"),
            projectorOr("native_common.guide.channel_help", "打开结构信道。唯一匹配的材质格可直达选项。"),
            projectorOr("native_common.guide.candidate_help", "更换目标时也能查看信道，仓室只可选用兼容设备。"),
            projectorOr("native_common.guide.preset_help", "在仓室预设中按住兼容外壳，沿亮线拖动选朝向。"),
            projectorOr("native_common.guide.library_help", "点库行更新中央草稿，未保存时沿用原提示；世界 ghost 先定位并锁定。") };
        for (int i = 0; i < commands.length; i++) {
            final int index = i;
            details.child(
                HologramEditorNativeTheme.label(() -> key(commands[index]) + " · " + explanations[index])
                    .widthRel(1f)
                    .height(26)
                    .name("guide.reference." + commands[i]));
        }
        details.child(
            HologramEditorNativeTheme
                .label(() -> projectorOr("native_common.guide.review_help", "材料核验只有一次最终确认；Esc 按面板层级返回。"))
                .widthRel(1f)
                .height(26));
        String[] topics = { "iso", "structure", "blueprint", "text", "picture", "projection", "cut", "box-fps",
            "box-iso", "cut-fps", "cut-iso" };
        String[] labels = { projectorOr("native_common.lesson.iso", "ISO 入门"),
            projectorOr("native_common.lesson.structure", "信道与仓室"),
            projectorOr("native_common.lesson.blueprint", "蓝图教程"), projectorOr("native_common.lesson.text", "文字附加教程"),
            projectorOr("native_common.lesson.picture", "图片附加教程"),
            projectorOr("native_common.lesson.projection", "投影教程"), projectorOr("native_common.lesson.cut", "剪切教程"),
            projectorOr("native_common.lesson.box_fps", "普通框选"), projectorOr("native_common.lesson.box_iso", "等距框选"),
            projectorOr("native_common.lesson.cut_fps", "普通剪切"), projectorOr("native_common.lesson.cut_iso", "等距剪切") };
        for (int row = 0; row < (topics.length + 2) / 3; row++) {
            Flow entries = Flow.row()
                .widthRel(1f)
                .height(20)
                .childPadding(5);
            for (int col = 0; col < 3; col++) {
                final int index = row * 3 + col;
                if (index >= topics.length) break;
                entries.child(
                    HologramEditorNativeTheme.button(
                        () -> labels[index],
                        () -> ui.host.parent()
                            .deferAction(() -> {
                                reference.closePanel();
                                ui.tutorial.start(topics[index], true);
                            }))
                        .widthRel(1f)
                        .expanded()
                        .height(20)
                        .name("guide.lesson." + topics[index]));
            }
            column.child(entries);
        }
        column.child(details);
        column.child(
            Flow.row()
                .widthRel(1f)
                .height(20)
                .mainAxisAlignment(Alignment.MainAxis.END)
                .child(
                    HologramEditorNativeTheme
                        .button(() -> projectorOr("native_common.guide.close", "关闭说明"), this::toggleReference)
                        .size(78, 20)));
        return panel.child(column);
    }

    String instruction() {
        if (ui.session.progress() != null) return projectorOr("native_common.guide.task", "任务正在进行；完成后继续编辑。");
        if (!ui.session.workbenchModelVisible()) return "";
        if (!ui.session.editable()) return projectorOr("native_common.guide.wait", "等待当前操作完成，后台业务继续。");
        if (ui.review.confirmation) return projectorOr("native_common.guide.review", "核对精确材料与缺口，再作最终确认。");
        if (ui.processing.processingFlow() != null)
            return projectorOr("native_common.guide.processing", "选择自用或分享倾向，再逐步核对处理策略。");
        if (ui.config.presetDrawer) return projectorOr("native_common.guide.preset", "按预设生成目标，再核对完整规划。");
        if (ui.config.hatchDrawer()) return projectorOr("native_common.guide.hatch", "从本格合法候选选择具体设备。");
        if (ui.config.drawer) return projectorOr("native_common.guide.channels", "编辑当前来源结构的声明参数，再应用。");
        if (ui.preview.inventory) return projectorOr("native_common.guide.inventory", "选择真实背包或已启用来源中的具体物品。");
        if (ui.shell.built() ? ui.shell.libraryPageSelected() && ui.shell.dockExpanded() : ui.library.libraryDrawer)
            return projectorOr("native_common.guide.library", "单击库行更新中央草稿；放置与保存使用库内入口。");
        if (ui.preview.selected >= 0)
            return ui.preview.moveHandles && ui.preview.canMoveSelection() && ui.preview.previewInteractive()
                ? projectorOr("native_common.guide.move", "拖轴改单轴，拖平面同时改两轴。")
                : projectorOr("native_common.guide.selected", "查看所选格目标、设备候选与仓室设置。");
        return ui.session.state().data.getBoolean("virtual")
            ? projectorOr("native_common.guide.blueprint", "点击对象选择，从蓝图库载入或开始空白稿。")
            : projectorOr("native_common.guide.controller", "控制器锚定结构，先调目标再核对材料。");
    }

    String keys() {
        if (!ui.session.workbenchModelVisible()) return "";
        if (ui.review.confirmation) return projectorOr("native_common.guide.review_keys", "Esc 返回编辑 · 确认沿用材料窗口按钮");
        if (ui.config.drawer || ui.config.hatchDrawer() || ui.config.presetDrawer)
            return projectorOr("native_common.guide.dialog_keys", "Esc 关窗 · ? 完整说明");
        return projectorOr(
            "native_common.guide.selection_keys",
            "Ctrl 增减 · %s",
            projectorOr("native_common.guide.same_type", "%s 同类", key("sameType")))
            + (ui.preview.canMoveSelection()
                ? " · " + projectorOr("native_common.guide.handles", "%s 手柄", key("moveHandles"))
                : "");
    }

    private String key(String command) {
        return ui.tools.commands()
            .shortcut(command);
    }

    boolean activate(int id) {
        if (id == BASE) {
            toggleCollapsed();
            return true;
        }
        if (id == BASE + 1) {
            toggleReference();
            return true;
        }
        if (id >= BASE + 2 && id <= BASE + 12) {
            if (reference != null && reference.isPanelOpen()) reference.closePanel();
            ui.tutorial.start(
                new String[] { "projection", "blueprint", "cut", "structure", "box-fps", "box-iso", "cut-fps",
                    "cut-iso", "text", "picture", "iso" }[id - BASE - 2],
                true);
            return true;
        }
        return false;
    }
}
