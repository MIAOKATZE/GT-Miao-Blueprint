// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.hud.InsetFrustum;
import com.miaokatze.miaokatzecore.client.camera.hud.WorldInset;

/** Projection camera. Core caches the world and GTMB shares the primary projection's draw lists. */
final class HologramMiniature implements CameraOverlay {

    private int left = 8, top = 8;
    private int width, height, pixelWidth, pixelHeight, redraws;
    private boolean folded;
    private int pressed, gesture = -1, mx, my;
    private boolean enlarged, large;
    private long titleClick;
    private HologramInsetView camera = new HologramInsetView();
    private InsetFrustum image;
    private int[] renderedAnchor;
    private boolean over;
    private HologramAdjustPick.Pick hovered;
    private HologramControllerSelection selected;
    private int selectionVersion = -1;
    private boolean rangeShown;
    private HeightSlice displayedSlice = HeightSlice.disabled();
    final HologramProjectionLayers layers = new HologramProjectionLayers();
    private HologramProjectionLayers.View displayedLayers = HologramProjectionLayers.View.FULL;

    HologramAdjustPick.Pick hover(HologramState state) {
        return state == source ? hovered : null;
    }

    int right() {
        return large || width < 80 ? 0 : left + width + 12;
    }

    private WorldInset texture;
    private HologramState source;
    private HologramIsoSite observedSite;
    private int compiled = -1;
    private double yaw, pitch;
    private int pressX, pressY;
    private final HologramProjectionInput.Stroke stroke = new HologramProjectionInput.Stroke();
    private String dimensions = "";
    private long nextSample, revision;

    String dimensions() {
        return dimensions;
    }

    int panelTop() {
        return large || width < 80 ? 0 : top + (folded ? 30 : height + 34);
    }

    void close() {
        cancel();
        layers.bind(null, 0, 0);
        displayedLayers = HologramProjectionLayers.View.FULL;
        if (texture != null) texture.close();
        texture = null;
        camera = new HologramInsetView();
        image = null;
        renderedAnchor = null;
        selected = null;
        hovered = null;
        over = false;
        source = null;
        observedSite = null;
        compiled = -1;
        nextSample = 0;
        dimensions = "";
    }

    private static String text(String suffix) {
        return HologramClient.text("field." + suffix, suffix);
    }

    // Keep physical pixels 1:1 even at Auto GUI scale on 5K displays. WorldInset accepts at most 1024.
    static int logicalWidth(int requested, int factor) {
        return Math.min(requested, 1024 / Math.max(1, factor));
    }

    void draw(int w, int h, int x, int y, long now, float partial) {
        boolean panel = HologramFieldScreen.open();
        var mc = Minecraft.getMinecraft();
        int factor = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        int margin = HologramChoicePanel.columnWidth(w) + 14;
        int room = w - margin - HologramDockFace.WIDTH - 26;
        large = panel && enlarged && !folded && room >= 96;
        left = large ? margin : 8;
        top = large ? 38 : 8;
        boolean palette = panel && (HologramIsoStructure.INSTANCE.active() || HologramIsoSite.hasTarget());
        int limit = h - (palette ? HologramChoicePanel.INSTANCE.inventoryVisible() ? 253 : 214 : 104);
        width = large ? room : logicalWidth(Math.min(Math.min(256, w / 3), Math.max(112, limit * 16 / 9)), factor);
        if (width < 80) {
            over = false;
            return;
        }
        height = large ? h - top - 62 : Math.min(limit, width * 9 / 16);
        if (height < 16) {
            width = 0;
            return;
        }
        over = insideImage(x, y);
        if (!folded) {
            var site = HologramIsoSite.get();
            double resolution = Math.min(factor, 1024.0 / Math.max(width, height));
            int pw = (int) Math.round(width * resolution), ph = (int) Math.round(height * resolution);
            if (texture == null) texture = new WorldInset(pw, ph);
            if (pw != pixelWidth || ph != pixelHeight || site != observedSite) {
                pixelWidth = pw;
                pixelHeight = ph;
                texture.resize(pw, ph);
                if (site != observedSite) camera = new HologramInsetView();
                image = null;
                observedSite = site;
                compiled = -1;
                nextSample = 0;
            }
            // Reuse the main projection's lists. Camera motion and edits can present on this very HUD frame.
            if (now >= nextSample || !texture.settled()
                || revision != MiaoVisonLiteRenderer.nativeWorldMesh.insetRevision()) {
                update(mc, now, partial, x, y);
                nextSample = now + 16_000_000L;
            }
        }
        HologramWorldGuide.reserve(left, top, width + 12, folded ? 26 : height + 28);
        HologramDockPainter.withTheme(() -> paint(panel, x, y));
    }

