// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramDedicatedCenterDemolitionAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramConstructionJobs$Job", remap = false)
public abstract class MixinDedicatedCenterDemolitionSettlement {

    @Shadow
    @Final
    private EntityPlayerMP player;

    @Shadow
    @Final
    private UUID request;

    @Inject(method = "settleFormedDrops", at = @At("HEAD"), require = 1, remap = false)
    private void gtmbtest$beforeSettlement(CallbackInfo callback) {
        HologramDedicatedCenterDemolitionAudit.settlement(player, request, true);
    }

    @Inject(method = "settleFormedDrops", at = @At("RETURN"), require = 1, remap = false)
    private void gtmbtest$afterSettlement(CallbackInfo callback) {
        HologramDedicatedCenterDemolitionAudit.settlement(player, request, false);
    }
}
