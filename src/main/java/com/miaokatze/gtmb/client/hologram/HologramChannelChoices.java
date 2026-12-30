// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

/** A channel's selection (including inheritance) and the material at its effective signal can differ. */
final class HologramChannelChoices {

    private HologramChannelChoices() {}

    static boolean inherited(NBTTagCompound cap) {
        NBTTagList options = cap.getTagList("options", 10);
        return !cap.getBoolean("explicit") && options.tagCount() > 0
            && !options.getCompoundTagAt(0)
                .getBoolean("present");
    }

    static int selected(NBTTagCompound cap) {
        return inherited(cap) ? 0 : effective(cap);
    }

    static int effective(NBTTagCompound cap) {
        return find(cap, cap.getInteger("current"));
    }

    static int find(NBTTagCompound cap, int value) {
        var options = cap.getTagList("options", 10);
        for (int i = 0; i < options.tagCount(); i++) {
            var entry = options.getCompoundTagAt(i);
            if (entry.getBoolean("present") && entry.getInteger("value") == value) return i;
        }
        return -1;
    }

    static int value(NBTTagCompound cap, int option) {
        var chosen = cap.getTagList("options", 10)
            .getCompoundTagAt(Math.max(0, option));
        return option >= 0 && chosen.getBoolean("present") ? chosen.getInteger("value") : cap.getInteger("current");
    }

    static int adjacentValue(NBTTagCompound cap, int index, int direction) {
        int from = value(cap, index), best = -1;
        long nearest = Long.MAX_VALUE;
        var options = cap.getTagList("options", 10);
        for (int i = 0; i < options.tagCount(); i++) {
            var row = options.getCompoundTagAt(i);
            if (!row.getBoolean("present")) continue;
            long delta = ((long) row.getInteger("value") - from) * direction;
            if (delta > 0 && delta < nearest) {
                nearest = delta;
                best = i;
            }
        }
        if (best < 0 && direction < 0
            && index > 0
            && !options.getCompoundTagAt(0)
                .getBoolean("present"))
            return 0;
        return best;
    }

    static int step(NBTTagCompound cap, int delta) {
        if (cap == null || delta != 1 && delta != -1) return -1;
        // A structure-defined default need not match the main signal stored in current.
        if (inherited(cap) && !"material".equals(cap.getString("kind"))) return -1;
        int current = effective(cap);
        // Unknown raw values and unresolved site signals have no reliable neighbour.
        if (current < 0) return -1;
        int index = current + delta;
        NBTTagList options = cap.getTagList("options", 10);
        return index >= 0 && index < options.tagCount()
            && options.getCompoundTagAt(index)
                .getBoolean("present") ? index : -1;
    }

    /** Edit only this key in the full configuration copied from the current plan. */
    static void specify(NBTTagCompound config, String id, int value) {
        if ("main".equals(id)) {
            config.setInteger("main", value);
            config.setBoolean("mainExplicit", true);
        } else config.getCompoundTag("channels")
            .setInteger(id, value);
    }
}
