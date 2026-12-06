// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world.mixin;

import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramDedicatedAssemblyClient;

@Mixin(value = SoundHandler.class, remap = false)
public abstract class MixinDedicatedAssemblySound {

    @Inject(method = { "func_147682_a", "playSound" }, at = @At("HEAD"), require = 1)
    private void gtmb$dedicatedAssemblySound(ISound sound, CallbackInfo callback) {
        HologramDedicatedAssemblyClient.soundAccepted((SoundHandler) (Object) this, sound);
    }
}
