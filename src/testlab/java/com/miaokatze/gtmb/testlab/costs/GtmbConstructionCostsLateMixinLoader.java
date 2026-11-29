// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;

@LateMixin
public final class GtmbConstructionCostsLateMixinLoader implements ILateMixinLoader {

    public String getMixinConfig() {
        return "mixins.gtmb.testlab.construction-costs.json";
    }

    public List<String> getMixins(Set<String> mods) {
        if (!Boolean.getBoolean("miaotest.host.environment")) return Collections.emptyList();
        var mixins = new ArrayList<String>();
        if (Boolean.getBoolean("gtmb.testlab.constructionCosts"))
            mixins.addAll(Arrays.asList("MixinSavedJobCosts", "MixinGtEndTickCosts", "MixinJournalPersistCosts"));
        if ("center-construction-timing".equals(System.getProperty("miaotest.host.profile"))) {
            mixins.addAll(
                Arrays.asList(
                    "MixinFinalizedStructureAudit",
                    "MixinFinalizedStructureMaterialsAudit",
                    "MixinFinalizedBlueprintAudit",
                    "MixinFinalizedBlueprintDescriptorAudit"));
            if (getClass().getClassLoader()
                .getResource("com/miaokatze/gtmb/hologram/HologramNativeTargetDigest.class") != null)
                mixins.add("MixinLegacyStructureDigestAudit");
        }
        return mixins;
    }
}
