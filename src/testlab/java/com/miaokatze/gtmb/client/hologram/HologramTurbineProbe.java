// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import net.minecraft.item.ItemStack;

import com.google.gson.JsonObject;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramCarriedController;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramHatchPreferences;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.ItemList;
import gregtech.common.blocks.ItemMachines;

final class HologramTurbineProbe {

    private HologramTurbineProbe() {}

    static void verify(JsonObject receipt) throws Exception {
        var revisions = Class.forName("com.miaokatze.gtsr.common.api.enums.ControllerRevision");
        var turbine = revisions.getField("MEGA_STEAM_TURBINE_ARRAY")
            .get(null);
        int meta = (int) revisions.getMethod("newId")
            .invoke(turbine);
        var controller = new ItemStack(GregTechAPI.sBlockMachines, 1, meta);
        try (var capture = HologramCarriedController.openLocal(controller, null, null, ExtendedFacing.DEFAULT)) {
            HologramControllerTarget.Projection projection = null;
            for (int i = 0; i < 1000 && projection == null; i++) projection = capture.stepTarget(512, 10_000_000L);
            require(projection != null, "Turbine capture stalled");
            var model = ItemList.Hatch_Input_LV.get(1);
            var offsets = capture.hatchPlacementCandidates(model);
            System.out.println(
                "GTMB_TURBINE cells=" + projection.cells()
                    .size() + " slots=" + offsets.size());
            for (int i = 0; i < projection.cells()
                .size(); i++) {
                var c = projection.cells()
                    .get(i);
                if (c.anchor() || !capture.acceptsHatchChoice(i, c.dx(), c.dy(), c.dz(), model)) continue;
                var offers = capture.selectedOffers(i);
                System.out.println(
                    "GTMB_TURBINE pos=" + i
                        + " count="
                        + offers.candidates()
                            .size()
                        + " types="
                        + new java.util.HashSet<>(offers.roles()));
                var report = new JsonObject();
                var purposes = new java.util.HashSet<String>();
                var seen = new java.util.LinkedHashMap<String, ItemStack>();
                for (var sample : HologramHatchPreferences.registered()) {
                    var type = ItemMachines.getMetaTileEntity(sample)
                        .getClass()
                        .getName();
                    if (!type.contains("miaokatze") && !type.contains("ME")
                        && sample.getItemDamage() != model.getItemDamage()) continue;
                    boolean accepted = capture.acceptsHatchChoice(i, c.dx(), c.dy(), c.dz(), sample);
                    int index = offers.candidateIndex(sample);
                    int faces = capture.hatchPlacementFacings(c.dx(), c.dy(), c.dz(), sample).length;
                    System.out.println(
                        "GTMB_TURBINE " + type
                            + " "
                            + sample.getItemDamage()
                            + " accepts="
                            + accepted
                            + " index="
                            + index
                            + " faces="
                            + faces);
                    require(accepted == (index >= 0), "Native/manual mismatch " + type);
                    if (accepted) {
                        require(faces > 0, "No legal face " + type);
                        purposes.add(
                            HologramHatchPresetCatalog.purpose(
                                sample,
                                offers.roles()
                                    .get(index)));
                        seen.putIfAbsent(
                            ItemMachines.getMetaTileEntity(sample)
                                .getClass()
                                .getSimpleName(),
                            sample);
                    }
                    report.addProperty(type + "." + sample.getItemDamage(), accepted + "/" + index + "/" + faces);
                }
                System.out.println("GTMB_TURBINE categories=" + purposes);
                var names = java.util.Arrays.asList(
                    "WirelessLinkDynamoHatch",
                    "MTESingularitySteamCompartment",
                    "MTEHatchInputME",
                    "MTEHatchInputBusME",
                    "MTEHatchCraftingInputME",
                    "MTEHatchOutputME",
                    "MTEHatchHighPressureSteamInput");
                require(
                    seen.keySet()
                        .containsAll(names),
                    "Missing turbine models " + seen.keySet());
                var settings = HologramLocalControllerCapture.toolSettings(null);
                var applied = new java.util.LinkedHashMap<Offset, ItemStack>();
                for (int j = i; j < projection.cells()
                    .size() && applied.size() < names.size(); j++) {
                    var at = projection.cells()
                        .get(j);
                    if (at.anchor()) continue;
                    var sample = seen.get(names.get(applied.size()));
                    if (!capture.acceptsHatchChoice(j, at.dx(), at.dy(), at.dz(), sample)) continue;
                    var slot = new HologramState.Cell(new HologramState.Cell(j, at.tag()), capture.selectedOffers(j));
                    require(
                        slot.candidateIndex(sample) >= 0
                            && HologramLocalControllerEdits.canPinNativeTarget(slot, sample),
                        "Cannot pin " + sample);
                    var legal = capture.hatchPlacementFacings(at.dx(), at.dy(), at.dz(), sample);
                    var row = HologramLocalControllerEdits.hatchPlacementRow(slot, sample, -1, legal);
                    HologramLocalControllerEdits.mergeNativeChoices(
                        settings,
                        java.util.Collections.singletonList(new HologramState.Cell(j, row)),
                        false);
                    applied.put(new Offset(at.dx(), at.dy(), at.dz()), sample);
                }
                require(applied.size() == names.size(), "Missing compatible sites");
                try (var replay = HologramCarriedController
                    .openLocal(controller, null, settings, ExtendedFacing.DEFAULT)) {
                    HologramControllerTarget.Projection result = null;
                    for (int k = 0; k < 1000 && result == null; k++) result = replay.stepTarget(512, 10_000_000L);
                    require(result != null, "Turbine replay stalled");
                    // Replayed hatch placements can change display order. The edit key is the controller offset.
                    var pending = new java.util.HashMap<>(applied);
                    for (var target : result.cells()) {
                        var offset = new Offset(target.dx(), target.dy(), target.dz());
                        var wanted = pending.remove(offset);
                        if (wanted == null) continue;
                        require(
                            HologramLocalControllerEdits.matchesCandidate(target.targetStack(), wanted),
                            "Lost turbine choice " + wanted + " at " + offset + ", got " + target.targetStack());
                    }
                    require(pending.isEmpty(), "Missing turbine cells " + pending);
                }
                report.addProperty("replayed", applied.size());
                System.out.println("GTMB_TURBINE replayed=" + applied.size());
                require(purposes.size() >= 8, "Missing purpose filters " + purposes);
                receipt.add("turbine", report);
                return;
            }
            throw new AssertionError("No turbine input slot");
        }
    }
}
