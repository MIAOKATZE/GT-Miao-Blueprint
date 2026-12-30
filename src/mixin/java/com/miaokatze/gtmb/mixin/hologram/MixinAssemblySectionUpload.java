// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.mixin.hologram;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyLanding;

@Pseudo
@Mixin(targets = "com.gtnewhorizons.angelica.rendering.celeritas.AngelicaBuiltRenderSectionData", remap = false)
public abstract class MixinAssemblySectionUpload implements HologramAssemblyLanding.Receipt {

    @Unique
    private long gtmb$assemblySerial;
    @Unique
    private int gtmb$assemblyX, gtmb$assemblyY, gtmb$assemblyZ;

    @Override
    public void gtmb$assemblyBuild(long serial, int x, int y, int z) {
        gtmb$assemblySerial = serial;
        gtmb$assemblyX = x;
        gtmb$assemblyY = y;
        gtmb$assemblyZ = z;
    }

    @Inject(method = "applySectionBuilt()V", at = @At("RETURN"), require = 1, remap = false)
    private void gtmb$assemblyUploaded(CallbackInfo ci) {
        HologramAssemblyLanding.uploaded(gtmb$assemblySerial, gtmb$assemblyX, gtmb$assemblyY, gtmb$assemblyZ);
    }
}
