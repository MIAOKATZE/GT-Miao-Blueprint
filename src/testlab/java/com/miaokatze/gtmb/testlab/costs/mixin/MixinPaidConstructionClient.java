// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import java.util.UUID;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramDedicatedConstructionClient;
import com.miaokatze.gtmb.client.hologram.HologramPaidMotionTrace;
import com.miaokatze.gtmb.hologram.HologramPlacementTiming;

@Mixin(value = HologramPlacementTiming.class, remap = false)
public abstract class MixinPaidConstructionClient {

    // logClient is disabled on ordinary on/off runs. The completion witness must stay unconditional.
    @Inject(method = "clientPhase", at = @At("HEAD"), require = 1, remap = false)
    private static void gtmbtest$observeHandledReply(String kind, UUID request, String phase, CallbackInfo callback) {
        HologramDedicatedConstructionClient.observedClientPhase(kind, request, phase);
    }

    @Inject(method = "logClient", at = @At("HEAD"), require = 1, remap = false)
    private static void gtmbtest$observeTiming(String kind, UUID request, String phase, long at,
        CallbackInfo callback) {
        HologramPaidMotionTrace.phase(request, phase, at);
    }
}
