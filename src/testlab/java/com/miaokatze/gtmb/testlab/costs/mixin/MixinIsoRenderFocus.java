// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.miaokatze.gtmb.client.hologram.HologramIsoProjectionProbe;

/** Let Core render on the host's inactive desktop. Never grant the camera native input or change window focus. */
@Mixin(targets = "com.miaokatze.miaokatzecore.client.camera.CameraActivity", remap = false)
public abstract class MixinIsoRenderFocus {

    @ModifyVariable(method = "visible", at = @At("HEAD"), argsOnly = true, ordinal = 2, require = 1, remap = false)
    private static boolean gtmbtest$gameFocus(boolean original) {
        return original || HologramIsoProjectionProbe.rendering();
    }

    @ModifyVariable(method = "visible", at = @At("HEAD"), argsOnly = true, ordinal = 3, require = 1, remap = false)
    private static boolean gtmbtest$activeWindow(boolean original) {
        return original || HologramIsoProjectionProbe.rendering();
    }
}
