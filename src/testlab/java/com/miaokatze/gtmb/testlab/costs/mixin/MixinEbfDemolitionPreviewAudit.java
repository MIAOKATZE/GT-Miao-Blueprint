// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramEbfDemolitionPreviewAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramEbfDemolition", remap = false)
public abstract class MixinEbfDemolitionPreviewAudit {

    @Inject(method = "capture", at = @At("HEAD"), remap = false)
    private static void gtmbtest$captureStarted(CallbackInfoReturnable<Object> result) {
        HologramEbfDemolitionPreviewAudit.captureStarted();
    }
}
