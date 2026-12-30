// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.LinkedHashMap;

import net.minecraft.nbt.NBTTagCompound;

/** Staged options live only as long as the native declaration that offered them. */
final class HologramChannelDraft {

    private final LinkedHashMap<String, Change> edits = new LinkedHashMap<>();

    @com.github.bsideup.jabel.Desugar
    private record Change(NBTTagCompound cap, int option) {}

    void clear() {
        edits.clear();
    }

    boolean dirty() {
        return !edits.isEmpty();
    }

    int selected(NBTTagCompound cap) {
        if (cap == null) return -1;
        var change = edits.get(cap.getString("id"));
        return change == null ? HologramChannelChoices.selected(cap) : change.option;
    }

    void choose(NBTTagCompound cap, int option) {
        if (option < 0 || option >= cap.getTagList("options", 10)
            .tagCount()) return;
        String id = cap.getString("id");
        if (HologramChannelChoices.selected(cap) == option) edits.remove(id);
        else edits.put(id, new Change(cap, option));
    }

    boolean write(NBTTagCompound settings, HologramIsoSite site) {
        for (var change : edits.values()) {
            var cap = change.cap;
            var value = cap.getTagList("options", 10)
                .getCompoundTagAt(change.option);
            if (!value.getBoolean("present") && site != null && site.screen.ui.config.replacementEditing()) {
                String key = cap.getString("id");
                if (!site.displayed().data.getCompoundTag("siteChannels")
                    .hasKey(key, 3)) return false;
                site.screen.inheritReplacementChannel(settings, key);
            } else if (!HologramIsoDeclaration.setChannel(settings, cap, change.option)) return false;
        }
        return true;
    }

    boolean replayed(NBTTagCompound data) {
        for (var change : edits.values())
            if (!HologramIsoDeclaration.channelReplayed(data, change.cap, change.option)) return false;
        return true;
    }
}
