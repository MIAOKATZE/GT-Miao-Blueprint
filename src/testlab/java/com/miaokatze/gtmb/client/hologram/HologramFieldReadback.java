// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Field;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;

import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.hud.VoxelInset;
import com.miaokatze.miaokatzecore.client.camera.hud.WorldInset;

/** Read-only view of the production-backed inset. Only the input driver can change the scene. */
final class HologramFieldReadback {

    private final Class<?> inset = HologramMiniature.class;
    private final Field owner = field(HologramFieldScreen.class, "owner"),
        mini = field(HologramFieldScreen.class, "mini"), redraws = field(inset, "redraws"),
        folded = field(inset, "folded"), moving = field(inset, "moving"), model = field(inset, "model"),
        view = field(inset, "view"), texture = field(inset, "texture"), dirty = field(inset, "dirty"),
        selected = field(inset, "selected"), zoom = field(inset, "zoom"), yaw = field(inset, "yaw"),
        pitch = field(inset, "pitch"), layer = field(inset, "layer"), left = field(inset, "left"),
        top = field(inset, "top"), width = field(inset, "width"), height = field(inset, "height");
    // Backing buffer dimensions, not logical screen dimensions. Use the actual renderer's mapping.
    private final int w = field(inset, "W").getInt(null), h = field(inset, "H").getInt(null);

    HologramFieldReadback() throws ReflectiveOperationException {}

    static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    static int isoKey() throws ReflectiveOperationException {
        var camera = HologramIsometricCamera.INSTANCE;
        var binding = (KeyBinding) field(HologramIsometricCamera.class, "toggle").get(camera);
        int key = binding.getKeyCode();
        require(camera.toggleKey(key), "Current ISO binding is not a physical keyboard key");
        return key;
    }

    static boolean isoFieldQueued() throws ReflectiveOperationException {
        var camera = HologramIsometricCamera.INSTANCE;
        return field(HologramIsometricCamera.class, "queuedField").getBoolean(camera)
            && !field(HologramIsometricCamera.class, "queuedToggle").getBoolean(camera);
    }

    HologramFieldScreen owner() throws IllegalAccessException {
        return (HologramFieldScreen) owner.get(null);
    }

    boolean foreground() throws IllegalAccessException {
        var screen = owner();
        return screen != null && Minecraft.getMinecraft().currentScreen == screen && HologramFieldScreen.open();
    }

