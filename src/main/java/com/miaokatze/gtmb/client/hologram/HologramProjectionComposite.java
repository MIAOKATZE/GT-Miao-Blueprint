// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;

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
        return new HologramProjectionComposite(opacity, tint);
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
}
