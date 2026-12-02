// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramEbfDemolitionPreviewAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramFormedActionPreparation", remap = false)
public abstract class MixinEbfDemolitionPreviewAudit {

    @Inject(method = "finishDemolition", at = @At("HEAD"), remap = false)
    private void gtmbtest$captureStarted(CallbackInfo result) {
        HologramEbfDemolitionPreviewAudit.captureStarted();
    }
}
