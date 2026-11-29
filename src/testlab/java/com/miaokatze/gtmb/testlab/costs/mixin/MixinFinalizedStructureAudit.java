// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan;
import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

@Mixin(value = HologramNativeTargetPlan.class, remap = false)
public abstract class MixinFinalizedStructureAudit {

    @Inject(method = "begin", at = @At("HEAD"), remap = false)
    private static void gtmbtest$targetStarted(CallbackInfoReturnable<HologramNativeTargetPlan> result) {
        FinalizedTargetAudit.observe(FinalizedTargetAudit.Call.STRUCTURE_PLAN);
    }
}
