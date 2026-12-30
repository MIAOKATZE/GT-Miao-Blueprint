// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderBlocks;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.miaokatze.gtmb.client.hologram.HologramNativeRenderRegistry;

import team.chisel.ctmlib.RenderBlocksCTM;

@Mixin(RenderBlocksCTM.class)
public abstract class MixinHologramChiselRender {

    @Redirect(
        method = "renderStandardBlock(Lnet/minecraft/block/Block;III)Z",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/WorldClient;getBlockMetadata(III)I"),
        require = 0)
    private int gtmb$previewMetadata(WorldClient world, int x, int y, int z) {
        var access = ((RenderBlocks) (Object) this).blockAccess;
        if (HologramNativeRenderRegistry.isDetachedAccess(access)) return access.getBlockMetadata(x, y, z);
        return world.getBlockMetadata(x, y, z);
    }
}
