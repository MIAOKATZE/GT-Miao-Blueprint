// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.ForgeDirection;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice;

/** The player's last accepted settings per controller type and connection. */
final class HologramControllerPreferences {

    private static final String[] OPTIONS = { "main", "mainExplicit", "channels", "presetActive", "hatchTier",
        "hatchDowngrade", "hatchProfile" };
    private static final int TYPES = 64;
    private static final Map<Integer, Entry> remembered = new LinkedHashMap<>(16, 0.75f, true);

    @Desugar
    private record Entry(ExtendedFacing facing, NBTTagCompound options) {}

    // The scope belongs to the screen at creation. A retired or delayed ISO callback must never
    // acquire access to the connection-wide cache, even after a different screen becomes active.
    enum Scope {

        WORKBENCH,
        ISO_SITE;

        NBTTagCompound recall(HologramClientStockNative.DeclarationSite site, NBTTagCompound defaults) {
            return this == ISO_SITE || site == null ? defaults : HologramControllerPreferences.recall(site, defaults);
        }

        void remember(HologramClientStockNative.DeclarationSite site, NBTTagCompound settings) {
            if (this == WORKBENCH && site != null) HologramControllerPreferences.remember(site, settings, null);
        }
    }

    private HologramControllerPreferences() {}

    static void clear() {
        remembered.clear();
    }

    static void remember(HologramClientStockNative.DeclarationSite site, NBTTagCompound settings,
        NBTTagCompound installed) {
        var options = new NBTTagCompound();
        copyOptions(settings, options);
        var installedChoices = new HashSet<HatchChoice>();
        if (installed != null) {
            var rows = installed.getTagList("nativeHatchChoices", 10);
            for (int i = 0; i < rows.tagCount(); i++) installedChoices.add(choice(rows.getCompoundTagAt(i)));
        }
        var chosen = new NBTTagList();
        var rows = settings.getTagList("nativeHatchChoices", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            var hatch = choice(rows.getCompoundTagAt(i));
            if (!installedChoices.contains(hatch)) chosen.appendTag(tag(hatch));
        }
        options.setTag("nativeHatchChoices", chosen);
        remembered.put(site.controllerId(), new Entry(ExtendedFacing.byIndex(site.facing()), options));
        if (remembered.size() > TYPES) {
            var first = remembered.keySet()
                .iterator();
            first.next();
            first.remove();
        }
    }

    static NBTTagCompound recall(HologramClientStockNative.DeclarationSite site, NBTTagCompound defaults) {
        var entry = remembered.get(site.controllerId());
        if (entry == null) return defaults;
        var configured = (NBTTagCompound) defaults.copy();
        copyOptions(entry.options(), configured);
        var facing = ExtendedFacing.byIndex(site.facing());
        var hatches = new NBTTagList();
        var rows = entry.options()
            .getTagList("nativeHatchChoices", 10);
        for (int i = 0; i < rows.tagCount(); i++)
            hatches.appendTag(tag(reorient(choice(rows.getCompoundTagAt(i)), entry.facing(), facing)));
        configured.setTag("nativeHatchChoices", hatches);
        return configured.equals(defaults) ? defaults : configured;
    }

    private static void copyOptions(NBTTagCompound from, NBTTagCompound to) {
        for (String name : OPTIONS) {
            if (from.hasKey(name)) to.setTag(
                name,
                from.getTag(name)
                    .copy());
            else to.removeTag(name);
        }
    }

    private static HatchChoice choice(NBTTagCompound row) {
        return new HatchChoice(
            row.getInteger("x"),
            row.getInteger("y"),
            row.getInteger("z"),
            row.getInteger("id"),
            row.hasKey("facing", 3) ? row.getInteger("facing") : -1);
    }

    private static NBTTagCompound tag(HatchChoice hatch) {
        var row = new NBTTagCompound();
        row.setInteger("x", hatch.dx());
        row.setInteger("y", hatch.dy());
        row.setInteger("z", hatch.dz());
        row.setInteger("id", hatch.id());
        row.setInteger("facing", hatch.facing());
        return row;
    }

    static HatchChoice reorient(HatchChoice hatch, ExtendedFacing from, ExtendedFacing to) {
        if (from == to) return hatch;
        var xyz = offset(hatch.dx(), hatch.dy(), hatch.dz(), from, to);
        int side = hatch.facing();
        if (side >= 0) {
            var direction = ForgeDirection.getOrientation(side);
            int[] forward = offset(direction.offsetX, direction.offsetY, direction.offsetZ, from, to);
            for (ForgeDirection facing : ForgeDirection.VALID_DIRECTIONS)
                if (forward[0] == facing.offsetX && forward[1] == facing.offsetY && forward[2] == facing.offsetZ) {
                    side = facing.ordinal();
                    break;
                }
        }
        return new HatchChoice(xyz[0], xyz[1], xyz[2], hatch.id(), side);
    }

    private static int[] offset(int x, int y, int z, ExtendedFacing from, ExtendedFacing to) {
        int[] xyz = { x, y, z };
        int[] abc = new int[3];
        from.getOffsetABC(xyz, abc);
        to.getWorldOffset(abc, xyz);
        return xyz;
    }
}
