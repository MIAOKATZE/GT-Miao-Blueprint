// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.mixin.hologram;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyLanding;

@Pseudo
@Mixin(targets = "com.gtnewhorizons.angelica.rendering.celeritas.AngelicaChunkBuilderMeshingTask", remap = false)
public abstract class MixinAssemblyMeshingTask {

    @Unique
    private long gtmb$assemblySerial;

    @Inject(
        method = "<init>(Lorg/embeddedt/embeddium/impl/render/chunk/RenderSection;ILorg/joml/Vector3d;)V",
        at = @At("RETURN"),
        require = 1,
        remap = false)
    private void gtmb$captureAssemblyRelease(CallbackInfo ci) {
        gtmb$assemblySerial = HologramAssemblyLanding.buildSerial();
    }

    @Inject(
        method = "finalizeSection(Lorg/embeddedt/embeddium/impl/render/chunk/compile/ChunkBuildBuffers;Lcom/gtnewhorizons/angelica/rendering/celeritas/AngelicaBuiltRenderSectionData;III)Lorg/embeddedt/embeddium/impl/render/chunk/compile/ChunkBuildOutput;",
        at = @At("HEAD"),
        require = 1,
        remap = false)
    private void gtmb$tagAssemblyMesh(@Coerce Object buffers, @Coerce Object data, int x, int y, int z,
        CallbackInfoReturnable<?> ci) {
        ((HologramAssemblyLanding.Receipt) data).gtmb$assemblyBuild(gtmb$assemblySerial, x, y, z);
    }
}
