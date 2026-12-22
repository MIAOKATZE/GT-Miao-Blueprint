// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.lwjgl.opengl.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.miaokatze.gtmb.client.hologram.HologramIsoProjectionProbe;

/** The hidden desktop owns only the registered ISO pointer. Keep normal focus behavior outside that session. */
@Mixin(targets = "com.miaokatze.gtmb.client.hologram.HologramHatchTrayModel", remap = false)
public abstract class MixinIsoTrayFocus {

    @Redirect(
        method = { "choose", "current", "tick" },
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/Display;isActive()Z"),
        require = 3,
        remap = false)
    private boolean gtmbtest$trayActive() {
        return HologramIsoProjectionProbe.inputFocused() || Display.isActive();
    }
}
