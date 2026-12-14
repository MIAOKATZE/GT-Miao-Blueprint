// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GLContext;

import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument;
import com.miaokatze.gtmb.hologram.HologramTextBox;
import com.miaokatze.gtmb.hologram.TestLabCommonOps;

/** After native settlement: a detached UI-only fixture. No world projection, binding or group submission. */
final class HologramNativePresentationWitness {

    private final Map<String, Object> facts = new LinkedHashMap<>();
    private final HologramState fixture;
    private final HologramQuantumGroupsScreen group;
    private final HologramScreen editor;
    private final HologramLocalBlueprintDocument document;
    private final NBTTagCompound source;
    private final Path output;
    private volatile BufferedImage image;
    private volatile Throwable error;
    private int clicks, captures;
    private long frame, clicked;
    private String png;

    HologramNativePresentationWitness(Path output, Map<String, Object> report) throws java.io.IOException {
        this.output = output;
        report.put("historicalPresentation", facts);
        byte[] input = """
            {"blueprint":{"cells":[
              {"x":-5,"block":"minecraft:stone","item":"minecraft:stone"},
              {"x":0,"block":"minecraft:stone","item":"minecraft:stone"},
              {"x":5,"block":"minecraft:stone","item":"minecraft:stone"}]}}
            """.getBytes(StandardCharsets.UTF_8);
        source = HologramBlueprintPreview.snapshot(input);
        document = HologramLocalBlueprintDocument.open(input);
        var data = new NBTTagCompound();
        data.setBoolean("localBlueprintDocument", true);
        data.setString("session", "owned-detached-markers");
        data.setBoolean("target", true);
        data.setBoolean("supported", true);
        data.setInteger("y", 64);
        data.setInteger("selected", -1);
        data.setLong("planRevision", 1L);
        var cells = new NBTTagList();
        var nodes = new NBTTagList();
        for (int i = 0; i < 3; i++) {
            var cell = new NBTTagCompound();
            cell.setInteger("dx", i * 5 - 5);
            cell.setInteger("x", i * 5 - 5);
            cell.setInteger("y", 64);
            cell.setString("id", "minecraft:stone");
            cell.setString("wantId", "minecraft:stone");
            cell.setString("status", "missing");
            cells.appendTag(cell);
            var node = new NBTTagCompound();
            node.setInteger("x", i * 5 - 5);
            node.setString("kind", "node");
            nodes.appendTag(node);
        }
        data.setTag("cells", cells);
        var processing = new NBTTagCompound();
        processing.setTag("quantumNodes", nodes);
        data.setTag("processing", processing);
        fixture = new HologramState(data);
        editor = new HologramScreen(fixture);
        editor.ui.session.installLocalDocument(document, fixture);
        group = new HologramQuantumGroupsScreen(editor, fixture);
    }

    /** Observe only a loaded actor chunk. Keep the historical observer's runtime names under test on both sides. */
    static Map<String, Object> nativeLight(World world, double px, double py, double pz) throws Exception {
        int x = (int) Math.floor(px), y = (int) Math.floor(py), z = (int) Math.floor(pz);
        String index = world.isRemote ? "field_73236_b" : "field_73244_f";
        String getter = world.isRemote ? "func_72925_a" : "func_72972_b";
        var chunks = TestLabCommonOps.get(world.getChunkProvider(), index);
        var lookup = TestLabCommonOps.method(chunks.getClass(), "func_76164_a", long.class);
        Object chunk = lookup.invoke(chunks, ChunkCoordIntPair.chunkXZ2Int(x >> 4, z >> 4));
        require(chunk instanceof Chunk && !(chunk instanceof EmptyChunk), "Actor chunk is not actually loaded");
        var light = TestLabCommonOps
            .method(world.getClass(), getter, EnumSkyBlock.class, int.class, int.class, int.class);
        int block = (Integer) light.invoke(world, EnumSkyBlock.Block, x, y, z);
        int sky = world.provider.hasNoSky ? 0 : (Integer) light.invoke(world, EnumSkyBlock.Sky, x, y, z);
        require(block >= 0 && block <= 15 && sky >= 0 && sky <= 15, "Invalid native light sample");
        Map<String, Object> witness = new LinkedHashMap<>();
        witness.put("resident", index);
        witness.put("getter", getter);
        witness.put("block", block);
        witness.put("sky", sky);
        return witness;
    }

