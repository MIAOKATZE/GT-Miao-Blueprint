// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.hud.InsetFrustum;
import com.miaokatze.miaokatzecore.client.camera.hud.VoxelInset;
import com.miaokatze.miaokatzecore.client.camera.hud.WorldInset;

/** Independent dimension camera. The inset only edits the same local projection as the primary view. */
final class HologramMiniature implements CameraOverlay {

    private static final int W = 448, H = 252;
    private static final HologramPreviewPose IDENTITY = new HologramPreviewPose();
    private static final double ELEVATION = Math.atan(Math.sqrt(.5));
    private final VoxelInset view = new VoxelInset(W, H);
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private HologramMiniModel model;
    private HologramIsoSite site;
    private final WorldInset texture = new WorldInset(W, H);
    private final int[] pickBuffer = new int[W * H];
    private int lastCompiled = -1;
    private HologramIsoSite.Page lastPage;
    private int left, top, width, height, layer = Integer.MAX_VALUE, selected = -1;
    private int startX, startY, dragX, dragY, dx, dz, pressed = -1, button;
    private double yaw = Math.PI / 4, pitch = ELEVATION, zoom = 1, panX, panZ, panY;
    private boolean dirty = true, folded, moving, enlarged, interactive, dragged;

    void deactivate() {
        cancel();
        enlarged = false;
        moving = false;
        folded = false;
        interactive = false;
    }

    int panelTop() {
        return sideWidth() > 0 ? 24 : top + (folded ? 30 : height + 62);
    }

    int sideWidth() {
        return enlarged && left >= 112 ? left - 12 : 0;
    }

    private boolean editingCarried() {
        return interactive && site == null && HologramIsoStructure.INSTANCE.active();
    }

    boolean shrink() {
        if (!enlarged) return false;
        enlarged = false;
        cancel();
        return true;
    }

    private long renderedAt, openedAt, waitingSince;
    private int redraws;
    private HologramPlacementQueue.Spot start;
    private HologramMiniModel gesture;

    void close() {
        cancel();
        texture.close();
        model = null;
        site = null;
    }

    private static String text(String suffix) {
        return HologramClient.text("field." + suffix, suffix);
    }

    void draw(int w, int h, int x, int y, long now, float partial) {
        if (openedAt == 0) openedAt = now;
        left = 8;
        if (gesture == null && com.miaokatze.gtmb.hologram.HologramAnimationConfig.enabled()) left -= (int) Math.round(
            6 * (1 - com.miaokatze.miaokatzecore.client.camera.hud.FloatingDock.ease(now - openedAt, 150_000_000L)));
        interactive = HologramFieldScreen.open();
        int compactWidth = Math.min(Math.max(124, Math.min(196, w / 4)), Math.min(w / 2 - 22, (h - 104) * W / H));
        int margin = HologramDockFace.WIDTH + 18;
        int room = Math.min(w - 2 * margin - 12, (h - 102) * W / H);
        if (room <= compactWidth + 12) room = Math.min(w - margin - 22, (h - 102) * W / H);
        var target = HologramIsoSite.get();
        boolean palette = interactive && (target == null ? HologramIsoStructure.INSTANCE.active()
            : target.page == HologramIsoSite.Page.CHANNEL || target.page == HologramIsoSite.Page.HATCH);
        // Reserve space for the clickable list beside the picture, or one row below it on narrow displays.
        int beside = w - margin - 12 - 112;
        if (palette) {
            int stacked = (h - 174) * W / H;
            compactWidth = Math.min(compactWidth, stacked);
            room = beside >= compactWidth ? Math.min(room, beside) : Math.min(room, stacked);
        }
        width = interactive && enlarged ? Math.max(compactWidth, room) : compactWidth;
        height = width * H / W;
        top = 8;
        if (interactive && enlarged) {
            left = Math.max(8, Math.min((w - width - 12) / 2, w - margin - width - 12));
            if (palette && beside >= width) left = Math.max(112, left);
            if (!palette || left >= 112) top = Math.max(24, (h - height - 58) / 2);
        }
        if (width < 80) return;
        var state = target == null ? local.heldPreview(Minecraft.getMinecraft()) : target.displayed();
        // Keep the last presented framing during a short native recalculation. Editing is suspended.
        if (target == null || target != site || state != null || model == null) waitingSince = 0;
        else if (waitingSince == 0) waitingSince = now;
        if (waitingSince != 0 && now - waitingSince < 1_200_000_000L) {
            cancel();
            model.ready = false;
            dirty = true;
            HologramDockPainter.withTheme(() -> paint(x, y));
            return;
        }
        var pose = target == null ? local.previewPose() : IDENTITY;
        if (site != target || model != null && (model.source != state || model.pose != pose)) {
            cancel();
            model = null;
            selected = -1;
            moving = false;
            if (site != target || target == null) {
                reset();
                layer = Integer.MAX_VALUE;
            }
        }
        site = target;
        if (!local.locked() || editingCarried()) moving = false;
        if (!folded && state != null) {
            if (model == null) {
                model = new HologramMiniModel(state, pose);
                layer = Math.max(model.bounds[1], Math.min(model.bounds[4], layer));
                dirty = true;
            }
            if (site != null && site.page == HologramIsoSite.Page.HATCH) {
                var cell = site.editor.selectedCell();
                int index = cell == null ? -1 : cell.index;
                if (selected != index) {
                    selected = index;
                    dirty = true;
                }
            }
            renderInset(now, partial);
        } else if (!folded) renderContext(partial);
        HologramDockPainter.withTheme(() -> paint(x, y));
    }

