// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;

import org.lwjgl.opengl.GL11;

import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.hud.InsetFrustum;
import com.miaokatze.miaokatzecore.client.camera.hud.WorldInset;

/** Read-only ISO monitor. Core caches the world and GTMB shares the primary projection's draw lists. */
final class HologramMiniature implements CameraOverlay {

    private final int left = 8, top = 8;
    private int width, height, pixelWidth, pixelHeight, redraws;
    private boolean folded;
    private int pressed, sizeStep, zoom, maxWidth;

    int right() {
        return width < 80 ? 0 : left + width + 12;
    }

    private WorldInset texture;
    private HologramState source;
    private HologramIsoSite observedSite;
    private int compiled = -1;
    private double yaw;
    private String dimensions = "";
    private long nextSample, revision;

    String dimensions() {
        return dimensions;
    }

    int panelTop() {
        return width < 80 ? top : top + (folded ? 30 : height + 34);
    }

    void close() {
        cancel();
        if (texture != null) texture.close();
        texture = null;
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
        maxWidth = Math.min(w / 2 - 22, (h - 104) * 16 / 9);
        if (panel && (HologramIsoStructure.INSTANCE.active() || HologramIsoSite.hasTarget()))
            maxWidth = Math.min(maxWidth, (h - 184) * 16 / 9);
        var mc = Minecraft.getMinecraft();
        int factor = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        maxWidth = logicalWidth(maxWidth, factor);
        int base = Math.min(256, w / 3);
        sizeStep = Math.max(Math.floorDiv(110 - base, 40), Math.min(-Math.floorDiv(base - maxWidth, 40), sizeStep));
        width = Math.min(maxWidth, Math.max(110, base + 40 * sizeStep));
        if (width < 80) {
            if (texture != null) close();
            return;
        }
        height = width * 9 / 16;
        if (!folded) {
            var site = HologramIsoSite.get();
            int pw = width * factor, ph = height * factor;
            if (texture == null) texture = new WorldInset(pw, ph);
            if (pw != pixelWidth || ph != pixelHeight || site != observedSite) {
                pixelWidth = pw;
                pixelHeight = ph;
                texture.resize(pw, ph);
                observedSite = site;
                compiled = -1;
                nextSample = 0;
            }
            // Reuse the main projection's lists. Camera motion and edits can present on this very HUD frame.
            if (now >= nextSample || !texture.settled()
                || revision != MiaoVisonLiteRenderer.nativeWorldMesh.insetRevision()) {
                update(mc, now, partial);
                nextSample = now + 16_000_000L;
            }
        }
        HologramDockPainter.withTheme(() -> paint(panel, x, y));
    }

    private void update(Minecraft mc, long now, float partial) {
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
        var pose = HologramIsometricCamera.entryPose(mc.thePlayer.rotationYaw, b);
        double cx = pose.anchorX(), cy = pose.anchorY(), cz = pose.anchorZ();
        // WorldInset applies -yaw, the full viewport applies +yaw.
        double azimuth = -Math.toRadians(pose.yawDegrees());
        double pitch = Math.toRadians(pose.pitchDegrees());
        double scale = HologramIsometricCamera.fitScale(pose, b, pixelWidth, pixelHeight, pixelHeight / 7.5)
            * Math.pow(1.18, zoom);
        double ceiling = Double.POSITIVE_INFINITY;
        var view = new InsetFrustum(
            cx,
            cy,
            cz,
            pixelWidth * .5 / scale,
            pixelHeight * .5 / scale,
            azimuth,
            pitch,
            ceiling);
        var mesh = MiaoVisonLiteRenderer.nativeWorldMesh;
        int count = mesh.prepareInset(state, view);
        if (count < 0 && source == state && texture.ready()) return;
        boolean refresh = source != state || count != compiled || revision != mesh.insetRevision();
        if (!texture.render(cx, cy, cz, scale, azimuth, pitch, ceiling, partial, refresh, () -> {
            if (count >= 0) mesh.drawInset(view, cx, cy, cz, partial);
            if (site != null) HologramIsoSiteOverlay.draw(site, cx, cy, cz);
        })) return;
        yaw = azimuth;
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
                String label = i == 1 ? (folded ? "v" : "^") : (i == 2 ? "+" : "−");
                HologramDockPainter.label(label, px + 6, top + 5, 12, 16, HologramEditorTheme.PALETTE.textOnButton());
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

    @Override
    public void press(int x, int y, int button) {
        pressed = button == 0 ? control(x, y) : 0;
    }

    @Override
    public void release(int x, int y, int button) {
        if (pressed != 0 && button == 0 && control(x, y) == pressed) {
            if (pressed == 1) folded = !folded;
            else if (pressed == 2 && width < maxWidth) sizeStep++;
            else if (pressed == 3 && width > 110) sizeStep--;
            nextSample = 0;
        }
        cancel();
    }

    @Override
    public void scroll(int x, int y, int delta) {
        if (!folded && contains(x, y) && y >= top + 22 && HologramClient.controlHeld()) {
            zoom = Math.max(-4, Math.min(10, zoom + Integer.signum(delta)));
            nextSample = 0;
        }
    }

    @Override
    public void cancel() {
        pressed = 0;
    }
}
