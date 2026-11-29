// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.glu.GLU;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteTarget;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Cold resident meshes fed the same proved input, with one changed cost at each step. */
final class HologramColdCompileProbe {

    private static final int SIZE = 512;
    private static final int GROUP_CELLS = 8_192;

    enum Mode {
        BASELINE,
        FLAT,
        FLAT_DIRECT,
        FLAT_DIRECT_GROUPED
    }

    private HologramColdCompileProbe() {}

    static List<Map<String, Object>> measure(HologramState source) throws ReflectiveOperationException {
        if (!Boolean.getBoolean("miaotest.host.environment") || source.cells.size() != 136_393)
            throw new IllegalStateException("Cold compile requires the owned five-sector fixture");
        HologramRenderGeometry geometry = new HologramRenderGeometry(source);
        var witness = new MiaoVisonLiteRenderScope.StateWitness();
        var tess = java.lang.management.ManagementFactory.getThreadMXBean();
        var pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        List<Map<String, Object>> rows = new ArrayList<>();
        Mode[] modes = Mode.values();
        for (int repetition = 0; repetition < 2; repetition++) {
            for (int i = 0; i < modes.length; i++) {
                Mode mode = modes[repetition == 0 ? i : modes.length - 1 - i];
                rows.add(sample(geometry, mode, repetition, pixels, tess));
            }
        }
        if (!witness.matches()) throw new IllegalStateException("Cold compile changed caller render state");
        return rows;
    }

    private static Map<String, Object> sample(HologramRenderGeometry geometry, Mode mode, int repetition,
        ByteBuffer pixels, java.lang.management.ThreadMXBean cpu) throws ReflectiveOperationException {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("mode", mode.name());
        row.put("repetition", repetition);
        var settings = Minecraft.getMinecraft().gameSettings;
        int savedAo = settings.ambientOcclusion;
        settings.ambientOcclusion = mode == Mode.BASELINE ? 2 : 0;
        row.put("ambientOcclusion", settings.ambientOcclusion);
        try (var scope = MiaoVisonLiteRenderScope.enter(); var target = new MiaoVisonLiteTarget(SIZE, SIZE)) {
            target.bind(true);
            long started = System.nanoTime(), cpuStarted = cpu.getCurrentThreadCpuTime();
            try (var mesh = new HologramNativeMesh(geometry, false)) {
                if (mode == Mode.FLAT_DIRECT || mode == Mode.FLAT_DIRECT_GROUPED) installDirectLookup(mesh, geometry);
                long prepared = System.nanoTime();
                if (mode == Mode.FLAT_DIRECT_GROUPED) compileGroups(mesh, geometry);
                else mesh.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
                long compiled = System.nanoTime();
                if (!mesh.failures()
                    .isEmpty() || mesh.compiledVisibleCells() < 135_000)
                    throw new IllegalStateException(
                        "Cold compile failed: " + mesh.failures()
                            .values()
                            .stream()
                            .findFirst()
                            .orElse("incomplete geometry"));
                draw(mesh, geometry.bounds());
                long submitted = System.nanoTime();
                pixels.clear();
                target.readRgba(scope, pixels);
                long complete = System.nanoTime();
                int occupied = 0;
                for (int at = 0; at < SIZE * SIZE * 4; at += 4)
                    if ((pixels.get(at) & 255) + (pixels.get(at + 1) & 255) + (pixels.get(at + 2) & 255) > 12)
                        occupied++;
                if (occupied < 10_000) throw new IllegalStateException("Cold compile produced no full scene raster");
                row.put("cells", mesh.compiledVisibleCells());
                row.put("sourceCells", geometry.size());
                row.put("groups", mesh.compilations());
                row.put("lists", field(HologramNativeMesh.class, "residentBatches").getInt(mesh));
                row.put("occupiedPixels", occupied);
                row.put("prepareNs", prepared - started);
                row.put("compileNs", compiled - prepared);
                row.put("submitNs", submitted - compiled);
                row.put("gpuReadbackNs", complete - submitted);
                row.put("wholeNs", complete - started);
                long cpuEnded = cpu.getCurrentThreadCpuTime();
                if (cpuStarted >= 0 && cpuEnded >= cpuStarted) row.put("clientCpuNs", cpuEnded - cpuStarted);
            }
        } finally {
            settings.ambientOcclusion = savedAo;
        }
        return row;
    }

