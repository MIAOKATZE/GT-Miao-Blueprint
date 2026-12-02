// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world.mixin;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.testlab.world.FormedCenterWorldWriteTap;

/** Passive server-side world API observer scoped by the owned formed preview fixture. */
@Mixin(value = World.class, remap = false)
public abstract class MixinFormedCenterWorldWrites {

    @Inject(
        method = { "setBlock(IIILnet/minecraft/block/Block;II)Z", "func_147465_d(IIILnet/minecraft/block/Block;II)Z" },
        at = @At("RETURN"),
        require = 1,
        remap = false)
    private void gtmbtest$recordBlock(int x, int y, int z, Block block, int metadata, int flags,
        CallbackInfoReturnable<Boolean> callback) {
        if (Boolean.TRUE.equals(callback.getReturnValue()))
            FormedCenterWorldWriteTap.record((World) (Object) this, x, y, z);
    }

    @Inject(
        method = { "setBlockMetadataWithNotify(IIIII)Z", "func_72921_c(IIIII)Z" },
        at = @At("RETURN"),
        require = 1,
        remap = false)
    private void gtmbtest$recordMetadata(int x, int y, int z, int metadata, int flags,
        CallbackInfoReturnable<Boolean> callback) {
        if (Boolean.TRUE.equals(callback.getReturnValue()))
            FormedCenterWorldWriteTap.record((World) (Object) this, x, y, z);
    }

    @Inject(method = { "setTileEntity", "func_147455_a" }, at = @At("RETURN"), require = 1, remap = false)
    private void gtmbtest$recordTileMount(int x, int y, int z, TileEntity tile, CallbackInfo callback) {
        FormedCenterWorldWriteTap.record((World) (Object) this, x, y, z);
    }

    @Inject(method = { "removeTileEntity", "func_147475_p" }, at = @At("RETURN"), require = 1, remap = false)
    private void gtmbtest$recordTileRemoval(int x, int y, int z, CallbackInfo callback) {
        FormedCenterWorldWriteTap.record((World) (Object) this, x, y, z);
    }
}
