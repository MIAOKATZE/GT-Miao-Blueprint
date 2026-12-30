// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.drawable.UITexture;

import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** Same slot coordinates in the inspector and the world palette. Inventory in display order, then markers. */
final class HologramHatchTray {

    static final int MARKERS = 36, COLUMNS = 9, WIDTH = 162, HEADER = 14, RECORDS = 39, BAG = 89;
    private static final int LAST = MARKERS - COLUMNS, THUMB = WIDTH / 4;
    private static final UITexture SLOT = surface(Surface.SLOT), HOVER = surface(Surface.SLOT_HOVER),
        TRACK = surface(Surface.SCROLLBAR_TRACK), HANDLE = surface(Surface.SCROLLBAR_THUMB);

    interface Model {

        boolean records();

        ItemStack item(int index);

        long count(int index);

        boolean selected(int index);

        void choose(int index);

        void mark(int from, int marker);

        void remove(int marker);
    }

    private int hovered = -1;

    java.util.List<String> tooltip(HologramHatchTrayModel model) {
        if (hovered < 0 || dragging) return java.util.Collections.emptyList();
        int index = hovered;
        var base = model.tooltip(index);
        if (base.isEmpty()) return base;
        var lines = new java.util.ArrayList<>(base);
        if (index >= MARKERS) lines.add(projectorOr("native.tray.remove", "右键移除记录"));
        else if (model.records() && HologramLocalControllerEdits.isNativeHatch(model.item(index)))
            lines.add(projectorOr("native.tray.drag", "拖到记录栏收藏"));
        lines.add(projectorOr("native.tray.repeat", "按住 Ctrl 连续替换"));
        return lines;
    }

    private static UITexture surface(Surface kind) {
        return V8ControlSurfaces.texture(HologramEditorTheme.SKIN, kind);
    }

    private int first, pressed = -1, grab = -1, downX, downY;
    private ItemStack payload;
    private boolean dragging;

    int height(boolean records) {
        return (records ? RECORDS : 0) + BAG;
    }

    int hit(int x, int y, boolean records) {
        if (x < 0 || x >= WIDTH || y < HEADER) return -1;
        if (records) {
            if (y < HEADER + 18) return MARKERS + first + x / 18;
            y -= RECORDS;
        }
        y -= HEADER;
        if (y >= 54 && y < 57 || y < 0 || y >= 75) return -1;
        return (y >= 57 ? 3 : y / 18) * COLUMNS + x / 18;
    }

    boolean scroll(int x, int y, int delta) {
        if (x < 0 || x >= WIDTH || y < 0 || y >= RECORDS || delta == 0) return false;
        first = Math.max(0, Math.min(LAST, first - Integer.signum(delta)));
        return true;
    }

    void press(Model model, int x, int y, int button) {
        cancel();
        boolean records = model.records();
        if (records && x >= 0 && x < WIDTH && y >= HEADER + 18 && y < RECORDS && button == 0) {
            int thumb = thumbX();
            grab = x >= thumb && x < thumb + THUMB ? x - thumb : THUMB / 2;
            drag(x, y);
            return;
        }
        int index = hit(x, y, records);
        if (index < 0) return;
        if (button == 1 && index >= MARKERS) model.remove(index - MARKERS);
        if (button != 0) return;
        ItemStack stack = model.item(index);
        if (stack == null) return;
        pressed = index;
        payload = stack.copy();
        downX = x;
        downY = y;
    }

    private int thumbX() {
        return Math.round((float) first * (WIDTH - THUMB) / LAST);
    }

    void drag(int x, int y) {
        if (grab >= 0) first = Math.max(0, Math.min(LAST, Math.round((float) (x - grab) * LAST / (WIDTH - THUMB))));
        else if (pressed >= 0 && Math.abs(x - downX) + Math.abs(y - downY) >= 4) dragging = true;
    }

    void release(Model model, int x, int y, int button) {
        if (button != 0) return;
        try {
            drag(x, y);
            if (pressed < 0 || !ItemStack.areItemStacksEqual(payload, model.item(pressed))) return;
            int end = hit(x, y, model.records());
            if (!dragging && end == pressed) model.choose(pressed);
            else if (dragging && end >= MARKERS && end != pressed) model.mark(pressed, end - MARKERS);
        } finally {
            cancel();
        }
    }

    void cancel() {
        pressed = grab = -1;
        dragging = false;
        payload = null;
    }

    void draw(Model model, int x, int y, int mx, int my, int z) {
        boolean records = model.records();
        // Foreground tooltips run after the widget-local mouse transform has been popped.
        hovered = hit(mx - x, my - y, records);
        if (records) {
            title(projectorOr("native.tray.records", "仓室记录"), x, y, WIDTH - 62);
            String range = (first + 1) + "–" + (first + COLUMNS) + "/" + MARKERS;
            var font = Minecraft.getMinecraft().fontRenderer;
            font.drawString(range, x + WIDTH - font.getStringWidth(range), y + 3, HologramEditorTheme.MUTED);
            row(model, MARKERS + first, x, y + HEADER, hovered, z);
            TRACK.draw((float) x, y + 33, WIDTH, 4);
            HANDLE.draw((float) x + thumbX(), y + 33, THUMB, 4);
            y += RECORDS;
        }
        title(projectorOr("native.tray.inventory", "物品栏"), x, y, WIDTH);
        for (int i = 0; i < 4; i++) row(model, i * COLUMNS, x, y + HEADER + i * 18 + (i == 3 ? 3 : 0), hovered, z);
        if (dragging && payload != null) GuiDraw.drawItem(payload, mx - 8, my - 8, 16, 16, z + 100);
    }

    private static void title(String title, int x, int y, int w) {
        HologramDockPainter.label(title, x + 1, y, w - 1, HEADER, HologramEditorTheme.TITLE);
    }

    private void row(Model model, int index, int x, int y, int hover, int z) {
        for (int i = 0; i < COLUMNS; i++, index++, x += 18) {
            GL11.glColor4f(1, 1, 1, 1);
            (hover == index ? HOVER : SLOT).draw((float) x, y, 18, 18);
            if (model.selected(index) || dragging && hover == index && index >= MARKERS)
                GuiDraw.drawRect(x + 1, y + 1, 16, 16, 0x7767e6ec);
            var stack = model.item(index);
            if (stack == null) continue;
            GuiDraw.drawItem(stack, x + 1, y + 1, 16, 16, z);
            long amount = model.count(index);
            if (index < MARKERS && amount == 1) continue;
            String count = amount < 0 ? "…" : amount > 999 ? "999+" : Long.toString(amount);
            var font = Minecraft.getMinecraft().fontRenderer;
            GL11.glPushMatrix();
            try {
                GL11.glTranslatef(x + 17, y + 10, 210);
                GL11.glScalef(.75f, .75f, 1);
                font.drawStringWithShadow(count, -font.getStringWidth(count), 0, amount == 0 ? 0xff9999 : 0xffffff);
            } finally {
                GL11.glPopMatrix();
            }
        }
    }
}
