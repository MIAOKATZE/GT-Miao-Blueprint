// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widget.sizer.Unit;
import com.cleanroommc.modularui.widgets.Dialog;
import com.cleanroommc.modularui.widgets.layout.Flow;
import com.github.bsideup.jabel.Desugar;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.core.UiBehaviors.ResponsivePane;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoControls.MiaoDropdown;
import com.miaokatze.miaoui.widget.MiaoNavigation.MiaoScrollList;
import com.miaokatze.miaoui.widget.MiaoNavigation.MiaoTextField;

import codegt.mui2.v7.modules.CompactStudioFrame;
import codegt.mui2.v7.modules.StatusFooterDock;

/** The player's preset list and its detached selection editor. */
final class HologramCustomHatchPresetView {

    private static final int FRAME_PADDING = 9;
    private static final int ROW_HEIGHT = 22;
    private static final int STATUS_HEIGHT = 18;
    private static final int GAP = 5;

    @Desugar
    record Model(int id, String nativeName, String name, String tier) {

        String label() {
            return tier.isEmpty() ? name : "[" + tier + "] " + name;
        }
    }

    @Desugar
    record Kind(String id, String name, List<Model> models) {}

    @Desugar
    record Entry(Map<String, Model> models, boolean exact) {}

    interface Backend {

        List<String> names();

        Entry get(String name);

        void save(String previous, String name, Map<String, Model> models) throws IOException;

        void rename(String previous, String name) throws IOException;

        void delete(String name) throws IOException;

        boolean canApply(String name);

        void apply(String name);

        void customApply(String name);

        boolean canImport();

        int importLegacy() throws IOException;
    }

    private enum Page {
        LIST,
        EDIT,
        ADD,
        RENAME
    }

    private final Backend backend;
    private final List<Kind> common, all;
    private final Consumer<Runnable> defer;
    private final Runnable basic;
    private final BooleanSupplier canClearOptionalHatches;
    private final Runnable clearOptionalHatches;
    private final IntSupplier height;
    private final Dialog<?> panel;
    private final Map<String, Model> draft = new LinkedHashMap<>();
    private String selected = "", editing = "", status = "", presetQuery = "", kindQuery = "";
    private StringValue draftName = new StringValue("");
    private Page page = Page.LIST;
    private Kind kind;
    private Model adding;
    private boolean expanded;
    private Flow details;
    private MiaoDropdown dropdown;
    private int matches;

    HologramCustomHatchPresetView(String id, IntSupplier width, IntSupplier height, Backend backend, List<Kind> common,
        List<Kind> all, Consumer<Runnable> defer, Runnable close, Runnable basic,
        BooleanSupplier canClearOptionalHatches, Runnable clearOptionalHatches) {
        this.backend = backend;
        this.common = common;
        this.all = all;
        this.defer = defer;
        this.basic = basic;
        this.canClearOptionalHatches = canClearOptionalHatches;
        this.clearOptionalHatches = clearOptionalHatches;
        this.height = height;
        panel = new Dialog<Object>(id);
        panel.width(() -> Math.min(510, Math.max(160, width.getAsInt() - 24)), Unit.Measure.PIXEL)
            .height(this::panelHeight, Unit.Measure.PIXEL)
            .background(CompactStudioFrame.floatingBackdrop(HologramEditorTheme.SKIN))
            .onCloseAction(close);
        render();
    }

    private int panelHeight() {
        return Math.min(278, Math.max(135, height.getAsInt() - 24));
    }

    ModularPanel panel() {
        return panel;
    }

    private static String text(String key, String zh, String en) {
        boolean english = "Hatch presets".equals(HologramUiText.projectorOr("native.ui.hatch_presets", "仓室预设"));
        return HologramUiText.projectorOr("native.hatch_presets." + key, english ? en : zh);
    }

    private void render() {
        if (dropdown != null) dropdown.closePopup();
        dropdown = null;
        panel.removeAll();
        Flow frame = column().sizeRel(1f)
            .padding(FRAME_PADDING);
        Flow title = row();
        title.child(
            HologramEditorNativeTheme.label(this::title, HologramEditorNativeTheme.TITLE)
                .expanded()
                .height(ROW_HEIGHT));
        title.child(button("preset.close", () -> "×", panel::closeIfOpen, () -> true, false).width(22));
        frame.child(title);
        frame.child(switch (page) {
            case LIST -> listPage();
            case EDIT, ADD -> modelPage();
            case RENAME -> renamePage();
        });
        panel.child(frame);
        panel.scheduleResize();
    }

