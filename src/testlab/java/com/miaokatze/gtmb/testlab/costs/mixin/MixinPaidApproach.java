// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import java.util.UUID;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramPaidMotionTrace;

@Mixin(targets = "com.miaokatze.gtmb.client.hologram.HologramAssemblyApproach", remap = false)
public abstract class MixinPaidApproach {

    @Shadow
    @Final
    private UUID request;
    @Shadow
    @Final
    private UUID job;
    @Shadow
    private boolean drawn;
    @Shadow
    private long withdrawing;
    @Shadow
    private double progress;

    @Inject(method = "draw", at = @At("RETURN"), require = 1, remap = false)
    private void gtmbtest$drawn(double x, double y, double z, long nanoTime, CallbackInfo ci) {
        if (drawn && withdrawing == 0) HologramPaidMotionTrace.draw(request, job, progress);
    }
}
