// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramDedicatedTopologyScenario;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramStockNativeEntry", remap = false)
public abstract class MixinDedicatedTopologyBeginAudit {

    @Inject(method = "begin", at = @At("HEAD"), require = 1, remap = false)
    private static void gtmbtest$observeActualBegin(@Coerce Object submission, @Coerce Object prepared,
        CallbackInfoReturnable<Object> callback) {
        HologramDedicatedTopologyScenario.beforeBegin(submission, prepared);
    }
}
