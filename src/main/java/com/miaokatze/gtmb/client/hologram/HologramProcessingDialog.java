// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import net.minecraft.client.resources.I18n;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widgets.Dialog;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoDisplay.MiaoCard;
import com.miaokatze.miaoui.widget.MiaoDisplay.MiaoProgressBar;
import com.miaokatze.miaoui.widget.MiaoNavigation.MiaoScrollList;

/** Native form for the existing six-stage processing session and its acknowledged result. */
final class HologramProcessingDialog {

    private static final int CANCEL = 234, NEXT = 231, SAVE = 140;
    private static final String[] NETWORK_MODES = { "rebind", "clear", "preserve" };
    private static final String[] COORDINATE_MODES = { "auto", "clear", "absolute", "relative" };
    private static final String[] HINT_MODES = { "light", "full", "none" };

    private final HologramUiModules ui;
    private final HologramUiProcessing processing;
    private IPanelHandler handler;
    private ProcessingPanel panel;

    HologramProcessingDialog(HologramUiModules ui) {
        this.ui = ui;
        processing = ui.processing;
    }

    void refresh() {
        if (!active()) {
            if (handler != null && handler.isPanelOpen()) handler.closePanel();
            return;
        }
        if (handler == null) {
            panel = new ProcessingPanel();
            handler = IPanelHandler.simple(ui.shell.host(), (parent, player) -> panel, true);
            ui.shell.registerTarget("processing", panel);
        }
        panel.fit();
        if (!handler.isPanelOpen()) handler.openPanel();
    }

    private boolean active() {
        return processing.processingFlow() != null && !ui.tutorial.active();
    }

    private void dispatch(int id, BooleanSupplier available) {
        var owner = ui.host.parent();
        try (var ignored = owner.fieldGraph(ui)) {
            owner.deferNativeCommand(() -> {
                if (!available.getAsBoolean()) return;
                try (var graph = owner.fieldGraph(ui)) {
                    ui.router.activate(id);
                }
            });
        }
    }

    private final class ProcessingPanel extends Dialog<Void> {

        private final Map<Integer, MiaoButton> controls = new LinkedHashMap<>();
        private final List<TextFieldWidget> fields = new ArrayList<>(2);
        private MiaoCard card;
        private HologramProcessingFlow flow;
        private HologramState snapshot;
        private int stage, offset, fittedWidth, fittedHeight;
        private boolean result, resources, wide;

        ProcessingPanel() {
            super(ui.panelName("gtmb_editor_advanced_processing"));
            setDisablePanelsBelow(true);
            setCloseOnOutOfBoundsClick(false);
            setDraggable(false);
            disableThemeBackground(true).background(IDrawable.EMPTY);
        }

        void fit() {
            var current = processing.processingFlow();
            var data = ui.session.state();
            boolean showResult = processing.resultReview();
            boolean showResources = processing.resourcesView();
            boolean twoColumns = ui.host.screenWidth() >= 480;
            int requestedWidth = showResult ? (twoColumns ? 440 : 358) : (twoColumns ? 500 : 358);
            int requestedHeight = showResult ? (twoColumns ? 174 : 196) : (twoColumns ? 240 : 220);
            int width = Math.min(ui.host.screenWidth() - 12, requestedWidth);
            int height = Math.min(ui.host.screenHeight() - 12, requestedHeight);
            if (flow == current && snapshot == data
                && stage == current.stage
                && offset == current.offset
                && result == showResult
                && resources == showResources
                && fittedWidth == width
                && fittedHeight == height
                && wide == twoColumns) return;

            clear();
            flow = current;
            snapshot = data;
            stage = current.stage;
            offset = current.offset;
            result = showResult;
            resources = showResources;
            fittedWidth = width;
            fittedHeight = height;
            wide = twoColumns;
            size(width, height).center();
            card = new MiaoCard(HologramEditorTheme.SKIN).title(() -> text("title"))
                .name("author.window");
            child(card.size(width, height));
            if (showResult) mountResult(width, height);
            else mountStage(width, height);
            scheduleResize();
        }

