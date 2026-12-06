// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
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
