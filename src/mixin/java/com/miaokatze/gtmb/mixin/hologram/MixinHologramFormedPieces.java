// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.mixin.hologram;

import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramFormedStructure;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;

@Mixin(value = MTEMultiBlockBase.class, remap = false)
public abstract class MixinHologramFormedPieces implements HologramFormedStructure.Tracked {

    @Unique
    private HologramFormedStructure.Tracker gtmb$formedPieces;

    @Override
    public HologramFormedStructure.Tracker gtmbFormationTracker() {
        return gtmb$formedPieces;
    }

    @Inject(
        method = "checkStructure",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/metatileentity/implementations/MTEMultiBlockBase;checkMachine(Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;Lnet/minecraft/item/ItemStack;Ljava/util/List;)V"))
    private void gtmb$beginFormation(boolean force, IGregTechTileEntity tile, CallbackInfoReturnable<Boolean> info) {
        if ((Object) this instanceof MTEEnhancedMultiBlockBase<?>machine && tile.getWorld() instanceof WorldServer world
            && !GregTechAPI.isDummyWorld(world)
            && HologramFormedStructure.tracksNativeChecks(machine)) {
            if (gtmb$formedPieces == null) gtmb$formedPieces = new HologramFormedStructure.Tracker();
            gtmb$formedPieces.begin();
        }
    }

    @Inject(
        method = "checkStructure",
        at = @At(
            value = "INVOKE",
            target = "Lgregtech/api/metatileentity/implementations/MTEMultiBlockBase;onStructureCheckFinished(Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;)V"))
    private void gtmb$finishFormation(boolean force, IGregTechTileEntity tile, CallbackInfoReturnable<Boolean> info) {
        if (gtmb$formedPieces != null && (Object) this instanceof MTEEnhancedMultiBlockBase<?>machine)
            gtmb$formedPieces.finish(machine.mMachine, machine.getExtendedFacing());
    }
}
