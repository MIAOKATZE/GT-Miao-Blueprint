// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.asm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;

import cpw.mods.fml.relauncher.FMLLaunchHandler;

@LateMixin
public final class GtmbHologramLateMixinLoader implements ILateMixinLoader {

    public String getMixinConfig() {
        return "mixins.gtmb.hologram.json";
    }

    public List<String> getMixins(Set<String> mods) {
        return forEnvironment(
            FMLLaunchHandler.side()
                .isClient(),
            mods);
    }

    public static List<String> forEnvironment(boolean client, Set<String> mods) {
        var mixins = new ArrayList<>(
            Arrays.asList(
                "hologram.MixinHologramBuildPiece",
                "hologram.MixinHologramFormedPieces",
                "hologram.MixinHologramControllerFormation",
                "hologram.MixinHologramBuildOrHints",
                "hologram.MixinHologramGregTechDeclarations",
                "hologram.MixinHologramGtppDeclarations",
                "hologram.MixinHologramChemicalPlantDeclarations",
                "hologram.MixinHologramHints",
                "hologram.MixinHologramChannels",
                "hologram.MixinHologramRecoveryMachines",
                "hologram.MixinHologramDemolitionCover",
                "hologram.MixinHologramRecoveryFrames",
                "hologram.MixinHologramMachineUpdateBatch",
                "hologram.MixinHologramHatchPolicy"));
        if (client) mixins.add("hologram.MixinHologramGtTextureFacing");
        if (client && mods.contains("chisel")) mixins.add("hologram.MixinHologramChiselRender");
        if (client && mods.contains("angelica")) {
            mixins.add("hologram.MixinAssemblyWorldSlice");
            mixins.add("hologram.MixinAssemblyMeshingTask");
            mixins.add("hologram.MixinAssemblySectionUpload");
            mixins.add("hologram.MixinAssemblyEmptyBuildOutput");
            mixins.add("hologram.MixinAssemblyEmptySectionUpload");
        }
        return mixins;
    }
}
