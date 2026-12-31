// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureMap;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.P;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;

/** One depth-sorted, streamed draw using the original workbench attributes and GLSL 1.20 programs. */
final class HologramAssemblyFieldDraw {

    static final HologramAssemblyFieldDraw INSTANCE = new HologramAssemblyFieldDraw();
    // Bound both the retained upload slab and the sorted transparent pass, independent of job size.
    // Reserve the final 16 faces for the full-width pressure plate and its twelve collar segments.
    private static final int MAX_QUADS = 1 << 17;

    private static final int STRIDE = 15, QUAD = 4 * STRIDE;
    private final FloatBuffer view = BufferUtils.createFloatBuffer(16), projection = BufferUtils.createFloatBuffer(16),
        matrix = BufferUtils.createFloatBuffer(16);
    private final IntBuffer viewport = BufferUtils.createIntBuffer(16);
    private float[] vertices = new float[256 * QUAD];
    private long[] order = new long[256];
    private FloatBuffer upload = BufferUtils.createFloatBuffer(vertices.length);
    private IntBuffer indices = BufferUtils.createIntBuffer(order.length * 6);
    private boolean textured;
    private int count, buffer, elements, vao;
    private int vboCapacityBytes, iboCapacityBytes;
    private final Program[] programs = new Program[2];
    private final boolean[] failed = new boolean[2];

    private static final class Program {

        final int handle, pos, uv, fx, shape, matrix, motion, image, texel, origin, surface, atlas;

        Program(boolean pressure) throws IOException {
            String vert = "assembly-impact.vert", frag = "assembly-impact.frag";
            handle = pressure ? HologramAssemblyPost.program(vert, frag, "IMPACT_CRUSH_REFRACTION")
                : HologramAssemblyPost.program(vert, frag);
            pos = GL20.glGetAttribLocation(handle, "aPosition");
            uv = GL20.glGetAttribLocation(handle, "aUV");
            fx = GL20.glGetAttribLocation(handle, "aEffect");
            shape = GL20.glGetAttribLocation(handle, "aShape");
            surface = GL20.glGetAttribLocation(handle, "aSurface");
            atlas = GL20.glGetUniformLocation(handle, "blockAtlas");
            matrix = GL20.glGetUniformLocation(handle, "matrix");
            motion = GL20.glGetUniformLocation(handle, "sweptMotion");
            image = GL20.glGetUniformLocation(handle, "pressureScene");
            texel = GL20.glGetUniformLocation(handle, "sceneTexel");
            origin = GL20.glGetUniformLocation(handle, "sceneOrigin");
        }
    }

    static void reload() {
        HologramAssemblyFieldDraw d = INSTANCE;
        for (Program p : d.programs) if (p != null) GL20.glDeleteProgram(p.handle);
        Arrays.fill(d.programs, null);
        Arrays.fill(d.failed, false);
        if (d.buffer != 0) GL15.glDeleteBuffers(d.buffer);
        if (d.elements != 0) GL15.glDeleteBuffers(d.elements);
        if (d.vao != 0) HologramAssemblyPost.deleteVao(d.vao);
        d.buffer = 0;
        d.elements = 0;
        d.vao = 0;
        d.vboCapacityBytes = 0;
        d.iboCapacityBytes = 0;
    }

    void begin() {
        count = 0;
        textured = false;
    }

    int faces() {
        return count;
    }

    void face(P a, P across, P rise, double kind, int seed, double alpha, double age, double light) {
        quad(
            a,
            a.plus(across),
            a.plus(across)
                .plus(rise),
            a.plus(rise),
            kind,
            seed,
            alpha,
            age,
            light);
    }

    void ground(P a, P shoe, double radius, double light, int seed) {
        int old = count;
        face(a, new P(1, 0, 0), new P(0, 0, 1), 2, seed, light, 0, light);
        if (old == count) return;
        for (int i = 0; i < 4; i++) {
            int o = old * QUAD + i * STRIDE;
            vertices[o + 3] = (float) (.5 + (vertices[o] - shoe.x()) / (2 * radius));
            vertices[o + 4] = (float) (.5 + (vertices[o + 2] - shoe.z()) / (2 * radius));
        }
    }

