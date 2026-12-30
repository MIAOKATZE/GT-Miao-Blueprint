// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.ResourceLocation;

import org.apache.commons.io.IOUtils;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBVertexArrayObject;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.util.glu.GLU;

import com.miaokatze.gtmb.main.GTMiaoBlueprint;

/** Takes one GPU copy of the active scene before applying the workbench's short steel desaturation. */
final class HologramAssemblyPost {

    private static final IntBuffer viewport = BufferUtils.createIntBuffer(16);
    private static final FloatBuffer model = BufferUtils.createFloatBuffer(16),
        projection = BufferUtils.createFloatBuffer(16), window = BufferUtils.createFloatBuffer(3);
    private static int post, scene, width, height, triangleVao, triangleBuffer, sceneFramebuffer;
    private static int uScene = -1, uAge = -1, uStrength = -1, uAspect = -1, uContactUV = -1, aScreenPosition = -1;
    private static boolean failed;

    static int program(String vertex, String fragment) throws IOException {
        return program(vertex, fragment, "");
    }

    static int program(String vertex, String fragment, String define) throws IOException {
        int vs = shader(vertex, GL20.GL_VERTEX_SHADER, define);
        int fs = 0, linked = 0;
        try {
            fs = shader(fragment, GL20.GL_FRAGMENT_SHADER, define);
            linked = GL20.glCreateProgram();
            GL20.glAttachShader(linked, vs);
            GL20.glAttachShader(linked, fs);
            GL20.glLinkProgram(linked);
            if (GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) == 0)
                throw new IOException(fragment + " link: " + GL20.glGetProgramInfoLog(linked, 4096));
            int result = linked;
            linked = 0;
            return result;
        } finally {
            if (linked != 0) GL20.glDeleteProgram(linked);
            if (fs != 0) GL20.glDeleteShader(fs);
            GL20.glDeleteShader(vs);
        }
    }

    private static int shader(String name, int stage, String define) throws IOException {
        String source;
        try (InputStream stream = Minecraft.getMinecraft()
            .getResourceManager()
            .getResource(new ResourceLocation("gtmb", "shaders/orbital/" + name))
            .getInputStream()) {
            source = IOUtils.toString(stream, StandardCharsets.UTF_8);
        }
        source = nativeSource(name, source, define, coreProfile());
        int shader = GL20.glCreateShader(stage);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
            String error = GL20.glGetShaderInfoLog(shader, 4096);
            GL20.glDeleteShader(shader);
            throw new IOException(name + ": " + error);
        }
        return shader;
    }

    static boolean coreProfile() {
        return GLContext.getCapabilities().OpenGL32
            && (GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK) & GL32.GL_CONTEXT_CORE_PROFILE_BIT) != 0;
    }

    /**
     * Keep the workbench math verbatim. Angelica accepts explicit core stages without re-parsing their conditionals.
     */
    static String nativeSource(String name, String source, String define, boolean core) {
        boolean vertex = name.endsWith(".vert");
        String body = source.substring(source.indexOf('\n') + 1);
        if (name.equals("impact-post.vert")) {
            if (core) return "#version 330 core\nout vec2 screenUV;\nvoid main() {\n"
                + "    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);\n"
                + "    screenUV = p; gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);\n}\n";
            return "#version 120\nattribute vec2 screenPosition; varying vec2 screenUV;\n"
                + "void main(){ screenUV = screenPosition; gl_Position = vec4(screenUV * 2.0 - 1.0, 0.0, 1.0); }\n";
        }
        if (name.equals("assembly-impact.frag")) {
            body = "uniform vec2 sceneOrigin;\n"
                + body.replace("gl_FragCoord.xy*sceneTexel", "(gl_FragCoord.xy-sceneOrigin)*sceneTexel");
        }
        // These workbench configuration switches are resolved per linked program. The compat GLSL parser otherwise
        // sees mutually exclusive declarations at once, even when the preprocessor would have removed one branch.
        StringBuilder nativeBody = new StringBuilder();
        java.util.ArrayDeque<Boolean> parents = new java.util.ArrayDeque<>();
        boolean active = true;
        for (String line : body.split("\n")) {
            String directive = line.trim();
            if (directive.startsWith("#ifdef ") || directive.startsWith("#ifndef ")) {
                parents.push(active);
                boolean defined = directive.substring(directive.indexOf(' ') + 1)
                    .trim()
                    .equals(define);
                active &= directive.startsWith("#ifdef ") == defined;
            } else if (directive.equals("#else")) active = parents.element() && !active;
            else if (directive.equals("#endif")) active = parents.pop();
            else if (active) nativeBody.append(line)
                .append('\n');
        }
        body = nativeBody.toString();
        if (!core) return "#version 120\n" + body;
        // All field inputs, including the native casing atlas coordinates, are explicit VAO attributes.
        body = body.replace("attribute ", "in ")
            .replace("varying ", vertex ? "out " : "in ")
            .replace("texture2D(", "texture(");
        if (!vertex) body = "out vec4 impactColor;\n" + body.replace("gl_FragColor", "impactColor");
        return "#version 330 core\n" + body;
    }

    static boolean hasVao() {
        return GLContext.getCapabilities().OpenGL30 || GLContext.getCapabilities().GL_ARB_vertex_array_object;
    }

    static int newVao() {
        return GLContext.getCapabilities().OpenGL30 ? GL30.glGenVertexArrays()
            : ARBVertexArrayObject.glGenVertexArrays();
    }

    static void bindVao(int vao) {
        if (GLContext.getCapabilities().OpenGL30) GL30.glBindVertexArray(vao);
        else ARBVertexArrayObject.glBindVertexArray(vao);
    }

    static void deleteVao(int vao) {
        if (GLContext.getCapabilities().OpenGL30) GL30.glDeleteVertexArrays(vao);
        else ARBVertexArrayObject.glDeleteVertexArrays(vao);
    }

    /** Save only state touched by the two passes. Removed attribute stacks are never queried on a core context. */
    static final class DrawState implements AutoCloseable {

        final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        final boolean core = coreProfile(), vaos = hasVao();
        final int vao = vaos ? GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING) : 0;
        final int array = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        final int element = vaos ? 0 : GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
        final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST),
            depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND), cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        final boolean alpha = !core && GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        final int depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        final int srcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), dstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        final int srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),
            dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        final int eqRgb = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB),
            eqAlpha = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA);
        final int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        final int slot, texture, sampler;
        final int secondSlot, secondTexture, secondSampler;
        private final int[] enabledAttribs;
        private int enabledAttribCount;

        DrawState(int slot) {
            this(slot, -1);
        }

        DrawState(int slot, int secondSlot) {
            this.slot = slot;
            this.secondSlot = secondSlot == slot ? -1 : secondSlot;
            this.enabledAttribs = vaos ? null : new int[8];
            if (!vaos) GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
            boolean hasSampler = GLContext.getCapabilities().OpenGL33;
            if (slot >= 0) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + slot);
                texture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                sampler = hasSampler ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;
                if (sampler != 0) GL33.glBindSampler(slot, 0);
            } else {
                texture = sampler = 0;
            }
            if (this.secondSlot >= 0) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + this.secondSlot);
                secondTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                secondSampler = hasSampler ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;
                if (secondSampler != 0) GL33.glBindSampler(this.secondSlot, 0);
            } else {
                secondTexture = secondSampler = 0;
            }
        }

        void vao(int owned) {
            if (vaos) bindVao(owned);
        }

        void enableVertexAttribArray(int location) {
            if (location < 0) return;
            GL20.glEnableVertexAttribArray(location);
            if (!vaos) {
                for (int i = 0; i < enabledAttribCount; i++) {
                    if (enabledAttribs[i] == location) return;
                }
                if (enabledAttribCount < enabledAttribs.length) {
                    enabledAttribs[enabledAttribCount++] = location;
                }
            }
        }

        @Override
        public void close() {
            if (vaos) bindVao(vao);
            else {
                for (int i = enabledAttribCount - 1; i >= 0; i--) {
                    GL20.glDisableVertexAttribArray(enabledAttribs[i]);
                }
                GL11.glPopClientAttrib();
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, element);
            }
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, array);
            if (secondSlot >= 0) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + secondSlot);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, secondTexture);
                if (secondSampler != 0) GL33.glBindSampler(secondSlot, secondSampler);
            }
            if (slot >= 0) {
                GL13.glActiveTexture(GL13.GL_TEXTURE0 + slot);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                if (sampler != 0) GL33.glBindSampler(slot, sampler);
            }
            if (slot >= 0 || secondSlot >= 0) {
                GL13.glActiveTexture(active);
            }
            setEnabled(GL11.GL_CULL_FACE, cull);
            setEnabled(GL11.GL_BLEND, blend);
            setEnabled(GL11.GL_DEPTH_TEST, depth);
            if (!core) setEnabled(GL11.GL_ALPHA_TEST, alpha);
            GL11.glDepthFunc(depthFunc);
            GL11.glDepthMask(depthWrite);
            GL20.glBlendEquationSeparate(eqRgb, eqAlpha);
            GL14.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            GL20.glUseProgram(program);
        }
    }

    private static void setEnabled(int cap, boolean enabled) {
        if (enabled) GL11.glEnable(cap);
        else GL11.glDisable(cap);
    }

    static int copyScene() {
        viewport.clear();
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        int w = viewport.get(2), h = viewport.get(3);
        if (w <= 0 || h <= 0) return 0;
        if (scene == 0) scene = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, scene);
        // Blitting to a single-sample texture also resolves the host's multisampled draw target.
        if (GLContext.getCapabilities().OpenGL30) return resolveScene(w, h);
        boolean split = GLContext.getCapabilities().OpenGL30 || GLContext.getCapabilities().GL_ARB_framebuffer_object
            || GLContext.getCapabilities().GL_EXT_framebuffer_blit;
        int read = split ? GL11.glGetInteger(0x8caa) : 0;
        int draw = split ? GL11.glGetInteger(0x8ca6) : 0;
        if (read != draw) OpenGlHelper.func_153171_g(0x8ca8, draw);
        int buffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        try {
            GL11.glReadBuffer(GL11.glGetInteger(GL11.GL_DRAW_BUFFER));
            if (width != w || height != h) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glCopyTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, viewport.get(0), viewport.get(1), w, h, 0);
                width = w;
                height = h;
            } else GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, viewport.get(0), viewport.get(1), w, h);
        } finally {
            GL11.glReadBuffer(buffer);
            if (read != draw) OpenGlHelper.func_153171_g(0x8ca8, read);
        }
        return scene;
    }

    private static int resolveScene(int w, int h) {
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int color = GL11.glGetInteger(GL11.GL_DRAW_BUFFER);
        if (color == GL11.GL_NONE) return 0;
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, draw);
        int previousRead = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        try {
            GL11.glReadBuffer(color);
            if (sceneFramebuffer == 0) sceneFramebuffer = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, sceneFramebuffer);
            if (w != width || h != height) {
                int unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
                try {
                    if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                    GL11.glTexImage2D(
                        GL11.GL_TEXTURE_2D,
                        0,
                        GL11.GL_RGBA8,
                        w,
                        h,
                        0,
                        GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE,
                        (ByteBuffer) null);
                } finally {
                    if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
                }
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL30.glFramebufferTexture2D(
                    GL30.GL_DRAW_FRAMEBUFFER,
                    GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D,
                    scene,
                    0);
                GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
                if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return 0;
                width = w;
                height = h;
            }
            int x = viewport.get(0), y = viewport.get(1);
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL30.glBlitFramebuffer(x, y, x + w, y + h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            return scene;
        } finally {
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glReadBuffer(previousRead);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }

    static boolean draw(double ageSeconds, double x, double y, double z) {
        if (ageSeconds < 0 || ageSeconds >= .44 || failed || !GLContext.getCapabilities().OpenGL20) return false;
        try (DrawState saved = new DrawState(0)) {
            if (post == 0) {
                post = program("impact-post.vert", "impact-post.frag", "IMPACT_PROJECTED_ORIGIN");
                uScene = GL20.glGetUniformLocation(post, "scene");
                uAge = GL20.glGetUniformLocation(post, "age");
                uStrength = GL20.glGetUniformLocation(post, "strength");
                uAspect = GL20.glGetUniformLocation(post, "aspect");
                uContactUV = GL20.glGetUniformLocation(post, "contactUV");
                aScreenPosition = saved.core ? -1 : GL20.glGetAttribLocation(post, "screenPosition");
            }
            if (copyScene() == 0) return false;
            model.clear();
            projection.clear();
            window.clear();
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, model);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projection);
            boolean projected = GLU.gluProject((float) x, (float) y, (float) z, model, projection, viewport, window);
            GL20.glUseProgram(post);
            GL20.glUniform1i(uScene, 0);
            GL20.glUniform1f(uAge, (float) ageSeconds);
            GL20.glUniform1f(uStrength, 1);
            GL20.glUniform1f(uAspect, (float) width / height);
            GL20.glUniform2f(
                uContactUV,
                projected ? (window.get(0) - viewport.get(0)) / width : .5f,
                projected ? (window.get(1) - viewport.get(1)) / height : .5f);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            if (!saved.core) GL11.glDisable(GL11.GL_ALPHA_TEST);
            if (saved.vaos && triangleVao == 0) triangleVao = newVao();
            saved.vao(triangleVao);
            if (!saved.core) {
                if (triangleBuffer == 0) {
                    triangleBuffer = GL15.glGenBuffers();
                    FloatBuffer points = BufferUtils.createFloatBuffer(6);
                    points.put(new float[] { 0, 0, 2, 0, 0, 2 })
                        .flip();
                    GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, triangleBuffer);
                    GL15.glBufferData(GL15.GL_ARRAY_BUFFER, points, GL15.GL_STATIC_DRAW);
                } else GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, triangleBuffer);
                if (aScreenPosition >= 0) {
                    saved.enableVertexAttribArray(aScreenPosition);
                    GL20.glVertexAttribPointer(aScreenPosition, 2, GL11.GL_FLOAT, false, 0, 0L);
                }
            }
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            return true;
        } catch (IOException failure) {
            failed = true;
            GTMiaoBlueprint.LOG.warn("Unable to load construction impact shader", failure);
            return false;
        }
    }

    static void reload() {
        if (post != 0) GL20.glDeleteProgram(post);
        if (scene != 0) GL11.glDeleteTextures(scene);
        if (triangleVao != 0) deleteVao(triangleVao);
        if (triangleBuffer != 0) GL15.glDeleteBuffers(triangleBuffer);
        if (sceneFramebuffer != 0) GL30.glDeleteFramebuffers(sceneFramebuffer);
        post = scene = width = height = triangleVao = triangleBuffer = sceneFramebuffer = 0;
        uScene = uAge = uStrength = uAspect = uContactUV = aScreenPosition = -1;
        failed = false;
    }
}
