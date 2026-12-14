// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ScreenShotHelper;

import org.lwjgl.input.Keyboard;

import com.google.gson.GsonBuilder;
import com.miaokatze.gtmb.hologram.HologramCenterNeighborRuntimeProbe;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.hologram.TestLabCommonOps;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;

import codechicken.nei.recipe.GuiRecipe;

/** Owned, opt-in measurements only. Production rendering and budgets remain unchanged. */
final class HologramPreviewMeasurements {

    private static final long TARGET_NANOS = 700_000_000L;
    private final boolean dedupTiming = Boolean.getBoolean("gtmb.testlab.dedupTiming");
    private final Path output;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<Map<String, Object>> samples = new ArrayList<>();
    private Map<String, Object> current;
    private final Object recording;
    private long opened, firstPost, completePost, lastPost;
    private long firstCorrectPost;
    private HologramNativeMesh openingMesh, parkedAtOpen, sampleMesh;
    private long openingCompilations, parkedCompilations;
    private final List<Object> opaqueWitnesses = new ArrayList<>();
    private int appendFrames, cameraPhase, cameraPosts;
    private int previousCompiled;
    private long cameraCompilations;
    private HologramScreen screen;
    private GuiRecipe<?> nei;
    private int phase, repeats, warmCompleted;
    private boolean closed;
    private boolean tutorialDismissed;
    private HologramClientLibrary originalStore, fixtureStore;
    private volatile int fixtureRequest, fixtureRevision;
    private volatile NativeBlueprintPairStore.Receipt fixtureReceipt;
    private volatile NBTTagCompound paintedSite;
    private int fileSamples;
    private final boolean fileFirst = Boolean.getBoolean("gtmb.testlab.previewMeasurement.fileFirst");
    private boolean leadingFilePending;
    private HologramState coldCompileSource;

    HologramPreviewMeasurements(Path output, Map<String, Object> parent) throws Exception {
        if (!Boolean.getBoolean("miaotest.host.environment")) throw new IllegalStateException("Owned host only");
        this.output = output;
        // Match a returning player's guide preferences without warming a model or renderer.
        HologramEditorPreferences.get(Minecraft.getMinecraft().mcDataDir)
            .finish("projection", false);
        parent.put("previewMeasurements", report);
        report.put("samples", samples);
        report.put("projectionGuidePreviouslyDismissed", true);
        report.put("completeFrameTargetNanos", TARGET_NANOS);
        report.put(
            "scope",
            "Natural GUI events; real same-center native blueprint from the saved library editor and a proved formed-world source; sample includes normal file open; modified samples witness a real GT hatch color change");
        report.put("baselineBudgetsUnchanged", true);
        report.put("fileFirst", fileFirst);
        report.put("baselineWarmCenterSamples", 2);
        report.put("candidateWarmCenterSamples", 3);
        report.put("candidateWarmCenterSamplesObserved", 0);
        report.put(
            "comparison",
            "Same natural-GUI timing markers as archived baseline; old warm baseline has 2 samples, candidate plans 3; cold samples reported separately");
        report.put(
            "neiReference",
            Boolean.getBoolean("gtmb.testlab.previewMeasurement.nei") ? "OPTIONAL_AFTER_AB" : "NOT_RUN");
        report.put(
            "residencyObservation",
            "At most 8 first opaque batches are checked by identity at natural GUI Post; observation includes this bounded testlab overhead");
        report.put("coldSampleIncludesVerticalGpuProbe", Boolean.getBoolean("gtmb.testlab.nativeSectionMesh"));
        report.put("clockAnchorNanos", System.nanoTime());
        report.put("clockAnchorEpochMillis", System.currentTimeMillis());
        report.put("jfr", "preview-measurements.jfr");
        Class<?> config = Class.forName("jdk.jfr.Configuration");
        Object settings = config.getMethod("getConfiguration", String.class)
            .invoke(null, "profile");
        Class<?> type = Class.forName("jdk.jfr.Recording");
        recording = type.getConstructor(config)
            .newInstance(settings);
        type.getMethod("setName", String.class)
            .invoke(recording, "GTMB-preview-measurements");
        type.getMethod("start")
            .invoke(recording);
        HologramRuntimeMetrics.setEnabled(true);
    }

