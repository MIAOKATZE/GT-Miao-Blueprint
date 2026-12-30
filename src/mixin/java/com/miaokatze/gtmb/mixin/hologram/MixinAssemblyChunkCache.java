// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.ChunkCache;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyMask;

/** Rebuilding both owners of a face reveals the ground under an incoming machine on the vanilla renderer. */
@Mixin(ChunkCache.class)
public abstract class MixinAssemblyChunkCache implements HologramAssemblyMask.TerrainView {

    @Unique
    private boolean gtmb$assemblyTerrain;

    @Override
    public void gtmb$assemblyTerrainView() {
        gtmb$assemblyTerrain = true;
    }

    @ModifyReturnValue(method = "getBlock", at = @At("RETURN"), require = 1)
    private Block gtmb$assemblyNeighbor(Block original, int x, int y, int z) {
        return gtmb$assemblyTerrain && original != Blocks.air && HologramAssemblyMask.hidden(x, y, z) ? Blocks.air
            : original;
    }

    @ModifyReturnValue(method = "getLightBrightnessForSkyBlocks", at = @At("RETURN"), require = 1)
    private int gtmb$assemblyDaylight(int original, int x, int y, int z, int blockLight) {
        if (!gtmb$assemblyTerrain || !HologramAssemblyMask.lightActive()) return original;
        boolean neighbor = ((ChunkCache) (Object) this).getBlock(x, y, z)
            .getUseNeighborBrightness();
        return HologramAssemblyMask.terrainLight(original, x, y, z, blockLight, neighbor);
    }
}