    JsonObject modeEvidence(String step, String expected, HologramIsoSite site, JsonObject cause)
        throws IllegalAccessException {
        var mc = Minecraft.getMinecraft();
        var camera = HologramIsometricCamera.INSTANCE;
        var frame = WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld);
        String actual = foreground() && !camera.active() ? "field"
            : mc.currentScreen == null && camera.active() && frame != null && frame.pickReady() ? "iso"
                : mc.currentScreen == null && owner() == null && !camera.active() ? "ordinary" : "unsettled";
        // The live candidate is cleared at render END. A client tick observes the presented frame.
        boolean ortho = frame != null && frame.pickReady() && frame.projection() != null;
        require(
            actual.equals(expected) && !camera.transitioning()
                && ortho == "iso".equals(actual)
                && mc.inGameHasFocus != "field".equals(actual)
                && HologramIsoSite.get() == site
                && (site != null || !HologramIsoSite.hasTarget())
                && !mc.gameSettings.hideGUI
                && mc.gameSettings.thirdPersonView == 0,
            "Wrong mode/focus/camera/site after " + step
                + " mode="
                + actual
                + " ortho="
                + ortho
                + " focus="
                + mc.inGameHasFocus
                + " thirdPerson="
                + mc.gameSettings.thirdPersonView);
        var proof = new JsonObject();
        proof.addProperty("step", step);
        proof.addProperty("mode", actual);
        proof.addProperty("gameFocus", mc.inGameHasFocus);
        proof.addProperty("orthographic", ortho);
        if ("iso".equals(actual)) {
            proof.addProperty("cameraOwner", frame.ownerId());
            proof.addProperty("cameraEpoch", frame.ownerEpoch());
        }
        // The host Gson omits null object members; false survives as a distinct JSON boolean.
        if (site == null) proof.addProperty("site", false);
        else {
            var row = new JsonObject();
            row.addProperty("identity", System.identityHashCode(site));
            row.addProperty("x", site.x);
            row.addProperty("y", site.y);
            row.addProperty("z", site.z);
            row.addProperty("side", site.side);
            row.addProperty("facing", site.declaration.facing());
            proof.add("site", row);
        }
        if (cause != null) proof.add("input", cause);
        return proof;
    }

    Object mini() throws IllegalAccessException {
        return owner() == null ? null : sharedMini();
    }

    Object sharedMini() throws IllegalAccessException {
        return mini.get(null);
    }

    HologramState source(Object box) throws IllegalAccessException {
        var source = box == null ? null : (HologramMiniModel) model.get(box);
        return source == null ? null : source.source;
    }

    boolean cameraReady(JsonObject trace, String label) throws IllegalAccessException {
        Object box = mini();
        if (box == null) return false;
        WorldInset world = (WorldInset) texture.get(box);
        require(world.available(), "Live world inset unavailable at " + label);
        if (!world.settled()) return false;
        JsonObject row = new JsonObject();
        row.addProperty("sections", world.sections());
        row.addProperty("failedSections", world.failedSections());
        row.addProperty("frames", world.frames());
        trace.add(label, row);
        require(
            world.sections() > 0 && world.failedSections() == 0,
            "Missing or broken native terrain at " + label + ": " + row);
        return true;
    }

    boolean presented(HologramState expected) throws IllegalAccessException {
        Object box = mini();
        if (box == null || !foreground()
            || folded(box)
            || width.getInt(box) < 80
            || !((WorldInset) texture.get(box)).ready()
            || dirty.getBoolean(box)
            || redraws(box) == 0) return false;
        var drawn = (HologramMiniModel) model.get(box);
        return drawn != null && drawn.ready && drawn.source == expected;
    }

    boolean settled(Object box) throws IllegalAccessException {
        return ((WorldInset) texture.get(box)).settled();
    }

    JsonObject cameraStats(Object box) throws IllegalAccessException {
        WorldInset world = (WorldInset) texture.get(box);
        JsonObject stats = new JsonObject();
        stats.addProperty("frames", world.frames());
        stats.addProperty("view", world.viewChanges());
        stats.addProperty("scene", world.sceneChanges());
        stats.addProperty("terrain", world.terrainChanges());
        stats.addProperty("settled", world.settled());
        stats.addProperty("newSections", world.initialSections());
        stats.addProperty("blocks", world.blockChanges());
        stats.addProperty("lighting", world.lightingChanges());
        stats.addProperty("tiles", world.tileChanges());
        return stats;
    }

    long terrainSerial(Object box) throws IllegalAccessException {
        return ((WorldInset) texture.get(box)).terrainChanges();
    }

    int redraws(Object box) throws IllegalAccessException {
        return redraws.getInt(box);
    }

    boolean folded(Object box) throws IllegalAccessException {
        return folded.getBoolean(box);
    }

    boolean moving(Object box) throws IllegalAccessException {
        return moving.getBoolean(box);
    }

    double zoom(Object box) throws IllegalAccessException {
        return zoom.getDouble(box);
    }

    double yaw(Object box) throws IllegalAccessException {
        return yaw.getDouble(box);
    }

    double pitch(Object box) throws IllegalAccessException {
        return pitch.getDouble(box);
    }

    int layer(Object box) throws IllegalAccessException {
        return layer.getInt(box);
    }

    int selected(Object box) throws IllegalAccessException {
        return selected.getInt(box);
    }

    VoxelInset view(Object box) throws IllegalAccessException {
        return (VoxelInset) view.get(box);
    }

    JsonObject compactLayout(Bounds b, int screenWidth, int screenHeight) {
        require(
            w == 448 && h == 252
                && b.height() == b.width() * h / w
                && b.top() == 8
                && b.left() >= 0
                && b.left() <= 8
                && b.left() + b.width() + 12 < screenWidth / 2
                && b.top() + b.height() + 58 <= screenHeight,
            "Compact 6B inset is not fully visible in the upper left");
        var proof = b.evidence(screenWidth, screenHeight);
        proof.addProperty("bufferWidth", w);
        proof.addProperty("bufferHeight", h);
        return proof;
    }

    /** Bounds and input targets in the actual GuiScreen, after layout, never guessed framebuffer pixels. */
    Bounds bounds(Object box) throws IllegalAccessException {
        return new Bounds(left.getInt(box), top.getInt(box), width.getInt(box), height.getInt(box));
    }

    @com.github.bsideup.jabel.Desugar
    record Bounds(int left, int top, int width, int height) {

        int gridX() {
            return left + 6;
        }

        int gridY() {
            return top + 22;
        }

        int cx() {
            return gridX() + width / 2;
        }

        int cy() {
            return gridY() + height / 2;
        }

        int foldX() {
            return gridX() + width - 9;
        }

        int foldY() {
            return top + 12;
        }

        int footerY() {
            return gridY() + height + 13;
        }

        int moveX() {
            return gridX() + (width - 73) / 2;
        }

        int lowerX() {
            return gridX() + width - 62;
        }

        JsonObject evidence(int screenWidth, int screenHeight) {
            var result = new JsonObject();
            result.addProperty("left", left);
            result.addProperty("top", top);
            result.addProperty("right", left + width + 12);
            result.addProperty("bottom", top + height + 58);
            result.addProperty("gridCenterY", cy());
            result.addProperty("screenWidth", screenWidth);
            result.addProperty("screenHeight", screenHeight);
            return result;
        }
    }

    int[] movement(Object box, Bounds bounds, int dx, int dy) throws IllegalAccessException {
        var v = view(box);
        return new int[] { v.moveX(dx * w / (double) bounds.width, dy * h / (double) bounds.height), 0,
            v.moveZ(dx * w / (double) bounds.width, dy * h / (double) bounds.height) };
    }

    int[] visibleRank(Object box, Bounds b, int expected) throws IllegalAccessException {
        var v = view(box);
        int best = Integer.MIN_VALUE;
        int[] p = null;
        // Prefer an interior pixel with the same rank on neighbouring logical pixels.
        for (int y = 1; y + 1 < b.height; y++) for (int x = 1; x + 1 < b.width; x++) {
            if (v.pick(x * w / b.width, y * h / b.height) != expected) continue;
            int n = 0;
            if (v.pick((x - 1) * w / b.width, y * h / b.height) == expected) n++;
            if (v.pick((x + 1) * w / b.width, y * h / b.height) == expected) n++;
            if (v.pick(x * w / b.width, (y - 1) * h / b.height) == expected) n++;
            if (v.pick(x * w / b.width, (y + 1) * h / b.height) == expected) n++;
            if (n <= best) continue;
            best = n;
            p = new int[] { b.gridX() + x, b.gridY() + y };
        }
        return p;
    }
}
