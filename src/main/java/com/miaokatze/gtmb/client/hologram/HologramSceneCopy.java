// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.nio.ByteBuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import com.miaokatze.miaokatzecore.client.render.FramebufferRead;

/** Reusable GPU copy. The caller owns the texture unit and its binding. */
final class HologramSceneCopy {

    private final int format;
    private int texture, framebuffer, width, height;

    HologramSceneCopy(int format) {
        this.format = format;
    }

    int copy(int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return 0;
        try (FramebufferRead source = FramebufferRead.open()) {
            if (source == null || framebuffer != 0 && source.source() == framebuffer) return 0;
            if (texture == 0) {
                texture = GL11.glGenTextures();
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            } else GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            if (GLContext.getCapabilities().OpenGL30) {
                if (!resolve(source.source(), x, y, w, h)) return 0;
            } else if (width != w || height != h) {
                GL11.glCopyTexImage2D(GL11.GL_TEXTURE_2D, 0, format, x, y, w, h, 0);
            } else GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, x, y, w, h);
            width = w;
            height = h;
            return texture;
        }
    }

    private boolean resolve(int draw, int x, int y, int w, int h) {
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            if (framebuffer == 0) framebuffer = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
            if (w != width || h != height) {
                width = height = 0;
                int unpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
                try {
                    if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                    GL11.glTexImage2D(
                        GL11.GL_TEXTURE_2D,
                        0,
                        format,
                        w,
                        h,
                        0,
                        GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE,
                        (ByteBuffer) null);
                } finally {
                    if (unpack != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
                }
                // This private FBO already defaults to color attachment zero. Leave the host draw cache alone.
                GL30.glFramebufferTexture2D(
                    GL30.GL_DRAW_FRAMEBUFFER,
                    GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D,
                    texture,
                    0);
                if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                    return false;
            }
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL30.glBlitFramebuffer(x, y, x + w, y + h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            return true;
        } finally {
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }

    void dispose() {
        int fbo = framebuffer, image = texture;
        framebuffer = texture = width = height = 0;
        if (fbo != 0) GL30.glDeleteFramebuffers(fbo);
        if (image != 0) GL11.glDeleteTextures(image);
    }
}
