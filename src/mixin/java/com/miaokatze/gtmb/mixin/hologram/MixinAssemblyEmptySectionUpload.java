// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import org.embeddedt.embeddium.impl.render.chunk.RenderSection;
import org.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.sugar.Local;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyLanding;

@Pseudo
@Mixin(targets = "org.embeddedt.embeddium.impl.render.chunk.RenderSectionManager", remap = false)
public abstract class MixinAssemblyEmptySectionUpload {

    @Inject(
        method = "processChunkBuildResults",
        at = @At(
            value = "INVOKE",
            target = "Lorg/embeddedt/embeddium/impl/render/chunk/RenderSectionManager;updateSectionInfo(Lorg/embeddedt/embeddium/impl/render/chunk/RenderSection;Lorg/embeddedt/embeddium/impl/render/chunk/data/BuiltRenderSectionData;)Z",
            shift = At.Shift.AFTER),
        require = 1,
        remap = false)
    private void gtmb$acknowledgeEmptyAssemblyBuild(CallbackInfo ci, @Local ChunkBuildOutput output) {
        long serial = ((HologramAssemblyLanding.EmptyReceipt) output).gtmb$emptyAssemblyBuild();
        if (serial == 0) return;
        RenderSection section = output.render;
        HologramAssemblyLanding.uploaded(serial, section.getOriginX(), section.getOriginY(), section.getOriginZ());
    }
}
