// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.IEarlyMixinLoader;
import com.miaokatze.gtmb.testlab.GtmbIntegratedCenterScenario;

import cpw.mods.fml.relauncher.FMLLaunchHandler;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin;

/** Testlab-only registration before vanilla world and sound classes can load. */
@IFMLLoadingPlugin.MCVersion("1.7.10")
public final class GtmbFormedCenterWorldEarlyMixinLoader implements IFMLLoadingPlugin, IEarlyMixinLoader {

    @Override
    public String getMixinConfig() {
        return "mixins.gtmb.testlab.formed-world-writes.json";
    }

    @Override
    public List<String> getMixins(Set<String> loadedCoreMods) {
        if (FMLLaunchHandler.side()
            .isServer() && Boolean.getBoolean("gtmb.testlab.lightStudy")
            && Boolean.getBoolean("gtmb.testlab.dedicatedConstruction")
            && Boolean.getBoolean("miaotest.host.environment")
            && System.getProperty("miaotest.host.runId") != null)
            return Arrays.asList("MixinWorldLightCost", "MixinLightDrainCost");
        if (FMLLaunchHandler.side()
            .isClient() && Boolean.getBoolean("gtmb.testlab.dedicatedConstruction")
            && System.getProperty("miaotest.host.runId") != null
            && System.getProperty("gtmb.testlab.assembly") != null)
            return "assembly-dev10".equals(System.getProperty("gtmb.testlab.dedicatedScenario"))
                ? Arrays.asList("MixinDedicatedAssemblySound", "MixinDev10Camera")
                : Collections.singletonList("MixinDedicatedAssemblySound");
        if (GtmbIntegratedCenterScenario.isDemolition(GtmbIntegratedCenterScenario.action()) && FMLLaunchHandler.side()
            .isClient()) return Collections.singletonList("MixinFormedCenterWorldWrites");
        boolean demolition = Boolean.getBoolean("gtmb.testlab.paidConstruction")
            && GtmbIntegratedCenterScenario.isDemolition(System.getProperty("gtmb.testlab.formedAction"));
        boolean topology = Boolean.getBoolean("gtmb.testlab.paidConstruction")
            && Arrays.asList("shape-center-roundtrip", "shape-center-main", "shape-tower")
                .contains(System.getProperty("gtmb.testlab.formedAction", ""));
        return FMLLaunchHandler.side()
            .isServer() && Boolean.getBoolean("miaotest.host.environment")
            && Boolean.getBoolean("gtmb.testlab.dedicatedConstruction")
            && (demolition || topology)
            && System.getProperty("miaotest.host.runId") != null
                ? Collections.singletonList("MixinFormedCenterWorldWrites")
                : Collections.emptyList();
    }

    @Override
    public String[] getASMTransformerClass() {
        return null;
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {}

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
