// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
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
