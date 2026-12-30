// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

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
