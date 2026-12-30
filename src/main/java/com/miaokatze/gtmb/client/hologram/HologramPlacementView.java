// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;

import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widgets.Dialog;
import com.github.bsideup.jabel.Desugar;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoControls.MiaoCheckbox;

/** A view choice accompanies one placement request. It never confirms a material quote. */
enum HologramPlacementView {

    NORMAL("normal", "常规", "用准星定位，Shift+%s 开关编辑面板。"),
    ISO("iso", "等距", "从上方调整布局，按 %s 返回常规视角。");

    /** Panel presentation travels with the placement, never as a third selectable viewpoint. */
    @Desugar
    record Entry(HologramPlacementView view, boolean openPanel) {}

    static final Entry NORMAL_PANEL = new Entry(NORMAL, true);
    final Entry entry = new Entry(this, false);

    private final String key, name, hint;

    HologramPlacementView(String key, String name, String hint) {
        this.key = key;
        this.name = name;
        this.hint = hint;
    }

    String label() {
        return text(key, name);
    }

    String hint() {
        String toggle = HologramIsometricCamera.INSTANCE.toggleLabel();
        return HologramClient.isoKeyBound(toggle) ? HologramUiText.projectorOr("view." + key + ".hint", hint, toggle)
            : HologramClient.text("guide.bindIso", "请在控制设置中绑定等距视角按键。");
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
        var automatic = prefs.automaticEntry(HologramClient.shiftHeld());
        if (automatic != null) {
            dispatch(automatic, start);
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
    private static Entry requested;

    static Entry requested() {
        return requested;
    }

    private static void dispatch(Entry mode, Runnable action) {
        var previous = requested;
        requested = mode;
        try {
            action.run();
        } finally {
            requested = previous;
        }
    }

    private static Entry pending;
    private static HologramState expected;

    static void installed(Entry mode) {
        pending = mode;
        expected = pending == null ? null : HologramLocalPlacement.INSTANCE.display();
    }

    static void tick() {
        if (pending == null) return;
        var mode = pending;
        var target = expected;
        installed(null);
        var local = HologramLocalPlacement.INSTANCE;
        if (target == null || local.display() != target || !local.activeHeld() || local.submitting()) return;
        apply(mode, local);
    }

    static void enter(Entry mode) {
        apply(mode, null); // A real controller is a source, not a newly installed carried placement.
    }

    private static void apply(Entry mode, HologramLocalPlacement fresh) {
        if (mode == null || !HologramClient.worldInputFocused() || !HologramClient.cameraEligible()) return;
        var camera = HologramIsometricCamera.INSTANCE;
        if (mode.view() == ISO) {
            if (!camera.active()) camera.open(); // Only an explicit key starts a flight animation.
            return;
        }
        // The camera can remain active behind the editor. An explicit NORMAL must also leave that lease.
        if (camera.active()) {
            if (mode.openPanel()) HologramFieldScreen.backFromCamera();
            camera.close();
        }
        if (mode.openPanel()) {
            if (fresh != null) fresh.initializeAim();
            HologramFieldScreen.begin();
        }
    }

    static void completeChoice(boolean accept, BooleanSupplier current, HologramEditorPreferences prefs, Entry choice,
        boolean remember, Runnable start) {
        if (!accept || !current.getAsBoolean()) return;
        prefs.view(choice, remember);
        dispatch(choice, start);
    }

    private static final class Picker {

        private final HologramScreen root;
        private final HologramEditorPreferences prefs;
        private final BooleanSupplier current;
        private final Runnable start;
        private Entry choice;
        private ModularPanel dialog;
        private boolean remember, answered;

        Picker(HologramScreen root, HologramEditorPreferences prefs, BooleanSupplier current, Runnable start) {
            this.current = current;
            this.root = root;
            this.prefs = prefs;
            this.start = start;
            choice = prefs.entry();
        }

        ModularPanel build() {
            var panel = new Dialog<Object>("gtmb_placement_view").setCloseOnOutOfBoundsClick(false);
            dialog = panel;
            panel.size(306, 166)
                .background(HologramMuiTheme.CLOTH);
            HologramMuiTheme.header(panel, () -> text("title", "选择放置方式"), 306);
            for (var mode : values()) {
                int x = 12 + 146 * mode.ordinal();
                panel.child(
                    new MiaoButton(HologramEditorTheme.SKIN).name("view." + mode.key)
                        .variant(MiaoButton.Variant.ROW)
                        .selectedIf(() -> choice.view() == mode)
                        .icon(mode == NORMAL ? "eye" : "layers")
                        .label(mode::label)
                        .action(() -> choice = mode.entry)
                        .pos(x, 40)
                        .size(136, 29));
            }
            panel.child(
                HologramMuiTheme.label(
                    () -> choice.view()
                        .hint(),
                    15,
                    71,
                    276,
                    22,
                    HologramMuiTheme.TEXT));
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
                completeChoice(accept, current, prefs, choice, remember, start);
            });
        }
    }
}
