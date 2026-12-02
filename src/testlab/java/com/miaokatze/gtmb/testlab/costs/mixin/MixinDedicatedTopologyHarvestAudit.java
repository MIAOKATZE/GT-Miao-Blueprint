// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import java.util.function.BooleanSupplier;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramDedicatedTopologyAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramDemolition", remap = false)
public abstract class MixinDedicatedTopologyHarvestAudit {

    private static final String METHOD = "removeBlock(Lnet/minecraft/entity/player/EntityPlayerMP;"
        + "Lnet/minecraft/world/World;IIILjava/util/function/BooleanSupplier;Ljava/util/function/BooleanSupplier;"
        + "Lcom/miaokatze/gtmb/hologram/HologramDemolition$ExpectedMember;ZZ)"
        + "Lcom/miaokatze/gtmb/hologram/HologramDemolition$Removal;";

    @Inject(method = METHOD, at = @At("RETURN"), require = 1, remap = false)
    private static void gtmbtest$harvested(EntityPlayerMP actor, World world, int x, int y, int z,
        BooleanSupplier ownership, BooleanSupplier removedOwnership, @Coerce Object expected, boolean whole,
        boolean formedScope, CallbackInfoReturnable<Object> result) {
        if (!whole && formedScope)
            HologramDedicatedTopologyAudit.harvested(actor, world, x, y, z, result.getReturnValue());
    }
}