        private void clear() {
            MiaoButton cancel = controls.get(CANCEL);
            if (cancel != null) {
                ui.shell.unregisterTarget("processing.cancel", cancel);
                ui.shell.unregisterTarget("modal.close", cancel);
            }
            controls.forEach(ui.shell::unregisterControl);
            controls.clear();
            if (card != null) fields.forEach(card::remove);
            fields.clear();
            removeAll();
        }

        private boolean currentStage() {
            return active() && flow == processing.processingFlow() && stage == flow.stage;
        }

        @Override
        public boolean onKeyPressed(char character, int key) {
            if (!currentStage()) return true;
            if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
                if (fields.stream()
                    .noneMatch(TextFieldWidget::isFocused)) {
                    if (result) dispatch(SAVE, () -> currentStage() && saveAvailable());
                    else dispatch(
                        NEXT,
                        () -> currentStage() && ui.session.editable() && processing.processingChoiceReady());
                    return true;
                }
            }
            return super.onKeyPressed(character, key);
        }

        @Override
        public boolean onMouseScroll(UpOrDown direction, int amount) {
            if (!currentStage()) return true;
            return super.onMouseScroll(direction, amount)
                || !result && processing.consumeProcessingWheel(direction.isUp() ? 1 : -1);
        }

        private int step() {
            return result ? HologramProcessingFlow.STAGES.length : stage + 1;
        }

        private MiaoProgressBar progress() {
            return new MiaoProgressBar(
                HologramEditorTheme.SKIN,
                () -> step() + "/" + HologramProcessingFlow.STAGES.length,
                () -> step() / (double) HologramProcessingFlow.STAGES.length).name("author.progress");
        }

        private void mountStage(int width, int height) {
            int split = wide ? 155 : width - 14;
            int footerY = height - 26;
            card.child(
                HologramEditorNativeTheme.label(() -> text(HologramProcessingFlow.STAGES[stage]))
                    .name("author.section")
                    .pos(7, 20)
                    .size(split, 14));
            card.child(
                progress().pos(7, 36)
                    .size(split, 13));
            ChoiceList tools = new ChoiceList("author.tools", split);
            int toolsHeight = wide ? footerY - 56 : stage == 4 ? 82 : 62;
            card.child(
                tools.view.pos(7, 52)
                    .size(split, toolsHeight));
            add(tools, button(232, "action.232", () -> true, () -> mode("tendency", "self")));
            add(tools, button(233, "action.233", () -> true, () -> mode("tendency", "share")));
            add(tools, button(296, "action.296", ui.session::editable, () -> flow.fullReview()));
            if (stage == 4)
                add(tools, button(298, resources ? "showTags" : "showResources", () -> true, () -> resources));

            int formX = wide ? split + 14 : 7;
            int formY = wide ? 20 : 55 + toolsHeight;
            int formWidth = width - formX - 7;
            if (stage == 0) {
                nameField(processing.processingPresetField(), "presetName", "author.field", formX, formY, formWidth);
                formY += 20;
            }
            ChoiceList options = new ChoiceList("author.options", formWidth);
            card.child(
                options.view.pos(formX, formY)
                    .size(formWidth, Math.max(18, footerY - formY - 3)));
            fillStage(options);

            int keyWidth = (width - 20) / 3;
            card.child(
                button(230, "action.230", () -> stage > 0, () -> false).pos(7, footerY)
                    .size(keyWidth, 20));
            card.child(
                cancel("action.234").pos(10 + keyWidth, footerY)
                    .size(keyWidth, 20));
            card.child(
                action(
                    NEXT,
                    () -> text(stage == 5 ? "finish" : "action.231"),
                    () -> ui.session.editable() && processing.processingChoiceReady(),
                    () -> false,
                    () -> stage == 4 && !flow.resourceChoicesReady(processing.resourceReview())
                        ? text("resourcesRequired")
                        : "").variant(MiaoButton.Variant.PRIMARY)
                            .pos(13 + 2 * keyWidth, footerY)
                            .size(keyWidth, 20));
        }

