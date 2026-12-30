// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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
