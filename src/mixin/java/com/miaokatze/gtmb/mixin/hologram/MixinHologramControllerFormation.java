// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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

    @Unique
    private volatile boolean gtmb$formedKnown;

    @Unique
    private volatile boolean gtmb$formed;

    @Override
    public long gtmbFormedRevision() {
        return gtmb$formedRevision;
    }

    @Override
    public boolean gtmbFormedKnown() {
        return gtmb$formedKnown;
    }

    @Override
    public boolean gtmbFormed() {
        return gtmb$formed;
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
            && base.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine)
            payload.setBoolean(MARKER, machine.mMachine);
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
            && base.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>) {
            NBTTagCompound tag = packet.func_148857_g();
            if (tag != null && tag.hasKey(MARKER, 1)) {
                boolean formed = tag.getBoolean(MARKER);
                gtmb$formedKnown = true;
                gtmb$formed = formed;
                if (formed) gtmb$formedRevision++;
            }
        }
    }
}
