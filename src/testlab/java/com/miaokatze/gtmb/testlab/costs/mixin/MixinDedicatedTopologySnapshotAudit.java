// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramDedicatedTopologyScenario;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

@Mixin(value = HologramNetwork.class, remap = false)
public abstract class MixinDedicatedTopologySnapshotAudit {

    @Inject(
        method = "sendStockNativeReply",
        at = @At(
            value = "INVOKE",
            shift = At.Shift.AFTER,
            remap = false,
            target = "Lcom/miaokatze/gtmb/hologram/HologramNetwork;completeOwnedState("
                + "Lcom/miaokatze/gtmb/hologram/HologramNetwork$SnapshotTicket;"
                + "Lnet/minecraft/nbt/NBTTagCompound;Ljava/util/function/BooleanSupplier;Ljava/lang/Runnable;)V"),
        require = 1,
        remap = false)
    private static void gtmbtest$observeQueuedSnapshot(@Coerce Object endpoint, HologramStockNativeWire.Reply reply,
        CallbackInfo callback) {
        HologramDedicatedTopologyScenario.snapshotSubmitted(endpoint, reply);
    }
}
