// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.util.StatCollector;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.utils.Alignment;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.miaoui.client.V9TextInk;
import com.miaokatze.miaoui.core.UiBehaviors;

/** Paints the editor's paper controls directly on the world HUD. No GUI or input ownership. */
final class HologramDockPainter {

    private static final Action[] BUTTONS = { Action.FOLD, Action.PLANE, Action.LOWER, Action.RAISE, Action.FOCUS,
        Action.ISO, Action.TOP, Action.ROTATE, Action.SLICE, Action.UNLOCK, Action.PRIMARY, Action.ADJUST, Action.SPIN,
        Action.REMOVE, Action.COPY, Action.PASTE, Action.UNDO, Action.REDO, Action.SNAP, Action.STRUCTURE, Action.GROUP,
        Action.UNGROUP, Action.CENTER, Action.CROSSING, Action.STEP, Action.REPEAT, Action.SITE_OVERVIEW,
        Action.SITE_CHANNEL, Action.SITE_HATCH, Action.SITE_DIFFERENCE, Action.SITE_GROUP, Action.SITE_NEXT,
        Action.SITE_BACK, Action.SITE_STEP, Action.SITE_APPLY, Action.SITE_LEAVE, Action.SITE_REVIEW };

    private HologramDockPainter() {}

    static void draw(HologramDockFace face, int x, int y, int screenWidth, int screenHeight, boolean tip) {
        withTheme(() -> {
            paint(face, x, y);
            if (tip && face.hover != Action.NONE) tooltip(face, x, y, screenWidth, screenHeight);
        });
    }

