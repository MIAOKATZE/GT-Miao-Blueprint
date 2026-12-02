// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramDedicatedTopologyScenario;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramFormedStructure", remap = false)
public abstract class MixinDedicatedTopologyDetachedAudit {

    @Inject(method = "recordDetachedPiece", at = @At("RETURN"), require = 1, remap = false)
    private static void gtmbtest$observedNativePiece(Object machine, String name, int a, int b, int c,
        CallbackInfo callback) {
        HologramDedicatedTopologyScenario.earlyCapNativeCheck(machine, name, a, b, c);
    }
}
