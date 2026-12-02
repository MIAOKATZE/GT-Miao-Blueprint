// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import java.util.ArrayList;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramEbfDemolitionPreviewAudit;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramFormedActionPreparation", remap = false)
public abstract class MixinEbfDemolitionPreviewAudit {

    @Shadow
    @Final
    private ArrayList<?> demolitionMembers;

    @Inject(method = "finishDemolition", at = @At("HEAD"), remap = false)
    private void gtmbtest$captureStarted(CallbackInfo result) {
        HologramEbfDemolitionPreviewAudit.captureStarted();
    }

    @Inject(method = "finishDemolition", at = @At("RETURN"), remap = false)
    private void gtmbtest$captureFinished(CallbackInfo result) {
        HologramEbfDemolitionPreviewAudit.captureFinished(demolitionMembers);
    }
}