    static void withTheme(Runnable paint) {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glColor4f(1, 1, 1, 1);
            V9TextInk.withWeight("zh_CN".equals(Minecraft.getMinecraft().gameSettings.language), paint);
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static void paint(HologramDockFace face, int x, int y) {
        boolean dragging = face.pressed == Action.HEADER;
        boolean header = face.hover == Action.HEADER;
        String state = text(
            face.structureActive ? "structure.active" : face.editing ? "editing" : "state." + face.context);
        if (face.groupSize > 0 && face.count > 1)
            state = text("group.count").replace("%s", Integer.toString(face.groupSize)) + " / " + face.count;
        else if (face.count > 1) state += " ×" + face.count;
        if (face.collapsed) {
            boolean hover = face.hover == Action.FOLD, down = face.pressed == Action.FOLD;
            (hover || down ? HologramEditorTheme.button(true, down, hover) : HologramEditorTheme.PANEL)
                .draw((float) x, y, face.width(), face.height());
            HologramEditorIcons.draw("collapse-left", x + 6, y + 5, 12, false, true, down, hover);
            if (face.planeY >= 0) {
                String detail = state + "  Y" + face.planeY;
                if (Minecraft.getMinecraft().fontRenderer.getStringWidth(detail) < face.width() - 26) state = detail;
            }
            label(state, x + 21, y, face.width() - 26, face.height(), HologramEditorTheme.TITLE);
            return;
        }
        HologramEditorTheme.PANEL.draw((float) x, y, face.width(), face.height());
        HologramEditorIcons.draw(
            dragging || header ? "move" : face.canUnlock ? "pin" : "structure",
            x + 8,
            y + 7,
            12,
            false,
            true,
            dragging,
            header);
        label(
            state,
            x + 24,
            y + 5,
            93,
            16,
            face.canUnlock ? HologramEditorTheme.PAPER_NEXT : HologramEditorTheme.TITLE);
        int[] at = face.anchor;
        String position = at == null ? text(face.canRotate ? "target" : "pan")
            : "X " + at[0] + "    Y " + at[1] + "    Z " + at[2];
        if (at != null && Minecraft.getMinecraft().fontRenderer.getStringWidth(position) > 126)
            position = at[0] + ", " + at[1] + ", " + at[2];
        UiBehaviors.drawFittedSingleLine(
            position,
            x + 8,
            y + 22,
            128,
            14,
            HologramEditorTheme.TEXT,
            false,
            Alignment.CenterLeft,
            false);
        GuiDraw.drawRect(x + 7, y + 38, 130, 1, HologramEditorTheme.PALETTE.divider());
        for (Action action : BUTTONS) {
            if (face.width(action) > 0) button(face, action, x + face.left(action), y + face.top(action));
        }
        if ("SITE".equals(face.context)) {
            if ("OVERVIEW".equals(face.sitePage) || "DIFFERENCE".equals(face.sitePage)) {
                label(face.siteLine, x + 8, y + 82, 128, 16, HologramEditorTheme.TEXT);
                label(face.siteDetail, x + 8, y + 101, 128, 16, HologramEditorTheme.MUTED);
            }
            return;
        }
        String hint = face.canPrimary ? withKey("exit", face.toggleKey) : waiting(face, false);
        if (face.canPrimary && Minecraft.getMinecraft().fontRenderer.getStringWidth(hint) > 126)
            hint = text("exitShort");
        if (face.structureActive) hint = text("tip.structureActive");
        else if (face.editing) hint = text(face.message);
        label(hint, x + 8, y + 105, 128, 13, HologramEditorTheme.MUTED);
    }

    private static void button(HologramDockFace face, Action action, int x, int y) {
        boolean enabled = face.enabled(action), hover = face.hover == action && enabled;
        boolean down = face.pressed == action && hover;
        boolean active = action == Action.SNAP && face.snap || action == Action.PLANE && face.planeY >= 0
            || action == Action.SLICE && face.slice
            || action == Action.STRUCTURE && face.structureActive
            || "SITE".equals(face.context) && action.name()
                .equals("SITE_" + face.sitePage);
        boolean primary = (action == Action.PRIMARY || action == Action.ADJUST && face.editing) && enabled && !down;
        int w = face.width(action), h = face.height(action);
        GL11.glColor4f(1, 1, 1, 1);
        HologramEditorNativeTheme.background(enabled, active || down, hover && !down, primary)
            .draw((float) x, y, w, h);
        if (down) y++;
        String icon = switch (action) {
            case FOLD -> "collapse-right";
            case PLANE -> "layer";
            case ROTATE -> "rotate";
            case SLICE -> "xray";
            case PRIMARY -> switch (face.context) {
                    case "MOVING", "CUT_MOVING" -> "pin";
                    case "LOCKED" -> "material";
                    case "WORKSPACE" -> "library";
                    default -> "select";
                };
            default -> null;
        };
        if (icon != null) {
            int left = action == Action.FOLD ? (w - 12) / 2 : 5;
            HologramEditorIcons.draw(icon, x + left, y + (h - 12) / 2, 12, primary, enabled, active || down, hover);
            if (action == Action.FOLD) return;
        }
        String title = switch (action) {
            case SITE_OVERVIEW, SITE_DIFFERENCE, SITE_CHANNEL, SITE_HATCH, SITE_LEAVE, SITE_REVIEW, SITE_APPLY -> text(
                action.name());
            case SITE_GROUP -> face.siteAux;
            case SITE_NEXT -> face.siteNext;
            case SITE_BACK -> "‹";
            case SITE_STEP -> "›";
            case PLANE -> face.planeY >= 0 ? text("fixed") + " " + face.planeY : text("plane");
            case LOWER -> "-";
            case RAISE -> "+";
            case FOCUS -> text("focus");
            case ISO -> text("iso");
            case TOP -> text("top");
            case ROTATE, SPIN -> text("rotate");
            case STRUCTURE -> text(
                face.structureActive ? "structure.done" : face.editing ? "structure.short" : "structure");
            case CENTER -> text("center");
            case CROSSING -> text("crossing");
            case STEP -> switch (face.step) {
                    case "×1" -> text("span");
                    case "+2" -> text("gap");
                    default -> text("step").replace("%s", face.step);
                };
            case GROUP -> text("group");
            case UNGROUP -> text("ungroup");
            case REPEAT -> text("repeat");
            case ADJUST -> text(face.pending ? "cancel" : face.editing ? "done" : "adjust");
            case REMOVE, COPY, PASTE, UNDO, REDO, SNAP -> text(
                action.name()
                    .toLowerCase(java.util.Locale.ROOT));
            case SLICE -> text("slice");
            case UNLOCK -> text("unlock");
            case PRIMARY -> text("primary." + face.context);
            default -> "";
        };
        var palette = HologramEditorTheme.PALETTE;
        int ink = !enabled ? palette.textDisabled() : primary ? palette.textOnPrimary() : palette.textOnButton();
        int inset = icon == null ? 2 : 18;
        UiBehaviors.drawFittedSingleLine(title, x + inset, y, w - inset - 2, h, ink, false, Alignment.Center);
    }

    private static String waiting(HologramDockFace face, boolean detail) {
        return switch (face.context) {
            case "AREA", "CUT_SELECTION", "DEMOLITION" -> text(detail ? "tip.corners" : "wait.corners");
            case "POLYGON" -> text(detail ? "tip.setHeight" : "wait.polygon");
            case "MOVING", "CUT_MOVING" -> text("wait.target");
            default -> text("wait.ready");
        };
    }

    static String help(HologramDockFace face) {
        return switch (face.hover) {
            case SITE_GROUP, SITE_NEXT, SITE_BACK, SITE_STEP, SITE_APPLY -> face.siteDetail;
            case SITE_DIFFERENCE -> "DIFFERENCE".equals(face.sitePage) && face.siteImpactExtent != null
                ? face.siteImpactExtent
                : text("tip.SITE_DIFFERENCE");
            case SITE_OVERVIEW, SITE_CHANNEL, SITE_HATCH, SITE_LEAVE, SITE_REVIEW -> text("tip." + face.hover.name());
            case HEADER -> text("drag");
            case FOLD -> text(face.collapsed ? "expand" : "collapse");
            case PLANE -> withKey(face.planeY >= 0 ? "tip.fixed" : "tip.plane", face.planeKey);
            case LOWER, RAISE -> {
                if (face.planeY < 0) yield withKey("tip.plane", face.planeKey);
                if (!face.enabled(face.hover)) yield text("tip.limit");
                yield text(face.hover == Action.LOWER ? "tip.lower" : "tip.raise") + " · " + text("tip.layer");
            }
            case FOCUS -> text("tip.focus");
            case ISO -> text("tip.iso");
            case TOP -> text("tip.top");
            case ROTATE, SPIN -> text("tip.rotate");
            case ADJUST -> text(face.pending ? "tip.cancel" : face.editing ? "tip.done" : "tip.adjust");
            case STRUCTURE -> text(
                face.structureActive ? "tip.structureActive"
                    : face.structureAvailable ? "tip.structure" : "tip.noStructure");
            case CENTER, CROSSING -> text(
                !face.selected ? "pick" : face.hover == Action.CENTER ? "tip.center" : "tip.crossing");
            case STEP -> text(face.selected ? "tip.step" : "pick");
            case GROUP, UNGROUP -> text("tip.group");
            case REPEAT -> text("tip.REPEAT");
            case COPY -> text(face.copy || !face.selected ? "tip.copy" : "tip.restricted");
            case REMOVE, PASTE, UNDO, REDO, SNAP -> text(
                "tip." + face.hover.name()
                    .toLowerCase(java.util.Locale.ROOT));
            case SLICE -> text("tip.slice");
            case UNLOCK -> text(
                face.count > 1 ? "tip.keep" : "CUT_LOCKED".equals(face.context) ? "tip.move" : "tip.unlock");
            case PRIMARY -> face.canPrimary ? text("tip." + face.context) : waiting(face, true);
            default -> "";
        };
    }

    /** Prefer the outer edge; keep the hovered control uncovered even on the smallest HUD. */
    private static void tooltip(HologramDockFace face, int x, int y, int screenWidth, int screenHeight) {
        String message = face.collapsed && screenHeight < face.expandedHeight() ? text("drag") : help(face);
        int width = Math.min(screenWidth, Minecraft.getMinecraft().fontRenderer.getStringWidth(message) + 16);
        int height = 21, left = x - width - 4, top = y + face.top(face.hover);
        if (left < 0) {
            left = x + face.width() + 4;
            if (left + width > screenWidth) {
                left = Math.min(x, screenWidth - width);
                top = top >= height + 2 ? top - height - 2 : top + face.height(face.hover) + 2;
            }
        }
        top = Math.max(0, Math.min(top, screenHeight - height));
        GL11.glColor4f(1, 1, 1, 1);
        face.tooltipTop = top;
        HologramEditorTheme.PANEL.draw((float) left, top, width, height);
        label(message, left + 7, top, width - 14, height, HologramEditorTheme.TEXT);
    }

    static void label(String title, int x, int y, int w, int h, int ink) {
        UiBehaviors.drawFittedSingleLine(title, x, y, w, h, ink, false, Alignment.CenterLeft);
    }

    private static String text(String suffix) {
        return StatCollector.translateToLocal("gtmb.hologram.dock." + suffix);
    }

    private static String withKey(String suffix, String key) {
        return text(suffix).replace("%s", key);
    }
}
