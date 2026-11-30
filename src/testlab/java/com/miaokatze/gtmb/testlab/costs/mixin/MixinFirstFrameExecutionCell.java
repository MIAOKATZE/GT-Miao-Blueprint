// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit.Stage;

@Mixin(value = Cell.class, remap = false)
public abstract class MixinFirstFrameExecutionCell {

    @Shadow
    @Final
    @Mutable
    private boolean executionDetached;

    @WrapMethod(method = "execution", remap = false)
    private Cell gtmbtest$execution(Operation<Cell> original) {
        long start = FirstFrameAudit.enter(Stage.EXECUTION_ROW);
        try {
            if (start == 0 || executionDetached) return original.call();
            Cell source = (Cell) (Object) this;
            var stack = source.material();
            var display = source.display();
            var tile = source.tileData();
            int nbtCopies = (display == null ? 0 : 1) + (tile == null ? 0 : 1);
            if (!FirstFrameAudit.shouldSharePayload(stack != null, nbtCopies)) return original.call();

            // In this preview-only arm, borrow payloads before either row is published. Keep both synthetic handles
            // null and retain the detached row's defensive getters, just as the original path does.
            Cell detached = new Cell(
                source.dx(),
                source.dy(),
                source.dz(),
                source.block(),
                source.metadata(),
                stack,
                source.facing(),
                display,
                tile,
                null,
                null,
                source.requiredAir());
            ((MixinFirstFrameExecutionCell) (Object) detached).executionDetached = true;
            return detached;
        } finally {
            FirstFrameAudit.exit(Stage.EXECUTION_ROW, start);
        }
    }
}
