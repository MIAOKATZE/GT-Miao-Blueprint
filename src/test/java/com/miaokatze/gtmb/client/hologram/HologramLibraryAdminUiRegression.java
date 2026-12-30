// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.nbt.NBTTagCompound;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.miaokatze.gtmb.hologram.HologramLibraryPermissions;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Actual production ADMIN widget tree and callbacks; no window, GL frame or TCP connection is claimed. */
public final class HologramLibraryAdminUiRegression {

    private HologramLibraryAdminUiRegression() {}

    public static void main(String[] args) throws Exception {
        if (!com.miaokatze.gtmb.testutil.MinecraftTestBootstrap.enter(HologramLibraryAdminUiRegression.class, args))
            return;
        run();
        System.out.println("HologramLibraryAdminUiRegression passed: native admin and discard projection handoff");
    }

    @SuppressWarnings("unchecked")
    public static void run() throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Field singleton = null;
        for (Field field : Minecraft.class.getDeclaredFields())
            if (field.getType() == Minecraft.class && java.lang.reflect.Modifier.isStatic(field.getModifiers()))
                singleton = field;
        if (singleton == null) throw new NoSuchFieldException("Minecraft singleton");
        singleton.setAccessible(true);
        Object beforeMinecraft = singleton.get(null);
        HologramLibraryClient client = HologramLibraryClient.INSTANCE;
        NBTTagCompound beforeConfig = client.config();
        try {
            Minecraft minecraft = (Minecraft) unsafe.allocateInstance(Minecraft.class);
            net.minecraft.client.gui.FontRenderer font = (net.minecraft.client.gui.FontRenderer) unsafe
                .allocateInstance(net.minecraft.client.gui.FontRenderer.class);
            int[] widths = new int[256];
            java.util.Arrays.fill(widths, 6);
            byte[] glyphs = new byte[65536];
            java.util.Arrays.fill(glyphs, (byte) 7);
            field(net.minecraft.client.gui.FontRenderer.class, "charWidth").set(font, widths);
            field(net.minecraft.client.gui.FontRenderer.class, "glyphWidth").set(font, glyphs);
            font.FONT_HEIGHT = 9;
            minecraft.fontRenderer = font;
            minecraft.theWorld = (WorldClient) unsafe.allocateInstance(WorldClient.class);
            singleton.set(null, minecraft);
            HologramScreen screen = (HologramScreen) unsafe.allocateInstance(HologramScreen.class);
            field(HologramMuiCanvasScreen.class, "fields").set(screen, new ArrayList<>());
            HologramUiModules ui = new HologramUiModules(screen);
            screen.ui = ui;
            field(net.minecraft.client.gui.GuiScreen.class, "fontRendererObj").set(screen, font);
            overlappingSceneTooltip(ui);
            field(HologramUiSession.class, "state").set(ui.session, new HologramState(new NBTTagCompound()));
            NBTTagCompound config = new NBTTagCompound();
            config.setBoolean("admin", true);
            config.setLong("configRevision", 41);
            config.setInteger("permissionGroupsVersion", HologramLibraryPermissions.VERSION);
            config.setInteger("uploadKiB", 128);
            config.setInteger("downloadKiB", 512);
            config.setInteger("maxUploads", 10);
            config.setTag(
                "permissionGroups",
                HologramLibraryPermissions.defaults(10)
                    .tag());
            field(HologramLibraryClient.class, "config").set(client, config);
            ui.library.openLibraryAdmin();
            HologramLibraryAdminEditor editor = ui.library.adminEditor();
            SimpleAssert.that(editor != null, "production library entry creates permission editor");
            ui.library.openLibraryAdmin();
            SimpleAssert.that(
                ui.library.adminEditor() == editor,
                "reopening the retained ADMIN handler keeps the same field owner");
            HologramEditorNativeLibraryDialogs dialogs = new HologramEditorNativeLibraryDialogs(ui);
            Class<?> kind = Class.forName(HologramEditorNativeLibraryDialogs.class.getName() + "$Kind");
            Method build = HologramEditorNativeLibraryDialogs.class.getDeclaredMethod("build", kind);
            build.setAccessible(true);
            ModularPanel panel = (ModularPanel) build.invoke(dialogs, kind.getEnumConstants()[3]);
            Map<String, List<IWidget>> targets = (Map<String, List<IWidget>>) field(
                HologramEditorShell.class,
                "targets").get(ui.shell);
            SimpleAssert.that(panel.disablePanelsBelow(), "production ADMIN owns the modal root");
            SimpleAssert.that(
                editor.upload.nativeOwned() && editor.download.nativeOwned() && editor.quota.nativeOwned(),
                "the real ADMIN panel adopts editor fields instead of stale scalar copies");
            SimpleAssert.that(
                targets.containsKey("library.permissions.member") && targets.containsKey("library.permissions.name"),
                "native group name and UUID inputs are part of the actual dialog tree");
            click(targets, "library.permissions.action.18002");
            ((HologramMuiTextField) field(HologramLibraryAdminEditor.class, "name").get(editor)).setText("玩家组");
            editor.quota.setText("2");
            click(targets, "library.permissions.action.18005");
            UUID member = UUID.randomUUID();
            HologramMuiTextField memberField = (HologramMuiTextField) field(HologramLibraryAdminEditor.class, "member")
                .get(editor);
            memberField.setText(member.toString());
            click(targets, "library.permissions.action.18006");
            click(targets, "control.210");
            SimpleAssert
                .that(client.configSavePending(), "real native save button reaches the actual client write owner");
            NBTTagCompound draft = editor.state();
            HologramLibraryPermissions saved = HologramLibraryPermissions
                .read(draft.getTagList("permissionGroups", 10));
            SimpleAssert.that(
                !saved.effective(member).download && saved.effective(member).quota == 2,
                "native group capability, quota, name and member controls submit one draft");
            NBTTagCompound ack = (NBTTagCompound) config.copy();
            ack.setString("op", "config");
            ack.setLong("configRevision", 42);
            ack.setTag("permissionGroups", saved.tag());
            ack.setString(
                "configRequestId",
                String.valueOf(field(HologramLibraryClient.class, "pendingConfigRequestId").get(client)));
            Method receive = HologramLibraryClient.class.getDeclaredMethod("receive", NBTTagCompound.class);
            receive.setAccessible(true);
            receive.invoke(client, ack);
            editor.tick();
            SimpleAssert.that(
                !client.configSavePending() && editor.state()
                    .getLong("configRevision") == 42,
                "matched server acknowledgement refreshes the same native fields and revision");
            click(targets, "library.permissions.action.18001");
            memberField.setText(member.toString());
            click(targets, "library.permissions.action.18007");
            HologramLibraryPermissions removed = HologramLibraryPermissions.read(
                editor.state()
                    .getTagList("permissionGroups", 10));
            SimpleAssert.eq(
                HologramLibraryPermissions.DEFAULT,
                removed.effective(member).id,
                "native member removal returns UUID to default policy");
            click(targets, "library.permissions.action.18003");
            SimpleAssert.eq(
                1,
                editor.state()
                    .getTagList("permissionGroups", 10)
                    .tagCount(),
                "native group deletion keeps the default");
            ack.setLong("configRevision", 43);
            receive.invoke(client, ack);
            SimpleAssert.that(
                !editor.canSave() && editor.state()
                    .getLong("configRevision") == 42,
                "concurrent server broadcast leaves editable snapshot intact and disables stale native save");
            minecraft.theWorld = null;
            click(targets, "modal.close");
            SimpleAssert.that(
                !ui.library.libraryAdminDrawer,
                "actual native ADMIN close does not rely on a background panel tick or dedicated-server context");
            projectionDiscardClosesModalBeforeHandoff(unsafe, minecraft, screen, ui, targets);
        } finally {
            field(HologramLibraryClient.class, "config").set(client, beforeConfig);
            field(HologramLibraryClient.class, "configWritePending").set(client, false);
            singleton.set(null, beforeMinecraft);
        }
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static void projectionDiscardClosesModalBeforeHandoff(sun.misc.Unsafe unsafe, Minecraft minecraft,
        HologramScreen screen, HologramUiModules ui, Map<String, List<IWidget>> targets) throws Exception {
        minecraft.currentScreen = screen;
        HologramUiDeferredAction queue = new HologramUiDeferredAction();
        field(HologramMuiScreen.class, "deferredAction").set(screen, queue);
        NBTTagCompound proposal = new NBTTagCompound();
        proposal.setString("op", "switchEditorWorkspace");
        proposal.setString("editorWorkspace", "blueprint");
        proposal.setString("sourceSwitchNonce", "first");
        NBTTagCompound state = new NBTTagCompound();
        state.setString("session", "projectionFixture");
        state.setString("editorWorkspace", "projection");
        state.setBoolean("discardConfirmationRequired", true);
        state.setTag("discardTargetAction", proposal);
        field(HologramUiSession.class, "state").set(ui.session, new HologramState(state));
        ui.library.acceptSourceSwitchProposal();

        HologramEditorNativeLibraryDialogs dialogs = new HologramEditorNativeLibraryDialogs(ui);
        Class<?> kind = Class.forName(HologramEditorNativeLibraryDialogs.class.getName() + "$Kind");
        Method build = HologramEditorNativeLibraryDialogs.class.getDeclaredMethod("build", kind);
        build.setAccessible(true);
        ModularPanel discard = (ModularPanel) build.invoke(dialogs, Enum.valueOf((Class) kind, "DISCARD"));
        // Bind the actual built modal to MUI's real panel stack. Only the window/GL attachment is omitted.
        com.cleanroommc.modularui.screen.ModularScreen nativeScreen = (com.cleanroommc.modularui.screen.ModularScreen) unsafe
            .allocateInstance(com.cleanroommc.modularui.screen.ModularScreen.class);
        ModularPanel base = new ModularPanel("workspace_fixture");
        com.cleanroommc.modularui.screen.PanelManager manager = new com.cleanroommc.modularui.screen.PanelManager(
            nativeScreen,
            base);
        field(com.cleanroommc.modularui.screen.ModularScreen.class, "panelManager").set(nativeScreen, manager);
        ((List<ModularPanel>) field(manager.getClass(), "panels").get(manager)).add(discard);
        field(ModularPanel.class, "screen").set(discard, nativeScreen);
        field(ModularPanel.class, "state").set(discard, ModularPanel.State.OPEN);
        field(com.cleanroommc.modularui.widget.AbstractWidget.class, "valid").setBoolean(discard, true);
        List<String> sent = new ArrayList<>();
        field(HologramUiSession.class, "tutorialSink")
            .set(ui.session, (java.util.function.BiConsumer<String, NBTTagCompound>) (op, request) -> {
                SimpleAssert.that(!manager.hasOpenPanel(discard), "source modal must leave MUI stack before routing");
                SimpleAssert.that(request.getBoolean("confirmDiscard"), "actual reviewed discard reaches dispatch");
                sent.add(op + ":" + request.getString("sourceSwitchNonce"));
            });
        click(targets, "control.224");
        SimpleAssert.that(manager.hasOpenPanel(discard) && sent.isEmpty(), "switch is not run inside mouse dispatch");
        ui.session.state().data.getCompoundTag("discardTargetAction")
            .setString("sourceSwitchNonce", "new");
        ui.library.acceptSourceSwitchProposal();
        queue.run(true);
        SimpleAssert
            .that(manager.hasOpenPanel(discard) && sent.isEmpty(), "superseded consent cannot switch workspace");
        click(targets, "control.224");
        click(targets, "control.224");
        queue.run(true);
        queue.run(true);
        SimpleAssert.eq(
            java.util.Collections.singletonList("switchEditorWorkspace:new"),
            sent,
            "one fresh confirmation, no duplicate submit or close-triggered cancellation");
        SimpleAssert.that(
            !discard.isOpen() && !manager.hasOpenPanel(discard) && !ui.library.discardReview(),
            "old source has no modal shade / input blocker after the handoff");
    }

