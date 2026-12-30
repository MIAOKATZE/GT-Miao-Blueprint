// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.client.renderer.EntityRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyAnimation;

@Mixin(EntityRenderer.class)
public abstract class MixinAssemblyCamera {

    @Inject(method = "orientCamera", at = @At("HEAD"))
    private void gtmb$constructionRecoil(float partialTicks, CallbackInfo ci) {
        HologramAssemblyAnimation.applyCameraRecoil(partialTicks);
    }
}
