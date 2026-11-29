// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramNativeBlueprintDraft;
import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

@Mixin(value = HologramNativeBlueprintDraft.class, remap = false)
public abstract class MixinFinalizedBlueprintDescriptorAudit {

    @Inject(method = "resolve", at = @At("HEAD"), remap = false)
    private void gtmbtest$descriptorResolved(CallbackInfoReturnable<HologramNativeBlueprintDraft.Descriptor> result) {
        FinalizedTargetAudit.observe(FinalizedTargetAudit.Call.BLUEPRINT_DESCRIPTOR_RESOLVED);
    }
}