    private void update(Minecraft mc, long now, float partial, int x, int y) {
        var local = HologramLocalPlacement.INSTANCE;
        var site = observedSite;
        var state = local.worldDisplay(now);
        boolean carried = state != null;
        if (!carried) state = HologramIsoSite.retainedDisplay();
        // A native declaration may temporarily have no published geometry. Keep the last complete image.
        if (state == null || mc.thePlayer == null) return;
        var anchor = carried ? local.anchor() : null;
        if (carried && anchor == null) return;
        double[] b = HologramWorldMesh.projectionBounds(state, anchor);
        var view = camera.frame(mc.thePlayer.rotationYaw, b, pixelWidth, pixelHeight, now, true);
        double cx = camera.x, cy = camera.y, cz = camera.z;
        var mesh = MiaoVisonLiteRenderer.nativeWorldMesh;
        int count = mesh.prepareInset(state, view);
        if (count < 0 && source == state && texture.ready()) return;
        var selection = carried ? HologramIsoStructure.INSTANCE.selection()
            : site == null ? null : site.editor.presented(state);
        int version = selection == null ? -1 : selection.cells.version();
        boolean range = large && over && HologramClient.shiftHeld();
        var slice = Double.isFinite(camera.ceiling) ? HeightSlice.below((int) camera.ceiling, 1)
            : HeightSlice.disabled();
        layers.bindCurrent();
        var projection = displayedLayers.select(layers.layer(state), state.data.getInteger("y"), layers.fading(state));
        var next = count >= 0 && large && over && gesture < 1 && source == state ? target(view, slice, projection, x, y)
            : null;
        // Core coalesces terrain uploads while chunks stream in. A pointer or slice change must
        // present its image, compass and picking frustum together, even during that interval.
        boolean refresh = nextSample == 0 || camera.yaw != yaw
            || camera.pitch != pitch
            || source != state
            || count != compiled
            || projection != displayedLayers
            || revision != mesh.insetRevision()
            || rangeShown != range
            || selected != selection
            || selectionVersion != version
            || !same(hovered, next);
        hovered = next;
        if (!texture
            .render(cx, cy, cz, camera.scale, camera.yaw, camera.pitch, camera.ceiling, partial, refresh, () -> {
                // The terrain ceiling belongs to the real world. The projection has its own layer control.
                boolean clipped = GL11.glIsEnabled(GL11.GL_CLIP_PLANE0);
                if (clipped) GL11.glDisable(GL11.GL_CLIP_PLANE0);
                try {
                    if (count >= 0) mesh.drawInset(view, cx, cy, cz, partial, projection);
                    if (site != null) HologramIsoSiteOverlay.draw(site, cx, cy, cz);
                } finally {
                    if (clipped) GL11.glEnable(GL11.GL_CLIP_PLANE0);
                }
            })) return;
        rangeShown = range;
        selected = selection;
        selectionVersion = version;
        displayedSlice = slice;
        displayedLayers = projection;
        image = view;
        renderedAnchor = anchor == null ? null : anchor.clone();
        yaw = camera.yaw;
        pitch = camera.pitch;
        source = state;
        compiled = count;
        revision = mesh.insetRevision();
        redraws++;
        dimensions = Math.round(b[3] - b[0]) + "×" + Math.round(b[4] - b[1]) + "×" + Math.round(b[5] - b[2]);
    }

    private void paint(boolean panel, int mx, int my) {
        int a = left + 6, b = top + 22;
        HologramEditorTheme.PANEL.draw((float) left, top, width + 12, folded ? 26 : height + 28);
        HologramEditorIcons.draw("structure", a + 2, top + 7, 12, false, true, false, false);
        HologramDockPainter
            .label(text("title"), a + 18, top + 4, width - (panel ? 77 : 20), 17, HologramEditorTheme.TITLE);
        if (panel) {
            GL11.glColor4f(1, 1, 1, 1);
            for (int i = 1; i <= (folded ? 1 : 3); i++) {
                int px = a + width - 18 - (i - 1) * 19;
                HologramEditorNativeTheme.background(true, pressed == i, control(mx, my) == i, false)
                    .draw((float) px, top + 5, 18, 16);
                String icon = i == 1 ? (folded ? "collapse-down" : "collapse-up")
                    : i == 2 ? (large ? "back" : "detach") : "reset-view";
                HologramEditorIcons.draw(icon, px + 3, top + 7, 12, false, true, pressed == i, control(mx, my) == i);
            }
        }
        if (folded) return;
        if (!texture.ready()) {
            Gui.drawRect(a, b, a + width, b + height, 0xff243136);
            HologramDockPainter.label(
                text(texture.available() ? "loading" : "unavailable"),
                a + 7,
                b + height / 2 - 5,
                width - 14,
                11,
                0xffedca);
            return;
        }
        texture.present(a, b, width, height);
        stroke.draw();
        var font = Minecraft.getMinecraft().fontRenderer;
        font.drawStringWithShadow(
            "N",
            a + width - 17 + (int) (8 * Math.sin(yaw)),
            b + 9 - (int) (8 * Math.cos(yaw)),
            0xffe4a0);
        font.drawStringWithShadow(dimensions, a + 4, b + height - 12, 0xfff3de);
    }

    @Override
    public boolean contains(int x, int y) {
        return width >= 80 && x >= left && x < left + width + 12 && y >= top && y < top + (folded ? 26 : height + 28);
    }

