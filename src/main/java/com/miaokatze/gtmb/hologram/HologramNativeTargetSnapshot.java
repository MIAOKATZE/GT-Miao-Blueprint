// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import net.minecraft.nbt.NBTTagCompound;

/** The existing compact state transport, populated while authoritative target rows are collected. */
final class HologramNativeTargetSnapshot {

    private final long revision;
    private final HologramSnapshotPalette.CompactBuilder compact;
    private final Map<Descriptor, Integer> palette = new HashMap<>();

    HologramNativeTargetSnapshot(long revision, int x, int y, int z) {
        this.revision = revision;
        var anchor = new NBTTagCompound();
        anchor.setInteger("x", x);
        anchor.setInteger("y", y);
        anchor.setInteger("z", z);
        compact = new HologramSnapshotPalette.CompactBuilder(anchor, 256, true);
    }

    void append(HologramControllerTarget.Cell cell) {
        int descriptor = palette.computeIfAbsent(new Descriptor(cell), key -> {
            var tag = key.cell.tag();
            for (String coordinate : new String[] { "x", "y", "z", "dx", "dy", "dz" }) tag.removeTag(coordinate);
            return compact.addDescriptor(tag);
        });
        compact.add(cell.dx(), cell.dy(), cell.dz(), descriptor);
    }

    NBTTagCompound finish(NBTTagCompound metadata, HologramNativeMaterialDelta.Summary summary) {
        NBTTagCompound result = compact.finish();
        for (String axis : new String[] { "x", "y", "z" }) {
            if (metadata.hasKey(axis)
                && (!metadata.hasKey(axis, 3) || metadata.getInteger(axis) != result.getInteger(axis)))
                throw new IllegalArgumentException("Target snapshot metadata disagrees with the captured anchor");
        }
        for (Object name : metadata.func_150296_c()) {
            String key = (String) name;
            if (HologramSnapshotPalette.metadataKey(key) || "cells".equals(key))
                throw new IllegalArgumentException("Target snapshot metadata overlaps compact geometry");
            result.setTag(key, metadata.getTag(key));
        }
        result.setBoolean("nativeTargetSnapshot", true);
        result.setLong("nativeTargetRevision", revision);
        if (summary != null) result.setTag(HologramNativeMaterialDelta.SNAPSHOT_KEY, summary.toTag());
        return result;
    }

    private static final class Descriptor {

        private final HologramControllerTarget.Cell cell;
        private final int hash;

        Descriptor(HologramControllerTarget.Cell cell) {
            this.cell = cell;
            hash = Objects.hash(
                cell.id(),
                cell.wantId(),
                cell.meta(),
                cell.wantMeta(),
                stackHash(cell.actualStack()),
                stackHash(cell.targetStack()),
                cell.actualDisplay(),
                cell.targetDisplay(),
                cell.anchor(),
                cell.iconOnly(),
                cell.missingBlock(),
                cell.status(),
                cell.role(),
                cell.family(),
                cell.renderKind(),
                cell.prompt(),
                cell.actualFacing(),
                cell.targetFacing(),
                Arrays.hashCode(cell.hintIcons()),
                Arrays.hashCode(cell.hintTint()),
                cell.hintIndex(),
                cell.localObservationMissing(),
                cell.kind());
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Descriptor descriptor) || hash != descriptor.hash) return false;
            var a = cell;
            var b = descriptor.cell;
            return a.meta() == b.meta() && a.wantMeta() == b.wantMeta()
                && a.anchor() == b.anchor()
                && a.iconOnly() == b.iconOnly()
                && a.missingBlock() == b.missingBlock()
                && a.actualFacing() == b.actualFacing()
                && a.targetFacing() == b.targetFacing()
                && a.hintIndex() == b.hintIndex()
                && a.localObservationMissing() == b.localObservationMissing()
                && a.kind() == b.kind()
                && Objects.equals(a.id(), b.id())
                && Objects.equals(a.wantId(), b.wantId())
                && net.minecraft.item.ItemStack.areItemStacksEqual(a.actualStack(), b.actualStack())
                && net.minecraft.item.ItemStack.areItemStacksEqual(a.targetStack(), b.targetStack())
                && Objects.equals(a.actualDisplay(), b.actualDisplay())
                && Objects.equals(a.targetDisplay(), b.targetDisplay())
                && Objects.equals(a.status(), b.status())
                && Objects.equals(a.role(), b.role())
                && Objects.equals(a.family(), b.family())
                && Objects.equals(a.renderKind(), b.renderKind())
                && Objects.equals(a.prompt(), b.prompt())
                && Arrays.equals(a.hintIcons(), b.hintIcons())
                && Arrays.equals(a.hintTint(), b.hintTint());
        }

        private static int stackHash(net.minecraft.item.ItemStack stack) {
            if (stack == null) return 0;
            int hash = Objects.hashCode(stack.getItem());
            hash = 31 * hash + stack.getItemDamage();
            hash = 31 * hash + stack.stackSize;
            return 31 * hash + Objects.hashCode(stack.getTagCompound());
        }
    }
}
