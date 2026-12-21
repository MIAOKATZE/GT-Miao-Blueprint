// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;

import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widgets.Dialog;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoControls.MiaoCheckbox;

/** A view choice accompanies one placement request. It never confirms a material quote. */
enum HologramPlacementView {

    NORMAL("normal", "常规", "移动视角，用准星对准位置。"),
    FIELD("field", "现场", "保留第一人称，用鼠标操作等距小窗。"),
    ISO("iso", "等距", "从上方观察整座建筑，调整布局。");

    private final String key, name, hint;

    HologramPlacementView(String key, String name, String hint) {
        this.key = key;
        this.name = name;
        this.hint = hint;
    }

    String label() {
        return text(key, name);
    }

    static String text(String key, String fallback) {
        return HologramUiText.projectorOr("view." + key, fallback);
    }

    static void choose(HologramUiModules ui, Runnable start) {
        var mc = ui.host.minecraft();
        var root = ui.host.parent();
        if (root == null || mc.thePlayer == null
            || mc.theWorld == null
            || mc.currentScreen != root
            || ui.session.isTutorial()) {
            if (ui.session.isTutorial()) start.run();
            return;
        }
        var prefs = HologramEditorPreferences.get(mc.mcDataDir);
        if (prefs.fixedView() && !HologramClient.shiftHeld()) {
            dispatch(prefs.view(), start);
            return;
        }
        var world = mc.theWorld;
        var actor = mc.thePlayer;
        var connection = mc.getNetHandler();
        var slot = actor.inventory.currentItem;
        BooleanSupplier current = () -> mc.currentScreen == root && world == mc.theWorld
            && actor == mc.thePlayer
            && !actor.isDead
            && connection == mc.getNetHandler()
            && actor.inventory.currentItem == slot
            && !HologramBackgroundTasks.busy();
        root.openDialog(
            "gtmb_placement_view",
            (parent, player) -> new Picker(root, prefs, current, start).build(),
            current);
    }

    // Only the synchronous admission to the library/structure loader reads this value.
    private static HologramPlacementView requested;

    static HologramPlacementView requested() {
        return requested;
    }

    private static void dispatch(HologramPlacementView mode, Runnable action) {
        var previous = requested;
        requested = mode;
        try {
            action.run();
        } finally {
            requested = previous;
        }
    }

    private static HologramPlacementView pending;
    private static HologramState expected;

    static void installed(HologramPlacementView mode) {
        pending = mode == NORMAL ? null : mode;
        expected = pending == null ? null : HologramLocalPlacement.INSTANCE.display();
    }

    static void tick() {
        if (pending == null) return;
        var mode = pending;
        var target = expected;
        installed(null);
        var local = HologramLocalPlacement.INSTANCE;
        if (target == null || local.display() != target || !local.activeHeld() || local.submitting()) return;
        // Only a newly installed placement may need its first aim before a world frame has been drawn.
        if (mode == FIELD && HologramClient.worldInputFocused()) local.initializeAim();
        enter(mode);
    }

    static void enter(HologramPlacementView mode) {
        if (!HologramClient.worldInputFocused() || !HologramClient.cameraEligible()) return;
        if (mode == FIELD) HologramFieldScreen.begin();
        // Only an explicit keyboard gesture starts a flight animation.
        if (mode == ISO && !HologramIsometricCamera.INSTANCE.active()) HologramIsometricCamera.INSTANCE.open();
    }

    private static final class Picker {

        private final HologramScreen root;
        private final HologramEditorPreferences prefs;
        private final BooleanSupplier current;
        private final Runnable start;
        private HologramPlacementView choice;
        private ModularPanel dialog;
        private boolean remember, answered;

        Picker(HologramScreen root, HologramEditorPreferences prefs, BooleanSupplier current, Runnable start) {
            this.current = current;
            this.root = root;
            this.prefs = prefs;
            this.start = start;
            choice = prefs.view();
        }

        ModularPanel build() {
            var panel = new Dialog<Object>("gtmb_placement_view").setCloseOnOutOfBoundsClick(false);
            dialog = panel;
            panel.size(306, 166)
                .background(HologramMuiTheme.CLOTH);
            HologramMuiTheme.header(panel, () -> text("title", "选择放置方式"), 306);
            for (var mode : values()) {
                int x = 12 + 96 * mode.ordinal();
                panel.child(
                    new MiaoButton(HologramEditorTheme.SKIN).name("view." + mode.key)
                        .variant(MiaoButton.Variant.ROW)
                        .selectedIf(() -> choice == mode)
                        .icon(switch (mode) {
                        case NORMAL -> "eye";
                        case FIELD -> "pin";
                        case ISO -> "layers";
                        })
                        .label(mode::label)
                        .action(() -> choice = mode)
                        .pos(x, 40)
                        .size(90, 29));
            }
            panel.child(
                HologramMuiTheme
                    .label(() -> text(choice.key + ".hint", choice.hint), 15, 71, 276, 22, HologramMuiTheme.TEXT));
            panel.child(
                new MiaoCheckbox(
                    HologramEditorTheme.SKIN,
                    text("remember", "记住选择，不再提示"),
                    () -> remember,
                    value -> remember = value).name("view.remember")
                        .pos(15, 97)
                        .size(276, 22));
            panel.child(
                HologramMuiTheme.button(() -> text("cancel", "取消"), 12, 130, 136, 23, () -> answer(false))
                    .name("view.cancel"));
            panel.child(
                HologramMuiTheme.primaryButton(() -> text("confirm", "确认"), 158, 130, 136, 23, () -> answer(true))
                    .name("view.confirm"));
            return panel;
        }

        private void answer(boolean accept) {
            if (answered) return;
            answered = true;
            root.deferAction(() -> {
                if (Minecraft.getMinecraft().currentScreen != root || !dialog.isOpen()) return;
                dialog.closeIfOpen();
                if (!accept || !current.getAsBoolean()) return;
                prefs.view(choice, remember);
                dispatch(choice, start);
            });
        }
    }
}