    private int control(int x, int y) {
        if (!contains(x, y) || y < top + 5 || y >= top + 21) return 0;
        int fromRight = left + width + 5 - x;
        return fromRight >= 0 && fromRight < (folded ? 18 : 56) && fromRight % 19 < 18 ? 1 + fromRight / 19 : 0;
    }

    private boolean insideImage(int x, int y) {
        return !folded && width >= 80
            && x >= left + 6
            && x < left + 6 + width
            && y >= top + 22
            && y < top + 22 + height;
    }

    boolean enlarged() {
        return large;
    }

    boolean overImage() {
        return over && !folded;
    }

    boolean key(int key) {
        if (key == Keyboard.KEY_ESCAPE && large) {
            enlarged = false;
        } else if (over && key == Keyboard.KEY_X) camera.toggleSlice();
        else if (over && key == Keyboard.KEY_F) camera.focus();
        else return false;
        nextSample = 0;
        return true;
    }

    private static boolean same(HologramAdjustPick.Pick a, HologramAdjustPick.Pick b) {
        return a == b || a != null && b != null && a.x == b.x && a.y == b.y && a.z == b.z;
    }

    private HologramAdjustPick.Pick target(InsetFrustum view, HeightSlice slice,
        HologramProjectionLayers.View projection, int x, int y) {
        double u = x - left - 6 + .5, v = y - top - 22 + .5;
        var ray = view.textureRay(u, v, width, height);
        boolean site = observedSite != null;
        var hit = HologramProjectionInput.pick(source, site, ray, projection.relative);
        if (hit != null && site
            && !HologramIsometricCamera.INSTANCE.visibleSiteCell(
                ray,
                hit,
                slice,
                (int) (u * pixelWidth / width),
                pixelHeight - 1 - (int) (v * pixelHeight / height)))
            return null;
        return hit;
    }

    private void pick(int x, int y) {
        if (!large || image == null || source == null || compiled < 0) return;
        var local = HologramLocalPlacement.INSTANCE;
        boolean site = observedSite != null;
        if (site ? observedSite != HologramIsoSite.get() || source != HologramIsoSite.retainedDisplay()
            : !local.locked() || !local.carried()
                || local.display() != source
                || !java.util.Arrays.equals(renderedAnchor, local.anchor()))
            return;
        var hit = target(image, displayedSlice, displayedLayers, x, y);
        if (hit != null && HologramProjectionInput.select(source, site, hit))
            HologramFieldScreen.follow(source, site, hit);
    }

    @Override
    public void press(int x, int y, int button) {
        pressed = button == 0 ? control(x, y) : 0;
        pressX = mx = x;
        pressY = my = y;
        if (insideImage(x, y)) {
            HologramChoicePanel.INSTANCE.blur();
            if (button == 0 && large && image != null && source != null && compiled >= 0) stroke.begin(
                source,
                observedSite != null,
                target(image, displayedSlice, displayedLayers, x, y),
                x,
                y,
                yaw,
                pitch);
            gesture = button;
            titleClick = 0;
        } else if (button == 0 && pressed == 0 && y < top + 22) {
            long now = System.nanoTime();
            if (titleClick != 0 && now - titleClick < 350_000_000L) {
                if (folded) folded = false;
                else enlarged = !enlarged;
                titleClick = 0;
            } else titleClick = now;
        }
    }

    @Override
    public void drag(int x, int y) {
        stroke.move(x, y);
        if (gesture < 1 || image == null || x == mx && y == my) return;
        if (gesture == 1) camera.rotate(x - mx, y - my);
        if (gesture == 2) camera.pan(image, x - mx, y - my, width, height);
        mx = x;
        my = y;
        nextSample = 0;
    }

    @Override
    public void release(int x, int y, int button) {
        if (button == 0 && stroke.finish(x, y)) {
            cancel();
            return;
        }
        if (gesture == 1 && button == 1
            && large
            && image != null
            && compiled >= 0
            && source != null
            && insideImage(x, y)
            && Math.abs(pressX - x) + Math.abs(pressY - y) <= 3) {
            var hit = target(image, displayedSlice, displayedLayers, x, y);
            if (hit != null) HologramProjectionInput.restoreHatch(hit);
        }
        if (pressed != 0 && button == 0 && control(x, y) == pressed) {
            if (pressed == 1) folded = !folded;
            else if (pressed == 2) enlarged = !enlarged;
            else camera.focus();
            nextSample = 0;
        } else if (gesture == 0 && button == 0 && Math.abs(mx - x) + Math.abs(my - y) <= 3 && insideImage(x, y))
            pick(x, y);
        cancel();
    }

    @Override
    public void scroll(int x, int y, int delta) {
        if (!insideImage(x, y)) return;
        camera.scrollAt(
            image,
            x - left - 6,
            y - top - 22,
            width,
            height,
            Integer.signum(delta),
            HologramClient.altHeld());
        nextSample = 0;
    }

    @Override
    public void cancel() {
        stroke.cancel();
        pressed = 0;
        gesture = -1;
    }
}
