// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramCoilTiers;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Client half of the native EBF admission test, using the server's decoded compact PREPARE. */
public final class HologramEbfCoilClientWireCheck {

    private HologramEbfCoilClientWireCheck() {}

    public static void verify(NBTTagCompound decoded, HologramStockNativeWire.Reply reply, int desiredSetting)
        throws ReflectiveOperationException {
        var snapshot = (NBTTagCompound) decoded.copy();
        var settings = reply.observation()
            .siteSettings();
        int sourceSetting = settings.getInteger(HologramStockNativeWire.FORMED_COIL_SETTING);
        int[] offsets = settings.getIntArray(HologramStockNativeWire.COIL_REPLACEMENT_OFFSETS);

        // The workbench rebases the transport envelope to its open controller preview before preparing the cells.
        snapshot.setString("session", "native-ebf-coil-client-regression");
        snapshot.setBoolean("controllerTargetOnly", false);
        snapshot.setBoolean("localStandardController", true);
        snapshot.setInteger("nativeAction", HologramStockNativeWire.Operation.REPLACE.uiIndex());
        snapshot.removeTag(HologramNetwork.NATIVE_SITE_REPLY);
        var preparation = new HologramState.Preparation(snapshot);
        SimpleAssert
            .that(preparation.step(256, Long.MAX_VALUE), "the first client preparation builds the compact diff");
        var target = preparation.result();
        SimpleAssert.that(
            HologramReplacementPreview.matchesController(snapshot, reply.observation()),
            "Prepared differences belong to the open controller");
        var fullTag = new NBTTagCompound();
        fullTag.setString("session", target.session);
        fullTag.setString("generation", "full-machine");
        fullTag.setBoolean("localStandardController", true);
        fullTag.setInteger("nativeAction", HologramStockNativeWire.Operation.REPLACE.uiIndex());
        var fullRows = new net.minecraft.nbt.NBTTagList();
        var anchor = new NBTTagCompound();
        anchor.setBoolean("anchor", true);
        anchor.setInteger("x", snapshot.getInteger("x"));
        anchor.setInteger("y", snapshot.getInteger("y"));
        anchor.setInteger("z", snapshot.getInteger("z"));
        fullRows.appendTag(anchor);
        for (var changed : target.cells) {
            boolean inProof = false;
            for (int i = 0; i + 2 < offsets.length; i += 3)
                if (offsets[i] == changed.dx && offsets[i + 1] == changed.dy && offsets[i + 2] == changed.dz)
                    inProof = true;
            SimpleAssert.that(
                inProof && HologramCoilTiers.matches(changed.actualStack, sourceSetting)
                    && HologramCoilTiers.matches(changed.targetStack, desiredSetting),
                "Each coil matches the site proof");
            fullRows.appendTag(changed.tag());
        }
        fullTag.setTag("cells", fullRows);
        var full = new HologramState(fullTag);
        var merged = new HologramReplacementPreview(full, target).step(Long.MAX_VALUE);
        SimpleAssert.that(
            merged != null && merged.cells.size() == 17
                && merged.cells.get(0).anchor
                && merged.data.getInteger("nativeReplacementCount") == 16,
            "Replacement keeps the rest of the model");
        var local = new HologramLocalMaterialReview(merged, new NBTTagCompound());
        try {
            SimpleAssert.that(local.ready() && local.hatchDelta.exchanges == 16, "The native material page is ready");
            var pane = new HologramMaterialReview();
            pane.updateLocal(local.visible());
            SimpleAssert.eq(2, pane.size(), "the material page lists only the two native coil tiers");
            int required = 0, recovered = 0;
            for (int index = 0; index < pane.size(); index++) {
                var row = pane.row(index);
                if (HologramCoilTiers.matches(row.item, desiredSetting)) {
                    SimpleAssert.eq("16", row.required, "the target tier needs sixteen blocks");
                    required++;
                }
                if (HologramCoilTiers.matches(row.item, sourceSetting)) {
                    SimpleAssert
                        .eq("16", HologramMaterialReview.amount(row.data, "recovered"), "sixteen coils recover");
                    recovered++;
                }
            }
            SimpleAssert.that(required == 1 && recovered == 1, "the preview and materials use the same native tiers");
        } finally {
            local.close();
        }
    }
}
