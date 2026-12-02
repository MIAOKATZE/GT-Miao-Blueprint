// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramEbfDemolitionExecutionAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramConstructionJobs$Job", remap = false)
public abstract class MixinEbfDemolitionSettlementAudit {

    @Shadow
    @Final
    private EntityPlayerMP player;

    @Inject(method = "settleFormedDrops", at = @At("HEAD"), remap = false)
    private void gtmbtest$beforeSettlement(CallbackInfo callback) {
        HologramEbfDemolitionExecutionAudit.settlementEntered(player);
    }

    @Inject(method = "settleFormedDrops", at = @At("RETURN"), remap = false)
    private void gtmbtest$afterSettlement(CallbackInfo callback) {
        HologramEbfDemolitionExecutionAudit.settlementReturned(player);
    }
}