    private void renderInset(long now, float partial) {
        // Following the first-person crosshair can change the target every frame.
        if (model.ready && now - renderedAt < (interactive ? 33_000_000L : 66_000_000L)) return;
        int[] b = model.bounds;
        double side = Math.hypot(b[3] - b[0] + 1., b[5] - b[2] + 1.);
        double fullHeight = side * Math.sin(pitch) + (b[4] - b[1] + 1.) * Math.cos(pitch);
        // Include enough of the actual surroundings to orient even a single controller.
        double scale = zoom * Math.min(W / Math.max(10, side * 1.22), H / Math.max(7.5, fullHeight * 1.22));
        double u = (b[0] + b[3]) * .5 + panX, v = (b[1] + b[4]) * .5 + panY, w = (b[2] + b[5]) * .5 + panZ;
        var state = model.source;
        int[] anchor = site == null ? local.anchor() : null;
        if (site == null && anchor == null) {
            model.ready = false;
            return;
        }
        int ox = anchor == null ? model.pivot[0] : anchor[0] - state.data.getInteger("x");
        int oy = anchor == null ? model.pivot[1] : anchor[1] - state.data.getInteger("y");
        int oz = anchor == null ? model.pivot[2] : anchor[2] - state.data.getInteger("z");
        double cx = ox + u + .5, cy = oy + v + .5, cz = oz + w + .5;
        double ceiling = layer == b[4] ? Double.POSITIVE_INFINITY : oy + layer + 1.;
        var mesh = MiaoVisonLiteRenderer.nativeWorldMesh;
        var frustum = new InsetFrustum(cx, cy, cz, W * .5 / scale, H * .5 / scale, yaw, pitch, ceiling);
        int compiled = mesh.prepareInset(state, frustum);
        var page = editingCarried() ? HologramIsoSite.Page.HATCH : site == null ? null : site.page;
        boolean transformChanged = dirty || page != lastPage;
        boolean refresh = transformChanged || lastCompiled != compiled;
        boolean drawn = texture.render(cx, cy, cz, scale, yaw, pitch, ceiling, partial, refresh, () -> {
            if (compiled >= 0) mesh.drawInset(frustum, cx, cy, cz, partial);
            if (site != null) HologramIsoSiteOverlay.draw(site, cx, cy, cz);
        });
        if (drawn) {
            if (transformChanged) {
                view.begin(pickBuffer, u, v, w, scale, yaw, pitch);
                if (page == HologramIsoSite.Page.HATCH) model.pickIds(view, layer);
            }
            lastCompiled = compiled;
            lastPage = page;
            dirty = false;
            redraws++;
            renderedAt = now;
        }
        model.ready = texture.ready() && compiled >= 0;
    }

    private void renderContext(float partial) {
        var mc = Minecraft.getMinecraft();
        if (site != null) texture.render(
            site.x + .5,
            site.y + 1.,
            site.z + .5,
            W / 11.,
            yaw,
            pitch,
            Double.POSITIVE_INFINITY,
            partial,
            dirty,
            null);
        else if (mc.thePlayer != null) texture.render(
            mc.thePlayer.posX,
            mc.thePlayer.posY,
            mc.thePlayer.posZ,
            W / 20.,
            yaw,
            pitch,
            Double.POSITIVE_INFINITY,
            partial,
            dirty,
            null);
        dirty = false;
    }