        private void fillStage(ChoiceList list) {
            if (stage == 4 && processing.resourceReport()
                .getBoolean("resourceReviewTruncated")) {
                note(
                    list,
                    text(
                        "resourceLimit",
                        processing.resourceReport()
                            .getLong("resourceReviewTotal")),
                    33);
            } else {
                note(list, text(resources && stage == 4 ? "resourceNote" : "note." + stage), 25);
            }
            switch (stage) {
                case 0 -> presets(list);
                case 1 -> identity(list);
                case 2 -> quantum(list);
                case 3 -> coordinates(list);
                case 4 -> nbt(list);
                case 5 -> {
                    options(list, 290, "autoHints", HINT_MODES);
                    add(list, button(SAVE, "saveAfterReview", () -> false, () -> false));
                }
                default -> throw new IllegalStateException("Unexpected processing stage " + stage);
            }
        }

        private void presets(ChoiceList list) {
            add(list, button(235, "action.235", () -> true, () -> flow.chosen()));
            NBTTagList presets = snapshot.data.getTagList("processingPresets", 10);
            for (int i = offset; i < Math.min(presets.tagCount(), offset + 3); i++) {
                NBTTagCompound preset = presets.getCompoundTagAt(i);
                add(
                    list,
                    action(
                        70000 + i,
                        () -> preset.getString("name"),
                        () -> true,
                        () -> processing.selectedProcessingPreset()
                            .equals(preset.getString("id")),
                        () -> ""));
            }
            presetActions(list);
        }

        private void identity(ChoiceList list) {
            int minimum = Math.max(
                0,
                Math.min(
                    10,
                    processing.processingState()
                        .getInteger("minimumLevel")));
            for (int level = 0; level <= 10; level++) {
                int option = level;
                add(
                    list,
                    action(
                        240 + option,
                        () -> option + " · " + text("level." + option),
                        () -> option >= minimum,
                        () -> flow.values()
                            .getInteger("deidentificationLevel") == option,
                        () -> option < minimum ? text("minimumLevel", minimum) : text("identityLoss")));
            }
        }

        private void quantum(ChoiceList list) {
            options(list, 260, "quantum", NETWORK_MODES);
            add(
                list,
                action(
                    263,
                    () -> text("action.263"),
                    () -> ui.session.editable() && processing.processingState()
                        .getTagList("quantumNodes", 10)
                        .tagCount() > 0,
                    processing::quantumGroupsConfirmed,
                    () -> text("quantumGroups")));
        }

        private void coordinates(ChoiceList list) {
            options(list, 270, "coordinateDefault", COORDINATE_MODES);
            var relations = processing.processingList("relations", 10);
            for (int i = offset; i < Math.min(relations.tagCount(), offset + 4); i++) {
                var relation = relations.getCompoundTagAt(i);
                String location = relation.getString("label") + " · "
                    + relation.getInteger("targetX")
                    + ", "
                    + relation.getInteger("targetY")
                    + ", "
                    + relation.getInteger("targetZ");
                for (int choice = 0; choice < 3; choice++) {
                    int mode = choice + 1;
                    add(
                        list,
                        action(
                            71000 + i * 3 + choice,
                            () -> location + " · " + text("action." + (270 + mode)),
                            () -> true,
                            () -> COORDINATE_MODES[mode].equals(processing.coordinateDisplayMode(relation)),
                            () -> choiceHelp(mode, relation, location)));
                }
            }
        }

        private String choiceHelp(int mode, NBTTagCompound relation, String location) {
            String detail = relation.getString("clearDetail");
            return mode == 1 && !detail.isEmpty() ? detail
                : text(
                    relation.getBoolean("internal") ? "internalCoordinates" : "externalCoordinates",
                    location,
                    relation.getInteger("targetDimension"));
        }

