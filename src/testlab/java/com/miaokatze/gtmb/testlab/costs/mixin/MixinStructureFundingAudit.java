// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramNativeProjectionJob", remap = false)
public abstract class MixinStructureFundingAudit {

    @Inject(method = "fund", at = @At("HEAD"))
    private void gtmbtest$fundedCell(CallbackInfo result) {
        FinalizedTargetAudit.observe(FinalizedTargetAudit.Call.STRUCTURE_FUNDING_CELL);
    }

    @Inject(method = "checkFundingUpperBound", at = @At("HEAD"))
    private void gtmbtest$checkedBound(CallbackInfoReturnable<Boolean> result) {
        FinalizedTargetAudit.observe(FinalizedTargetAudit.Call.STRUCTURE_FUNDING_BOUND);
    }
}