    void open(Minecraft mc) throws Exception {
        require(mc.currentScreen == null && HologramClient.state == null, "A previous editor is still active");
        require(owner(), "Detached editor did not retain its local document");
        group.openFrom(null);
        require(mc.currentScreen == group, "The detached group draft did not open");
        facts.put("fixture", "three synthetic nodes; native GUI Post and mouseClicked; no server submission");
        facts.put("gl", GL11.glGetString(GL11.GL_VERSION));
        facts.put(
            "profileMask",
            GLContext.getCapabilities().OpenGL32 ? GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK) : 0);
        facts.put("clientLight", nativeLight(mc.theWorld, mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ));
        var buffer = org.lwjgl.BufferUtils.createFloatBuffer(16);
        // GL_CURRENT_COLOR is not a legal Core read. Verify the same actual getter using an available read-only state.
        java.lang.reflect.Method query;
        try {
            query = GL11.class.getMethod("glGetFloatv", int.class, java.nio.FloatBuffer.class);
        } catch (NoSuchMethodException legacy) {
            query = GL11.class.getMethod("glGetFloat", int.class, java.nio.FloatBuffer.class);
        }
        query.invoke(null, GL11.GL_COLOR_CLEAR_VALUE, buffer);
        for (int i = 0; i < 4; i++) require(Float.isFinite(buffer.get(i)), "Invalid GL state read");
        facts.put("glRead", query.getName());
        labels(mc);
        capture();
    }

    private void labels(Minecraft mc) throws Exception {
        String count = HologramCutStoragePreview.format("count", 37);
        String bounds = HologramCutStoragePreview.format("bounds_only", 17, 29, 41);
        require(
            count.contains("37") && bounds.contains("17") && bounds.contains("29") && bounds.contains("41"),
            "Cut preview omitted translated arguments");
        facts.put("cutCount", count);
        facts.put("cutBounds", bounds);
        for (boolean picture : new boolean[] { true, false }) {
            String label = editor.ui.tutorial.attachmentLessonLabel(picture);
            String prefix = "gtmb.hologram." + (picture ? "picture" : "text") + "_editor.tutorial";
            require(
                !label.startsWith("gtmb.") && (label.equals(net.minecraft.util.StatCollector.translateToLocal(prefix))
                    || label.equals(net.minecraft.util.StatCollector.translateToLocal(prefix + "_first"))),
                "Attachment lesson did not resolve");
            facts.put(picture ? "pictureLesson" : "textLesson", label);
        }
        var text = new HologramTextEditorScreen(editor.ui, new HologramTextBox());
        var width = TestLabCommonOps.method(text.getClass(), "styleCaptionWidth", String.class);
        for (String key : new String[] { "bold", "underline", "vertical" }) {
            int actual = (Integer) width.invoke(text, key);
            String label = HologramTextEditorScreen.tr(key);
            require(
                !label.startsWith("gtmb.") && actual == 17 + mc.fontRenderer.getStringWidth(label),
                "Style label did not reserve the current real font width");
            facts.put(key, label + ":" + actual);
        }
    }

    private boolean owner() {
        return editor.ui.session.document() == document && editor.ui.session.state() == fixture
            && HologramClient.state == null;
    }

    private void capture() {
        HologramBlueprintPreview.capture(source, this::owner, rendered -> image = rendered, problem -> error = problem);
    }

    void post(GuiScreen gui, long serial) {
        if (gui == group) frame = serial;
    }

    boolean advance(Minecraft mc) throws Exception {
        require(mc.currentScreen == group && owner(), "Lost detached group owner");
        if (error != null) throw new IllegalStateException("Native thumbnail capture failed", error);
        if (image != null) {
            var fresh = image;
            image = null;
            Path path = output.resolve("historical-preview-" + captures + ".png");
            require(!Files.exists(path) && ImageIO.write(fresh, "png", path.toFile()), "Preview PNG encoding failed");
            var digest = HologramBlueprintArtifact.hash(Files.readAllBytes(path));
            facts.put("preview" + captures, digest);
            if (captures++ == 0) {
                png = digest;
                require(fresh.getWidth() > 0 && fresh.getHeight() > 0, "Empty native preview");
                boolean content = false;
                for (int y = 0; y < fresh.getHeight() && !content; y++)
                    for (int x = 0; x < fresh.getWidth() && !content; x++)
                        content = fresh.getRGB(x, y) != fresh.getRGB(0, 0);
                require(content, "Native preview contains only background");
                capture();
            } else require(png.equals(digest), "Identical source changed the native PNG");
        }
        if (frame <= clicked || !HologramRenderer.quantum()
            .previewMeshReady(fixture)) return false;
        var markers = (NBTTagList) read("renderedNodeMarkers");
        require(markers.tagCount() == 3, "Missing actual group markers");
        var model = (HologramQuantumGroupsModel) read("model");
        if (clicks == 0) {
            group.mouseClicked(0, 0, 0);
            require(model.selected.isEmpty(), "A point outside the viewport selected a node");
            facts.put("outsideIgnored", true);
        }
        if (clicks > 0) {
            require(
                model.selected.size() == 1 && model.selected.contains(clicks - 1)
                    && markers.getCompoundTagAt(clicks - 1)
                        .getBoolean("selected"),
                "Wrong marker selected after GUI Post");
        }
        if (clicks == 3) {
            if (captures < 2) return false;
            facts.put("lastFrame", frame);
            return true;
        }
        var marker = markers.getCompoundTagAt(clicks);
        float scale = (Float) read("scale");
        int x = (Integer) read("originX") + Math.round(scale * marker.getInteger("drawX"));
        int y = (Integer) read("originY") + Math.round(scale * marker.getInteger("drawY"));
        require(
            scale > 0 && scale != 1
                && marker.getBoolean("centerInViewport")
                && marker.getBoolean("drawSubmitted")
                && marker.getInteger("cell") == clicks,
            "No scaled in-viewport marker");
        group.mouseClicked(x, y, 0);
        require(
            model.selected.size() == 1 && model.selected.contains(clicks),
            "Projected center did not pick its cell");
        facts.put("scale", scale);
        facts.put("marker" + clicks, marker.toString());
        facts.put("click" + clicks, new int[] { x, y });
        facts.put("frame" + clicks, frame);
        clicked = frame;
        clicks++;
        return false;
    }

    private Object read(String name) throws ReflectiveOperationException {
        return HologramTestLabUiDiagnostics.readDiagnosticField(group, name);
    }

    void close(Minecraft mc) {
        document.closeNative();
        if (mc.currentScreen == group) mc.displayGuiScreen(null);
        facts.put("closed", HologramClient.state != fixture && mc.currentScreen != group);
    }
}
