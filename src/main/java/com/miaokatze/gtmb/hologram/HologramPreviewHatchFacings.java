// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

/** Presentation-only facing proof aligned with the exact local candidate stacks. */
public final class HologramPreviewHatchFacings {

    private HologramPreviewHatchFacings() {}

    static int mask(int[] facings) {
        int mask = 0;
        if (facings != null) for (int facing : facings) if (facing >= 0 && facing < 6) mask |= 1 << facing;
        return mask;
    }

    static int[] directions(int mask) {
        mask &= 63;
        int[] facings = new int[Integer.bitCount(mask)];
        int index = 0;
        for (int direction = 0; direction < 6; direction++)
            if ((mask & 1 << direction) != 0) facings[index++] = direction;
        return facings;
    }

    /** Legacy server snapshots only enumerate the selected cell. Bind the mask to that same candidate order. */
    static void writeMasks(HologramSession session, HologramCapture.Cell cell, java.util.List<ItemStack> options,
        NBTTagCompound row) {
        if (session.virtual || session.machine == null || cell.anchor || options.isEmpty()) return;
        byte[] masks = new byte[options.size()];
        boolean any = false;
        for (int i = 0; i < options.size(); i++) {
            masks[i] = (byte) mask(HologramCellPolicy.legalFacings(session, cell, options.get(i)));
            any |= masks[i] != 0;
        }
        if (any) row.setByteArray("candidateFacingMasks", masks);
    }

    public static int[] forCandidate(NBTTagCompound row, ItemStack target) {
        byte[] masks = row.getByteArray("candidateFacingMasks");
        NBTTagList candidates = row.getTagList("candidates", 10);
        if (target == null || masks.length != candidates.tagCount()) return new int[0];
        for (int index = 0; index < masks.length; index++) {
            if (masks[index] != 0
                && HologramValues.same(target, ItemStack.loadItemStackFromNBT(candidates.getCompoundTagAt(index))))
                return directions(masks[index]);
        }
        return new int[0];
    }
}