    private void paint(int mx, int my) {
        int a = left + 6, b = top + 22;
        HologramEditorTheme.PANEL.draw((float) left, top, width + 12, folded ? 26 : height + (interactive ? 58 : 28));
        HologramEditorIcons.draw("structure", a + 2, top + 7, 12, false, true, false, false);
        HologramDockPainter.label(text("title"), a + 18, top + 4, width - 64, 17, HologramEditorTheme.TITLE);
        int hover = hit(mx, my);
        if (interactive) {
            if (!folded) {
                control(a + width - 40, top + 5, 20, "", 5, hover, enlarged);
                HologramEditorIcons.draw(
                    enlarged ? "zoom-out" : "zoom-in",
                    a + width - 36,
                    top + 7,
                    12,
                    false,
                    true,
                    enlarged,
                    hover == 5);
            }
            control(a + width - 18, top + 5, 18, folded ? "+" : "−", 0, hover, false);
        } else HologramDockPainter.label(
            "Shift+" + HologramIsometricCamera.INSTANCE.toggleLabel(),
            a + width - 46,
            top + 4,
            46,
            17,
            HologramEditorTheme.MUTED);
        if (folded) return;
        if (texture.ready()) {
            texture.present(a, b, width, height);
            if (gesture != null && (start != null || site != null && site.editor.draggingMini())) drawTravel();
            var font = Minecraft.getMinecraft().fontRenderer;
            int compassX = a + width - 14, compassY = b + 13;
            font.drawStringWithShadow(
                "N",
                compassX + (int) (8 * Math.sin(yaw)) - 3,
                compassY - (int) (8 * Math.cos(yaw)) - 4,
                0xffe4a0);
            if (model == null || !model.ready) {
                font.drawStringWithShadow(
                    text(site != null || model != null ? "loading" : "aim"),
                    a + 4,
                    b + height - 12,
                    0xffedca);
            } else {
                int[] bounds = model.bounds;
                String sizes = (bounds[3] - bounds[0] + 1) + "×"
                    + (bounds[4] - bounds[1] + 1)
                    + "×"
                    + (bounds[5] - bounds[2] + 1);
                String info = start != null ? "X " + dx + "  Z " + dz : sizes;
                font.drawStringWithShadow(info, a + 4, b + height - 12, 0xfff3de);
            }
        } else {
            Gui.drawRect(a, b, a + width, b + height, 0xff243136);
            HologramDockPainter.label(
                text(!texture.available() ? "unavailable" : site != null || model != null ? "loading" : "aim"),
                a + 7,
                b + height / 2 - 5,
                width - 14,
                12,
                0xfff3e4ca);
        }
        if (!interactive) return;
        int row = b + height + 5;
        boolean sliceHover = overSlice(mx, my);
        if (sliceHover) Gui.drawRect(a + width - 72, row - 1, a + width + 1, row + 17, 0x40b37932);
        control(
            a,
            row,
            width - 73,
            site != null || editingCarried() ? text("locate")
                : !local.locked() ? text("lock") : moving ? text("move") : text("orbit"),
            2,
            hover,
            moving);
        control(a + width - 70, row, 17, "−", 3, hover, false);
        control(a + width - 18, row, 18, "+", 4, hover, false);
        HologramDockPainter.label(
            model == null || layer == model.bounds[4] ? text("all") : "Y " + (layer - model.bounds[1] + 1),
            a + width - 50,
            row,
            31,
            16,
            HologramEditorTheme.TEXT);
        HologramDockPainter
            .label(
                text(
                    sliceHover ? "sliceHint"
                        : hover == 5 ? enlarged ? "shrink" : "enlarge"
                            : site != null && site.page == HologramIsoSite.Page.HATCH ? "pick"
                                : moving ? "drag" : "hint"),
                a + 1,
                row + 17,
                width - 2,
                11,
                HologramEditorTheme.MUTED);
    }

    private void drawTravel() {
        if (hit(dragX, dragY) != 1) return;
        int u = dragX - startX, v = dragY - startY;
        int length = (int) Math.hypot(u, v);
        if (length < 3) return;
        for (int i = 0; i < length; i += 4) {
            int x = startX + i * u / length, y = startY + i * v / length;
            Gui.drawRect(x - 1, y - 1, x + 1, y + 1, 0xfff6ca72);
        }
        Gui.drawRect(dragX - 2, dragY - 2, dragX + 3, dragY + 3, 0xff392c20);
        Gui.drawRect(dragX - 1, dragY - 1, dragX + 2, dragY + 2, 0xffffe2a0);
    }

