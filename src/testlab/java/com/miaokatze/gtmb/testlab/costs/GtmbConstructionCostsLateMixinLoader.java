// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;
import com.miaokatze.gtmb.testlab.GtmbIntegratedCenterScenario;

import cpw.mods.fml.relauncher.FMLLaunchHandler;

@LateMixin
public final class GtmbConstructionCostsLateMixinLoader implements ILateMixinLoader {

    public String getMixinConfig() {
        return "mixins.gtmb.testlab.construction-costs.json";
    }

    public List<String> getMixins(Set<String> mods) {
        var mixins = new ArrayList<String>();
        String integratedAction = GtmbIntegratedCenterScenario.action();
        if (!integratedAction.isEmpty() && FMLLaunchHandler.side()
            .isClient()) {
            mixins.addAll(
                Arrays.asList("MixinColdOpenFocus", "MixinPaidConstructionClient", "MixinPaidConstructionReply"));
            if (integratedAction.startsWith("cold")) mixins.add("MixinDedicatedColdObservation");
            else if (GtmbIntegratedCenterScenario.isDemolition(integratedAction)) mixins.addAll(
                Arrays.asList("MixinDedicatedCenterDemolitionAudit", "MixinDedicatedCenterDemolitionSettlement"));
            return mixins;
        }
        boolean dedicatedPreview = Boolean.getBoolean("gtmb.testlab.dedicatedConstruction")
            && Boolean.getBoolean("gtmb.testlab.previewOnly");
        String profile = System.getProperty("miaotest.host.profile", "");
        if (profile.equals("iso-projection") && Boolean.getBoolean("miaotest.host.environment")
            && System.getProperty("miaotest.host.runId") != null
            && FMLLaunchHandler.side()
                .isClient()) {
            mixins.addAll(Arrays.asList("MixinIsoRenderFocus", "MixinColdOpenFocus", "MixinIsoControllerSubmit"));
            if ("1".equals(System.getenv("GTMB_TESTLAB_ISO_HATCH_TRAY"))) mixins.add("MixinIsoTrayFocus");
        }
        String fieldMode = System.getProperty("gtmb.testlab.field5d", "");
        if (profile.equals("iso-projection") && Boolean.getBoolean("miaotest.host.environment")
            && System.getProperty("miaotest.host.runId") != null
            && FMLLaunchHandler.side()
                .isClient()
            && ("capture".equals(fieldMode) || "timing".equals(fieldMode))) mixins.add("MixinFieldPointerFocus");
        boolean formedEbfReopen = Boolean.getBoolean("miaotest.host.environment")
            && (profile.equals("ebf-formed-cold-timing") || profile.equals("ebf-formed-reopen-timing")
                || profile.equals("native-structure-actions")
                || profile.equals("ebf-coil-replace")
                || profile.equals("ebf-coil-replace-baseline")
                || profile.equals("ebf-shared-coils")
                || profile.equals("ebf-demolition-preview")
                || profile.equals("ebf-demolition-run")
                || profile.equals("ebf-demolition-disconnect"));
        String formedAction = System.getProperty("gtmb.testlab.formedAction", "");
        boolean paidFormedAction = Boolean.getBoolean("gtmb.testlab.paidConstruction") && !formedAction.isEmpty();
        boolean topology = Boolean.getBoolean("gtmb.testlab.paidConstruction")
            && Arrays.asList("shape-center-roundtrip", "shape-center-main", "shape-tower")
                .contains(formedAction);
        boolean formedCenter = Boolean.getBoolean("gtmb.testlab.dedicatedConstruction") && paidFormedAction
            && System.getProperty("miaotest.host.runId") != null;
        boolean carried = Boolean.getBoolean("gtmb.testlab.dedicatedConstruction")
            && Arrays.asList("carried-controller-ebf", "carried-controller-center", "carried-controller-quick")
                .contains(System.getProperty("gtmb.testlab.dedicatedScenario"));
        if ((dedicatedPreview || formedEbfReopen || formedCenter || carried) && FMLLaunchHandler.side()
            .isClient() && System.getProperty("miaotest.host.runId") != null) {
            mixins.add("MixinColdOpenFocus");
            if (carried) mixins.add("MixinFieldPointerFocus");
            if (dedicatedPreview && Boolean.getBoolean("gtmb.testlab.coldOpenMeshDiagnostics"))
                mixins.add("MixinColdOpenMeshDiagnostics");
        }
        boolean paid = Boolean.getBoolean("gtmb.testlab.paidConstruction");
        boolean motion = System.getProperty("gtmb.testlab.motionTrace") != null;
        if (Boolean.getBoolean("gtmb.testlab.dedicatedConstruction")
            && System.getProperty("miaotest.host.runId") != null) {
            if (FMLLaunchHandler.side()
                .isClient()) {
                if (paid || (carried && motion)) mixins.add("MixinPaidConstructionClient");
                if (motion && (paid || carried)) mixins.add("MixinPaidApproach");
            } else if (paid) mixins.add("MixinPaidConstructionReply");
        }
        if (!Boolean.getBoolean("miaotest.host.environment")) return mixins;
        if (formedCenter && topology
            && FMLLaunchHandler.side()
                .isServer())
            mixins.addAll(
                Arrays.asList(
                    "MixinDedicatedTopologyBeginAudit",
                    "MixinDedicatedTopologySnapshotAudit",
                    "MixinDedicatedTopologyOperationAudit",
                    "MixinDedicatedTopologyHarvestAudit",
                    "MixinDedicatedTopologyDetachedAudit"));
        if (formedCenter && paidFormedAction
            && GtmbIntegratedCenterScenario.isDemolition(formedAction)
            && FMLLaunchHandler.side()
                .isServer())
            mixins.addAll(
                Arrays.asList("MixinDedicatedCenterDemolitionAudit", "MixinDedicatedCenterDemolitionSettlement"));
        if (profile.equals("ebf-coil-replace") && FMLLaunchHandler.side()
            .isClient() && System.getProperty("miaotest.host.runId") != null) mixins.add("MixinEbfCoilWorldWitness");
        if (profile.equals("ebf-demolition-preview")) mixins.add("MixinEbfDemolitionPreviewAudit");
        if (profile.equals("ebf-demolition-run") || profile.equals("ebf-demolition-disconnect")) mixins.addAll(
            Arrays.asList(
                "MixinEbfDemolitionPreviewAudit",
                "MixinEbfDemolitionExecutionAudit",
                "MixinEbfDemolitionSettlementAudit",
                "MixinEbfDemolitionDeliveryAudit"));
        if (Boolean.getBoolean("gtmb.testlab.paidConstruction") && System.getProperty("gtmb.testlab.formedAction", "")
            .startsWith("cold")) mixins.add("MixinDedicatedColdObservation");
        if (Boolean.getBoolean("gtmb.testlab.constructionCosts")) mixins.addAll(
            Arrays.asList(
                "MixinSavedJobCosts",
                getClass().getClassLoader()
                    .getResource("gregtech/api/threads/RunnableUpdateManager.class") != null
                        ? "MixinGtUpdateManagerEndTickCosts"
                        : "MixinGtEndTickCosts",
                "MixinJournalPersistCosts"));
        if (("ebf-actions".equals(System.getProperty("miaotest.host.profile"))
            || "preview-performance".equals(System.getProperty("miaotest.host.profile")))
            && Boolean.getBoolean("gtmb.testlab.survivalPreflight")) mixins.add("MixinStructureFundingAudit");
        if ("center-construction-timing".equals(System.getProperty("miaotest.host.profile"))) {
            if (Boolean.getBoolean("gtmb.testlab.firstFrameAB")) mixins.addAll(
                Arrays.asList(
                    "MixinFirstFrameExecutionCell",
                    "MixinFirstFrameNativeTarget",
                    "MixinFirstFrameSimulation",
                    "MixinFirstFrameMaterials",
                    "MixinFirstFrameDisplayIndex",
                    "MixinFirstFrameScreen"));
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
