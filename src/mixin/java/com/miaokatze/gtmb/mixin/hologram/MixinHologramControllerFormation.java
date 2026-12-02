// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramControllerFormation;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.CommonBaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;

@Mixin(CommonBaseMetaTileEntity.class)
public abstract class MixinHologramControllerFormation implements HologramControllerFormation {

    @Unique
    private volatile long gtmb$formedRevision;

    @Override
    public long gtmbFormedRevision() {
        return gtmb$formedRevision;
    }

    @Inject(method = "getDescriptionPacket()Lnet/minecraft/network/Packet;", at = @At("RETURN"))
    private void gtmb$writeFormation(CallbackInfoReturnable<Packet> info) {
        if ((Object) this instanceof BaseMetaTileEntity base && !base.isInvalid()
            && base.getWorldObj() instanceof WorldServer world
            && !GregTechAPI.isDummyWorld(world)
            && base.getMetaTileID() > 0
            && base.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine
            && machine.mMachine
            && info.getReturnValue() instanceof S35PacketUpdateTileEntity packet) {
            packet.func_148857_g()
                .setBoolean(MARKER, true);
        }
    }

    @Inject(
        method = "onDataPacket(Lnet/minecraft/network/NetworkManager;Lnet/minecraft/network/play/server/S35PacketUpdateTileEntity;)V",
        at = @At("RETURN"),
        remap = false)
    private void gtmb$readFormation(NetworkManager network, S35PacketUpdateTileEntity packet, CallbackInfo info) {
        if (packet.func_148857_g()
            .getBoolean(MARKER) && (Object) this instanceof BaseMetaTileEntity base
            && !base.isInvalid()
            && base.getWorldObj() != null
            && base.getWorldObj().isRemote
            && base.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>) {
            gtmb$formedRevision++;
        }
    }
}
