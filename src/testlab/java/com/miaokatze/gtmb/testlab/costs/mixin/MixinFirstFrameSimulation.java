// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit;
import com.miaokatze.gtmb.testlab.firstframe.FirstFrameAudit.Stage;

@Mixin(targets = "com.miaokatze.gtmb.hologram.HologramProjectorSimulation", remap = false)
public abstract class MixinFirstFrameSimulation {

    @Shadow
    private boolean creative;

    @Shadow
    Object context;

    @WrapMethod(method = "useDirectCenterConstruct()Z", remap = false)
    private boolean gtmbtest$noProductionFastPathInComparison(Operation<Boolean> original) {
        if (FirstFrameAudit.active() && Boolean.getBoolean("gtmb.testlab.nativeConstructAB")) return false;
        return original.call();
    }

    @WrapMethod(method = "buildRound()Z", remap = false)
    private boolean gtmbtest$centerConstruct(Operation<Boolean> original) {
        if (!FirstFrameAudit.directNativeConstruct() || creative
            || context == null
            || !"com.miaokatze.gtsr.common.machine.orecenter.MTEMineralIntegrationCenter".equals(
                context.getClass()
                    .getName()))
            return original.call();
        creative = true;
        try {
            return original.call();
        } finally {
            creative = false;
        }
    }

    @WrapMethod(method = "step(J)Z", remap = false)
    private boolean gtmbtest$simulation(long deadline, Operation<Boolean> original) {
        long start = FirstFrameAudit.enter(Stage.SIMULATION);
        try {
            return original.call(deadline);
        } finally {
            FirstFrameAudit.exit(Stage.SIMULATION, start);
        }
    }

    @WrapOperation(
        method = { "buildRound", "replayStep" },
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizon/structurelib/alignment/constructable/ISurvivalConstructable;survivalConstruct"
                + "(Lnet/minecraft/item/ItemStack;ILcom/gtnewhorizon/structurelib/structure/ISurvivalBuildEnvironment;)I"),
        require = 2,
        remap = false)
    private int gtmbtest$nativeSurvival(ISurvivalConstructable machine, ItemStack trigger, int budget,
        ISurvivalBuildEnvironment environment, Operation<Integer> original) {
        long start = FirstFrameAudit.enter(Stage.NATIVE_CONSTRUCT);
        try {
            return original.call(machine, trigger, budget, environment);
        } finally {
            FirstFrameAudit.exit(Stage.NATIVE_CONSTRUCT, start);
        }
    }

    @WrapOperation(
        method = { "buildRound", "replayStep" },
        at = @At(
            value = "INVOKE",
            target = "Lcom/gtnewhorizon/structurelib/alignment/constructable/IConstructable;construct"
                + "(Lnet/minecraft/item/ItemStack;Z)V"),
        require = 4,
        remap = false)
    private void gtmbtest$nativeCreative(IConstructable machine, ItemStack trigger, boolean hints,
        Operation<Void> original) {
        long start = FirstFrameAudit.enter(Stage.NATIVE_CONSTRUCT);
        try {
            original.call(machine, trigger, hints);
        } finally {
            FirstFrameAudit.exit(Stage.NATIVE_CONSTRUCT, start);
        }
    }
}