    void opening(String name) throws Exception {
        current = new LinkedHashMap<>();
        current.put("name", name);
        current.put("metricsBefore", metrics());
        current.put("gcStart", gc());
        samples.add(current);
        opened = System.nanoTime();
        current.put("openedNanos", opened);
        openingMesh = (HologramNativeMesh) read(HologramRenderer.editor(), "nativeMesh");
        openingCompilations = openingMesh == null ? 0 : openingMesh.compilations();
        parkedAtOpen = (HologramNativeMesh) read(HologramRenderer.editor(), "parkedMesh");
        parkedCompilations = parkedAtOpen == null ? 0 : parkedAtOpen.compilations();
        current.put("parkedMeshCompilationsAtOpen", parkedCompilations);
        current.put("nativeMeshPresentAtOpen", openingMesh != null);
        current.put("nativeMeshCompilationsAtOpen", openingCompilations);
        if ("center-first".equals(name) && fileFirst) current.put("afterFileRender", true);
        if ("blueprint-center-first".equals(name)) current.put("afterCenterRender", !fileFirst);
        firstPost = completePost = lastPost = 0;
        firstCorrectPost = 0;
        sampleMesh = null;
        opaqueWitnesses.clear();
        appendFrames = cameraPhase = cameraPosts = previousCompiled = 0;
        tutorialDismissed = false;
    }

    /** Runs only outside timed windows, on the owning server thread in the fixture world. */
    void server(HologramCenterNeighborRuntimeProbe center) throws Exception {
        int request = fixtureRequest;
        if (request == 0 || request == fixtureRevision) return;
        if (request == 3) {
            center.paintMeasurementSite();
            paintedSite = center.result();
        } else if (request == 2 && dedupTiming) {
            fixtureReceipt = center.measurementBlueprintAfterPaint(fixtureStore.directory(), fixtureReceipt);
        } else {
            fixtureReceipt = center.measurementBlueprint(fixtureStore.directory(), fixtureReceipt);
            if (request == 2) paintedSite = center.result();
        }
        fixtureRevision = request;
    }

    private void materializations(HologramState state) throws Exception {
        current.put("stateParsedRichCells", state.parsedCells);
        if (state.nativeViewport != null) {
            current.put("positionalEditorCellMaterializations", state.nativeViewport.materializedCells());
            current.put("positionalEditorCellCountExact", true);
        } else if (state.compactViewport != null) {
            Map<?, ?> cache = (Map<?, ?>) read(state.compactViewport, "cache");
            current.put("retainedPositionalEditorCells", cache.size());
            current.put("positionalEditorCellCountExact", true);
            current.put("positionalEditorCellMaterializations", state.compactViewport.materializedCells());
            Object wire = read(state.compactViewport, "wire");
            if (wire != null) {
                var source = (com.miaokatze.gtmb.hologram.HologramSnapshotPalette.CompactSource) wire;
                current.put("sourceEncoding", "native-site-v2-arrays");
                current.put("sourceNbtCellRows", 0);
                current.put("sourceDescriptors", source.descriptorCount());
            }
        } else {
            current.put("positionalEditorCellMaterializations", state.parsedCells);
            current.put("positionalEditorCellCountExact", true);
        }
    }

    /** The eight witnessed first batches stay resident while later native sections append. */
    private void observeAppend(HologramNativeMesh mesh) throws Exception {
        for (Object batch : opaqueWitnesses) {
            Object section = read(batch, "section");
            if (!((List<?>) read(section, "batches")).contains(batch))
                throw new IllegalStateException("Completed opaque batch was replaced during prefix append");
        }
        if (previousCompiled > 0 && mesh.compiledCells() > previousCompiled) appendFrames++;
        previousCompiled = mesh.compiledCells();
        if (opaqueWitnesses.size() == 8) return;
        int examined = 0, sections = 0;
        for (Object section : ((Map<?, ?>) read(mesh, "sections")).values()) {
            if (++sections > 32) break;
            for (Object batch : (List<?>) read(section, "batches")) {
                if (++examined > 64) return;
                if (((Number) read(batch, "pass")).intValue() == 0 && !opaqueWitnesses.contains(batch))
                    opaqueWitnesses.add(batch);
                if (opaqueWitnesses.size() == 8) return;
            }
        }
    }

