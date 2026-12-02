// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramEbfDemolitionExecutionAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramMaterials$Context", remap = false)
public abstract class MixinEbfDemolitionDeliveryAudit {

    @Shadow
    @Final
    private EntityPlayerMP player;

    @Inject(method = "flushRecoveryUntil", at = @At("RETURN"), remap = false)
    private void gtmbtest$afterRecoveryFlush(long limit, CallbackInfoReturnable<Boolean> callback) {
        HologramEbfDemolitionExecutionAudit.recoveryFlushed(player);
    }
}
