// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Topology publication must preserve distant geometry and invalidate both ends, including diagonal neighbors. */
public final class HologramGeometryDeltaRegression {

    private HologramGeometryDeltaRegression() {}

    public static void run() {
        NBTTagCompound source = new NBTTagCompound();
        source.setString("session", "geometry");
        source.setString("generation", "geometry");
        source.setLong("planRevision", 7);
        source.setBoolean("virtual", true);
        NBTTagList rows = new NBTTagList();
        rows.appendTag(cell(15, 15, 15, "moved"));
        rows.appendTag(cell(128, 2, 2, "retained"));
        rows.appendTag(cell(-129, 2, 2, "tail"));
        source.setTag("cells", rows);
        HologramState base = new HologramState(source);
        Object distant = base.regions.regions.get(new HologramRegionCache.Key(8, 0, 0));
        NBTTagCompound move = patch(base, 3);
        NBTTagCompound moved = cell(48, 16, 16, "moved");
        moved.setInteger("index", 0);
        rows = new NBTTagList();
        rows.appendTag(moved);
        move.setTag("cells", rows);
        move.setInteger("selected", 0);
        move.setIntArray("selectedIndices", new int[] { 0 });
        HologramState next = HologramState.apply(base, move);
        SimpleAssert.eq(1, next.parsedCells, "move parses exactly its changed row");
        SimpleAssert.that(next.cells.get(1) == base.cells.get(1), "unaffected cells retain identity");
        SimpleAssert.that(
            next.regions.regions.get(new HologramRegionCache.Key(8, 0, 0)) == distant,
            "move keeps unrelated region geometry");
        SimpleAssert.eq(null, next.regions.at(15, 15, 15), "old coordinate is removed");
        SimpleAssert.eq(0, next.regions.at(48, 16, 16).index, "new coordinate retains selected index");
        Set<HologramRegionCache.Key> dirty = HologramRegionCache.affected(next);
        SimpleAssert.that(
            dirty.contains(new HologramRegionCache.Key(0, 0, 0))
                && dirty.contains(new HologramRegionCache.Key(1, 1, 1)),
            "start corner includes diagonal halo");
        SimpleAssert.that(
            dirty.contains(new HologramRegionCache.Key(2, 0, 0))
                && dirty.contains(new HologramRegionCache.Key(3, 1, 1)),
            "destination includes its diagonal halo");
        SimpleAssert.that(!dirty.contains(new HologramRegionCache.Key(8, 0, 0)), "distant mesh is not dirty");
        rendererRegionReuse(base, next);
        MiaoVisonLiteRenderer.lastSnapshotDirtyRegions = -1;
        HologramRenderer.snapshotChanged(base, next);
        SimpleAssert.eq(
            dirty.size(),
            MiaoVisonLiteRenderer.lastSnapshotDirtyRegions,
            "renderer accepts topology through its local invalidation path");
        metadataPublication(base, next, dirty);

        NBTTagCompound deletion = patch(next, 2);
        NBTTagCompound tail = next.cells.get(2)
            .tag();
        tail.setInteger("index", 0);
        rows = new NBTTagList();
        rows.appendTag(tail);
        deletion.setTag("cells", rows);
        HologramState removed = HologramState.apply(next, deletion);
        SimpleAssert.eq(2, removed.cells.size(), "deletion truncates the old tail");
        SimpleAssert.eq(1, removed.parsedCells, "only the tail filling the hole is decoded");
        SimpleAssert.eq(0, removed.regions.at(-129, 2, 2).index, "tail index is remapped atomically");
        SimpleAssert.eq(null, removed.regions.at(48, 16, 16), "deleted location disappears");
        SimpleAssert.eq(null, removed.structureMembers.get("moved"), "deleted structure membership is retired");
        SimpleAssert.eq(
            Integer.valueOf(0),
            removed.structureMembers.get("tail")
                .get(0),
            "tail membership uses new index");
        SimpleAssert.that(removed.cells.get(1) == base.cells.get(1), "deletion keeps unrelated cells");

        NBTTagCompound collision = patch(base, 3);
        NBTTagCompound duplicate = cell(128, 2, 2, "bad");
        duplicate.setInteger("index", 0);
        rows = new NBTTagList();
        rows.appendTag(duplicate);
        collision.setTag("cells", rows);
        reject(base, collision, "changed cell cannot cover an untouched coordinate");
        SimpleAssert.eq(1, base.regions.at(128, 2, 2).index, "rejected patch leaves its baseline intact");
        NBTTagCompound missing = patch(base, 4);
        reject(base, missing, "appended geometry must have an explicit row");
        NBTTagCompound stale = patch(base, 2);
        stale.setInteger("baseCellCount", 2);
        reject(base, stale, "count mismatch cannot reinterpret old indices");

        NBTTagCompound truncate = patch(removed, 1);
        rows = new NBTTagList();
        NBTTagCompound keep = removed.cells.get(1)
            .tag();
        keep.setInteger("index", 0);
        rows.appendTag(keep);
        truncate.setTag("cells", rows);
        HologramState single = HologramState.apply(removed, truncate);
        SimpleAssert.eq(128, single.regions.bounds()[0], "shrinking negative extent recomputes bounds");
        HologramState empty = HologramState.apply(single, patch(single, 0));
        SimpleAssert.eq(0, empty.cells.size(), "all geometry may be deleted from an editable draft");
        SimpleAssert.eq(0, empty.regions.regions.size(), "empty regions are removed");
        SimpleAssert.eq(0, empty.minY, "empty draft has a finite layer range");
        SimpleAssert.eq(0, empty.maxY, "empty draft has a finite upper layer");
    }

