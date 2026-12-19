// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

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
