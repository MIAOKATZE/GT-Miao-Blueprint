// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.Arrays;

/** Immutable selection and disjoint groups. Slot zero is the current placement; slots 1..7 are the queue. */
final class HologramPlacementGroups {

    static final HologramPlacementGroups SINGLE = new HologramPlacementGroups(1, new int[HologramPlacementQueue.MAX]);
    final int picked;
    private final int[] sets;

    private HologramPlacementGroups(int picked, int[] sets) {
        this.picked = picked;
        this.sets = sets;
    }

    boolean picked(int slot) {
        return (picked & (1 << slot)) != 0;
    }

    int members(int slot) {
        return sets[slot];
    }

    HologramPlacementGroups select(int slot) {
        return selection(sets[slot] == 0 ? 1 << slot : sets[slot]);
    }

    HologramPlacementGroups selection(int mask) {
        return mask == picked ? this : new HologramPlacementGroups(mask, sets);
    }

    HologramPlacementGroups toggle(int slot) {
        return selection(picked ^ (1 << slot));
    }

    HologramPlacementGroups group(boolean dissolve) {
        if (picked == 0 || !dissolve && Integer.bitCount(picked) < 2) return this;
        int[] next = sets.clone();
        for (int i = 0; i < next.length; i++) {
            if (!dissolve && picked(i)) next[i] = picked;
            else if ((sets[i] & picked) != 0) {
                int remaining = dissolve ? 0 : sets[i] & ~picked;
                next[i] = Integer.bitCount(remaining) < 2 ? 0 : remaining;
            }
        }
        if (Arrays.equals(next, sets)) return this;
        return new HologramPlacementGroups(dissolve ? Integer.lowestOneBit(picked) : picked, next);
    }

    private static int swapBits(int mask, int slot) {
        int b = 1 << slot;
        return ((mask & 1) != 0) == ((mask & b) != 0) ? mask : mask ^ (1 | b);
    }

    HologramPlacementGroups swapActive(int slot) {
        if (slot == 0) return this;
        int[] next = new int[sets.length];
        for (int i = 0; i < sets.length; i++) {
            next[i] = swapBits(sets[i == 0 ? slot : i == slot ? 0 : i], slot);
        }
        return new HologramPlacementGroups(swapBits(picked, slot), next);
    }

    /** New copy takes slot zero; the former active object moves to an empty tail slot. */
    HologramPlacementGroups paste(int tailSlot) {
        return swapActive(tailSlot).selection(1);
    }

    /** Advancing/removing current never transfers its membership to another building. */
    HologramPlacementGroups advance() {
        int[] next = new int[sets.length];
        for (int i = 0; i + 1 < sets.length; i++) {
            int shifted = sets[i + 1] >>> 1;
            next[i] = Integer.bitCount(shifted) < 2 ? 0 : shifted;
        }
        return new HologramPlacementGroups(next[0] == 0 ? 1 : next[0], next);
    }
}
