// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramNetwork;

/** The shared tool settings menu uses only server supplied preset identifiers. */
final class HologramSettingsScreen extends HologramMuiScreen {

    private HologramState state;
    private boolean main, containers, me, downgrade;
    private int priority, recovery, presetIndex = -1;
    private long sequence;
    private long pendingSequence = -1;
    private final HologramProgress.Tracker progress = new HologramProgress.Tracker();
    private String progressNotice = "";
    private HologramPlacementView.Entry defaultView;

    HologramSettingsScreen(HologramState snapshot) {
        super("settings", 300, 282);
        var prefs = HologramEditorPreferences.get(net.minecraft.client.Minecraft.getMinecraft().mcDataDir);
        defaultView = prefs.fixedView() ? prefs.entry() : null;
        updateState(snapshot);
    }

    void updateState(HologramState snapshot) {
        progressNotice = "";
        if (state != null && state.session.equals(snapshot.session)
            && pendingSequence >= 0
            && snapshot.data.getLong("uiSequence") >= pendingSequence) progress.finish(System.nanoTime());
        else if (state != null && !state.session.equals(snapshot.session)) progress.clear();
        state = snapshot;
        if (snapshot.data.getLong("uiSequence") >= pendingSequence) pendingSequence = -1;
        sequence = Math.max(sequence, snapshot.data.getLong("uiSequence"));
        main = snapshot.data.getBoolean("materialMain");
        containers = snapshot.data.getBoolean("materialContainers");
        me = snapshot.data.getBoolean("materialMe");
        downgrade = snapshot.data.getBoolean("hatchDowngrade");
        priority = Math.max(0, Math.min(2, snapshot.data.getInteger("materialPriority")));
        recovery = Math.max(0, Math.min(2, snapshot.data.getInteger("recoveryDestination")));
        presetIndex = -1;
        NBTTagList presets = presets();
        for (int i = 0; i < presets.tagCount(); i++) if (presets.getCompoundTagAt(i)
            .getString("id")
            .equals(snapshot.data.getString("selectedPresetId"))) presetIndex = i;

    }

    private NBTTagList presets() {
        return state.data.getTagList("presets", 10);
    }

    private String on(boolean enabled) {
        return text(enabled ? "on" : "off");
    }

    private static String text(String key, Object... args) {
        return net.minecraft.client.resources.I18n.format("gtmb.hologram.projector.settings." + key, args);
    }

    @Override
    protected void buildPanel() {
        HologramMuiTheme.header(panel(), () -> text("title"), 300);
        for (int id = 0; id <= 6; id++) {
            final int action = id;
            panel().child(
                HologramMuiTheme.button(() -> label(action), 20, 34 + id * 21, 260, 19, () -> activate(action))
                    .setEnabledIf(widget -> pendingSequence < 0 && (action != 5 || presets().tagCount() > 0)));
        }
        panel().child(
            HologramMuiTheme.button(
                () -> HologramPlacementView.text("default", "放置方式") + "  "
                    + (defaultView == null ? HologramPlacementView.text("ask", "每次询问")
                        : defaultView.view()
                            .label()),
                20,
                181,
                260,
                19,
                () -> {
                    var modes = HologramPlacementView.values();
                    int next = defaultView == null ? 0
                        : defaultView.view()
                            .ordinal() + 1;
                    defaultView = next < modes.length ? modes[next].entry : null;
                })
                .setEnabledIf(widget -> pendingSequence < 0));
        panel().child(
            HologramMuiTheme.primaryButton(() -> text("save"), 20, 208, 126, 20, () -> activate(7))
                .setEnabledIf(widget -> pendingSequence < 0));
        panel().child(
            HologramMuiTheme.button(() -> text("back"), 154, 208, 126, 20, () -> activate(8))
                .setEnabledIf(widget -> pendingSequence < 0));
        panel().child(HologramMuiTheme.label(() -> text("recovery_hint"), 12, 234, 276, 20, 0xffbacbd1));
        panel().child(HologramMuiTheme.label(this::status, 12, 254, 276, 20, 0xffe5c488));
    }

    private String label(int id) {
        return switch (id) {
            case 0 -> text("source_inventory", on(main));
            case 1 -> text("source_containers", on(containers));
            case 2 -> text("source_ae", on(me));
            case 3 -> text("priority", text("source_name_" + priority));
            case 4 -> text("downgrade", on(downgrade));
            case 5 -> text(
                "preset",
                presetIndex < 0 ? text("none")
                    : presets().getCompoundTagAt(presetIndex)
                        .getString("name"));
            default -> net.minecraft.client.resources.I18n.format(
                "gtmb.hologram.projector.stock.recovery_default",
                net.minecraft.client.resources.I18n.format("gtmb.hologram.projector.stock." + switch (recovery) {
                case 1 -> "recover_ae";
                case 2 -> "recover_backpack";
                default -> "recover_inventory";
                }));
        };
    }

    private void activate(int id) {
        if (pendingSequence >= 0 || id == 5 && presets().tagCount() == 0) return;
        switch (id) {
            case 0 -> main = !main;
            case 1 -> containers = !containers;
            case 2 -> me = !me;
            case 3 -> priority = (priority + 1) % 3;
            case 4 -> downgrade = !downgrade;
            case 5 -> presetIndex = (presetIndex + 1) % presets().tagCount();
            case 6 -> recovery = (recovery + 1) % 3;
            case 7 -> save();
            case 8 -> HologramClient.openSettings();
            default -> {}
        }
    }

    private void save() {
        var prefs = HologramEditorPreferences.get(mc.mcDataDir);
        prefs.view(defaultView == null ? prefs.entry() : defaultView, defaultView != null);
        NBTTagCompound request = new NBTTagCompound();
        request.setString("op", "settings");
        request.setString("session", state.session);
        request.setLong("uiSequence", ++sequence);
        pendingSequence = sequence;
        progressNotice = "";
        progress.update(state.session + ":" + sequence, "settings", 0, 0, "", false, System.nanoTime());
        request.setBoolean("materialMain", main);
        request.setBoolean("materialContainers", containers);
        request.setBoolean("materialMe", me);
        request.setInteger("materialPriority", priority);
        request.setBoolean("hatchDowngrade", downgrade);
        request.setInteger("recoveryDestination", recovery);
        request.setString(
            "selectedPresetId",
            presetIndex < 0 ? ""
                : presets().getCompoundTagAt(presetIndex)
                    .getString("id"));
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
    }

    void transportRejected(NBTTagCompound event) {
        if (!state.session.equals(event.getString("session")) || pendingSequence < 0
            || pendingSequence != event.getLong("uiSequence")) return;
        pendingSequence = -1;
        progress.clear();
        progressNotice = HologramProgressView.phase("busy");
    }

    private String status() {
        HologramProgress waiting = progress.view(System.nanoTime());
        if (waiting != null) return HologramProgressView.summary(waiting, System.nanoTime());
        String error = state.data.getString("presetConfigError");
        return !progressNotice.isEmpty() ? progressNotice
            : error.isEmpty() ? state.data.getString("status") : text("preset_error", error);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
