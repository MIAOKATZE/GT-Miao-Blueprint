// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;

import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.common.Loader;

/** Contextual world guidance shares one centered, width-bounded top panel. */
final class HologramWorldGuide {

    static final class RenderWitness {

        final int centerX, top, width, height;
        final List<String> rows;

        RenderWitness(int centerX, int top, int width, int height, List<String> rows) {
            this.centerX = centerX;
            this.top = top;
            this.width = width;
            this.height = height;
            this.rows = java.util.Collections.unmodifiableList(new ArrayList<>(rows));
        }
    }

    private static RenderWitness lastRenderWitness;

    private static final Pattern KEYS = Pattern.compile(
        "Ctrl\\s*\\+\\s*(?:Shift\\s*\\+\\s*G|G|left-click|左[键鍵])|Shift\\s*\\+\\s*(?:click|点击|點擊)"
            + "|(?:Ctrl\\s*\\+\\s*Shift|Shift\\s*\\+\\s*Alt|Shift|Alt)\\s*\\+\\s*(?:right-click|right|右击|右键|右鍵)"
            + "|Ctrl\\s*\\+\\s*Shift|Ctrl\\s*\\+\\s*[ZYR]|Alt\\s*\\+\\s*(?:Up/Down|上下|滚轮|scroll)"
            + "|Shift(?:\\s*\\+\\s*(?:右击|右键|右鍵)|-right-click)|Alt-right-click"
            + "|Left/right|[Rr]ight-click|左键|右键|右鍵|右击|方向键|Arrows|\\b(?:Ctrl|Shift|Alt|Esc|Delete|B|V|R)\\b");

    private static final String[] AXES = { "↑ +Z   → -X", "↑ -X   → -Z", "↑ -Z   → +X", "↑ +X   → +Z" };

    private HologramWorldGuide() {}

    private static void drawNavigation(FontRenderer font, ScaledResolution screen) {
        var camera = HologramIsometricCamera.INSTANCE;
        if (!camera.active()) return;
        var frame = camera.navigationFrame();
        if (frame == null) return;
        String label = HologramClient.text("camera.views", "F Focus · Home ISO · End Top");
        String axes = AXES[(int) camera.nudgeYaw(frame) / 90];
        int axisWidth = font.getStringWidth(axes);
        int width = font.getStringWidth(label) + 14 + axisWidth;
        int x = (screen.getScaledWidth() - width) / 2;
        int y = screen.getScaledHeight() - 54;
        if (x < 5 || y < 100) return;
        var dock = HologramDock.INSTANCE;
        if (dock.visible()) {
            int[] box = HologramDockGuideBox.place(
                screen.getScaledWidth(),
                screen.getScaledHeight(),
                width + 10,
                16,
                y - 4,
                dock.x(),
                dock.y(),
                dock.face()
                    .width(),
                dock.shownHeight());
            if (box == null) return;
            x = box[0] + 5;
            y = box[1] + 4;
        }
        Gui.drawRect(x - 5, y - 4, x + width + 5, y + 12, 0x99000000);
        font.drawStringWithShadow(label, x, y, 0xD8E4ED);
        font.drawStringWithShadow(axes, x + width - axisWidth, y, 0x7FFFFF);
    }