    private boolean verifyCamera() throws Exception {
        if (dedupTiming) return true;
        if (cameraPhase == 0) {
            if (sampleMesh == null || !sampleMesh.complete()
                || !sampleMesh.failures()
                    .isEmpty())
                throw new IllegalStateException("Camera verification requires complete valid native geometry");
            cameraCompilations = sampleMesh.compilations();
            double yaw = screen.ui.preview.yaw, pitch = screen.ui.preview.pitch;
            String accepted = "";
            for (String name : new String[] { "rightView", "topView", "frontView" }) {
                var binding = screen.ui.tools.commands()
                    .get(name);
                if (binding == null || binding.key == Keyboard.KEY_NONE || binding.modifiers != 0) continue;
                HologramMuiProbeInput.key(screen, (char) 0, binding.key);
                if (screen.ui.preview.yaw != yaw || screen.ui.preview.pitch != pitch) {
                    accepted = name + "/" + Keyboard.getKeyName(binding.key);
                    break;
                }
            }
            if (accepted.isEmpty())
                throw new IllegalStateException("Native camera shortcut was not accepted by the measured screen");
            current.put("cameraInput", "Normal MUI key dispatch:" + accepted + "; natural subsequent GUI Post frames");
            current.put("cameraBeforeCompilations", cameraCompilations);
            cameraPhase = 1;
            return false;
        }
        if (cameraPosts < 3) return false;
        long difference = sampleMesh.compilations() - cameraCompilations;
        current.put("cameraStaticCompilationDelta", difference);
        current.put("cameraNaturalPostFrames", cameraPosts);
        if (difference != 0) throw new IllegalStateException("Camera action recompiled static native geometry");
        if (!current.containsKey("cameraScreenshot"))
            throw new IllegalStateException("Camera natural frame lacks screenshot");
        cameraPhase = 2;
        return true;
    }

    private String screenshot(String suffix) throws Exception {
        Minecraft mc = Minecraft.getMinecraft();
        String name = "preview-" + current.get("name") + "-" + suffix + ".png";
        Files.createDirectories(output.resolve("screenshots"));
        ScreenShotHelper.saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        if (!Files.isRegularFile(
            output.resolve("screenshots")
                .resolve(name)))
            throw new IllegalStateException("Natural measurement screenshot missing");
        return "screenshots/" + name;
    }

