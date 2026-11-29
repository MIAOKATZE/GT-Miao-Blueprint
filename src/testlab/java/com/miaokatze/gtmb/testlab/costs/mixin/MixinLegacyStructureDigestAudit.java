// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import java.security.MessageDigest;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

/** The finalized implementation has no legacy SHA class. This attaches only in the comparison build. */
@Pseudo
@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramNativeTargetDigest", remap = false)
public abstract class MixinLegacyStructureDigestAudit {

    @Inject(method = "begin", at = @At("HEAD"), remap = false)
    private static void gtmbtest$legacyDigest(CallbackInfoReturnable<MessageDigest> result) {
        FinalizedTargetAudit.observe(FinalizedTargetAudit.Call.LEGACY_STRUCTURE_DIGEST);
    }
}
