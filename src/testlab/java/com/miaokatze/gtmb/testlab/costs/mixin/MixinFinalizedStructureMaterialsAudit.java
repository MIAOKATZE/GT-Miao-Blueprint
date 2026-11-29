// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta;
import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

@Mixin(value = HologramNativeMaterialDelta.Builder.class, remap = false)
public abstract class MixinFinalizedStructureMaterialsAudit {

    @Inject(method = "seal", at = @At("HEAD"), remap = false)
    private void gtmbtest$summaryFinalized(CallbackInfoReturnable<HologramNativeMaterialDelta> result) {
        FinalizedTargetAudit.observe(FinalizedTargetAudit.Call.STRUCTURE_MATERIAL_SUMMARY);
    }
}
