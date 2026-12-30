// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.Locale;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramProjectedMainPolicy;
import com.miaokatze.miaokatzecore.client.camera.CameraSettings.Automatic;

/** A local camera page and a held-projector page share the same view. ISO never opens an editor session. */
final class HologramSettingsScreen extends HologramMuiScreen {

    private static final int WIDTH = 304;
    private final boolean iso;
    private final int slot, openedMask;
    private final String tool;
    private final HologramMaterials.Settings materials = new HologramMaterials.Settings();
    private HologramState state;
    private boolean downgrade, manual;
    private int presetIndex = -1;
    private long sequence;
    private long pendingSequence = -1;
    private final HologramProgress.Tracker progress = new HologramProgress.Tracker();
    private String progressNotice = "";
    private HologramPlacementView.Entry defaultView;
    private Automatic automatic;

    HologramSettingsScreen(HologramState snapshot) {
        super("settings", WIDTH, snapshot == null ? 226 : 249);
        var client = Minecraft.getMinecraft();
        var prefs = HologramEditorPreferences.get(client.mcDataDir);
        automatic = prefs.automatic();
        defaultView = prefs.fixedView() ? prefs.entry() : null;
        iso = snapshot == null;
        if (iso) {
            manual = HologramIsometricCamera.INSTANCE.sliceEnabled();
            var player = client.thePlayer;
            var held = player.getHeldItem();
            slot = player.inventory.currentItem;
            tool = ItemNekoHologramProjector.isProjector(held) ? HologramLibraryClient.projectorId(held) : "";
            var live = HologramMaterials.read(held);
            materials.main = live.main;
            materials.containers = live.containers;
            materials.me = live.me;
            materials.priority = live.priority;
            materials.recoveryDestination = live.recoveryDestination;
            openedMask = key(live);
        } else {
            tool = "";
            slot = openedMask = -1;
            updateState(snapshot);
        }
    }

    private static int key(HologramMaterials.Settings settings) {
        return HologramProjectedMainPolicy.structurePlacementKey(settings, true);
    }

    private boolean hasTool() {
        if (!iso) return true;
        var player = Minecraft.getMinecraft().thePlayer;
        return player != null && player.inventory.currentItem == slot
            && !tool.isEmpty()
            && ItemNekoHologramProjector.isProjector(player.getHeldItem())
            && tool.equals(HologramLibraryClient.projectorId(player.getHeldItem()));
    }

    void updateState(HologramState snapshot) {
        if (iso) return;
        progressNotice = "";
        if (state != null && state.session.equals(snapshot.session)
            && pendingSequence >= 0
            && snapshot.data.getLong("uiSequence") >= pendingSequence) progress.finish(System.nanoTime());
        else if (state != null && !state.session.equals(snapshot.session)) progress.clear();
        state = snapshot;
        if (snapshot.data.getLong("uiSequence") >= pendingSequence) pendingSequence = -1;
        sequence = Math.max(sequence, snapshot.data.getLong("uiSequence"));
        materials.main = !snapshot.data.hasKey("materialMain") || snapshot.data.getBoolean("materialMain");
        materials.containers = !snapshot.data.hasKey("materialContainers")
            || snapshot.data.getBoolean("materialContainers");
        materials.me = !snapshot.data.hasKey("materialMe") || snapshot.data.getBoolean("materialMe");
        downgrade = snapshot.data.getBoolean("hatchDowngrade");
        materials.priority = Math.max(0, Math.min(2, snapshot.data.getInteger("materialPriority")));
        materials.recoveryDestination = Math.max(0, Math.min(2, snapshot.data.getInteger("recoveryDestination")));
        presetIndex = -1;
        NBTTagList presets = presets();
        for (int i = 0; i < presets.tagCount(); i++) if (presets.getCompoundTagAt(i)
            .getString("id")
            .equals(snapshot.data.getString("selectedPresetId"))) presetIndex = i;
    }

