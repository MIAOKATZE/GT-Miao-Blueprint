// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.world.IBlockAccess;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyMask;

@Mixin(RenderBlocks.class)
public abstract class MixinAssemblyRenderBlocks {

    @Inject(method = "<init>(Lnet/minecraft/world/IBlockAccess;)V", at = @At("RETURN"), require = 1)
    private void gtmb$assemblyTerrain(IBlockAccess view, CallbackInfo callback) {
        if (view instanceof HologramAssemblyMask.TerrainView terrain) terrain.gtmb$assemblyTerrainView();
    }
}