    private void control(int x, int y, int w, String label, int id, int hover, boolean active) {
        GL11.glColor4f(1, 1, 1, 1);
        HologramEditorNativeTheme.background(true, active || pressed == id, hover == id, false)
            .draw((float) x, y, w, 16);
        HologramDockPainter.label(label, x + 4, y, w - 6, 16, HologramEditorTheme.PALETTE.textOnButton());
    }

    @Override
    public boolean contains(int x, int y) {
        return width >= 80 && x >= left && x < left + width + 12 && y >= top && y < top + (folded ? 26 : height + 58);
    }

    private int hit(int x, int y) {
        if (!contains(x, y)) return -1;
        x -= left + 6;
        y -= top;
        if (x < 0 || x >= width) return -1;
        if (y >= 5 && y < 21 && x >= width - 18) return 0;
        if (!folded && y >= 5 && y < 21 && x >= width - 40) return 5;
        if (folded || y < 22) return -1;
        if (y < 22 + height) return 1;
        if (y < height + 27 || y >= height + 43) return -1;
        if (x < width - 73) return 2;
        if (x >= width - 18) return 4;
        if (x >= width - 53) return 6;
        return x >= width - 70 ? 3 : -1;
    }

    private boolean current() {
        return model != null && model.ready
            && (site == null
                ? local.activeHeld() && !local.submitting()
                    && local.display() == model.source
                    && local.previewPose() == model.pose
                : site == HologramIsoSite.get() && model.source == site.displayed());
    }

    @Override
    public void press(int x, int y, int key) {
        cancel();
        dragged = false;
        pressed = hit(x, y);
        startX = dragX = x;
        startY = dragY = y;
        button = key;
        if (pressed != 1 || dirty || !current()) return;
        gesture = model;
        if (key != 0) return;
        if (editingCarried()) {
            if (lastPage != HologramIsoSite.Page.HATCH) return;
            int rank = view.pick((x - left - 6) * W / width, (y - top - 22) * H / height);
            if (rank >= 0) {
                int[] p = new HologramRenderGeometry(model.source).position(rank);
                HologramIsoStructure.INSTANCE.pickMini(p[0], p[1], p[2]);
            }
            return;
        }
        if (moving && local.locked()) start = local.spot();
        if (site != null && site.page == HologramIsoSite.Page.HATCH) {
            int rank = view.pick((x - left - 6) * W / width, (y - top - 22) * H / height);
            if (rank >= 0) site.editor.pickRank(rank, x, y, redraws);
        }
    }

    @Override
    public void drag(int x, int y) {
        if (gesture == null || gesture != model || !current()) return;
        if (x != startX || y != startY) dragged = true;
        dragX = x;
        dragY = y;
        if (button == 2) {
            double u = (x - startX) * W / (double) width, v = (y - startY) * H / (double) height;
            int mx = view.moveX(u, v), mz = view.moveZ(u, v);
            if (mx != 0 || mz != 0) {
                panX -= mx;
                panZ -= mz;
                startX = x;
                startY = y;
                dirty = true;
            }
        } else if (start != null) {
            dx = view.moveX((x - startX) * W / (double) width, (y - startY) * H / (double) height);
            dz = view.moveZ((x - startX) * W / (double) width, (y - startY) * H / (double) height);
        } else if (button == 0 && site != null && site.page == HologramIsoSite.Page.HATCH) {
            site.editor.dragMini(x, y, view, false);
        } else {
            if (x == startX && y == startY) return;
            yaw += (x - startX) * .018;
            pitch = Math.max(.25, Math.min(Math.PI / 2, pitch + (y - startY) * .012));
            startX = x;
            startY = y;
            dirty = true;
        }
    }

