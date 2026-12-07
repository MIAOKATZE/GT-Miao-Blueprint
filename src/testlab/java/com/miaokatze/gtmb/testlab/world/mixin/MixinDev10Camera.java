// SPDX-License-Identifier: AGPL-3.0-only
package com.miaokatze.gtmb.testlab.world.mixin;

import net.minecraft.client.renderer.EntityRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramDedicatedAssemblyClient;

@Mixin(value = EntityRenderer.class, remap = false)
public abstract class MixinDev10Camera {

    @Inject(method = { "func_78481_a", "getFOVModifier" }, at = @At("RETURN"), cancellable = true, require = 1)
    private void gtmb$dev10FixedLens(float partialTicks, boolean world, CallbackInfoReturnable<Float> callback) {
        if (world && HologramDedicatedAssemblyClient.fixedDev10Camera()) callback.setReturnValue(62f);
    }
}