    static void dockGuide(ScaledResolution screen, long now) {
        // One next step, not a duplicate of every dock control. Preserve the cut/selection/task HUD in its own modes.
        var dock = HologramDock.INSTANCE;
        var face = dock.face();
        if (face.structureActive || dock.showingTip()) return; // Context help and the structural Apply button take
                                                               // priority.
        String hint = face.guideKey();
        if (hint != null) {
            String fallback = switch (hint) {
                case "guide.moving" -> "Ctrl+left-click to lock, or choose Lock position in the sidebar.";
                case "guide.locked" -> "Adjust the preview, then choose Check materials in the sidebar.";
                case "guide.editing" -> "Shift+click to add · Ctrl+G to group · Ctrl+Shift+G to ungroup";
                default -> "Choose Place again in the sidebar to start a fresh preview.";
            };
            draw(java.util.Collections.singletonList(HologramClient.text("dock." + hint, fallback)), screen, true);
            return;
        }
        var cut = HologramCutClient.INSTANCE;
        NBTTagCompound selection = cut.selecting() ? cut.selectionSnapshot()
            : HologramClient.localAreaRenderSelection();
        String status = selection == null ? "" : selectionCursorText(selection);
        if (cut.cameraContext() && status.isEmpty()) status = cut.cameraStatus();
        if (status.isEmpty()) {
            var progress = HologramClientProgress.view("server", "");
            if (progress != null) status = HologramProgressView.summary(progress, now);
        }
        if (!status.isEmpty()) draw(java.util.Collections.singletonList(status), screen, true);
        else drawNavigation(Minecraft.getMinecraft().fontRenderer, screen);
    }

    static void clearRenderWitness() {
        lastRenderWitness = null;
    }

    static RenderWitness lastRenderWitness() {
        return lastRenderWitness;
    }

    static String selectionCursorKey(NBTTagCompound selection) {
        int pending = selection.getInteger("areaPendingCorner");
        if (pending == 1) return "worldGuideSelectionSecond";
        if (pending == 2) return "worldGuideSelectionFirst";
        if (selection.getIntArray("areaPoints").length == 6) return "worldGuideSelectionDone";
        return selection.getBoolean("areaMore") ? "worldGuideSelectionMore" : "worldGuideSelectionBoth";
    }

