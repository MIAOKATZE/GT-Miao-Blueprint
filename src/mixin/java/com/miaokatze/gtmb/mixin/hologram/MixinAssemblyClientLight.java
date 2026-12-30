// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.block.Block;
import net.minecraft.client.multiplayer.WorldClient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyMask;

@Mixin(WorldClient.class)
public abstract class MixinAssemblyClientLight {

    @Inject(method = "func_147492_c", at = @At("HEAD"), require = 1)
    private void gtmb$assemblyWorldChange(int x, int y, int z, Block next, int meta,
        CallbackInfoReturnable<Boolean> ci) {
        if (!HologramAssemblyMask.hasLightSnapshots()) return;
        WorldClient world = (WorldClient) (Object) this;
        Block old = world.getBlock(x, y, z);
        if (old != next
            && (old.getLightOpacity() != next.getLightOpacity() || old.getLightValue() != next.getLightValue())
            || old == next && world.getBlockMetadata(x, y, z) != meta) HologramAssemblyMask.terrainChanged(x, y, z);
    }
}
