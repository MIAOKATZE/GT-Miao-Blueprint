// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.asm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;

import cpw.mods.fml.relauncher.FMLLaunchHandler;

@LateMixin
public final class GtmbHologramLateMixinLoader implements ILateMixinLoader {

    public static final String UPDATE_MANAGER_RESOURCE = "gregtech/api/threads/RunnableUpdateManager.class";
    public static final String LEGACY_UPDATE_MIXIN = "hologram.MixinHologramMachineUpdateBatch";
    public static final String MANAGER_UPDATE_MIXIN = "hologram.MixinHologramMachineUpdateManager";

    public String getMixinConfig() {
        return "mixins.gtmb.hologram.json";
    }

    public List<String> getMixins(Set<String> mods) {
        return forEnvironment(
            FMLLaunchHandler.side()
                .isClient(),
            mods,
            GtmbHologramLateMixinLoader::hasClassResource);
    }

    private static boolean hasClassResource(String resource) {
        ClassLoader loader = GtmbHologramLateMixinLoader.class.getClassLoader();
        return loader != null && loader.getResource(resource) != null;
    }

    public static List<String> forEnvironment(boolean client, Set<String> mods) {
        return forEnvironment(client, mods, GtmbHologramLateMixinLoader::hasClassResource);
    }

    public static List<String> forEnvironment(boolean client, Set<String> mods, Predicate<String> classResourceExists) {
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
                classResourceExists.test(UPDATE_MANAGER_RESOURCE) ? MANAGER_UPDATE_MIXIN : LEGACY_UPDATE_MIXIN,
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
