// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit.Stage;

@Mixin(value = HologramNativeMaterialDelta.Builder.class, remap = false)
public abstract class MixinFirstFrameMaterials {

    @WrapMethod(method = "add(Lcom/miaokatze/gtmb/hologram/HologramControllerTarget$Cell;)V", remap = false)
    private void gtmbtest$add(HologramControllerTarget.Cell cell, Operation<Void> original) {
        long start = FirstFrameAudit.enter(Stage.MATERIAL_ROW);
        try {
            original.call(cell);
        } finally {
            FirstFrameAudit.exit(Stage.MATERIAL_ROW, start);
        }
    }

    @WrapMethod(method = "seal", remap = false)
    private HologramNativeMaterialDelta gtmbtest$seal(Operation<HologramNativeMaterialDelta> original) {
        long start = FirstFrameAudit.enter(Stage.MATERIAL_SEAL);
        try {
            return original.call();
        } finally {
            FirstFrameAudit.exit(Stage.MATERIAL_SEAL, start);
        }
    }
}
