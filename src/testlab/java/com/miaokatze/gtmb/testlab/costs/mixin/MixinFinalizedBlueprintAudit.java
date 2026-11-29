// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction;
import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

@Mixin(value = HologramNativeLocalConstruction.class, remap = false)
public abstract class MixinFinalizedBlueprintAudit {

    @Inject(method = "preparePinned", at = @At("HEAD"), remap = false)
    private static void gtmbtest$prepared(CallbackInfoReturnable<HologramNativeLocalConstruction.Prepared> result) {
        FinalizedTargetAudit.observe(FinalizedTargetAudit.Call.BLUEPRINT_PREPARED);
    }
}