    static String selectionCursorText(NBTTagCompound selection) {
        if (selection.getBoolean("areaContinuous")) {
            String stage = selection.getBoolean("areaPolygonClosed")
                ? selection.getBoolean("areaPolygonHeightChosen") ? "continuousReady" : "continuousHeight"
                : "continuousLine";
            if (HologramIsometricCamera.INSTANCE.active()) stage += "Camera";
            return modeText(selection.getString("areaPolygonMode")) + " · "
                + String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(stage, "%s / %s"),
                    HologramSelectionInput.continuousLabel(),
                    HologramSelectionInput.continuousLabel());
        }
        if (HologramIsometricCamera.INSTANCE.active()) {
            return HologramClient
                .text(cameraSelectionKey(selection, HologramClient.controlHeld()), "Hold Ctrl to select");
        }
        String key = selectionCursorKey(selection);
        String fallback = "worldGuideSelectionSecond".equals(key) ? "Right: point 2"
            : "worldGuideSelectionFirst".equals(key) ? "Left: point 1"
                : "worldGuideSelectionDone".equals(key) ? "Selected"
                    : "worldGuideSelectionMore".equals(key) ? "More boxes · Left: point 1 · Right: point 2"
                        : "Left: point 1 · Right: point 2";
        return modeText(selection.getString("areaInputMode")) + " · " + HologramClient.text(key, fallback);
    }

    static String cameraSelectionKey(NBTTagCompound selection, boolean control) {
        if (selection.getIntArray("areaPoints").length == 6) return "camera.selectionDone";
        if (!control) return "camera.selectionHold";
        int pending = selection.getInteger("areaPendingCorner");
        if (pending == 1) return "camera.selectionSecond";
        if (pending == 2) return "camera.selectionFirst";
        return "camera.selectionBoth";
    }

    private static String modeText(String mode) {
        return HologramClient.text("selectionMode." + (mode.isEmpty() ? "replace" : mode), mode);
    }

    static void selectionGuide(List<String> lines, NBTTagCompound selection) {
        if (selection == null) return;
        boolean camera = HologramIsometricCamera.INSTANCE.active();
        String free = HologramSelectionInput.continuousLabel();
        if (selection.getBoolean("areaContinuous")) {
            boolean closed = selection.getBoolean("areaPolygonClosed");
            boolean height = selection.getBoolean("areaPolygonHeightChosen");
            String stage = !closed ? "guide.polygonVertices" : height ? "guide.polygonReady" : "guide.polygonHeight";
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(stage, "Left: polygon point · %s: finish"),
                    free));
            if (!closed) lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient
                        .text("guide.polygonCount", "Vertices %d · Click the first point to close (at least 3)"),
                    selection.getIntArray("areaPolygon").length / 3));
            lines.add(
                HologramClient.text("guide.selectionUndo", "Ctrl+Z: undo · Ctrl+Y: redo · Delete: remove last point"));
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    camera
                        ? HologramClient
                            .text("guide.polygonCamera", "Ctrl+left: vertex / height · %s / Esc: normal view")
                        : HologramClient.text(
                            "guide.selectionExit",
                            "Alt+wheel: depth · %s: isometric view · Esc: cancel selection"),
                    HologramIsometricCamera.INSTANCE.toggleLabel()));
            return;
        }
        boolean complete = selection.getIntArray("areaPoints").length == 6;
        lines.add(selectionCursorText(selection));
        if (complete) {
            lines.add(
                camera
                    ? HologramClient.text(
                        "guide.selectionConfirmCamera",
                        "Release Ctrl, Shift+left: confirm · Arrows: move · Alt+Up/Down: height")
                    : HologramClient
                        .text("guide.selectionConfirm", "Shift+right: confirm · Arrows: move · Alt+Up/Down: height"));
            if (HologramClient.controlHeld()) lines.add(
                HologramClient
                    .text("guide.selectionUndoEdit", "Ctrl+Z: undo · Ctrl+Y: redo · Delete: remove latest selection"));
            else if (HologramClient.shiftHeld()) lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(
                        "guide.selectionShiftEdit",
                        "Shift+Z: merge regions · Shift+%s: subtract polygon · Delete: remove latest selection"),
                    free));
            else lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(
                        "guide.selectionEdit",
                        "Z / Alt+Z: add / subtract · %s: polygon · Hold Shift / Ctrl for more controls"),
                    free));
        } else {
            lines.add(
                camera
                    ? HologramClient.text("guide.selectionCorners", "Hold Ctrl + left: point 1 · Ctrl + right: point 2")
                    : HologramClient.text("guide.selectionCornersNormal", "Left: point 1 · Right: point 2"));
            lines.add(
                String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text("guide.selectionStartPolygon", "%s: free polygon · Ctrl+Z: undo a point"),
                    free));
        }
        lines.add(
            camera
                ? String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text("guide.selectionCameraExit", "Alt+wheel: depth · %s / Esc: normal view"),
                    HologramIsometricCamera.INSTANCE.toggleLabel())
                : String.format(
                    java.util.Locale.ROOT,
                    HologramClient.text(
                        "guide.selectionNormalExit",
                        "Alt+wheel: depth · %s: isometric view · Esc: cancel selection"),
                    HologramIsometricCamera.INSTANCE.toggleLabel()));
    }

    static void drawSelectionCursor(NBTTagCompound selection, ScaledResolution resolution) {
        if (HologramIsometricCamera.INSTANCE.blocksWorldInput()) return;
        Minecraft mc = Minecraft.getMinecraft();
        String message = selectionCursorText(selection);
        int x = resolution.getScaledWidth() / 2 + 12, y = resolution.getScaledHeight() / 2 + 10;
        if (HologramIsometricCamera.INSTANCE.active() && Mouse.isCreated()) {
            x = Mouse.getX() * resolution.getScaledWidth() / mc.displayWidth + 12;
            y = resolution.getScaledHeight() - Mouse.getY() * resolution.getScaledHeight() / mc.displayHeight + 10;
        }
        x = Math.max(4, Math.min(x, resolution.getScaledWidth() - mc.fontRenderer.getStringWidth(message) - 6));
        y = Math.max(4, Math.min(y, resolution.getScaledHeight() - mc.fontRenderer.FONT_HEIGHT - 4));
        mc.fontRenderer.drawStringWithShadow(message, x, y, 0x7FFFFF);
    }

    static void draw(List<String> messages, ScaledResolution resolution) {
        draw(messages, resolution, false);
    }

    private static void draw(List<String> messages, ScaledResolution resolution, boolean docked) {
        Minecraft mc = Minecraft.getMinecraft();
        FontRenderer font = mc.fontRenderer;
        List<String> rows = new ArrayList<>();
        if (!docked && HologramClient.projectorWorld()) {
            HologramCutInput.Mode mode = HologramCutClient.INSTANCE.mode();
            String key = mode == HologramCutInput.Mode.CUT ? "mode"
                : mode == HologramCutInput.Mode.DEMOLITION ? "demolition" : "blueprint";
            String color = mode == HologramCutInput.Mode.DEMOLITION ? "\u00a7c"
                : mode == HologramCutInput.Mode.CUT ? "\u00a7e" : "\u00a7b";
            rows.add(
                color + String
                    .format(java.util.Locale.ROOT, HologramCutClient.text("currentMode"), HologramCutClient.text(key)));
        }
        for (int i = 0; i < messages.size(); i++) {
            String styled = highlight(messages.get(i), i == 0 ? "\u00a7b" : "\u00a77");
            rows.add(styled);
        }
        if (rows.isEmpty()) return;
        int width = 0;
        for (String row : rows) width = Math.max(width, font.getStringWidth(row));
        // Match GTSWN's TerminalBaubleController top hint card, including its fit-to-width/height font scale.
        int availableWidth = Math.max(1, resolution.getScaledWidth() - 20);
        int availableHeight = Math.max(20, resolution.getScaledHeight() / 3);
        float scale = Math.min(1, availableWidth / (float) (width + 20));
        scale = Math.min(scale, availableHeight / (float) (rows.size() * 11 + 12));
        // Leave room for Waila's standard top block tooltip without linking its optional renderer.
        boolean blockTooltip = Loader.isModLoaded("Waila") && mc.objectMouseOver != null
            && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK;
        int top = blockTooltip ? 40 : 8;
        int center = resolution.getScaledWidth() / 2;
        int drawnWidth = (int) Math.ceil((width + 16) * scale);
        int drawnHeight = (int) Math.ceil((rows.size() * 11 + 6) * scale);
        if (docked) {
            var dock = HologramDock.INSTANCE;
            // Reserve the bottom navigation strip. Prefer the top beside the dock, then below it.
            int bottom = resolution.getScaledHeight();
            if (bottom - 54 >= 100) bottom -= 60;
            int[] box = HologramDockGuideBox.place(
                resolution.getScaledWidth(),
                bottom,
                drawnWidth,
                drawnHeight,
                top,
                dock.x(),
                dock.y(),
                dock.face()
                    .width(),
                dock.shownHeight());
            if (box == null) {
                drawNavigation(font, resolution);
                return;
            }
            center = box[0] + drawnWidth / 2;
            top = box[1];
        }
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        try {
            drawNavigation(font, resolution);
            GL11.glTranslatef(center, top, 0);
            GL11.glScalef(scale, scale, 1);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            int half = (width + 16) / 2;
            Gui.drawRect(-half, 0, half, rows.size() * 11 + 6, 0x99000000);
            for (int i = 0; i < rows.size(); i++) {
                String row = rows.get(i);
                font.drawStringWithShadow(row, -font.getStringWidth(row) / 2, 4 + i * 11, 0xFFFFFF);
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
        lastRenderWitness = new RenderWitness(center, top, drawnWidth, drawnHeight, rows);
    }

    static String highlight(String message, String baseColor) {
        Matcher matcher = KEYS.matcher(message);
        StringBuffer highlighted = new StringBuffer();
        while (matcher.find()) matcher.appendReplacement(
            highlighted,
            Matcher.quoteReplacement("\u00a7e" + matcher.group() + "\u00a7r" + baseColor));
        matcher.appendTail(highlighted);
        return baseColor + highlighted;
    }
}