        private void nbt(ChoiceList list) {
            add(list, button(280, "action.280", () -> true, () -> false));
            add(list, button(281, "action.281", () -> true, () -> false));
            if (resources) {
                resourceOptions(list);
                return;
            }
            var tags = processing.processingList("nbtKeys", 8);
            for (int i = offset; i < Math.min(tags.tagCount(), offset + 5); i++) {
                String key = tags.getStringTagAt(i);
                BooleanSupplier selected = () -> flow.contains("ignoredNbtKeys", key);
                add(
                    list,
                    action(
                        72000 + i,
                        () -> text(selected.getAsBoolean() ? "ignoreTag" : "keepTag", key),
                        () -> true,
                        selected,
                        () -> HologramUiText.nbtMeaning(key)));
            }
        }

        private void resourceOptions(ChoiceList list) {
            var report = processing.resourceReview();
            for (int i = offset; i < Math.min(report.tagCount(), offset + 4); i++) {
                var resource = report.getCompoundTagAt(i);
                String location = resource.getInteger("x") + ","
                    + resource.getInteger("y")
                    + ","
                    + resource.getInteger("z")
                    + " · "
                    + resource.getString("path");
                boolean canCancel = resource.getBoolean("canCancelPreserve");
                String[] choices = { "remove", "preserve", canCancel ? "cancel" : "migrate" };
                for (int j = 0; j < choices.length; j++) {
                    String choice = choices[j];
                    boolean allowed = j == 0
                        || resource.getBoolean(j == 1 ? "canPreserve" : canCancel ? "canCancelPreserve" : "canMigrate");
                    add(
                        list,
                        action(
                            73000 + i * 3 + j,
                            () -> location + " · " + text("resource." + choice),
                            () -> allowed,
                            () -> choice.equals(flow.resourceDecision(resource)),
                            () -> location + " · " + resource.getString("message")));
                }
            }
        }

        private void options(ChoiceList list, int first, String policy, String[] values) {
            for (int i = 0; i < values.length; i++) {
                String value = values[i];
                add(list, button(first + i, "action." + (first + i), () -> true, () -> mode(policy, value)));
            }
        }

        private boolean mode(String policy, String value) {
            return value.equals(
                flow.values()
                    .getString(policy));
        }

        private void mountResult(int width, int height) {
            int inner = width - 14;
            int half = (inner - 3) / 2;
            card.child(
                HologramEditorNativeTheme.label(() -> text("complete"))
                    .name("author.section")
                    .pos(7, 20)
                    .size(half, 14));
            card.child(
                progress().pos(10 + half, 20)
                    .size(inner - half - 3, 13));
            card.child(
                HologramEditorNativeTheme.label(() -> text("saveNote"))
                    .name("author.note")
                    .pos(7, 36)
                    .size(inner, 15));
            nameField(processing.processingBlueprintField(), "blueprintName", "author.blueprintName", 7, 54, inner);
            card.child(
                button(SAVE, "action.140", this::saveAvailable, () -> false).variant(MiaoButton.Variant.PRIMARY)
                    .pos(7, 74)
                    .size(half, 18));
            card.child(
                button(132, "action.132", this::saveAvailable, () -> false).pos(10 + half, 74)
                    .size(inner - half - 3, 18));
            nameField(processing.processingPresetField(), "presetName", "author.field", 7, 98, inner);
            int third = (inner - 6) / 3;
            card.child(
                button(293, "action.293", this::saveAvailable, () -> false).pos(7, 118)
                    .size(wide ? third : inner, 18));
            card.child(
                button(294, "action.294", () -> saveAvailable() && presetSelected(), () -> false)
                    .pos(wide ? 10 + third : 7, wide ? 118 : 139)
                    .size(wide ? third : half, 18));
            card.child(
                button(295, "action.295", () -> saveAvailable() && presetSelected(), () -> false)
                    .pos(wide ? 13 + 2 * third : 10 + half, wide ? 118 : 139)
                    .size(wide ? inner - 6 - 2 * third : inner - half - 3, 18));
            card.child(
                cancel("action.234").pos(7, height - 25)
                    .size(inner, 18));
        }