    void casing(P a, P across, P rise, float[] atlasUV, int u0, int t0, int u1, int t1, double kind, int seed,
        double alpha, double spread, double tier, double light) {
        int old = count;
        face(a, across, rise, kind, seed, alpha, spread, tier);
        if (count == old) return;
        textured = true;
        for (int i = 0; i < 4; i++) {
            int o = old * QUAD + i * STRIDE;
            // A CTM quarter keeps its native atlas orientation; the silver plate still spans the full block.
            vertices[o + 3] = (i == 1 || i == 2 ? u1 : u0) / 256f;
            vertices[o + 4] = (i >= 2 ? t1 : t0) / 256f;
            vertices[o + 9] = vertices[o + 10] = 16;
            vertices[o + 12] = atlasUV[2 * i];
            vertices[o + 13] = atlasUV[2 * i + 1];
            vertices[o + 14] = (float) light;
        }
    }

    void strip(P a, P b, P left, P right, double kind, int seed, double alpha, double age, double light) {
        quad(
            a.minus(left.mul(.5)),
            b.minus(right.mul(.5)),
            b.plus(right.mul(.5)),
            a.plus(left.mul(.5)),
            kind,
            seed,
            alpha,
            age,
            light);
    }

    void quad(P a, P b, P c, P d, double kind, int seed, double alpha, double age, double light) {
        if (alpha <= .018 || count >= MAX_QUADS || count >= MAX_QUADS - 16 && kind != 15 && kind != 16) return;
        if (count == order.length) {
            order = Arrays.copyOf(order, order.length * 2);
            vertices = Arrays.copyOf(vertices, order.length * QUAD);
        }
        int base = count++ * QUAD;
        float width = Math.max(1, Math.round((float) (a.distance(b) * 16)));
        float height = Math.max(1, Math.round((float) (a.distance(d) * 16)));
        for (int i = 0; i < 4; i++) {
            int o = base + i * STRIDE;
            P p = i == 0 ? a : i == 1 ? b : i == 2 ? c : d;
            vertices[o] = (float) p.x();
            vertices[o + 1] = (float) p.y();
            vertices[o + 2] = (float) p.z();
            vertices[o + 3] = i == 1 || i == 2 ? 1 : 0;
            vertices[o + 4] = i >= 2 ? 1 : 0;
            vertices[o + 5] = (float) kind;
            vertices[o + 6] = Math.floorMod(seed, 4096);
            vertices[o + 7] = (float) Math.min(1, alpha);
            vertices[o + 8] = (float) age;
            vertices[o + 9] = width;
            vertices[o + 10] = height;
            vertices[o + 11] = (float) light;
            vertices[o + 12] = vertices[o + 13] = vertices[o + 14] = 0;
        }
    }

