// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramDedicatedTopologyAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramConstructionJobs$Job", remap = false)
public abstract class MixinDedicatedTopologyOperationAudit {

    @Inject(method = "operate", at = @At("HEAD"), require = 1, remap = false)
    private void gtmbtest$entering(@Coerce Object target, CallbackInfoReturnable<Object> result) {
        HologramDedicatedTopologyAudit.entering(this, target);
    }

    @Inject(method = "operate", at = @At("RETURN"), require = 1, remap = false)
    private void gtmbtest$operated(@Coerce Object target, CallbackInfoReturnable<Object> result) {
        HologramDedicatedTopologyAudit.operated(this, target, result.getReturnValue());
    }
}
