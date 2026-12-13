// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world.mixin;

import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.testlab.world.WorldLightCost;

/** ArchaicFix schedules propagation outside the World call. Observe its own queue; never flush or stop it. */
@Pseudo
@Mixin(targets = "org.embeddedt.archaicfix.lighting.world.lighting.LightingEngine", remap = false)
public abstract class MixinLightDrainCost {

    @Shadow
    @Final
    private World world;

    @Inject(method = "processLightUpdatesForTypeInner", at = @At("HEAD"), remap = false, require = 1)
    private void gtmbtest$drain(EnumSkyBlock type, @Coerce Object queue, CallbackInfo ci) {
        WorldLightCost.drain(world, type, queue);
    }

    @Inject(method = "processLightUpdatesForTypeInner", at = @At("RETURN"), remap = false, require = 1)
    private void gtmbtest$drained(EnumSkyBlock type, @Coerce Object queue, CallbackInfo ci) {
        WorldLightCost.drained(world, type);
    }
}