    private static Map<String, Long> gc() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (var bean : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            result.put(bean.getName() + ".collections", bean.getCollectionCount());
            result.put(bean.getName() + ".millis", bean.getCollectionTime());
        }
        return result;
    }

    void observe(HologramScreen exact) {
        screen = exact;
    }

    void completed(HologramState state, NBTTagCompound expected) throws Exception {
        long observed = System.nanoTime() - opened;
        verifyRenderedCenter(state, expected);
        if (!Boolean.TRUE.equals(current.get("sampleCompleted"))) {
            current.put("sampleCompleted", true);
            if (String.valueOf(current.get("name"))
                .startsWith("center-reopen-")) report.put("candidateWarmCenterSamplesObserved", ++warmCompleted);
        }
        current.put("observedCompleteNanos", observed);
        current.put("firstNaturalPostNanos", firstPost == 0 ? -1 : firstPost - opened);
        current.put("completeNaturalPostNanos", completePost == 0 ? -1 : completePost - opened);
        current.put("firstCorrectMaterialNaturalPostNanos", firstCorrectPost == 0 ? -1 : firstCorrectPost - opened);
        current.put("cellCount", state.cells.size());
        if (state.data.getBoolean("controllerTargetOnly")) {
            current.put("nativeStage", state.data.getString("nativeStage"));
            current.put("formedDisplayReused", read(screen, "reusedFormedDisplay"));
            current.put("nativeExecutionSupported", state.data.getBoolean("nativeExecutionSupported"));
            current.put("session", state.session);
            current.put("generation", state.data.getString("generation"));
            current.put("formationRevision", state.data.getLong("nativeFormationRevision"));
            current.put("targetMain", state.data.getInteger("main"));
            current.put(
                "targetSectors",
                state.data.getCompoundTag("channels")
                    .getInteger("ore_center_sectors"));
        }
        if (state.nativeViewport != null)
            current.put("nativeMaterializedCells", state.nativeViewport.materializedCells());
        materializations(state);
        current.put("appendFramesObserved", appendFrames);
        current.put("opaqueBatchesWitnessed", opaqueWitnesses.size());
        current.put("opaqueWitnessesRetained", true);
        current.put("gcEnd", gc());
        current.put("metricsEnd", metrics());
        current.put(
            "lesson",
            HologramRenderer.editor()
                .lessonInspection(state)
                .toString());
        write();
        if ("center-first".equals(current.get("name"))) coldCompileSource = state;
    }

    /** Drive the unrendered fixture file before the controller UI when a separate process requests file-first. */
    boolean leadingFile(Minecraft mc, NBTTagCompound expected) throws Exception {
        if (!fileFirst || fileSamples != 0) return false;
        if (!leadingFilePending) {
            leadingFilePending = true;
            phase = 5;
        }
        tick(mc, expected);
        return true;
    }

    boolean tick(Minecraft mc, NBTTagCompound expected) throws Exception {
        if (screen != null && screen.ui.tutorial.active()) {
            if (!tutorialDismissed) {
                HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
                tutorialDismissed = true;
                if (current != null) {
                    current.put("tutorialEscapeNanos", System.nanoTime() - opened);
                    write();
                }
            }
            return false;
        }
        if (phase == 0) {
            opening("center-reopen-" + (++repeats));
            screen = HologramScreen.localController(
                mc.theWorld.getTileEntity(
                    expected.getInteger("anchorX"),
                    expected.getInteger("anchorY"),
                    expected.getInteger("anchorZ")),
                0,
                2);
            screen.openFrom(mc.currentScreen);
            phase = 1;
        } else if (phase == 1) {
            if (!Boolean.TRUE.equals(current.get("sampleCompleted"))) {
                HologramState state = screen.ui.session.state();
                if (!formedTargetReady(state) || completePost == 0) return false;
                if (state.cells.size() != expected.getInteger("targetCellCount"))
                    throw new IllegalStateException("Warm center target size changed");
                if (!verifyCamera()) return false;
                completed(state, expected);
            }
            if (mc.currentScreen == screen) closeMeasuredScreen(mc);
            if (mc.currentScreen == screen) return false;
            screen = null;
            if (repeats < 3) phase = 0;
            else {
                repeats = 0;
                phase = 5;
            }
        } else if (phase == 2) {
            if (!Boolean.getBoolean("gtmb.testlab.previewMeasurement.nei")) {
                phase = 8;
                return true;
            }
            opening("nei-center-default-first");
            nei = HologramNeiFirstFrame.open(
                mc,
                new ItemStack(
                    gregtech.api.enums.ItemList.Machine_Multi_BlastFurnace.get(1)
                        .getItem(),
                    1,
                    expected.getInteger("controllerId")));
            phase = 3;
        } else if (phase == 3) {
            if (completePost == 0) return false;
            write();
            Object view = read(nei.getHandler(), "guiHandler");
            opening("nei-center-ore-sectors-5");
            Method set = method(view.getClass(), "setChannelTier", String.class, int.class);
            set.invoke(view, "ore_center_sectors", 5);
            current.put("configurationCallNanos", System.nanoTime() - opened);
            phase = 4;
        } else if (phase == 4) {
            if (completePost == 0) return false;
            current.put("metricsEnd", metrics());
            write();
            mc.displayGuiScreen(null);
            nei = null;
            phase = 8;
        } else if (phase == 5) {
            if (fixtureStore != null) {
                phase = dedupTiming && paintedSite == null && !leadingFilePending ? 11 : 6;
                return false;
            }
            // Keep pair-store staging outside the screenshot receipt tree and its Win32 path limit.
            Path directory = output.resolveSibling("gtmb-catalog-" + output.getFileName());
            Files.createDirectory(directory);
            fixtureStore = new HologramClientLibrary(directory);
            var library = HologramLibraryClient.INSTANCE;
            originalStore = library.privateStore();
            field(library.getClass(), "store").set(library, fixtureStore);
            report.put(
                "blueprintFixtureStore",
                fixtureStore.directory()
                    .toString());
            fixtureRequest = 1;
            current = null;
            phase = dedupTiming && !leadingFilePending ? 11 : 6;
        } else if (phase == 6) {
            if (fixtureRevision != fixtureRequest) return false;
            if (screen == null) {
                screen = HologramScreen.localWorkspace(mc.thePlayer.getHeldItem(), mc.thePlayer.dimension);
                tutorialDismissed = false;
                screen.openFrom(mc.currentScreen);
                return false;
            }
            if (mc.currentScreen != screen) return false;
            String name = fixtureRevision == 2 ? "blueprint-center-modified-reopen"
                : fileSamples == 0 ? "blueprint-center-first" : "blueprint-center-reopen-" + fileSamples;
            var openPreset = method(
                HologramUiLibrary.class,
                "sendPresetSwitch",
                String.class,
                String.class,
                boolean.class);
            opening(name);
            current.put("fileSha256", fixtureReceipt.physicalHash);
            openPreset.invoke(
                screen.ui.library,
                "editPreset",
                HologramCenterNeighborRuntimeProbe.MEASUREMENT_BLUEPRINT,
                false);
            phase = 7;
        } else if (phase == 7) {
            HologramState state = screen.ui.session.state();
            if (completePost == 0) {
                if (System.nanoTime() - opened > 20_000_000_000L) {
                    var displayed = HologramRenderer.previewDisplayState();
                    current.put("lastBlueprintNotice", screen.ui.session.notice);
                    current.put("lastBlueprintOccupied", state.cells.size());
                    current.put("lastDisplayedOccupied", displayed == null ? -1 : displayed.cells.size());
                    current.put("lastBlueprintLocalBusy", screen.ui.library.localBusy());
                    current.put("lastBlueprintNativeViewport", state.nativeViewport != null);
                    current.put("lastBlueprintTutorialActive", screen.ui.tutorial.active());
                    current.put("lastBlueprintScreenshot", screenshot("not-complete"));
                    write();
                    throw new IllegalStateException("Real saved blueprint did not present a complete frame");
                }
                return false;
            }
            if (!Boolean.TRUE.equals(current.get("sampleCompleted"))) {
                if (!verifyCamera()) return false;
                completed(state, expected);
            }
            if (mc.currentScreen == screen) closeMeasuredScreen(mc);
            if (mc.currentScreen == screen) return false;
            screen = null;
            current = null;
            fileSamples++;
            if (leadingFilePending) {
                leadingFilePending = false;
                phase = 0;
            } else if (fixtureRevision == 2) {
                if (!dedupTiming) report.put("coldCompileAB", HologramColdCompileProbe.measure(coldCompileSource));
                coldCompileSource = null;
                write();
                phase = Boolean.getBoolean("gtmb.testlab.previewMeasurement.nei") ? 2 : 8;
            } else if (fileSamples < 4) phase = 6;
            else {
                fixtureRequest = 2;
                phase = dedupTiming ? 6 : 9;
            }
        } else if (phase == 9) {
            if (fixtureRevision != (dedupTiming ? 3 : 2) || paintedSite == null) return false;
            int[] p = paintedSite.getIntArray("measurementPaintOffset");
            int ax = expected.getInteger("anchorX"), ay = expected.getInteger("anchorY"),
                az = expected.getInteger("anchorZ");
            if (!(mc.theWorld.getTileEntity(
                ax + p[0],
                ay + p[1],
                az + p[2]) instanceof gregtech.api.metatileentity.BaseMetaTileEntity gt)
                || gt.getColorization() != paintedSite.getInteger("measurementPaintAfter")) return false;
            opening("center-modified-reopen");
            screen = HologramScreen.localController(mc.theWorld.getTileEntity(ax, ay, az), 0, 2);
            screen.openFrom(mc.currentScreen);
            phase = 10;
        } else if (phase == 10) {
            if (!Boolean.TRUE.equals(current.get("sampleCompleted"))) {
                if (completePost == 0) return false;
                HologramState state = screen.ui.session.state();
                if (!formedTargetReady(state) || state.cells.size() != expected.getInteger("targetCellCount"))
                    throw new IllegalStateException("Painting a world hatch changed the reopened target");
                if (!verifyCamera()) return false;
                completed(state, expected);
            }
            if (mc.currentScreen == screen) closeMeasuredScreen(mc);
            if (mc.currentScreen == screen) return false;
            screen = null;
            current = null;
            phase = 6;
        } else if (phase == 11) {
            if (fixtureRevision != 1) return false;
            fixtureRequest = 3;
            phase = 9;
        }
        return phase == 8;
    }

    private void closeMeasuredScreen(Minecraft mc) throws Exception {
        if (dedupTiming) mc.displayGuiScreen(null);
        else HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
    }

    /** Validate the actual rendered source outside start-to-complete timing. */
    private void verifyRenderedCenter(HologramState state, NBTTagCompound expected) {
        HologramState displayed = HologramRenderer.previewDisplayState();
        boolean file = current.containsKey("fileSha256");
        int count = file ? expected.getInteger("actualCellCount") + 1 : expected.getInteger("targetCellCount");
        if (completePost == 0 || sampleMesh == null
            || displayed == null
            || state.cells.size() != count
            || displayed.cells.size() != count) throw new IllegalStateException("No complete rendered center frame");
        if (file) {
            if (!exactFile(displayed) || !exactFile(state))
                throw new IllegalStateException("Complete frame did not come from the exact saved center file");
            current.put(
                "displayedFileSha256",
                displayed.nativeViewport.geometry.definition()
                    .revision());
        }
        int ax = file ? 0 : expected.getInteger("anchorX"), ay = file ? 0 : expected.getInteger("anchorY"),
            az = file ? 0 : expected.getInteger("anchorZ");
        var access = sampleMesh.access();
        var geometry = new HologramRenderGeometry(displayed);
        NBTTagList rows = expected.getTagList(file ? "expectedRows" : "targetExpectedRows", 10);
        if (rows.tagCount() == 0) throw new IllegalStateException("No bounded native fixture witnesses");
        int nativeFacingWitnesses = 0;
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            int x = ax + row.getInteger("x"), y = ay + row.getInteger("y"), z = az + row.getInteger("z");
            var block = access.getBlock(x, y, z);
            if (geometry.at(x, y, z) == null || !row.getString("block")
                .equals(net.minecraft.block.Block.blockRegistry.getNameForObject(block))
                || row.getInteger("meta") != access.getBlockMetadata(x, y, z))
                throw new IllegalStateException(
                    "Rendered center differs from native fixture at " + x + "," + y + "," + z);
            int facing = row.getInteger("facing");
            if (facing < 0) continue;
            if (!(access.getTileEntity(x, y, z) instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt)
                || gt.getFrontFacing()
                    .ordinal() != facing
                || row.hasKey("item", 10) && gt.getMetaTileID() != row.getCompoundTag("item")
                    .getShort("Damage"))
                throw new IllegalStateException(
                    "Rendered native tile identity/face differs at " + x + "," + y + "," + z);
            nativeFacingWitnesses++;
        }
        current.put("fixtureGeometryWitnessRows", rows.tagCount());
        current.put("fixtureNativeFacingWitnessRows", nativeFacingWitnesses);
        if ("center-modified-reopen".equals(current.get("name"))) verifyTargetIgnoresPaint(geometry, ax, ay, az);
        if ("blueprint-center-modified-reopen".equals(current.get("name"))) {
            // A saved blueprint serializes this hatch. A controller target above must not copy the live site.
            int[] offset = paintedSite.getIntArray("measurementPaintOffset");
            int paint = paintedSite.getInteger("measurementPaintAfter");
            Object original = samples.stream()
                .filter(sample -> "blueprint-center-first".equals(sample.get("name")))
                .findFirst()
                .get()
                .get("fileSha256");
            if (original.equals(current.get("fileSha256")) || paint == paintedSite.getInteger("measurementPaintBefore")
                || !(access.getTileEntity(
                    offset[0],
                    offset[1],
                    offset[2]) instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity hatch)
                || hatch.getColorization() != paint)
                throw new IllegalStateException("The revised blueprint lost the captured hatch paint");
            current.put("savedHatchPaint", paint);
            current.put("changedHatchOffset", offset);
        }
    }

    private boolean exactFile(HologramState state) {
        return state.nativeViewport != null && state.nativeViewport.geometry.definition()
            .revision()
            .equals(current.get("fileSha256"));
    }

    private void verifyTargetIgnoresPaint(HologramRenderGeometry geometry, int ax, int ay, int az) {
        int[] offset = paintedSite.getIntArray("measurementPaintOffset");
        HologramState.Cell cell = geometry.at(ax + offset[0], ay + offset[1], az + offset[2]);
        int paint = paintedSite.getInteger("measurementPaintAfter");
        if (cell != null
            && (cell.actualStack != null || cell.displayInteger(false, "color", Integer.MIN_VALUE) == paint))
            throw new IllegalStateException("The target copied the live hatch paint");
        current.put("worldHatchPaintIgnored", true);
        current.put("changedHatchOffset", offset);
    }

    static boolean formedTargetReady(HologramState state) {
        return state.data.getBoolean("nativeTargetReady") && state.data.getBoolean("controllerTargetOnly")
            && "FORMED".equals(state.data.getString("nativeStage"));
    }

    void guiPost(GuiScreen gui, long frame) throws Exception {
        if (current == null) return;
        if (gui != screen && gui != nei) return;
        long now = System.nanoTime();
        if (firstPost == 0) firstPost = now;
        if (lastPost != 0) current.put(
            "maxGuiPostIntervalNanos",
            Math.max(((Number) current.getOrDefault("maxGuiPostIntervalNanos", 0L)).longValue(), now - lastPost));
        lastPost = now;
        if (gui instanceof HologramScreen shown) {
            if (shown.ui.tutorial.active()) return;
            HologramState displayed = HologramRenderer.previewDisplayState();
            HologramState wanted = shown.ui.session.state();
            if (String.valueOf(current.get("name"))
                .startsWith("center-") && !formedTargetReady(wanted)) return;
            if (displayed == null || displayed.cells.size() < 1000) return;
            if (current.containsKey("fileSha256") && !exactFile(displayed)) return;
            if (displayed.identity != wanted.identity) return;
            NBTTagCompound inspection = HologramRenderer.editor()
                .lessonInspection(displayed);
            if (!inspection.getBoolean("snapshotPresented")) return;
            HologramNativeMesh mesh = (HologramNativeMesh) read(HologramRenderer.editor(), "nativeMesh");
            if (mesh == null || !mesh.ready() || mesh.compiledVisibleCells() == 0) return;
            if (sampleMesh != null && mesh != sampleMesh) {
                current.put("meshOwnerChanges", ((Number) current.getOrDefault("meshOwnerChanges", 0)).intValue() + 1);
                if (cameraPhase != 0)
                    throw new IllegalStateException("Camera changed the measured source's mesh owner");
                opaqueWitnesses.clear();
                previousCompiled = 0;
                completePost = 0;
            }
            sampleMesh = mesh;
            observeAppend(mesh);
            if (firstCorrectPost == 0) {
                firstCorrectPost = now;
                current.put("firstCorrectMaterialNaturalPostNanos", now - opened);
                current.put("firstCorrectMaterialCompiledCells", mesh.compiledCells());
                current.put("firstCorrectMaterialFrame", frame);
                current.put(
                    "firstCorrectMaterialScreenshot",
                    "NOT_CAPTURED: synchronous prefix PNG would affect full-frame A/B");
                materializations(displayed);
            }
            if (completePost != 0) {
                if (cameraPhase == 1 && ++cameraPosts == 3)
                    current.put("cameraScreenshot", screenshot("camera-resident"));
                return;
            }
            current.put("nativeFailures", new LinkedHashMap<>(mesh.failures()));
            if (!mesh.failures()
                .isEmpty()) {
                write();
                throw new IllegalStateException("Measured native geometry failed: " + mesh.failures());
            }
            if (!mesh.complete() || !mesh.failures()
                .isEmpty()
                || !HologramRenderer.editor()
                    .previewMeshReady(displayed))
                return;
            current.put("compiledCellsAtComplete", mesh.compiledCells());
            current.put("nativeMeshCompilationsAtComplete", mesh.compilations());
            current.put("nativeMeshReusedAtComplete", mesh == openingMesh);
            current.put("restoredParkedMesh", mesh == parkedAtOpen);
            current.put(
                "nativeMeshCompilationDelta",
                mesh.compilations()
                    - (mesh == openingMesh ? openingCompilations : mesh == parkedAtOpen ? parkedCompilations : 0));
        } else if (gui == nei) {
            Object view = read(nei.getHandler(), "guiHandler"), renderer = read(view, "renderer");
            if (renderer == null) return;
            int cells = ((java.util.Set<?>) read(renderer, "renderedBlocks")).size();
            if (cells < 1000 || phase == 4 && cells < 100000) return;
            ItemStack trigger = (ItemStack) read(view, "trigger");
            current.put("trigger", trigger.toString());
            current.put("triggerNbt", String.valueOf(trigger.stackTagCompound));
            current.put("cellCount", cells);
        } else return;
        if (completePost != 0) return;
        completePost = now;
        current.put("maxLoadingGuiPostIntervalNanos", current.getOrDefault("maxGuiPostIntervalNanos", 0L));
        Object ready = current.get("preparationReadyNanos");
        if (ready instanceof Number && now - opened < ((Number) ready).longValue())
            throw new IllegalStateException("A stale screen cannot complete the new display sample");
        current.put("completeNaturalPostNanos", now - opened);
        current.put("withinCompleteFrameTarget", now - opened <= TARGET_NANOS);
        current.put("naturalFrame", frame);
        current.put("displayWidth", Minecraft.getMinecraft().displayWidth);
        current.put("displayHeight", Minecraft.getMinecraft().displayHeight);
        String name = "preview-" + current.get("name") + ".png";
        Minecraft mc = Minecraft.getMinecraft();
        ScreenShotHelper.saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        current.put("screenshot", "screenshots/" + name);
        write();
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) try {
            Field field = TestLabCommonOps.field(type, name);
            return field;
        } catch (NoSuchFieldException absent) {}
        throw new NoSuchFieldException(name);
    }

    private static Object read(Object target, String name) throws Exception {
        return field(target.getClass(), name).get(target);
    }

    private static Method method(Class<?> type, String name, Class<?>... args) throws Exception {
        for (; type != null; type = type.getSuperclass()) try {
            Method value = TestLabCommonOps.method(type, name, args);
            return value;
        } catch (NoSuchMethodException absent) {}
        throw new NoSuchMethodException(name);
    }

    private static Map<String, Object> metrics() {
        NBTTagCompound source = HologramRuntimeMetrics.snapshot();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("atNanos", System.nanoTime());
        for (String kind : new String[] { "activity", "queues" }) {
            NBTTagCompound values = source.getCompoundTag(kind);
            Map<String, Object> rows = new LinkedHashMap<>();
            for (Object key : values.func_150296_c()) {
                String name = (String) key;
                if (kind.equals("queues")) rows.put(name, values.getLong(name));
                else {
                    NBTTagCompound value = values.getCompoundTag(name);
                    Map<String, Long> row = new LinkedHashMap<>();
                    for (String field : new String[] { "calls", "totalNanos", "maxNanos" })
                        row.put(field, value.getLong(field));
                    rows.put(name, row);
                }
            }
            out.put(kind, rows);
        }
        List<Map<String, Object>> stages = new ArrayList<>();
        NBTTagList trace = source.getTagList("loadStages", 10);
        for (int i = 0; i < trace.tagCount(); i++) {
            NBTTagCompound value = trace.getCompoundTagAt(i);
            Map<String, Object> row = new LinkedHashMap<>();
            for (String name : new String[] { "stage", "session", "endpoint" }) row.put(name, value.getString(name));
            for (String name : new String[] { "revision", "requestSequence", "transportSequence", "atNanos", "count" })
                row.put(name, value.getLong(name));
            stages.add(row);
        }
        out.put("loadStages", stages);
        out.put("loadTraceDropped", source.getLong("loadTraceDropped"));
        return out;
    }

    private void write() throws Exception {
        Files.write(
            output.resolve("preview-measurements.json"),
            new GsonBuilder().setPrettyPrinting()
                .create()
                .toJson(report)
                .getBytes(StandardCharsets.UTF_8));
    }

    void close() throws Exception {
        if (closed) return;
        closed = true;
        if (current != null) {
            current.put("metricsAtClose", metrics());
            if (sampleMesh != null) {
                current.put("compiledCellsAtClose", sampleMesh.compiledCells());
                current.put("compilationsAtClose", sampleMesh.compilations());
                current.put("completeAtClose", sampleMesh.complete());
            }
        }
        Exception failure = null;
        Minecraft mc = Minecraft.getMinecraft();
        if (screen != null && mc.currentScreen == screen || nei != null && mc.currentScreen == nei)
            mc.displayGuiScreen(null);
        try {
            recording.getClass()
                .getMethod("stop")
                .invoke(recording);
            recording.getClass()
                .getMethod("dump", Path.class)
                .invoke(recording, output.resolve("preview-measurements.jfr"));
        } catch (Exception problem) {
            failure = problem;
        }
        boolean recordingClosed = false;
        try {
            recording.getClass()
                .getMethod("close")
                .invoke(recording);
            recordingClosed = true;
        } catch (Exception problem) {
            if (failure == null) failure = problem;
            else failure.addSuppressed(problem);
        }
        if (fixtureStore != null && originalStore != null) try {
            var library = HologramLibraryClient.INSTANCE;
            Field store = field(library.getClass(), "store");
            if (store.get(library) != fixtureStore) throw new IllegalStateException("Fixture library owner changed");
            store.set(library, originalStore);
            report.put("originalLibraryStoreRestored", true);
        } catch (Exception problem) {
            if (failure == null) failure = problem;
            else failure.addSuppressed(problem);
        }
        report.put("recordingClosed", recordingClosed);
        report.put("measurementResourcesClosed", failure == null);
        if (failure != null) report.put("measurementCleanupFailure", failure.toString());
        write();
        if (failure != null) throw failure;
    }
}
