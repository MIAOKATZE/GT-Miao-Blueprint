// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;

/**
 * Read-only input for the shared preview widget. Implementations own their sessions.
 */
interface HologramCutStoragePreviewView {

    HologramCutRawPreviewSession renderer();

    default HologramCutModel model() {
        return null;
    }

    NBTTagCompound raw();

    String notice();
}