    @SuppressWarnings("unchecked")
    private static void rendererRegionReuse(HologramState base, HologramState next) {
        try {
            var renderer = HologramRenderer.editor();
            var meshField = MiaoVisonLiteRenderer.class.getDeclaredField("nativeMesh");
            var geometryField = MiaoVisonLiteRenderer.class.getDeclaredField("nativeGeometry");
            var visibleField = MiaoVisonLiteRenderer.class.getDeclaredField("visibleState");
            var sectionsField = HologramNativeMesh.class.getDeclaredField("sections");
            for (var field : new java.lang.reflect.Field[] { meshField, geometryField, visibleField, sectionsField })
                field.setAccessible(true);
            Object oldMesh = meshField.get(renderer), oldGeometry = geometryField.get(renderer),
                oldVisible = visibleField.get(renderer);
            var geometry = new HologramRenderGeometry(base);
            try (var mesh = new HologramNativeMesh(geometry, false)) {
                var sections = (java.util.Map<HologramRegionCache.Key, Object>) sectionsField.get(mesh);
                var distant = new HologramRegionCache.Key(8, 0, 0);
                Object retained = sections.get(distant);
                Object changed = sections.get(new HologramRegionCache.Key(0, 0, 0));
                meshField.set(renderer, mesh);
                geometryField.set(renderer, geometry);
                visibleField.set(renderer, base);
                HologramRenderer.snapshotChanged(base, next);
                SimpleAssert.that(
                    sections.get(distant) == retained,
                    "a local publication retains the real distant native section owner");
                SimpleAssert.that(
                    sections.get(new HologramRegionCache.Key(0, 0, 0)) != changed,
                    "changed source endpoint retires its previous native section");
                SimpleAssert.that(
                    ((HologramRenderGeometry) geometryField.get(renderer)).state == next,
                    "renderer binds the exact new immutable geometry source");
                SimpleAssert
                    .eq(0L, mesh.compilations(), "invalidation schedules work without compiling in publication");
                SimpleAssert.that(
                    !renderer.previewMeshReady(next),
                    "an uncompiled patch cannot borrow a prior complete presentation");
                var view = MiaoVisonLiteRenderer.class.getDeclaredField("visibleView");
                var registry = MiaoVisonLiteRenderer.class.getDeclaredField("previewRegistryGeneration");
                view.setAccessible(true);
                registry.setAccessible(true);
                int previousView = view.getInt(renderer);
                long previousRegistry = registry.getLong(renderer);
                try {
                    view.setInt(renderer, 1);
                    registry.setLong(renderer, HologramNativeRenderRegistry.generation());
                    NBTTagCompound replacementMode = new NBTTagCompound();
                    replacementMode.setInteger("mode", 1);
                    HologramState presented = next.withMetadata(replacementMode);
                    renderer.retainLocalPresentation(next, presented);
                    var patch = new NBTTagCompound();
                    patch.setString("session", "reopened");
                    var cell = next.cells.get(0);
                    var row = cell.tag();
                    row.setInteger("index", 0);
                    var appearance = new NBTTagCompound();
                    appearance.setInteger("color", 6);
                    row.setTag("targetDisplay", appearance);
                    var rows = new NBTTagList();
                    rows.appendTag(row);
                    patch.setTag("cells", rows);
                    HologramState raw = next.reopenControllerSite(patch);
                    renderer.reopenPreviewPatch(next, raw, raw, 1);
                    SimpleAssert.that(visibleField.get(renderer) == presented, "raw differing mode cannot rebase mesh");
                    var published = raw.withMetadata(replacementMode);
                    var changedKey = HologramRegionCache.key(cell.x, cell.y, cell.z);
                    Object priorSection = sections.get(changedKey);
                    renderer.reopenPreviewPatch(next, published, raw, 1);
                    SimpleAssert.that(
                        priorSection != null && sections.get(changedKey) != priorSection
                            && sections.get(distant) == retained
                            && visibleField.get(renderer) == published
                            && meshField.get(renderer) == mesh,
                        "same-coordinate paint rebases the exact final display and only replaces dirty sections");
                } finally {
                    view.setInt(renderer, previousView);
                    registry.setLong(renderer, previousRegistry);
                }
            } finally {
                meshField.set(renderer, oldMesh);
                geometryField.set(renderer, oldGeometry);
                visibleField.set(renderer, oldVisible);
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("native renderer delta ownership", failure);
        }
    }

    private static void metadataPublication(HologramState base, HologramState publication,
        Set<HologramRegionCache.Key> dirty) {
        NBTTagCompound changes = new NBTTagCompound();
        changes.setString("status", "decorated");
        HologramState decorated = publication.withMetadata(changes);
        SimpleAssert.that(
            !decorated.topologyChanged && decorated.changedIndices.length == 0,
            "an independent metadata-only event does not replay old topology");
        HologramState restored = decorated.withPublication(publication);
        SimpleAssert.that(
            restored.follows(base),
            "installation restores the original wire baseline through metadata decorators");
        SimpleAssert.that(
            restored.topologyChanged && restored.parsedCells == 1,
            "installation preserves topology and changed-row provenance");
        SimpleAssert
            .eq(dirty, HologramRegionCache.affected(restored), "decorated publication keeps both endpoint halos");
        SimpleAssert
            .eq("decorated", restored.data.getString("status"), "decorated metadata survives publication restore");
        SimpleAssert
            .eq(0, restored.data.getIntArray("selectedIndices")[0], "authoritative selection survives decoration");
        SimpleAssert.that(
            restored.cells == publication.cells && restored.regions == publication.regions,
            "publication restore reparses no cells or spatial regions");
        MiaoVisonLiteRenderer.lastSnapshotDirtyRegions = -1;
        HologramRenderer.snapshotChanged(base, restored);
        SimpleAssert.eq(
            dirty.size(),
            MiaoVisonLiteRenderer.lastSnapshotDirtyRegions,
            "decorated topology still reaches local renderer invalidation");
        try {
            base.withPublication(publication);
            throw new AssertionError("different geometry cannot claim another publication's changes");
        } catch (IllegalArgumentException expected) {}

        HologramJobVisuals.bind(null);
        NBTTagCompound terminal = new NBTTagCompound();
        terminal.setBoolean("jobDelta", true);
        terminal.setString("session", decorated.session);
        terminal.setLong("planRevision", decorated.data.getLong("planRevision"));
        terminal.setLong("placementReviewNonce", decorated.data.getLong("placementReviewNonce"));
        terminal.setLong("batchSeq", 1);
        terminal.setLong("sequence", 10);
        terminal.setInteger("job", 4);
        terminal.setString("status", "terminal decoration");
        HologramJobVisuals.accept(decorated, terminal);
        HologramState stopped = HologramJobVisuals.metadata(decorated);
        SimpleAssert.that(
            stopped != decorated && stopped.parsedCells == 0,
            "real JobVisuals metadata applies its separate terminal patch");
        HologramState installed = stopped.withPublication(publication);
        SimpleAssert.that(
            installed.follows(base) && installed.topologyChanged,
            "terminal apply decorators preserve the incoming topology at installation");
        SimpleAssert.eq("terminal decoration", installed.data.getString("status"), "terminal fields remain decorated");
        SimpleAssert
            .eq(dirty, HologramRegionCache.affected(installed), "terminal decoration retains old and new halos");
        HologramJobVisuals.bind(null);
    }

    private static NBTTagCompound cell(int x, int y, int z, String member) {
        NBTTagCompound cell = new NBTTagCompound();
        cell.setInteger("x", x);
        cell.setInteger("dx", x);
        cell.setInteger("y", y);
        cell.setInteger("dy", y);
        cell.setInteger("z", z);
        cell.setInteger("dz", z);
        cell.setString("structureId", member);
        return cell;
    }

    private static NBTTagCompound patch(HologramState base, int count) {
        NBTTagCompound patch = new NBTTagCompound();
        patch.setBoolean("partial", true);
        patch.setBoolean("topology", true);
        patch.setString("session", base.session);
        patch.setString("generation", base.data.getString("generation"));
        patch.setLong("baseRevision", base.data.getLong("planRevision"));
        patch.setLong("planRevision", base.data.getLong("planRevision") + 1);
        patch.setInteger("baseCellCount", base.cells.size());
        patch.setInteger("cellCount", count);
        return patch;
    }

    private static void reject(HologramState base, NBTTagCompound patch, String message) {
        try {
            HologramState.apply(base, patch);
            throw new AssertionError(message);
        } catch (IllegalArgumentException expected) {}
    }
}
