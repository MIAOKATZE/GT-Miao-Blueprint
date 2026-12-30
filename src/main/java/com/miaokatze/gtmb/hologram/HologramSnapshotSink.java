// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;

/** Outbound presentation port. Payloads are snapshots, never server operation authority. */
interface HologramSnapshotSink {

    void send(EntityPlayerMP recipient, NBTTagCompound snapshot);
}
