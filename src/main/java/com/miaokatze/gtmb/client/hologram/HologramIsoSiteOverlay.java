// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.util.AxisAlignedBB;

import org.lwjgl.opengl.GL11;

/** Draw bounded examples using the exact vanilla WorldLast camera transform; never write or read the world here. */
final class HologramIsoSiteOverlay {

    private HologramIsoSiteOverlay() {}

    static void draw(HologramIsoSite site, float partial) {
        boolean diff = site.page == HologramIsoSite.Page.DIFFERENCE;
        var selected = site.page == HologramIsoSite.Page.HATCH ? site.editor.selectedCell() : null;
        if (!diff && selected == null) return;
        var e = Minecraft.getMinecraft().renderViewEntity;
        if (e == null) return;
        double px = e.lastTickPosX + (e.posX - e.lastTickPosX) * partial;
        double py = e.lastTickPosY + (e.posY - e.lastTickPosY) * partial;
        double pz = e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * partial;
        draw(site, px, py, pz);
    }

    static void draw(HologramIsoSite site, double px, double py, double pz) {
        boolean diff = site.page == HologramIsoSite.Page.DIFFERENCE;
        var selected = site.page == HologramIsoSite.Page.HATCH ? site.editor.selectedCell() : null;
        if (!diff && selected == null) return;
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            if (diff) {
                var pins = site.difference.shown;
                GL11.glLineWidth(1.5f);
                for (int i = 0; i < pins.xyz.length; i++) {
                    if (i == 0) GL11.glColor4f(1f, .71f, .02f, .85f);
                    else if (i == 1) GL11.glColor4f(1f, .18f, .13f, .96f);
                    else GL11.glColor4f(.67f, .5f, 1f, .9f);
                    for (int j = 0; j < pins.count[i]; j++) {
                        var p = pins.xyz[i][j];
                        box(p[0] - px, p[1] - py, p[2] - pz);
                    }
                }
            } else {
                GL11.glLineWidth(2.5f);
                GL11.glColor4f(.2f, 1f, 1f, .95f);
                box(selected.x - px, selected.y - py, selected.z - pz);
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static void box(double x, double y, double z) {
        RenderGlobal.drawOutlinedBoundingBox(
            AxisAlignedBB.getBoundingBox(x - .018, y - .018, z - .018, x + 1.018, y + 1.018, z + 1.018),
            -1);
    }
}
