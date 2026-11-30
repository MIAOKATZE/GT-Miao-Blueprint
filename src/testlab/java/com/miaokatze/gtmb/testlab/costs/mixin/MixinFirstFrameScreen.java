// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit.Stage;

@Mixin(targets = "com.miaokatze.gtmb.client.hologram.HologramScreen", remap = false)
public abstract class MixinFirstFrameScreen {

    @WrapMethod(method = "advanceLocalController()V", remap = false)
    private void gtmbtest$slice(Operation<Void> original) {
        long start = FirstFrameAudit.enter(Stage.PREVIEW_SLICE);
        try {
            original.call();
        } finally {
            FirstFrameAudit.exit(Stage.PREVIEW_SLICE, start);
        }
    }
}