    private String title() {
        return switch (page) {
            case LIST -> text("title", "自定义仓室预设", "Custom hatch presets");
            case EDIT -> editing.isEmpty() ? text("new_title", "新建仓室预设", "New hatch preset")
                : text("edit_title", "编辑仓室预设", "Edit hatch preset");
            case ADD -> text("add_title", "添加非常见仓室", "Add uncommon hatch");
            case RENAME -> text("rename_title", "重命名预设", "Rename preset");
        };
    }

    private Flow listPage() {
        Flow content = column().widthRel(1f)
            .expanded();
        int surroundingHeight = 2 * FRAME_PADDING + 3 * ROW_HEIGHT + STATUS_HEIGHT + 4 * GAP;
        ResponsivePane list = scrollHost().widthRel(1f)
            .height(() -> panelHeight() - surroundingHeight, Unit.Measure.PIXEL);
        Flow tools = row();
        tools.child(search("preset.search", presetQuery, text("search_presets", "搜索预设", "Search presets"), query -> {
            presetQuery = query;
            presetRows(list);
        }).expanded());
        tools.child(button("preset.new", () -> text("new", "新建", "New"), () -> edit(""), () -> true, true).width(66));
        if (basic != null) tools.child(
            button("preset.basic", () -> text("basic", "基础预设", "Base presets"), basic, () -> true, false).width(89));
        content.child(tools);
        presetRows(list);
        content.child(list);
        StatusFooterDock footer = status(
            () -> selected.isEmpty() ? text("select", "选择一套预设", "Select a preset") : selected);
        if (clearOptionalHatches != null) {
            footer.actionReserveWidth(132);
            footer.child(
                button(
                    "preset.clear-optional-hatches",
                    () -> text("clear_optional_hatches", "清空可选仓室", "Clear optional hatches"),
                    clearOptionalHatches,
                    canClearOptionalHatches,
                    false).width(128)
                        .height(16)
                        .right(3)
                        .top(1)
                        .tooltipBuilder(
                            tooltip -> tooltip.addLine(
                                text(
                                    "clear_optional_hatches_tip",
                                    "可选仓位换回外壳，保留必需仓室。",
                                    "Replace optional hatches with casings and keep required hatches."))));
        }
        content.child(footer);
        Flow actions = row();
        actions.child(
            button(
                "preset.apply",
                () -> text("apply", "应用", "Apply"),
                () -> backend.apply(selected),
                () -> !selected.isEmpty() && backend.canApply(selected),
                true).expanded());
        actions.child(
            button(
                "preset.custom-apply",
                () -> text("custom_apply", "自定义应用", "Custom apply"),
                () -> backend.customApply(selected),
                () -> !selected.isEmpty() && backend.canApply(selected),
                false).width(92));
        actions.child(
            button("preset.edit", () -> text("edit", "编辑", "Edit"), () -> edit(selected), this::editable, false)
                .expanded());
        actions.child(button("preset.rename", () -> text("rename", "重命名", "Rename"), () -> {
            draftName = new StringValue(selected);
            change(Page.RENAME);
        }, () -> !selected.isEmpty(), false).expanded());
        actions.child(button("preset.delete", () -> text("delete", "删除", "Delete"), () -> perform(() -> {
            backend.delete(selected);
            selected = "";
            presetRows(list);
        }), () -> !selected.isEmpty(), false).expanded());
        if (backend.canImport())
            actions.child(button("preset.import", () -> text("import", "导入旧预设", "Import old"), () -> perform(() -> {
                int count = backend.importLegacy();
                status = text("imported", "已导入预设", "Presets imported") + " " + count;
                presetRows(list);
            }), () -> true, false).expanded());
        content.child(actions);
        return content;
    }

    private boolean editable() {
        Entry entry = selected.isEmpty() ? null : backend.get(selected);
        return entry != null && !entry.exact();
    }

