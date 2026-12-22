// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Field;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.settings.KeyBinding;

import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.hud.WorldInset;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteTarget;

/** Read-only view of the production-backed inset. Only the input driver can change the scene. */
final class HologramFieldReadback {

    private final Class<?> inset = HologramMiniature.class;
    private final Field owner = field(HologramFieldScreen.class, "owner"),
        mini = field(HologramFieldScreen.class, "mini"), redraws = field(inset, "redraws"),
        folded = field(inset, "folded"), source = field(inset, "source"), texture = field(inset, "texture"),
        revision = field(inset, "revision"), compiled = field(inset, "compiled"), yaw = field(inset, "yaw"),
        left = field(inset, "left"), top = field(inset, "top"), width = field(inset, "width"),
        height = field(inset, "height"), pixelWidth = field(inset, "pixelWidth"),
        pixelHeight = field(inset, "pixelHeight");
    private final Field renderTarget = field(WorldInset.class, "target"), span = field(WorldInset.class, "span"),
        azimuth = field(WorldInset.class, "azimuth"), elevation = field(WorldInset.class, "elevation"),
        cut = field(WorldInset.class, "cut"), cx = field(WorldInset.class, "cx"), cy = field(WorldInset.class, "cy"),
        cz = field(WorldInset.class, "cz");
    private WorldInset sampledInset;
    private HologramState sampledSource;
    private MiaoVisonLiteTarget sampledTarget;
    private long insetSerial, sourceSerial, targetSerial;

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
                && mc.gameSettings.thirdPersonView == 0
                && (ortho || mc.renderViewEntity == mc.thePlayer),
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
        // Field is an input panel on the first-person viewport, not a third camera.
        proof.addProperty("view", ortho ? "iso" : "first-person");
        proof.addProperty("panelOpen", foreground());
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
        return box == null ? null : (HologramState) source.get(box);
    }

    private WorldInset world(Object box) throws IllegalAccessException {
        return box == null ? null : (WorldInset) texture.get(box);
    }

    boolean cameraReady(JsonObject trace, String label) throws IllegalAccessException {
        Object box = mini();
        if (box == null) return false;
        WorldInset world = world(box);
        if (world == null) return false;
        require(world.available(), "Live world inset unavailable at " + label);
        if (!world.settled()) return false;
        JsonObject row = new JsonObject();
        row.addProperty("sections", world.sections());
        row.addProperty("failedSections", world.failedSections());
        row.addProperty("frames", world.frames());
        row.addProperty("sharedDraws", world.sharedDraws());
        row.addProperty("sharedSections", world.sharedSections());
        trace.add(label, row);
        require(
            world.sections() > 0 && world.failedSections() == 0,
            "Missing or broken native terrain at " + label + ": " + row);
        return true;
    }

    boolean presented(HologramState expected) throws IllegalAccessException {
        return foreground() && visible(expected);
    }

    boolean visible(HologramState expected) throws IllegalAccessException {
        Object box = sharedMini();
        WorldInset w = world(box);
        return expected != null && w != null
            && w.ready()
            && !folded(box)
            && width.getInt(box) >= 80
            && redraws(box) > 0
            && source(box) == expected;
    }

    boolean settled(Object box) throws IllegalAccessException {
        WorldInset w = world(box);
        return w != null && w.settled();
    }

    JsonObject cameraStats(Object box) throws IllegalAccessException {
        WorldInset world = world(box);
        JsonObject stats = new JsonObject();
        stats.addProperty("redrawSerial", redraws(box));
        stats.addProperty("attached", world != null);
        if (world == null) return stats; // The v6 reader rejects a missing owner, even during a fold.
        var sample = new HologramFieldTrace.InsetFrame();
        sampleInset(box, sample);
        stats.addProperty("settled", sample.settled);
        stats.add("inset", sample.json());
        return stats;
    }

    /** Sample accepted GTMB inputs, not the primary viewport's unrelated draw or build counters. */
    void sampleInset(Object box, HologramFieldTrace.InsetFrame sample) throws IllegalAccessException {
        WorldInset w = world(box);
        HologramState drawn = source(box);
        sample.openReady = sample.settled = false;
        sample.presentations = w == null ? -1 : w.presentations();
        sample.missing = w == null ? "detached" : !w.ready() ? "not-ready" : drawn == null ? "no-source" : null;
        if (sample.missing != null) return; // Retain the frame clock even on the failure path.
        MiaoVisonLiteTarget frame = (MiaoVisonLiteTarget) renderTarget.get(w);
        sample.bufferWidth = pixelWidth.getInt(box);
        sample.bufferHeight = pixelHeight.getInt(box);
        if (frame == null || !frame.sizeMatches(sample.bufferWidth, sample.bufferHeight)) {
            sample.missing = "framebuffer-mismatch";
            return;
        }
        if (sampledInset != w) {
            sampledInset = w;
            insetSerial++;
        }
        if (sampledSource != drawn) {
            sampledSource = drawn;
            sourceSerial++;
        }
        sample.insetSerial = insetSerial;
        sample.sourceSerial = sourceSerial;
        sample.frames = w.frames();
        sample.view = w.viewChanges();
        sample.scene = w.sceneChanges();
        sample.terrain = w.terrainChanges();
        sample.meshRevision = revision.getLong(box);
        sample.compiledCells = compiled.getInt(box);
        sample.sections = w.sections();
        sample.failedSections = w.failedSections();
        sample.newSections = w.initialSections();
        sample.blocks = w.blockChanges();
        sample.lighting = w.lightingChanges();
        sample.tiles = w.tileChanges();
        sample.yaw = azimuth.getDouble(w);
        sample.pitch = elevation.getDouble(w);
        sample.span = span.getDouble(w);
        sample.x = cx.getDouble(w);
        sample.y = cy.getDouble(w);
        sample.z = cz.getDouble(w);
        sample.ceiling = cut.getDouble(w);
        sample.sharedDraws = w.sharedDraws();
        sample.sharedSections = w.sharedSections();
        if (frame != sampledTarget) {
            sampledTarget = frame;
            targetSerial++;
        }
        sample.targetSerial = targetSerial;
        // Eligibility is not proof that the inset was composited. Only presentations increments after t.draw().
        sample.openReady = !folded(box) && width.getInt(box) >= 80 && !Minecraft.getMinecraft().gameSettings.hideGUI;
        sample.settled = w.settled();
    }

    long presentations(Object box) throws IllegalAccessException {
        WorldInset w = world(box);
        require(w != null, "Cannot start an inset clock without its target");
        return w.presentations();
    }

    int redraws(Object box) throws IllegalAccessException {
        return redraws.getInt(box);
    }

    boolean folded(Object box) throws IllegalAccessException {
        return folded.getBoolean(box);
    }

    double yaw(Object box) throws IllegalAccessException {
        return yaw.getDouble(box);
    }

    JsonObject view(Object box) throws IllegalAccessException {
        WorldInset w = world(box);
        require(w != null && w.ready(), "No presented inset projection");
        double heading = azimuth.getDouble(w), ceiling = cut.getDouble(w);
        require(
            Math.abs(Math.IEEEremainder(heading - yaw(box), 2 * Math.PI)) < 1e-6,
            "Miniature compass and submitted WorldInset camera disagree");
        JsonObject v = new JsonObject();
        v.addProperty("yawRad", heading);
        v.addProperty("pitchRad", elevation.getDouble(w));
        v.addProperty("span", span.getDouble(w));
        v.addProperty("centerX", cx.getDouble(w));
        v.addProperty("centerY", cy.getDouble(w));
        v.addProperty("centerZ", cz.getDouble(w));
        // An unbounded ceiling is not a valid JSON number.
        v.addProperty("ceiling", Double.toString(ceiling));
        return v;
    }

    JsonObject compactLayout(Object box, int screenWidth, int screenHeight) throws IllegalAccessException {
        return layout(box, screenWidth, screenHeight, false);
    }

    JsonObject layout(Object box, int screenWidth, int screenHeight, boolean large) throws IllegalAccessException {
        Bounds b = bounds(box);
        Minecraft mc = Minecraft.getMinecraft();
        int factor = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        int pw = pixelWidth.getInt(box), ph = pixelHeight.getInt(box);
        WorldInset world = world(box);
        MiaoVisonLiteTarget target = world == null ? null : (MiaoVisonLiteTarget) renderTarget.get(world);
        double resolution = Math.min(factor, 1024D / Math.max(b.width(), b.height()));
        int column = HologramChoicePanel.columnWidth(screenWidth);
        boolean palette = HologramFieldScreen.open()
            && (HologramIsoStructure.INSTANCE.active() || HologramIsoSite.hasTarget());
        int reserved = palette
            ? 8 + 34
                + 28
                + HologramHatchTray.BAG
                + 36
                + (HologramChoicePanel.INSTANCE.inventoryVisible() ? HologramHatchTray.RECORDS : 0)
            : 104;
        require(
            target != null && world.ready()
                && target.sizeMatches(pw, ph)
                && pw == Math.round(b.width() * resolution)
                && ph == Math.round(b.height() * resolution)
                && b.width() >= 80
                && b.height() > 0
                && b.top() + b.height() + 28 <= screenHeight
                && (large
                    ? b.left() >= column + 8 && b.top() > 8
                        && b.left() + b.width() + 12 <= screenWidth - HologramDockFace.WIDTH
                    : b.height() == Math.min(b.width() * 9 / 16, screenHeight - reserved) && b.top() == 8
                        && b.left() == 8
                        && b.left() + b.width() + 12 < screenWidth / 2),
            "Inset not fully visible at the physical GUI resolution, or live framebuffer mismatch");
        var proof = b.evidence(screenWidth, screenHeight);
        if (!large) proof.addProperty("reservedBelow", reserved);
        proof.addProperty("columnWidth", column);
        proof.addProperty("dockWidth", HologramDockFace.WIDTH);
        proof.addProperty("scaleFactor", factor);
        proof.addProperty("bufferWidth", pw);
        proof.addProperty("bufferHeight", ph);
        proof.addProperty("targetSizeMatches", target.sizeMatches(pw, ph));
        return proof;
    }

    // Independent forward projection of a known exposed top cell; production picking casts the inverse ray.
    JsonObject topCell(HologramIsoSite site) throws IllegalAccessException {
        Object box = mini();
        var b = bounds(box);
        var view = view(box);
        var state = site.displayed();
        var geometry = new HologramRenderGeometry(state);
        var prior = site.editor.selectedCell();
        int y = site.y + 3;
        double yaw = view.get("yawRad")
            .getAsDouble(),
            pitch = view.get("pitchRad")
                .getAsDouble();
        double span = view.get("span")
            .getAsDouble(), halfH = span * pixelHeight.getInt(box) / pixelWidth.getInt(box);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -3; dz <= 3; dz++) {
            int x = site.x + dx, z = site.z + dz, rank = geometry.ordinalAt(x, y, z);
            if (rank < 0 || prior != null && prior.index == rank || state.cells.get(rank).anchor) continue;
            double rx = x + .5
                - view.get("centerX")
                    .getAsDouble(),
                ry = y + .99
                    - view.get("centerY")
                        .getAsDouble(),
                rz = z + .5
                    - view.get("centerZ")
                        .getAsDouble();
            double right = rx * Math.cos(yaw) - rz * Math.sin(yaw);
            double up = ry * Math.cos(pitch) - (rx * Math.sin(yaw) + rz * Math.cos(yaw)) * Math.sin(pitch);
            int px = b.gridX() + (int) Math.floor((1 + right / span) * b.width() * .5);
            int py = b.gridY() + (int) Math.floor((1 - up / halfH) * b.height() * .5);
            if (px < b.gridX() || px >= b.gridX() + b.width()
                || py < b.gridY()
                || py >= b.gridY() + b.height()
                || HologramDock.INSTANCE.contains(px, py)) continue;
            var row = new JsonObject();
            row.addProperty("x", x);
            row.addProperty("y", y);
            row.addProperty("z", z);
            row.addProperty("px", px);
            row.addProperty("py", py);
            row.addProperty("priorRank", prior == null ? -1 : prior.index);
            row.addProperty("expectedRank", rank);
            return row;
        }
        throw new IllegalStateException("No independently projected top cell inside controller B's enlarged image");
    }

    // Full-fit comes from the full ISO geometry; measured scale comes independently from Core's submitted frustum.
    JsonObject scale(Object box, HologramState state, int[] anchor, float playerYaw) throws IllegalAccessException {
        double[] b = HologramWorldMesh.projectionBounds(state, anchor);
        int w = pixelWidth.getInt(box), h = pixelHeight.getInt(box);
        var row = new JsonObject();
        row.addProperty(
            "fit",
            HologramIsometricCamera.fitScale(HologramIsometricCamera.entryPose(playerYaw, b), b, w, h, h / 7.5));
        row.addProperty("bufferWidth", w);
        row.addProperty("span", span.getDouble(world(box)));
        return row;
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
            return left + width - 3;
        }

        int titleControl(int index) {
            return foldX() - 19 * (index - 1);
        }

        int foldY() {
            return top + 13;
        }

        JsonObject evidence(int screenWidth, int screenHeight) {
            var result = new JsonObject();
            result.addProperty("left", left);
            result.addProperty("top", top);
            result.addProperty("right", left + width + 12);
            result.addProperty("bottom", top + height + 28);
            result.addProperty("gridCenterY", cy());
            result.addProperty("screenWidth", screenWidth);
            result.addProperty("screenHeight", screenHeight);
            return result;
        }
    }

}
