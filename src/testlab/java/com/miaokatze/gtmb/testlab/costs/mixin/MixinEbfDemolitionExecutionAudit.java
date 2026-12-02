// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramEbfDemolitionExecutionAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramNativeDemolitionJob", remap = false)
public abstract class MixinEbfDemolitionExecutionAudit {

    @Shadow
    private int next;

    @Inject(method = "next", at = @At("HEAD"), cancellable = true, remap = false)
    private void gtmbtest$holdBeforeHarvest(long deadline, CallbackInfoReturnable<Object> callback) {
        if (HologramEbfDemolitionExecutionAudit.pause(next)) callback.setReturnValue(null);
    }
}