    int finish(P eye, double rate, boolean pressure) {
        if (count == 0 || !GLContext.getCapabilities().OpenGL20) return 0;
        int variant = pressure ? 1 : 0;
        if (failed[variant]) return 0;
        Program p = programs[variant];
        if (p == null) try {
            programs[variant] = p = new Program(pressure);
        } catch (IOException | RuntimeException e) {
            failed[variant] = true;
            GTMiaoBlueprint.LOG.warn("Could not load assembly impact shaders", e);
            return 0;
        }
        try (var saved = new HologramAssemblyPost.DrawState(pressure ? 2 : -1, textured ? 1 : -1)) {
            if (saved.vaos && vao == 0) vao = HologramAssemblyPost.newVao();
            saved.vao(vao);
            if (buffer == 0) {
                buffer = GL15.glGenBuffers();
                elements = GL15.glGenBuffers();
                vboCapacityBytes = 0;
                iboCapacityBytes = 0;
            }
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_CULL_FACE);
            if (!saved.core) GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendEquation(GL14.GL_FUNC_ADD);
            GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
            GL20.glUseProgram(p.handle);
            if (textured) {
                var texture = Minecraft.getMinecraft()
                    .getTextureManager()
                    .getTexture(TextureMap.locationBlocksTexture);
                if (texture == null) return 0;
                GL13.glActiveTexture(GL13.GL_TEXTURE1);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture.getGlTextureId());
                GL20.glUniform1i(p.atlas, 1);
            }
            if (pressure) {
                GL13.glActiveTexture(GL13.GL_TEXTURE2);
                int scene = HologramAssemblyPost.copyScene();
                // Keep the field geometry when this target cannot supply refraction.
                if (scene == 0) return finish(eye, rate, false);
                GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
                GL20.glUniform2f(p.origin, viewport.get(0), viewport.get(1));
                GL20.glUniform1i(p.image, 2);
                GL20.glUniform2f(p.texel, 1f / Math.max(1, viewport.get(2)), 1f / Math.max(1, viewport.get(3)));
            }
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, view);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projection);
            for (int col = 0; col < 4; col++) for (int row = 0; row < 4; row++) {
                double sum = 0;
                for (int k = 0; k < 4; k++) {
                    double v = view.get(col * 4 + k);
                    if (col == 3) v -= view.get(k) * eye.x() + view.get(4 + k) * eye.y() + view.get(8 + k) * eye.z();
                    sum += projection.get(4 * k + row) * v;
                }
                matrix.put(col * 4 + row, (float) sum);
            }
            GL20.glUniformMatrix4(p.matrix, false, matrix);
            GL20.glUniform4f(p.motion, 108.64f, (float) (16 * rate), (float) (88 * rate * rate), .60f);
            if (upload.capacity() < count * QUAD) {
                upload = BufferUtils.createFloatBuffer(vertices.length);
                indices = BufferUtils.createIntBuffer(order.length * 6);
            }
            upload.clear();
            upload.put(vertices, 0, count * QUAD);
            upload.flip();
            for (int i = 0; i < count; i++) {
                int a = i * QUAD, c = a + 2 * STRIDE;
                float z = view.get(2) * (vertices[a] + vertices[c]) + view.get(6) * (vertices[a + 1] + vertices[c + 1])
                    + view.get(10) * (vertices[a + 2] + vertices[c + 2]);
                int bits = Float.floatToRawIntBits(z);
                int sortable = bits ^ ((bits >> 31) & 0x7fffffff);
                order[i] = ((long) sortable << 32) | i;
            }
            Arrays.sort(order, 0, count);
            indices.clear();
            for (int i = 0; i < count; i++) {
                int j = (int) order[i] * 4;
                indices.put(j)
                    .put(j + 1)
                    .put(j + 3)
                    .put(j + 3)
                    .put(j + 1)
                    .put(j + 2);
            }
            indices.flip();
            int vboBytes = count * QUAD * Float.BYTES;
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
            if (vboBytes > vboCapacityBytes) {
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, upload, GL15.GL_STREAM_DRAW);
                vboCapacityBytes = vboBytes;
            } else {
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) vboCapacityBytes, GL15.GL_STREAM_DRAW);
                GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, upload);
            }
            int iboBytes = count * 6 * Integer.BYTES;
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, elements);
            if (iboBytes > iboCapacityBytes) {
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STREAM_DRAW);
                iboCapacityBytes = iboBytes;
            } else {
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, (long) iboCapacityBytes, GL15.GL_STREAM_DRAW);
                GL15.glBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, indices);
            }
            attribute(saved, p.pos, 3, 0);
            attribute(saved, p.uv, 2, 3);
            attribute(saved, p.fx, 4, 5);
            attribute(saved, p.shape, 3, 9);
            attribute(saved, p.surface, 3, 12);
            GL11.glDrawElements(GL11.GL_TRIANGLES, count * 6, GL11.GL_UNSIGNED_INT, 0L);
            return count;
        }
    }

    private static void attribute(HologramAssemblyPost.DrawState saved, int location, int components, int offset) {
        if (location < 0) return;
        saved.enableVertexAttribArray(location);
        GL20.glVertexAttribPointer(location, components, GL11.GL_FLOAT, false, STRIDE * 4, (long) offset * 4);
    }
}