    private NBTTagList presets() {
        return state.data.getTagList("presets", 10);
    }

    private static String text(String key, Object... args) {
        return net.minecraft.client.resources.I18n.format("gtmb.hologram.projector.settings." + key, args);
    }

    @Override
    protected void buildPanel() {
        HologramMuiTheme.header(panel(), () -> text("title"), WIDTH);
        heading("view", 32);
        button(
            14,
            47,
            136,
            () -> text(
                "automatic." + automatic.name()
                    .toLowerCase(Locale.ROOT)),
            () -> automatic = HologramIsometricCamera.nextAutomatic(automatic),
            false);
        button(
            154,
            47,
            136,
            () -> text(
                "placement",
                defaultView == null ? HologramPlacementView.text("ask", "每次询问")
                    : defaultView.view()
                        .label()),
            this::nextView,
            false);
        if (iso) {
            button(14, 70, 136, () -> text(manual ? "manual.on" : "manual.off"), () -> manual = !manual, false);
            panel().child(
                HologramMuiTheme
                    .label(() -> text(manual ? "manual.pause" : "manual.hint"), 158, 70, 132, 20, 0xffbacbd1));
        } else {
            button(
                14,
                70,
                136,
                () -> text("downgrade", text(downgrade ? "on" : "off")),
                () -> downgrade = !downgrade,
                false);
            panel().child(
                HologramMuiTheme
                    .button(
                        () -> text(
                            "preset",
                            presetIndex < 0 ? text("none")
                                : presets().getCompoundTagAt(presetIndex)
                                    .getString("name")),
                        154,
                        70,
                        136,
                        20,
                        () -> presetIndex = (presetIndex + 1) % presets().tagCount())
                    .setEnabledIf(widget -> pendingSequence < 0 && presets().tagCount() > 0));
        }
        heading("supply", 96);
        for (int i = 0; i < 3; i++) {
            int source = i;
            button(14 + 93 * i, 111, 90, () -> sourceLabel(source), () -> toggleSource(source), true);
        }
        button(
            14,
            134,
            136,
            () -> text("first", sourceName(materials.priority)),
            () -> materials.priority = (materials.priority + 1) % 3,
            true);
        button(154, 134, 136, () -> text("return", sourceName(switch (materials.recoveryDestination) {
            case 1 -> 2;
            case 2 -> 1;
            default -> 0;
        })), () -> materials.recoveryDestination = (materials.recoveryDestination + 1) % 3, true);
        panel().child(HologramMuiTheme.label(this::supplyHint, 15, 156, 274, 20, 0xffbacbd1));
        int actions = iso ? 181 : 204;
        if (!iso) panel().child(HologramMuiTheme.label(this::status, 14, 178, 276, 20, 0xffe5c488));
        panel().child(
            HologramMuiTheme
                .primaryButton(
                    () -> text(pendingSequence >= 0 ? "saving" : "save"),
                    14,
                    actions,
                    136,
                    22,
                    () -> deferAction(this::save))
                .setEnabledIf(widget -> pendingSequence < 0));
        button(
            154,
            actions,
            136,
            () -> text(iso ? "cancel" : "back"),
            () -> deferAction(iso ? this::closeIso : HologramClient::openSettings),
            false);
    }

    private void heading(String key, int top) {
        panel().child(HologramMuiTheme.label(() -> text(key), 15, top, 274, 13, 0xffe5c488));
    }

    private void button(int x, int y, int width, Supplier<String> label, Runnable action, boolean toolOnly) {
        panel().child(
            HologramMuiTheme.button(label, x, y, width, 20, action)
                .setEnabledIf(widget -> pendingSequence < 0 && (!toolOnly || hasTool())));
    }

    private void nextView() {
        var modes = HologramPlacementView.values();
        int next = defaultView == null ? 0
            : defaultView.view()
                .ordinal() + 1;
        defaultView = next < modes.length ? modes[next].entry : null;
    }

