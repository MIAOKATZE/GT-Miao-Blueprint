// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import org.embeddedt.embeddium.impl.render.chunk.RenderSection;
import org.embeddedt.embeddium.impl.render.chunk.data.BuiltRenderSectionData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyLanding;

@Pseudo
@Mixin(targets = "org.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput", remap = false)
public abstract class MixinAssemblyEmptyBuildOutput implements HologramAssemblyLanding.EmptyReceipt {

    @Shadow
    @Final
    public BuiltRenderSectionData info;

    @Unique
    private long gtmb$emptyAssemblyBuild;

    // A raw empty section skips Angelica's meshing task. Stamp the new result that will clear its old mesh.
    @Inject(
        method = "<init>(Lorg/embeddedt/embeddium/impl/render/chunk/RenderSection;Lorg/embeddedt/embeddium/impl/render/chunk/data/BuiltRenderSectionData;Lit/unimi/dsi/fastutil/objects/Reference2ReferenceMap;I)V",
        at = @At("RETURN"),
        require = 1,
        remap = false)
    private void gtmb$stampEmptyAssemblyBuild(CallbackInfo ci) {
        if (info == RenderSection.EMPTY_DATA) gtmb$emptyAssemblyBuild = HologramAssemblyLanding.buildSerial();
    }

    @Override
    public long gtmb$emptyAssemblyBuild() {
        return gtmb$emptyAssemblyBuild;
    }
}
