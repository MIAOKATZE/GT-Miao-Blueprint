// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramColdOpenMeshMetrics;

/** Count the existing opaque pass visits in place. Timers surround each static pass, never individual cells. */
@Mixin(targets = "com.miaokatze.gtmb.client.hologram.HologramNativeMesh", remap = false)
public abstract class MixinColdOpenMeshDiagnostics {

    private static final String FILTERED_DRAW = "draw(IDDDLcom/miaokatze/gtmb/client/hologram/HologramNativeMesh$SectionFilter;)I";

    @Shadow
    private long advanceNanos, recordNanos;
    @Shadow
    private int compiledCells;
    @Unique
    private final HologramColdOpenMeshMetrics gtmbtest$metrics = new HologramColdOpenMeshMetrics();
    @Unique
    private long gtmbtest$drawStart;

    @Inject(method = "draw(IDDD)I", at = @At("HEAD"), require = 1)
    private void gtmbtest$beginPass(CallbackInfoReturnable<Integer> ci) {
        gtmbtest$drawStart = System.nanoTime();
    }

    @Inject(
        method = FILTERED_DRAW,
        at = @At(
            value = "FIELD",
            target = "Lcom/miaokatze/gtmb/client/hologram/HologramNativeMesh$Section;batches:Ljava/util/List;"),
        require = 1)
    private void gtmbtest$visitOpaqueSection(CallbackInfoReturnable<Integer> ci) {
        gtmbtest$metrics.visitSection();
    }

    @Inject(
        method = FILTERED_DRAW,
        at = @At(
            value = "INVOKE",
            target = "Lcom/miaokatze/gtmb/client/hologram/HologramNativeMesh$SectionFilter;visible(Lcom/miaokatze/gtmb/client/hologram/HologramRegionCache$Key;)Z",
            ordinal = 1),
        require = 1)
    private void gtmbtest$hasOpaqueBatch(CallbackInfoReturnable<Integer> ci) {
        gtmbtest$metrics.opaqueBatch();
    }

    @Inject(method = "draw(IDDD)I", at = @At("RETURN"), require = 1)
    private void gtmbtest$finishPass(int pass, double x, double y, double z, CallbackInfoReturnable<Integer> ci) {
        gtmbtest$metrics.finishDraw(
            pass,
            System.nanoTime() - gtmbtest$drawStart,
            ci.getReturnValueI(),
            compiledCells,
            advanceNanos,
            recordNanos);
    }
}