        private void presetActions(ChoiceList target) {
            add(
                target,
                button(293, "action.293", () -> ui.session.editable() && processing.processingReady(), () -> false));
            add(
                target,
                button(
                    294,
                    "action.294",
                    () -> ui.session.editable() && processing.processingReady() && presetSelected(),
                    () -> false));
            add(target, button(295, "action.295", () -> ui.session.editable() && presetSelected(), () -> false));
        }

        private boolean saveAvailable() {
            return ui.session.editable() && processing.processingReady() && !ui.session.state().cells.isEmpty();
        }

        private boolean presetSelected() {
            return !processing.selectedProcessingPreset()
                .isEmpty();
        }

        private void nameField(HologramMuiTextField source, String label, String id, int x, int y, int width) {
            int labelWidth = Math.min(83, width / 3);
            card.child(
                HologramEditorNativeTheme.label(() -> text(label))
                    .pos(x, y)
                    .size(labelWidth, 17));
            TextFieldWidget field = ui.shell.adoptField(source);
            fields.add(field);
            card.child(
                field.name(id)
                    .pos(x + labelWidth, y)
                    .size(width - labelWidth, 17));
        }

        private MiaoButton cancel(String key) {
            MiaoButton button = button(CANCEL, key, () -> true, () -> false);
            ui.shell.registerTarget("processing.cancel", button);
            ui.shell.registerTarget("modal.close", button);
            return button;
        }

        private MiaoButton button(int id, String key, BooleanSupplier enabled, BooleanSupplier selected) {
            return action(id, () -> text(key), enabled, selected, () -> "");
        }

        private MiaoButton action(int id, Supplier<String> label, BooleanSupplier enabled, BooleanSupplier selected,
            Supplier<String> help) {
            HologramProcessingFlow builtFlow = flow;
            HologramState builtSnapshot = snapshot;
            int builtStage = stage, builtOffset = offset;
            BooleanSupplier available = () -> currentStage() && flow == builtFlow
                && stage == builtStage
                && (id < 70000 || flow.offset == builtOffset && ui.session.state() == builtSnapshot)
                && enabled.getAsBoolean();
            MiaoButton button = new MiaoButton(HologramEditorTheme.SKIN).name("control." + id)
                .label(label)
                .selectedIf(selected)
                .availableIf(available)
                .action(() -> dispatch(id, available))
                .tooltipBuilder(t -> {
                    String detail = help.get();
                    t.addLine(detail.isEmpty() ? label.get() : detail);
                })
                .tooltipAutoUpdate(true);
            controls.put(id, button);
            ui.shell.registerControl(id, button, label, available);
            return button;
        }
    }

    private static final class ChoiceList {

        final MiaoScrollList view = new MiaoScrollList(HologramEditorTheme.SKIN);
        final int width;
        int nextY = 2;

        ChoiceList(String name, int width) {
            view.name(name);
            this.width = width;
        }
    }

    private static void note(ChoiceList list, String text, int height) {
        list.view.child(
            IKey.str(text)
                .asWidget()
                .textAlign(Alignment.TopLeft)
                .name("author.note")
                .pos(4, list.nextY)
                .size(list.width - 13, height));
        list.nextY += height + 2;
    }

    private static void add(ChoiceList list, MiaoButton button) {
        list.view.child(
            button.pos(3, list.nextY)
                .size(list.width - 12, 18));
        list.nextY += 20;
    }

    private static String text(String key, Object... values) {
        return I18n.format("gtmb.hologram.processing." + key, values);
    }
}
