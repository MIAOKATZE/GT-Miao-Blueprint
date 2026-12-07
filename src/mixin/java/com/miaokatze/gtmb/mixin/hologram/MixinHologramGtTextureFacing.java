// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.miaokatze.gtmb.client.hologram.HologramNativeRenderRegistry;

import gregtech.api.render.ISBRContext;
import gregtech.api.render.ISBRWorldContext;
import gregtech.common.render.GTRenderedTexture;

@Mixin(GTRenderedTexture.class)
public abstract class MixinHologramGtTextureFacing {

    /** Let GT apply its native rotation and flip to the tile that supplied the preview geometry. */
    @Redirect(
        method = "getExtendedFacing",
        remap = false,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getTileEntity(III)Lnet/minecraft/tileentity/TileEntity;",
            remap = true),
        require = 1)
    private TileEntity gtmb$textureTile(World world, int x, int y, int z, ISBRContext context) {
        if (context instanceof ISBRWorldContext rendering
            && HologramNativeRenderRegistry.isDetachedAccess(rendering.getBlockAccess()))
            return rendering.getBlockAccess()
                .getTileEntity(x, y, z);
        return world.getTileEntity(x, y, z);
    }
}
