// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.miaokatze.gtmb.hologram.HologramDemolition;

import gregtech.api.metatileentity.CoverableTileEntity;

@Mixin(CoverableTileEntity.class)
public abstract class MixinHologramDemolitionCover {

    @WrapOperation(
        method = "dropCover",
        // GT's method name is stable. Its World call uses the MCP name in dev and the SRG name in the pack.
        at = {
            @At(
                value = "INVOKE",
                target = "Lnet/minecraft/world/World;spawnEntityInWorld(Lnet/minecraft/entity/Entity;)Z"),
            @At(value = "INVOKE", target = "Lnet/minecraft/world/World;func_72838_d(Lnet/minecraft/entity/Entity;)Z") },
        remap = false,
        require = 1,
        allow = 1)
    private boolean gtmb$captureDetachedCover(World world, Entity item, Operation<Boolean> original) {
        return HologramDemolition
            .spawnCoverDrop((TileEntity) (Object) this, world, item, () -> original.call(world, item));
    }
}
