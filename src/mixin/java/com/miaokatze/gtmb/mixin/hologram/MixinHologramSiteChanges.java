// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramLifecycle;

/** Retires a recent construction handoff when a native world write overlaps its footprint. */
@Mixin(World.class)
public abstract class MixinHologramSiteChanges {

    @Inject(method = "setBlock(IIILnet/minecraft/block/Block;II)Z", at = @At("RETURN"))
    private void gtmb$siteBlock(int x, int y, int z, Block block, int meta, int flags,
        CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValue()) HologramLifecycle.nativeSiteChanged((World) (Object) this, x, y, z, false);
    }

    @Inject(method = "setBlockMetadataWithNotify(IIIII)Z", at = @At("RETURN"))
    private void gtmb$siteMetadata(int x, int y, int z, int meta, int flags, CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValue()) HologramLifecycle.nativeSiteChanged((World) (Object) this, x, y, z, false);
    }

    @Inject(method = "markBlockForUpdate(III)V", at = @At("HEAD"))
    private void gtmb$siteUpdate(int x, int y, int z, CallbackInfo callback) {
        HologramLifecycle.nativeSiteChanged((World) (Object) this, x, y, z, true);
    }

    @Inject(method = "setTileEntity(IIILnet/minecraft/tileentity/TileEntity;)V", at = @At("RETURN"))
    private void gtmb$siteSetTile(int x, int y, int z, TileEntity tile, CallbackInfo callback) {
        HologramLifecycle.nativeSiteChanged((World) (Object) this, x, y, z, false);
    }

    @Inject(method = "removeTileEntity(III)V", at = @At("RETURN"))
    private void gtmb$siteRemoveTile(int x, int y, int z, CallbackInfo callback) {
        HologramLifecycle.nativeSiteChanged((World) (Object) this, x, y, z, false);
    }
}
