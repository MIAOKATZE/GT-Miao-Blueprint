// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramColdOpenTiming;
import com.miaokatze.gtmb.client.hologram.HologramFieldProbe;

/** Only the registered Field probe or the carried fixture's own repeat screen may use private focus. */
@Mixin(targets = "com.miaokatze.gtmb.client.hologram.HologramFieldScreen", remap = false)
public abstract class MixinFieldPointerFocus {

    @Inject(method = "pointerFocused()Z", at = @At("HEAD"), cancellable = true, require = 1, remap = false)
    private void gtmbtest$privatePointerFocus(CallbackInfoReturnable<Boolean> callback) {
        if (HologramFieldProbe.privateDesktop() || HologramColdOpenTiming.repeatField(this))
            callback.setReturnValue(true);
    }
}
