// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramConstructionSounds;

/** The native placement scope suppresses only its synchronous target cell's World sound dispatch. */
@Mixin(World.class)
public abstract class MixinHologramConstructionSounds {

    @Inject(method = "playSoundEffect(DDDLjava/lang/String;FF)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void gtmb$constructionSound(double x, double y, double z, String sound, float volume, float pitch,
        CallbackInfo callback) {
        if (HologramConstructionSounds.suppressed((World) (Object) this, x, y, z)) callback.cancel();
    }
}
