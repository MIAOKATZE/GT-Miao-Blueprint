// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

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
        snapshot.setInteger(
            HologramStockNativeWire.COIL_REPLACEMENT_COUNT,
            settings.getInteger(HologramStockNativeWire.COIL_REPLACEMENT_COUNT));
        snapshot.removeTag(HologramNetwork.NATIVE_SITE_REPLY);
        var preparation = new HologramState.Preparation(snapshot);
        SimpleAssert
            .that(preparation.step(256, Long.MAX_VALUE), "the first client preparation builds the compact diff");
        var target = preparation.result();
        var exactTarget = HologramScreen.class
            .getDeclaredMethod("exactCoilTarget", HologramState.class, int[].class, int.class, int.class);
        exactTarget.setAccessible(true);
        SimpleAssert.that(
            Boolean.TRUE.equals(exactTarget.invoke(null, target, offsets, sourceSetting, desiredSetting)),
            "the same sixteen server coordinates and native coil tiers pass the screen's READY check");

        var local = new HologramLocalMaterialReview(target, new NBTTagCompound());
        try {
            SimpleAssert
                .that(local.ready() && local.hatchDelta.coilReplacement, "the native coil material page is ready");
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
