// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import java.util.UUID;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramIsoEditorProbe;
import com.miaokatze.gtmb.hologram.HologramPlacementTiming;

/** Observation only. Scoped by the late loader to the owned iso-projection client. */
@Mixin(value = HologramPlacementTiming.class, remap = false)
public abstract class MixinIsoControllerSubmit {

    @Inject(method = "clientPhase", at = @At("HEAD"), require = 1, remap = false)
    private static void gtmbtest$observeActualSubmit(String kind, UUID request, String phase, CallbackInfo callback) {
        if ("blueprint".equals(kind) && "integrated_submit".equals(phase))
            HologramIsoEditorProbe.observeNativeControllerSubmit(request);
    }
}
