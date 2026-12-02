// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedTopologyScenario;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

@Mixin(value = HologramNetwork.class, remap = false)
public abstract class MixinPaidConstructionReply {

    @Inject(
        method = "sendStockNativeReply",
        at = @At(
            value = "INVOKE",
            target = "Lcpw/mods/fml/common/network/simpleimpl/SimpleNetworkWrapper;sendTo(Lcpw/mods/fml/common/network/simpleimpl/IMessage;Lnet/minecraft/entity/player/EntityPlayerMP;)V",
            ordinal = 0,
            shift = At.Shift.AFTER,
            remap = false),
        require = 1,
        remap = false)
    private static void gtmbtest$observeSubmittedReply(@Coerce Object endpoint, HologramStockNativeWire.Reply reply,
        CallbackInfo callback) {
        HologramDedicatedConstructionProbe.paidReplySubmitted(reply);
        HologramDedicatedTopologyScenario.smallReplySubmitted(endpoint, reply);
    }
}
