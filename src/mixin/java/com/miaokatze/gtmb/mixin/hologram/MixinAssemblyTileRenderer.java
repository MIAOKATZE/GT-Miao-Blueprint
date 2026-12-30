// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyLanding;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyMask;

@Mixin(TileEntityRendererDispatcher.class)
public abstract class MixinAssemblyTileRenderer {

    @Inject(method = "renderTileEntity", at = @At("HEAD"), cancellable = true, require = 1)
    private void gtmb$assemblyTerrainTile(TileEntity tile, float partialTicks, CallbackInfo callback) {
        if (tile.getWorldObj() instanceof WorldClient) {
            if (HologramAssemblyMask.hidden(tile.xCoord, tile.yCoord, tile.zCoord)) callback.cancel();
            else HologramAssemblyLanding.realTile(tile.xCoord, tile.yCoord, tile.zCoord);
        }
    }
}
