// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramEbfCoilWorldWitness;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramNativeProjectionJob", remap = false)
public abstract class MixinEbfCoilWorldWitness {

    @Shadow
    private boolean startedWriting;

    @Shadow
    public abstract Operation operation();

    @Inject(
        method = "next(J)Lcom/miaokatze/gtmb/hologram/HologramConstructionJobs$Target;",
        at = @At("HEAD"),
        cancellable = true,
        remap = false)
    private void gtmbtest$holdAfterFirstCoil(long deadline, CallbackInfoReturnable<Object> callback) {
        if (startedWriting && operation() == Operation.REPLACE && HologramEbfCoilWorldWitness.pauseAfterFirstWrite())
            callback.setReturnValue(null);
    }
}