    @Override
    public void release(int x, int y, int key) {
        drag(x, y);
        if (key == 0 && hit(x, y) == pressed) {
            if (pressed == 0) {
                enlarged = false;
                folded = !folded;
            } else if (pressed == 5) enlarged = !enlarged;
            else if (current()) {
                if (pressed == 2) {
                    if (site != null) locate();
                    else if (editingCarried()) reset();
                    else if (local.locked()) moving = !moving;
                    else HologramDockActions.primary(HologramDockActions.Context.MOVING);
                } else if (pressed == 3 || pressed == 4) layer(pressed == 4 ? 1 : -1);
                else if (pressed == 6) layer(model.bounds[4] - layer);
                else if (pressed == 1 && gesture == model) {
                    if (start != null && (dx != 0 || dz != 0) && start.equals(local.spot()))
                        HologramAdjust.INSTANCE.moveMini(dx, 0, dz);
                    else if (site != null && site.page == HologramIsoSite.Page.HATCH)
                        site.editor.dragMini(x, y, view, true);
                    else if (!editingCarried() && !moving && !dragged && !enlarged) enlarged = true;
                }
            }
        }
        cancel();
    }

    private void locate() {
        int[] p = site.page == HologramIsoSite.Page.DIFFERENCE ? site.difference.focusPoint() : null;
        var cell = site.editor.selectedCell();
        if (site.page == HologramIsoSite.Page.HATCH && cell != null) p = new int[] { cell.x, cell.y, cell.z };
        if (p == null) p = new int[] { site.x, site.y, site.z };
        selected = new HologramRenderGeometry(model.source).ordinalAt(p[0], p[1], p[2]);
        int[] b = model.bounds;
        var pivot = HologramLocalPlacement.localPivot(model.source);
        panX = p[0] - pivot[0] - (b[0] + b[3]) * .5;
        panY = p[1] - pivot[1] - (b[1] + b[4]) * .5;
        panZ = p[2] - pivot[2] - (b[2] + b[5]) * .5;
        zoom = 1.6;
        layer = p[1] - pivot[1];
        dirty = true;
    }

    @Override
    public void cancel() {
        if (gesture != null && site != null) site.editor.cancel();
        start = null;
        gesture = null;
        dx = dz = 0;
        pressed = -1;
    }

    private boolean overSlice(int x, int y) {
        return y >= top + height + 26 && y < top + height + 44 && x >= left + width - 66 && x < left + width + 7;
    }

    @Override
    public void scroll(int x, int y, int delta) {
        if (!current() || folded || gesture != null) return;
        int hit = hit(x, y);
        if (overSlice(x, y) || hit == 1 && HologramClient.shiftHeld()) layer(Integer.signum(delta));
        else if (hit != 1) return;
        else {
            double next = Math.max(.5, Math.min(8, zoom * Math.pow(1.16, delta)));
            dirty |= zoom != next;
            zoom = next;
        }
    }

    private void layer(int delta) {
        if (!current()) return;
        int next = Math.max(model.bounds[1], Math.min(model.bounds[4], layer + delta));
        dirty |= layer != next;
        layer = next;
    }

    private void reset() {
        yaw = Math.PI / 4;
        pitch = ELEVATION;
        zoom = 1;
        panX = panY = panZ = 0;
        selected = -1;
        if (model != null) layer = model.bounds[4];
        dirty = true;
    }

    boolean action(HologramDockFace.Action a) {
        switch (a) {
            case FOCUS -> reset();
            case TOP -> {
                pitch = Math.PI / 2;
                yaw = 0;
                dirty = true;
            }
            case SLICE -> {
                if (current()) layer(layer == model.bounds[4] ? -1 : Integer.MAX_VALUE / 2);
            }
            case LOWER, RAISE -> HologramAdjust.INSTANCE.moveMini(0, a == HologramDockFace.Action.LOWER ? -1 : 1, 0);
            case PLANE -> moving = local.locked() && !moving;
            default -> {
                return false;
            }
        }
        return true;
    }

    void key(int key) {
        if (gesture != null) return;
        if (key == Keyboard.KEY_F) {
            if (site != null && current()) locate();
            else reset();
        } else if (key == Keyboard.KEY_HOME) reset();
        else if (key == Keyboard.KEY_END) action(HologramDockFace.Action.TOP);
        else if (key == Keyboard.KEY_X) action(HologramDockFace.Action.SLICE);
        else if (current() && site == null && local.locked() && !editingCarried()) {
            switch (key) {
                case Keyboard.KEY_UP -> HologramAdjust.INSTANCE.moveMini(0, 0, -1);
                case Keyboard.KEY_DOWN -> HologramAdjust.INSTANCE.moveMini(0, 0, 1);
                case Keyboard.KEY_LEFT -> HologramAdjust.INSTANCE.moveMini(-1, 0, 0);
                case Keyboard.KEY_RIGHT -> HologramAdjust.INSTANCE.moveMini(1, 0, 0);
                default -> {}
            }
        }
    }
}
