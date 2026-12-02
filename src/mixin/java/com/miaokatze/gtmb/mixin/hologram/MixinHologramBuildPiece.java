// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.mixin.hologram;

import java.util.List;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramCapture;
import com.miaokatze.gtmb.hologram.HologramFormedStructure;

@Mixin(targets = "gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase", remap = false)
public abstract class MixinHologramBuildPiece {

    @Inject(method = "checkPiece(Ljava/lang/String;III)Z", at = @At("RETURN"), remap = false)
    private void gtmb$checkedPiece(String name, int a, int b, int c, CallbackInfoReturnable<Boolean> info) {
        gtmb$recordPiece(name, a, b, c, info.getReturnValueZ());
    }

    @Inject(method = "checkPiece(Ljava/lang/String;IIILjava/util/List;)Z", at = @At("RETURN"), remap = false)
    private void gtmb$checkedPieceWithErrors(String name, int a, int b, int c, List<?> errors,
        CallbackInfoReturnable<Boolean> info) {
        gtmb$recordPiece(name, a, b, c, info.getReturnValueZ());
    }

    @Unique
    private void gtmb$recordPiece(String name, int a, int b, int c, boolean success) {
        if (!success) return;
        if ((Object) this instanceof HologramFormedStructure.Tracked tracked) {
            var tracker = tracked.gtmbFormationTracker();
            if (tracker != null) {
                tracker.checked(name, a, b, c);
                return;
            }
        }
        HologramFormedStructure.recordDetachedPiece(this, name, a, b, c);
    }

    @Inject(
        method = "buildPiece(Ljava/lang/String;Lnet/minecraft/item/ItemStack;ZIII)Z",
        at = @At("HEAD"),
        cancellable = true,
        remap = false)
    private void gtit$capture(String name, ItemStack trigger, boolean hints, int a, int b, int c,
        CallbackInfoReturnable<Boolean> cir) {
        if (HologramCapture.piece(this, name, trigger, hints, a, b, c)) cir.setReturnValue(true);
    }
}