    private void presetRows(ResponsivePane host) {
        host.removeAll();
        MiaoScrollList list = scrolling("preset.list");
        matches = 0;
        for (String name : backend.names()) {
            if (!match(name, presetQuery)) continue;
            matches++;
            list.addRow(
                new MiaoButton(HologramEditorTheme.SKIN).variant(MiaoButton.Variant.ROW)
                    .label(name)
                    .selectedIf(() -> selected.equals(name))
                    .action(() -> {
                        selected = name;
                        status = "";
                    })
                    .name("preset.entry." + name)
                    .height(21));
        }
        if (matches == 0) list.child(
            line(
                presetQuery.isEmpty()
                    ? text("empty", "暂无预设。点「新建」选择仓室。", "No presets yet. Select New to choose hatches.")
                    : text("no_matches", "没有匹配项", "No matches")).padding(5));
        host.child(list);
        host.scheduleResize();
    }

    private void edit(String name) {
        editing = name;
        draft.clear();
        Entry entry = name.isEmpty() ? null : backend.get(name);
        if (entry != null) draft.putAll(entry.models());
        draftName = new StringValue(name);
        kind = common.isEmpty() ? null : common.get(0);
        kindQuery = "";
        change(Page.EDIT);
    }

    private Flow modelPage() {
        Flow content = column().widthRel(1f)
            .expanded();
        boolean editor = page == Page.EDIT;
        if (editor) content.child(nameField());
        ResponsivePane kinds = scrollHost().heightRel(1f)
            .widthRel(0.44f);
        content.child(
            search(
                "preset.kind.search",
                kindQuery,
                text("search_models", "搜索仓室、型号或等级", "Search hatches, models or tiers"),
                query -> {
                    kindQuery = query;
                    expanded = false;
                    kindRows(kinds);
                    refreshDetails(kinds);
                }).widthRel(1f));
        Flow split = Flow.row()
            .widthRel(1f)
            .height(() -> Math.max(38, panelHeight() - (editor ? 149 : 122)), Unit.Measure.PIXEL)
            .childPadding(7);
        details = column().heightRel(1f)
            .expanded();
        split.child(kinds)
            .child(details);
        kindRows(kinds);
        refreshDetails(kinds);
        content.child(split);
        content.child(
            status(
                () -> editor ? text("chosen", "已选仓室类型", "Hatch types selected") + " " + draft.size()
                    : text("pick_type", "选择类型和型号后添加", "Choose a type and model to add")));
        Flow footer = row();
        footer.child(
            button(
                "preset.back",
                () -> text("back", "返回", "Back"),
                () -> change(editor ? Page.LIST : Page.EDIT),
                () -> true,
                false).width(74));
        if (editor) footer.child(button("preset.add", () -> text("add_title", "添加非常见仓室", "Add uncommon hatch"), () -> {
            adding = null;
            kind = null;
            change(Page.ADD);
        }, () -> true, false).expanded());
        footer.child(
            button(
                editor ? "preset.save" : "preset.include",
                () -> editor ? text("save", "保存", "Save") : text("add", "加入预设", "Add to preset"),
                () -> {
                    if (editor) perform(() -> {
                        String name = draftName.getStringValue()
                            .trim();
                        backend.save(editing, name, draft);
                        selected = name;
                        change(Page.LIST);
                    });
                    else if (kind != null && adding != null) {
                        draft.put(kind.id(), adding);
                        change(Page.EDIT);
                    }
                },
                () -> editor || adding != null,
                true).expanded());
        content.child(footer);
        return content;
    }

