// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramFieldProbe;
import com.miaokatze.gtmb.client.hologram.HologramIsoProjectionProbe;

/** Scope Core's focus check to the render thread of the private ISO test, without activating the OS window. */
@Mixin(targets = "com.miaokatze.miaokatzecore.client.camera.CameraSession", remap = false)
public abstract class MixinIsoRenderFocus {

    @Unique
    private static final boolean gtmbtest$field5d = !System.getProperty("gtmb.testlab.field5d", "")
        .isEmpty();

    @Inject(method = "windowActive", at = @At("HEAD"), cancellable = true, require = 1, remap = false)
    private static void gtmbtest$privateDesktopFocus(CallbackInfoReturnable<Boolean> callback) {
        if (HologramIsoProjectionProbe.rendering() || gtmbtest$field5d && HologramFieldProbe.privateDesktop())
            callback.setReturnValue(true);
    }
}
