// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world.mixin;

import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.testlab.world.WorldLightCost;

/** No redirect, cancellation or changed return. Count only the owned server thread and exact measured window. */
@Mixin(value = World.class, remap = false, priority = 800)
public abstract class MixinWorldLightCost {

    @Inject(method = { "updateLightByType", "func_147463_c" }, at = @At("HEAD"), require = 1, remap = false)
    private void gtmbtest$enter(EnumSkyBlock type, int x, int y, int z, CallbackInfoReturnable<Boolean> ci) {
        WorldLightCost.enter((World) (Object) this, type);
    }

    @Inject(method = { "updateLightByType", "func_147463_c" }, at = @At("RETURN"), require = 1, remap = false)
    private void gtmbtest$leave(EnumSkyBlock type, int x, int y, int z, CallbackInfoReturnable<Boolean> ci) {
        WorldLightCost.leave((World) (Object) this, type);
    }

    @Inject(method = { "setLightValue", "func_72915_b" }, at = @At("HEAD"), require = 1, remap = false)
    private void gtmbtest$value(EnumSkyBlock type, int x, int y, int z, int value, CallbackInfo ci) {
        WorldLightCost.value((World) (Object) this, type);
    }
}
