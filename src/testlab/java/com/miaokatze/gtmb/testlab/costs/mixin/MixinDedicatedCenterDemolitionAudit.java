// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.costs.mixin;

import java.util.function.BooleanSupplier;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.hologram.HologramDedicatedCenterDemolitionAudit;

/** Reads the real predicates around Forge's BreakEvent without calling them an extra time. */
@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramDemolition", remap = false)
public abstract class MixinDedicatedCenterDemolitionAudit {

    private static final String METHOD = "removeBlock(Lnet/minecraft/entity/player/EntityPlayerMP;"
        + "Lnet/minecraft/world/World;IIILjava/util/function/BooleanSupplier;Ljava/util/function/BooleanSupplier;"
        + "Lcom/miaokatze/gtmb/hologram/HologramDemolition$ExpectedMember;ZZ)"
        + "Lcom/miaokatze/gtmb/hologram/HologramDemolition$Removal;";
    private static final String CHECK = "Ljava/util/function/BooleanSupplier;getAsBoolean()Z";
    private static final String POST = "Lcpw/mods/fml/common/eventhandler/EventBus;post(Lcpw/mods/fml/common/eventhandler/Event;)Z";
    private static final String BREAK_EVENT = "Lnet/minecraftforge/event/world/BlockEvent$BreakEvent;"
        + "<init>(IIILnet/minecraft/world/World;Lnet/minecraft/block/Block;ILnet/minecraft/entity/player/EntityPlayer;)V";
    private static final String START_BREAK = "Lnet/minecraft/item/Item;onBlockStartBreak("
        + "Lnet/minecraft/item/ItemStack;IIILnet/minecraft/entity/player/EntityPlayer;)Z";

    @Inject(method = METHOD, at = @At("HEAD"), require = 1, remap = false)
    private static void gtmbtest$head(EntityPlayerMP actor, World world, int x, int y, int z, BooleanSupplier ownership,
        BooleanSupplier removedOwnership, @Coerce Object expected, boolean whole, boolean formedScope,
        CallbackInfoReturnable<Object> callback) {
        HologramDedicatedCenterDemolitionAudit.removalEntered(actor, world, x, y, z, whole);
    }

    @Redirect(
        method = METHOD,
        slice = @Slice(
            from = @At(value = "INVOKE", target = BREAK_EVENT, remap = false),
            to = @At(value = "INVOKE", target = POST, remap = false)),
        at = @At(value = "INVOKE", target = CHECK, remap = false),
        require = 1,
        allow = 1,
        remap = false)
    private static boolean gtmbtest$beforePost(BooleanSupplier sourceOwned) {
        boolean owned = sourceOwned.getAsBoolean();
        HologramDedicatedCenterDemolitionAudit.firstCheck("sourceOwnedBeforePost", owned);
        return owned;
    }

    @Redirect(
        method = METHOD,
        slice = @Slice(
            from = @At(value = "INVOKE", target = POST, remap = false),
            to = @At(value = "INVOKE", target = START_BREAK, remap = false)),
        at = @At(value = "INVOKE", target = CHECK, remap = false),
        require = 2,
        allow = 3,
        remap = false)
    private static boolean gtmbtest$afterPost(BooleanSupplier check) {
        boolean result = check.getAsBoolean();
        HologramDedicatedCenterDemolitionAudit.firstPostCheck(result);
        return result;
    }

    @Inject(method = METHOD, at = @At("RETURN"), require = 1, remap = false)
    private static void gtmbtest$returned(EntityPlayerMP actor, World world, int x, int y, int z,
        BooleanSupplier ownership, BooleanSupplier removedOwnership, @Coerce Object expected, boolean whole,
        boolean formedScope, CallbackInfoReturnable<Object> callback) {
        HologramDedicatedCenterDemolitionAudit.removalReturned(actor, world, x, y, z, whole, callback.getReturnValue());
    }
}
