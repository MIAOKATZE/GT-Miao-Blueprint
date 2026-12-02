// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta;

/** Apply the server's exact changed positions to the full editable controller model. */
final class HologramReplacementPreview {

    private final HologramState changes;
    private HologramState full;
    private final java.util.Set<Integer> changedIndices = new java.util.HashSet<>();
    private int cursor;

    static boolean matchesController(NBTTagCompound snapshot,
        com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation observation) {
        return snapshot.hasKey("x", 3) && snapshot.getInteger("x") == observation.x()
            && snapshot.hasKey("y", 3)
            && snapshot.getInteger("y") == observation.y()
            && snapshot.hasKey("z", 3)
            && snapshot.getInteger("z") == observation.z();
    }

    HologramReplacementPreview(HologramState source, HologramState changes) {
        if (source == null || !source.session.equals(changes.session)
            || !changes.data.hasKey(HologramNativeMaterialDelta.SNAPSHOT_KEY, 10))
            throw new IllegalArgumentException("Replacement preview does not belong to the open controller");
        var summary = changes.data.getCompoundTag(HologramNativeMaterialDelta.SNAPSHOT_KEY);
        if (summary.getInteger("removals") != 0 || summary.getInteger("conflicts") != 0
            || summary.getInteger("unaccounted") != 0
            || changes.cells.size() != (long) summary.getInteger("exchanges") + summary.getInteger("turns"))
            throw new IllegalArgumentException("Replacement positions differ from the material review");
        this.full = source;
        this.changes = changes;
    }

    HologramState step(long deadline) {
        if (cursor < changes.cells.size()) {
            NBTTagList rows = new NBTTagList();
            do {
                var changed = changes.cells.get(cursor++);
                var original = full.regions.at(changed.x, changed.y, changed.z);
                if (original == null || !changedIndices.add(original.index)
                    || original.anchor
                    || changed.anchor
                    || original.dx != changed.dx
                    || original.dy != changed.dy
                    || original.dz != changed.dz
                    || changed.actualStack == null
                    || changed.targetStack == null)
                    throw new IllegalArgumentException("Replacement outside the declared machine");
                var row = original.tag();
                var actual = changed.tag();
                for (String key : REPLACED_FIELDS) {
                    if (actual.hasKey(key)) row.setTag(key, actual.getTag(key));
                    else row.removeTag(key);
                }
                row.setInteger("index", original.index);
                rows.appendTag(row);
            } while (cursor < changes.cells.size() && rows.tagCount() < 128 && System.nanoTime() < deadline);
            var patch = new NBTTagCompound();
            patch.setBoolean("partial", true);
            patch.setString("session", full.session);
            patch.setString("generation", full.data.getString("generation"));
            patch.setInteger("cellCount", full.cells.size());
            patch.setLong("baseRevision", full.data.getLong("planRevision"));
            patch.setLong("planRevision", full.data.getLong("planRevision") + 1);
            patch.setTag("cells", rows);
            full = HologramState.apply(full, patch);
            if (cursor < changes.cells.size()) return null;
        }
        var metadata = new NBTTagCompound();
        metadata.setBoolean("controllerTargetOnly", false);
        metadata.setBoolean("nativeExecutionSupported", true);
        metadata.setInteger("nativeReplacementCount", changes.cells.size());
        metadata.setTag(
            HologramNativeMaterialDelta.SNAPSHOT_KEY,
            changes.data.getCompoundTag(HologramNativeMaterialDelta.SNAPSHOT_KEY));
        return full.withMetadata(metadata);
    }

    private static final String[] REPLACED_FIELDS = { "id", "meta", "wantId", "wantMeta", "actualStack", "targetStack",
        "actualFacing", "targetFacing", "actualDisplay", "targetDisplay", "localObservationMissing", "reason", "status",
        "renderKind", "iconOnly", "missingBlock" };
}
