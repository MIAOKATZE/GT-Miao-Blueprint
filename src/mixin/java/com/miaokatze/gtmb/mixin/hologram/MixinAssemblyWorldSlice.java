// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.IBlockAccess;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyMask;

/** Celeritas meshes and culls neighbor faces from this render-only slice on its chunk workers. */
@Pseudo
@Mixin(targets = "com.gtnewhorizons.angelica.rendering.celeritas.world.WorldSlice", remap = false)
public abstract class MixinAssemblyWorldSlice {

    @ModifyReturnValue(
        method = { "getBlock(III)Lnet/minecraft/block/Block;", "func_147439_a(III)Lnet/minecraft/block/Block;" },
        at = @At("RETURN"),
        require = 1,
        remap = false)
    private Block gtmb$assemblyTerrain(Block original, int x, int y, int z) {
        return original != Blocks.air && HologramAssemblyMask.hidden(x, y, z) ? Blocks.air : original;
    }

    // Celeritas' LightDataCache uses the packed IBlockAccess brightness to light terrain faces.
    @ModifyReturnValue(
        method = { "getLightBrightnessForSkyBlocks(IIII)I", "func_72802_i(IIII)I" },
        at = @At("RETURN"),
        require = 1,
        remap = false)
    private int gtmb$assemblyDaylight(int original, int x, int y, int z, int blockLight) {
        if (!HologramAssemblyMask.lightActive()) return original;
        boolean neighbor = ((IBlockAccess) (Object) this).getBlock(x, y, z)
            .getUseNeighborBrightness();
        return HologramAssemblyMask.terrainLight(original, x, y, z, blockLight, neighbor);
    }
}