    @SuppressWarnings("unchecked")
    private static void overlappingSceneTooltip(HologramUiModules ui) throws Exception {
        // Exercise the real post-projection hit tests and scene collector. No rendering or GL.
        var owner = MiaoVisonLiteRenderer.class;
        var renderer = field(HologramRenderer.class, "EDITOR").get(null);
        var outlines = (Map<String, double[][]>) field(owner, "structureBoxes").get(renderer);
        var hints = (Map<String, double[][]>) field(owner, "hintBoxes").get(renderer);
        var presented = field(owner, "presentedState");
        var camera = field(owner, "presentedFrame");
        SimpleAssert.that(
            outlines.isEmpty() && hints.isEmpty() && presented.get(renderer) == null && camera.get(renderer) == null,
            "overlap fixture has a fresh presentation owner");
        NBTTagCompound row = new NBTTagCompound();
        row.setString("id", "s");
        row.setString("name", "shell");
        var rows = new net.minecraft.nbt.NBTTagList();
        rows.appendTag(row);
        var state = new HologramState(new NBTTagCompound());
        state.data.setTag("structures", rows);
        var session = field(HologramUiSession.class, "state");
        Object previous = session.get(ui.session);
        var frame = new HologramEditorCameraFrame(0, 0, 64, 30, 0, 0, 1, 0, 0, 0, 2);
        var gizmo = new HologramGizmo();
        gizmo.project(32, 15, 0, 0, frame.scale);
        double[][] points = new double[8][];
        for (int i = 0; i < 8; i++) points[i] = frame.project(1 + (i & 1), i >> 1 & 1, i >> 2);
        var overlay = new HologramEditorAnnotationOverlay(ui);
        var axis = java.util.Collections.singletonList("axis");
        var beforeTooltip = ui.canvas.tooltip;
        try (var space = ui.canvas.nativeSceneSpace(64, 30, frame.coordinates)) {
            presented.set(renderer, state);
            camera.set(renderer, frame);
            session.set(ui.session, state);
            ui.canvas.tooltip = axis;
            for (int mask = 0; mask < 4; mask++) {
                hints.clear();
                outlines.clear();
                var lines = new ArrayList<>(axis);
                if ((mask & 1) != 0) {
                    hints.put("H", points);
                    lines.add("提示区 H");
                }
                if ((mask & 2) != 0) {
                    outlines.put("s", points);
                    lines.add("shell · 点击边缘整选");
                }
                for (int x = 44; x <= 52; x++) {
                    SimpleAssert.eq(0, gizmo.pick(x, 15), "X axis overlaps projected edge");
                    overlay.drawScene(x, 15);
                    SimpleAssert.eq(lines, overlay.tooltipLines(), "scene owns ordered axis, hint and outline");
                    SimpleAssert.eq(1, axis.size(), "scene never mutates the immutable axis source");
                    overlay.drawScene(-1, 15);
                    SimpleAssert.that(
                        overlay.tooltipLines()
                            .isEmpty(),
                        "no previous-frame lines outside viewport");
                }
            }
        } finally {
            hints.clear();
            outlines.clear();
            camera.set(renderer, null);
            presented.set(renderer, null);
            session.set(ui.session, previous);
            ui.canvas.tooltip = beforeTooltip;
        }
        System.out.println("OVERLAP_PASS layouts=4 sharedPoints=36 framePairs=36");
    }

    private static void click(Map<String, List<IWidget>> targets, String key) {
        List<IWidget> widgets = targets.get(key);
        SimpleAssert.that(widgets != null && !widgets.isEmpty(), "native target exists: " + key);
        ButtonWidget<?> button = (ButtonWidget<?>) widgets.get(widgets.size() - 1);
        button.playClickSound(false);
        button.onMousePressed(0);
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
