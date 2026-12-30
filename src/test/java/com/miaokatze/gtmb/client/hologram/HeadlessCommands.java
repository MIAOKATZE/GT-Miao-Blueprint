// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;

final class HeadlessCommands implements HologramUiModules.Commands {

    private NBTTagCompound sent;

    @Override
    public void send(String session, long sequence, String op, NBTTagCompound request) {
        sent = (NBTTagCompound) request.copy();
    }

    static NBTTagCompound last(HologramUiModules ui) {
        return ((HeadlessCommands) ui.commands).sent;
    }

    static void reset(HologramUiModules ui) {
        ((HeadlessCommands) ui.commands).sent = null;
    }
}