    private static String sourceName(int source) {
        return text("source_name_" + source);
    }

    private String sourceLabel(int source) {
        boolean enabled = switch (source) {
            case 0 -> materials.main;
            case 1 -> materials.containers;
            default -> materials.me;
        };
        return sourceName(source) + "  " + (hasTool() ? text(enabled ? "on" : "off") : "—");
    }

    private void toggleSource(int source) {
        switch (source) {
            case 0 -> materials.main = !materials.main;
            case 1 -> materials.containers = !materials.containers;
            default -> materials.me = !materials.me;
        }
    }

    private String supplyHint() {
        if (!progressNotice.isEmpty()) return progressNotice;
        if (!hasTool()) return text("need_tool");
        if (!materials.main && !materials.containers && !materials.me) return text("no_sources");
        return text("recovery_hint");
    }

    private void save() {
        if (pendingSequence >= 0) return;
        NBTTagCompound request = new NBTTagCompound();
        request.setBoolean("materialMain", materials.main);
        request.setBoolean("materialContainers", materials.containers);
        request.setBoolean("materialMe", materials.me);
        request.setInteger("materialPriority", materials.priority);
        request.setInteger("recoveryDestination", materials.recoveryDestination);
        progressNotice = "";
        if (iso) {
            if (key(materials) == openedMask) {
                acceptView();
                return;
            }
            if (!hasTool() || key(HologramMaterials.read(mc.thePlayer.getHeldItem())) != openedMask
                || HologramClientMaterialStock.preferencesPending()) {
                progressNotice = text("changed");
                return;
            }
            HologramClientMaterialStock.changePreferences(request, true);
            pendingSequence = key(materials);
            return;
        }
        acceptView();
        request.setString("op", "settings");
        request.setString("session", state.session);
        request.setLong("uiSequence", ++sequence);
        pendingSequence = sequence;
        progress.update(state.session + ":" + sequence, "settings", 0, 0, "", false, System.nanoTime());
        request.setBoolean("hatchDowngrade", downgrade);
        request.setString(
            "selectedPresetId",
            presetIndex < 0 ? ""
                : presets().getCompoundTagAt(presetIndex)
                    .getString("id"));
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        if (!iso || mc.currentScreen != this) return;
        if (!HologramIsometricCamera.INSTANCE.active()) {
            closeIso();
            return;
        }
        if (pendingSequence < 0 || HologramClientMaterialStock.preferencesPending()) return;
        if (hasTool() && key(HologramMaterials.read(mc.thePlayer.getHeldItem())) == pendingSequence) acceptView();
        else progressNotice = text("changed");
        pendingSequence = -1;
    }

    private void acceptView() {
        var prefs = HologramEditorPreferences.get(mc.mcDataDir);
        prefs.automatic(automatic);
        prefs.view(defaultView == null ? prefs.entry() : defaultView, defaultView != null);
        if (iso) {
            HologramIsometricCamera.INSTANCE.applyVisibility(automatic, manual);
            closeIso();
        }
    }

    @Override
    protected boolean muiKey(char character, int key) {
        if (!iso || key != Keyboard.KEY_ESCAPE) return false;
        if (pendingSequence < 0) deferEscapeAction(this::closeIso);
        return true;
    }

    private void closeIso() {
        if (mc.currentScreen == this) mc.displayGuiScreen(null);
    }

    void transportRejected(NBTTagCompound event) {
        if (iso || !state.session.equals(event.getString("session"))
            || pendingSequence < 0
            || pendingSequence != event.getLong("uiSequence")) return;
        pendingSequence = -1;
        progress.clear();
        progressNotice = HologramProgressView.phase("busy");
    }

    private String status() {
        HologramProgress waiting = progress.view(System.nanoTime());
        if (waiting != null) return HologramProgressView.summary(waiting, System.nanoTime());
        String error = state.data.getString("presetConfigError");
        return error.isEmpty() ? state.data.getString("status") : text("preset_error", error);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
