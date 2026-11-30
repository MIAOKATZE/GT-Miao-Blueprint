// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit.Stage;

@Mixin(value = HologramNativeTargetPlan.class, remap = false)
public abstract class MixinFirstFrameNativeTarget {

    @WrapMethod(method = "advance(J)Z", remap = false)
    private boolean gtmbtest$target(long deadline, Operation<Boolean> original) {
        long start = FirstFrameAudit.enter(Stage.TARGET_PLAN);
        try {
            return original.call(deadline);
        } finally {
            FirstFrameAudit.exit(Stage.TARGET_PLAN, start);
        }
    }
}
