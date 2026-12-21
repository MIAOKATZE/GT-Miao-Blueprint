// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramColdOpenTiming;
import com.miaokatze.gtmb.client.hologram.HologramFieldProbe;
import com.miaokatze.gtmb.client.hologram.HologramIsoProjectionProbe;

@Mixin(targets = "com.miaokatze.gtmb.client.hologram.HologramClient", remap = false)
public abstract class MixinColdOpenFocus {

    @Unique
    private static final boolean gtmbtest$field5d = !System.getProperty("gtmb.testlab.field5d", "")
        .isEmpty();

    @Inject(method = "worldInputFocused", at = @At("HEAD"), cancellable = true, require = 1, remap = false)
    private static void gtmbtest$privateDesktopFocus(CallbackInfoReturnable<Boolean> callback) {
        if (HologramColdOpenTiming.ownedSyntheticFocus() || HologramIsoProjectionProbe.inputFocused()
            || gtmbtest$field5d && HologramFieldProbe.privateWorldFocus()) callback.setReturnValue(true);
    }

    @Inject(method = "shiftHeld", at = @At("HEAD"), cancellable = true, remap = false)
    private static void gtmbtest$privateDesktopSneak(CallbackInfoReturnable<Boolean> callback) {
        if (HologramColdOpenTiming.ownedSyntheticSneak()) callback.setReturnValue(true);
    }
}
