// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit.Stage;

@Mixin(targets = "com.miaokatze.gtmb.client.hologram.HologramCompactViewport", remap = false)
public abstract class MixinFirstFrameDisplayIndex {

    @WrapMethod(method = "step(IJ)Z", remap = false)
    private boolean gtmbtest$index(int work, long nanos, Operation<Boolean> original) {
        long start = FirstFrameAudit.enter(Stage.DISPLAY_INDEX);
        try {
            return original.call(work, nanos);
        } finally {
            FirstFrameAudit.exit(Stage.DISPLAY_INDEX, start);
        }
    }
}
