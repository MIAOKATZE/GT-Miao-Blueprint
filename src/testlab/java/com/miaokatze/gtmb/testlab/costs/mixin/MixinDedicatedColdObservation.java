// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramStockNativeEntry", remap = false)
public abstract class MixinDedicatedColdObservation {

    @Inject(method = "beginObservation", at = @At("HEAD"), remap = false, require = 1)
    private static void gtmb$observeNativeState(CallbackInfoReturnable<?> callback) {
        HologramDedicatedConstructionProbe.coldObservationStarted();
    }
}