    private void kindRows(ResponsivePane host) {
        host.removeAll();
        MiaoScrollList list = scrolling("preset.kinds");
        matches = 0;
        Map<String, Kind> visible = new LinkedHashMap<>();
        if (page == Page.ADD) {
            for (Kind type : all) visible.put(type.id(), type);
        } else {
            for (Kind type : common) visible.put(type.id(), type);
            for (Kind type : all) if (draft.containsKey(type.id())) visible.put(type.id(), type);
            for (String key : draft.keySet()) visible.putIfAbsent(
                key,
                new Kind(key, text("missing_model", "缺少型号", "Unavailable model"), Collections.emptyList()));
        }
        for (Kind type : visible.values()) {
            if (!matches(type)) continue;
            matches++;
            list.addRow(
                new MiaoButton(HologramEditorTheme.SKIN).variant(MiaoButton.Variant.ROW)
                    .label(() -> (draft.containsKey(type.id()) ? "✓ " : "") + type.name())
                    .action(() -> defer.accept(() -> {
                        kind = type;
                        adding = page == Page.ADD ? draft.get(type.id()) : null;
                        expanded = false;
                        refreshDetails(host);
                    }))
                    .selectedIf(() -> type.equals(kind))
                    .tooltipBuilder(t -> t.addLine(type.name()))
                    .name("preset.kind." + type.id())
                    .height(21));
        }
        if (matches == 0) list.child(line(text("no_matches", "没有匹配项", "No matches")).padding(5));
        host.child(list);
        host.scheduleResize();
    }

    private boolean matches(Kind type) {
        if (match(type.name() + " " + type.id(), kindQuery)) return true;
        for (Model offer : type.models()) if (matches(type, offer)) return true;
        return false;
    }

    private boolean matches(Kind type, Model model) {
        return match(type.name() + " " + type.id() + " " + model.label() + " " + model.nativeName(), kindQuery);
    }

    private void refreshDetails(ResponsivePane kinds) {
        if (dropdown != null) dropdown.closePopup();
        dropdown = null;
        details.removeAll();
        if (kind == null) {
            details.child(status(() -> text("select_kind", "选择一个仓室类型", "Select a hatch type")));
            details.scheduleResize();
            return;
        }
        Model current = page == Page.ADD ? adding : draft.get(kind.id());
        List<Model> options = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        options.add(null);
        labels.add(none());
        int index = 0;
        for (Model model : kind.models()) if (model.equals(current) || matches(kind, model)) {
            options.add(model);
            labels.add(model.label());
            if (model.equals(current)) index = options.size() - 1;
        }
        if (current != null && index == 0) {
            options.add(current);
            labels.add(current.label());
            index = options.size() - 1;
        }
        if (options.size() <= 7) {
            int selectedIndex = index;
            dropdown = new MiaoDropdown(
                HologramEditorTheme.SKIN,
                labels,
                null,
                () -> selectedIndex,
                next -> defer.accept(() -> choose(options.get(next), kinds))).name("preset.model")
                    .widthRel(1f);
            details.child(dropdown);
        } else {
            // The Core dropdown displays seven rows. Use the Core scroll-list template for longer selections.
            details.child(
                new MiaoButton(HologramEditorTheme.SKIN).label(labels.get(index))
                    .icon("chevron_down")
                    .action(() -> defer.accept(() -> {
                        expanded = !expanded;
                        refreshDetails(kinds);
                    }))
                    .name("preset.model")
                    .widthRel(1f)
                    .height(22));
            if (expanded) {
                MiaoScrollList list = scrolling("preset.model.options");
                for (int i = 0; i < options.size(); i++) {
                    Model model = options.get(i);
                    list.addRow(
                        modelRow(
                            model == null ? "none" : Integer.toString(model.id()),
                            labels.get(i),
                            i == index,
                            () -> choose(model, kinds)));
                }
                details.child(
                    scrollHost().widthRel(1f)
                        .expanded()
                        .child(list));
            }
        }
        details.scheduleResize();
    }

    private static String none() {
        return text("none", "无", "None");
    }

    private MiaoButton modelRow(String id, String label, boolean selected, Runnable action) {
        return new MiaoButton(HologramEditorTheme.SKIN).variant(MiaoButton.Variant.ROW)
            .label(label)
            .selectedIf(() -> selected)
            .action(() -> defer.accept(action))
            .tooltipBuilder(t -> t.addLine(label))
            .name("preset.model." + id)
            .height(18);
    }

    private void choose(Model model, ResponsivePane kinds) {
        if (page == Page.ADD) {
            adding = model;
            if (model == null) draft.remove(kind.id());
        } else if (model == null) {
            draft.remove(kind.id());
            if (common.stream()
                .noneMatch(
                    row -> row.id()
                        .equals(kind.id())))
                kind = null;
        } else draft.put(kind.id(), model);
        expanded = false;
        kindRows(kinds);
        refreshDetails(kinds);
    }

