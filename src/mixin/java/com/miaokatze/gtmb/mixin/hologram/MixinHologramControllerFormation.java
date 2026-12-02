// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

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

    @ModifyArg(
        method = "getDescriptionPacket()Lnet/minecraft/network/Packet;",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/play/server/S35PacketUpdateTileEntity;<init>(IIIILnet/minecraft/nbt/NBTTagCompound;)V",
            remap = false),
        index = 4,
        require = 1)
    private NBTTagCompound gtmb$writeFormation(NBTTagCompound payload) {
        if ((Object) this instanceof BaseMetaTileEntity base && !base.isInvalid()
            && base.getWorldObj() instanceof WorldServer world
            && !GregTechAPI.isDummyWorld(world)
            && base.getMetaTileID() > 0
            && base.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine
            && machine.mMachine) payload.setBoolean(MARKER, true);
        return payload;
    }

    @Inject(
        method = "onDataPacket(Lnet/minecraft/network/NetworkManager;Lnet/minecraft/network/play/server/S35PacketUpdateTileEntity;)V",
        at = @At("RETURN"),
        remap = false)
    private void gtmb$readFormation(NetworkManager network, S35PacketUpdateTileEntity packet, CallbackInfo info) {
        if ((Object) this instanceof BaseMetaTileEntity base && !base.isInvalid()
            && base.getWorldObj() != null
            && base.getWorldObj().isRemote
            && base.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>
            && packet.func_148857_g()
                .getBoolean(MARKER)) {
            gtmb$formedRevision++;
        }
    }
}
