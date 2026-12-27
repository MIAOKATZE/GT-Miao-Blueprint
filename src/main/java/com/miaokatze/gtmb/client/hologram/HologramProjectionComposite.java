// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.client.MinecraftForgeClient;

import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteComposite;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;

/** One composite for a complete cut preview or the faded upper part of an isometric projection. */
class HologramProjectionComposite extends MiaoVisonLiteComposite {

    final float opacity;
    final float[] tint;

    static HologramProjectionComposite cut() {
        return createLayer(.65f, .90f, .97f, 1);
    }

    static HologramProjectionComposite upper() {
        return createLayer(.115f, 1, 1, 1);
    }

    private static HologramProjectionComposite createLayer(float opacity, float... tint) {
        Object optional = com.miaokatze.gtmb.main.OptionalTestLab
            .call("com.miaokatze.gtmb.client.hologram.HologramCutGhostProbe", "create", opacity, tint);
        return optional == null ? new HologramProjectionComposite(opacity, tint)
            : (HologramProjectionComposite) optional;
    }

    HologramProjectionComposite(float opacity, float[] tint) {
        this.opacity = opacity;
        this.tint = tint.clone();
    }

    boolean begin() {
        Minecraft mc = Minecraft.getMinecraft();
        return begin(mc.displayWidth, mc.displayHeight);
    }

    void composite(MiaoVisonLiteRenderScope scope) {
        composite(scope, opacity, tint[0], tint[1], tint[2]);
    }

    void finishFrame() {}

    void inspect(NBTTagCompound out) {
        out.setString("ghostMethod", "native-offscreen-depth-copy-tinted-alpha-composite");
        out.setInteger("ghostStencilBits", MinecraftForgeClient.getStencilBits());
        out.setInteger("ghostInheritedGlError", priorGlError);
        out.setInteger("ghostDepthCopyGlError", copyGlError);
        out.setLong("ghostInheritedGlErrors", inheritedGlErrors);
        out.setLong("ghostDepthCopyGlErrors", depthCopyGlErrors);
        out.setFloat("ghostOpacity", opacity);
        out.setLong("ghostComposites", composites);
        out.setLong("ghostDepthCopies", depthCopies);
        out.setString("ghostFailure", failure());
    }

}
