// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.lang.ref.WeakReference;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.api.ResourceContainers;
import com.miaokatze.gtmb.hologram.HologramControllerFormation;
import com.miaokatze.gtmb.hologram.HologramStaticMaterials;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

/** One formed declaration, not a site observation, edit, quote, service request or permission to build. */
final class HologramFormedPresentation {

    private final WeakReference<Object> controller, machine, connection, player;
    private final int id, facing;
    private final long tileRevision;
    private final long materials = HologramStaticMaterials.nativeGeneration();
    private final long containers = ResourceContainers.generation();
    private final long resources = HologramPreviewAssets.resourceGeneration();
    private final long renderers = HologramNativeRenderRegistry.generation();
    private final NBTTagCompound input, formation;
    private final NBTTagList capabilities;
    private final HologramState.LocalGeometry geometry;

    HologramFormedPresentation(HologramClientStockNative.DeclarationSite site, Object connection, Object player,
        NBTTagCompound formation, NBTTagCompound opening, HologramState display) {
        controller = new WeakReference<>(site.controller());
        machine = new WeakReference<>(site.machine());
        this.connection = new WeakReference<>(connection);
        this.player = new WeakReference<>(player);
        id = site.controllerId();
        facing = site.facing();
        tileRevision = HologramControllerFormation.revision(site.controller());
        this.formation = (NBTTagCompound) formation.copy();
        input = inputs(opening);
        capabilities = (NBTTagList) display.data.getTagList("capabilities", 10)
            .copy();
        geometry = new HologramState.LocalGeometry(display);
    }

    boolean owns(HologramState view) {
        return geometry.owns(view) && renderers == HologramNativeRenderRegistry.generation()
            && resources == HologramPreviewAssets.resourceGeneration();
    }

    static boolean eligible(NBTTagCompound formation) {
        return formation != null && formation.getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS)
            && formation.getLong(HologramStockNativeWire.FORMATION_REVISION) > 0
            && formation.getInteger("main") > 0
            && !formation.getBoolean(HologramStockNativeWire.FORMED_READ_ONLY)
            && !formation.hasKey(HologramStockNativeWire.FORMED_PIECES);
    }

    static NBTTagCompound inputs(NBTTagCompound opening) {
        NBTTagCompound input = (NBTTagCompound) opening.copy();
        input.removeTag("session");
        input.removeTag("generation");
        input.removeTag("status");
        return input;
    }

    HologramState reopen(HologramClientStockNative.DeclarationSite site, Object connection, Object player,
        NBTTagCompound observed, NBTTagCompound fresh) {
        if (!eligible(observed) || controller.get() != site.controller()
            || machine.get() != site.machine()
            || this.connection.get() != connection
            || this.player.get() != player
            || id != site.controllerId()
            || facing != site.facing()
            || tileRevision != HologramControllerFormation.revision(site.controller())
            || materials != HologramStaticMaterials.nativeGeneration()
            || containers != ResourceContainers.generation()
            || resources != HologramPreviewAssets.resourceGeneration()
            || renderers != HologramNativeRenderRegistry.generation()
            || HologramScreen.formedRevisionChanged(formation, observed)
            || !HologramScreen.sameFormedGeometry(formation, observed)
            || !input.equals(inputs(fresh))) return null;
        fresh.removeTag("capturePending");
        fresh.setBoolean("projectionDataComplete", true);
        fresh.setBoolean("nativeTargetReady", true);
        fresh.setBoolean("nativeExecutionSupported", false);
        fresh.setString("presetReason", "");
        fresh.setTag("capabilities", capabilities.copy());
        return geometry.rebase(fresh);
    }
}