    private Flow renamePage() {
        Flow content = column().widthRel(1f)
            .expanded();
        content.child(nameField());
        content.child(status(() -> selected));
        Flow actions = row();
        actions.child(
            button("preset.back", () -> text("back", "返回", "Back"), () -> change(Page.LIST), () -> true, false)
                .expanded());
        actions.child(button("preset.save", () -> text("save", "保存", "Save"), () -> perform(() -> {
            String name = draftName.getStringValue()
                .trim();
            backend.rename(selected, name);
            selected = name;
            change(Page.LIST);
        }), () -> true, true).expanded());
        content.child(actions);
        return content;
    }

    private void change(Page target) {
        page = target;
        expanded = false;
        status = "";
        kindQuery = "";
        render();
    }

    private interface FileAction {

        void run() throws IOException;
    }

    private void perform(FileAction action) {
        status = "";
        try {
            action.run();
        } catch (IOException failure) {
            status = failure.getMessage();
        }
    }

    private MiaoButton button(String target, Supplier<String> label, Runnable callback, BooleanSupplier enabled,
        boolean primary) {
        return new MiaoButton(HologramEditorTheme.SKIN)
            .variant(primary ? MiaoButton.Variant.PRIMARY : MiaoButton.Variant.DEFAULT)
            .label(label)
            .action(() -> defer.accept(callback))
            .availableIf(enabled)
            .name(target)
            .height(22);
    }

    private MiaoTextField nameField() {
        MiaoTextField field = new MiaoTextField(
            HologramEditorTheme.SKIN,
            draftName.getStringValue(),
            text("name", "预设名称", "Preset name"),
            draftName::setStringValue);
        field.setMaxLength(32)
            .name("preset.name")
            .widthRel(1f)
            .height(22);
        return field;
    }

    private MiaoTextField search(String target, String query, String hint, Consumer<String> onChange) {
        MiaoTextField field = new MiaoTextField(
            HologramEditorTheme.SKIN,
            query,
            hint,
            next -> defer.accept(() -> onChange.accept(next)));
        field.name(target)
            .height(22);
        return field;
    }

    private static boolean match(String text, String query) {
        String haystack = text.toLowerCase(Locale.ROOT);
        return Arrays.stream(
            query.toLowerCase(Locale.ROOT)
                .trim()
                .split("\\s+"))
            .allMatch(haystack::contains);
    }

    private static ResponsivePane scrollHost() {
        ResponsivePane host = new ResponsivePane();
        return host.layout(
            (width, height) -> {
                if (!host.getChildren()
                    .isEmpty())
                    UiBehaviors.place(
                        host.getChildren()
                            .get(0),
                        0,
                        0,
                        width,
                        height);
            });
    }

    private static MiaoScrollList scrolling(String name) {
        MiaoScrollList list = new MiaoScrollList(HologramEditorTheme.SKIN);
        list.name(name)
            .widthRel(1f)
            .expanded();
        return list;
    }

    private StatusFooterDock status(Supplier<String> fallback) {
        return new StatusFooterDock(HologramEditorTheme.SKIN, "preset.status")
            .message(() -> status.isEmpty() ? fallback.get() : status)
            .widthRel(1f)
            .height(STATUS_HEIGHT);
    }

    private static Flow line(String text) {
        return Flow.col()
            .widthRel(1f)
            .height(26)
            .child(
                HologramEditorNativeTheme.label(() -> text)
                    .widthRel(1f)
                    .height(18));
    }

    private static Flow row() {
        return Flow.row()
            .widthRel(1f)
            .height(ROW_HEIGHT)
            .childPadding(GAP);
    }

    private static Flow column() {
        return Flow.col()
            .childPadding(GAP);
    }

    String inspection() {
        return page + "|selected="
            + selected
            + "|matches="
            + matches
            + "|kind="
            + (kind == null ? "" : kind.id())
            + "|draft="
            + draft.size()
            + "|options="
            + (expanded || dropdown != null && dropdown.isPopupOpen());
    }

}
