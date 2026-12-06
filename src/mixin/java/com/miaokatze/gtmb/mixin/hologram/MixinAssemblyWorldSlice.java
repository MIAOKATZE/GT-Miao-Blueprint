// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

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
}