    private static void installDirectLookup(HologramNativeMesh mesh, HologramRenderGeometry geometry)
        throws ReflectiveOperationException {
        // Match the original all-layer source. Both variants use the same Tile and Forge renderer path.
        var exact = new Long2ObjectOpenHashMap<HologramState.Cell>(geometry.size());
        for (var key : geometry.sections()) geometry.visit(
            key,
            0,
            geometry.sectionSize(key),
            (ordinal, x, y, z, cell) -> exact.put(CoordinatePacker.pack(x, y, z), cell));
        if (exact.size() != geometry.size()) throw new IllegalStateException("Cold fixture coordinate collision");
        HologramRegionCache.Lookup positions = (x, y, z) -> exact.get(CoordinatePacker.pack(x, y, z));
        field(HologramBlockAccess.class, "cells").set(mesh.access(), positions);
    }

    private static void compileGroups(HologramNativeMesh mesh, HologramRenderGeometry geometry)
        throws ReflectiveOperationException {
        Class<?> sectionType = nested("Section"), entryType = nested("Entry");
        var section = sectionType.getDeclaredConstructor(HologramRegionCache.Key.class);
        section.setAccessible(true);
        var entry = entryType
            .getDeclaredConstructor(int.class, int.class, int.class, int.class, HologramState.Cell.class);
        entry.setAccessible(true);
        Method compile = HologramNativeMesh.class.getDeclaredMethod("compile", sectionType, List.class);
        compile.setAccessible(true);
        @SuppressWarnings("unchecked")
        var sections = (Map<HologramRegionCache.Key, Object>) field(HologramNativeMesh.class, "sections").get(mesh);
        sections.clear();
        var entries = new ArrayList<>(GROUP_CELLS);
        Object group = null;
        for (var key : geometry.sections()) {
            if (group == null || entries.size() + geometry.sectionSize(key) > GROUP_CELLS) {
                if (group != null) compile.invoke(mesh, group, entries);
                entries.clear();
                group = section.newInstance(key);
                sections.put(key, group);
            }
            geometry.visit(key, 0, geometry.sectionSize(key), (ordinal, x, y, z, cell) -> {
                try {
                    entries.add(entry.newInstance(ordinal, x, y, z, cell));
                } catch (ReflectiveOperationException error) {
                    throw new IllegalStateException(error);
                }
            });
        }
        if (group != null) compile.invoke(mesh, group, entries);
    }

    private static void draw(HologramNativeMesh mesh, int[] b) {
        double x = ((double) b[0] + b[3] + 1) / 2, y = ((double) b[1] + b[4] + 1) / 2;
        double z = ((double) b[2] + b[5] + 1) / 2;
        double size = Math.max(b[3] - b[0], Math.max(b[4] - b[1], b[5] - b[2])) * .8;
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glColorMask(true, true, true, true);
        GL11.glViewport(0, 0, SIZE, SIZE);
        GL11.glClearColor(0, 0, 0, 0);
        GL11.glDepthMask(true);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        GL11.glOrtho(-size, size, -size, size, .1, size * 10);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();
        double cx = x + size, cy = y + size, cz = z + size * 2;
        GLU.gluLookAt((float) cx, (float) cy, (float) cz, (float) x, (float) y, (float) z, 0, 1, 0);
        mesh.draw(0, cx, cy, cz);
        mesh.drawDynamic(0, 0);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glDepthMask(false);
        mesh.draw(1, cx, cy, cz);
        mesh.drawDynamic(1, 0);
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Class<?> nested(String name) throws ClassNotFoundException {
        return Class.forName(HologramNativeMesh.class.getName() + "$" + name);
    }
}
