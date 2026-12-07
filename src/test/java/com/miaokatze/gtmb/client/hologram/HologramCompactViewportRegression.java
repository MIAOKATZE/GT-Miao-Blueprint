// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramSnapshotCodec;
import com.miaokatze.gtmb.hologram.HologramSnapshotPalette;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Real wire admission, bounded preparation and primitive geometry; positional edits remain lazy. */
public final class HologramCompactViewportRegression {

    private HologramCompactViewportRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramCompactViewportRegression.class, args)) return;
        run();
        System.out.println("COMPACT_VIEWPORT_PASS primitiveGeometry=true lazyEdits=true v1Compatible=true");
    }

    public static void run() throws Exception {
        NBTTagCompound root = fixture(40_000, false);
        var source = HologramSnapshotPalette.compactSource(root);
        SimpleAssert.eq(65, source.descriptorCount(), "client geometry supports more than64 distinct descriptors");
        var preparation = new HologramState.Preparation(root);
        SimpleAssert
            .that(!preparation.step(1, Long.MAX_VALUE), "one bounded operation cannot prepare the whole source");
        int turns = 1;
        while (!preparation.step(127, Long.MAX_VALUE)) {
            if (++turns > 1000) throw new AssertionError("compact preparation did not finish");
        }
        var state = preparation.result();
        SimpleAssert.that(
            state.compactViewport != null && state.parsedCells == 0,
            "v2 publication creates no positional editor rows");
        SimpleAssert.that(state.completeBaseline(), "v2 arrays carry an explicitly complete source baseline");
        SimpleAssert.eq(0, cacheSize(state.compactViewport), "source preparation leaves positional cell cache empty");
        SimpleAssert.that(state.localMaterialIndex == null, "material index is absent from the first-display gate");
        var geometry = new HologramRenderGeometry(state);
        int[] visited = { 0 };
        for (var section : geometry.sections())
            geometry.visit(section, 0, geometry.sectionSize(section), (ordinal, x, y, z, descriptor) -> {
                SimpleAssert.eq(source.x(ordinal), x, "geometry x is the anchored primitive coordinate");
                SimpleAssert.eq(source.y(ordinal), y, "geometry y is the anchored primitive coordinate");
                SimpleAssert.eq(source.z(ordinal), z, "geometry z is the anchored primitive coordinate");
                SimpleAssert.eq(
                    source.descriptor(ordinal)
                        .getString("wantId"),
                    descriptor.wantId,
                    "geometry uses the correct complete descriptor");
                SimpleAssert.eq(
                    source.descriptor(ordinal)
                        .getInteger("targetFacing"),
                    descriptor.targetFacing,
                    "geometry keeps each dictionary entry's direction");
                SimpleAssert.eq(ordinal, geometry.ordinalAt(x, y, z), "negative sections preserve rank picking");
                visited[0]++;
            });
        SimpleAssert.eq(source.size(), visited[0], "section geometry visits every cell once");
        SimpleAssert
            .eq(0, cacheSize(state.compactViewport), "complete geometry and rank picking materialize zero cells");
        SimpleAssert.that(
            geometry.at(source.x(0), source.y(0), source.z(0)) != null,
            "neighbor geometry resolves descriptors without an editable cell");
        var edited = geometry.editable(0);
        SimpleAssert.eq(1, cacheSize(state.compactViewport), "an explicit edit materializes only its requested cell");
        SimpleAssert.eq(source.dx(0), edited.dx, "lazy cell retains local x independently of negative anchor");
        SimpleAssert.eq(source.dy(0), edited.dy, "lazy cell retains local y independently of negative anchor");
        edited.targetStack.getTagCompound()
            .setString("full", "private edit");
        SimpleAssert.eq(
            "preserved",
            source.descriptor(0)
                .getCompoundTag("targetStack")
                .getCompoundTag("tag")
                .getString("full"),
            "editable stack cannot mutate frozen descriptor NBT");
        SimpleAssert.eq(
            "preserved",
            geometry.editable(1).targetStack.getTagCompound()
                .getString("full"),
            "neighbor editor cell has independent full material NBT");
        patchDoesNotMaterializeUnchangedGeometry(state);
        detachedSiteIndex(root, state);
        controllerRows();
        emptyAndSparse();
        legacyV1();
    }

    private static void controllerRows() throws Exception {
        var stack = new ItemStack(Blocks.wool, 1, 2);
        var payload = new NBTTagCompound();
        payload.setString("name", "original");
        stack.setTagCompound(payload);
        var display = new NBTTagCompound();
        display.setInteger("color", 5);
        var row = new HologramControllerTarget.Cell(
            -31,
            64,
            17,
            -1,
            0,
            1,
            "minecraft:air",
            "minecraft:wool",
            0,
            2,
            Blocks.air,
            Blocks.wool,
            null,
            stack,
            null,
            display,
            false,
            false,
            false,
            "missing",
            "block",
            "",
            "block",
            "",
            -1,
            -1,
            null,
            null,
            -1,
            false,
            HologramControllerTarget.TargetKind.MATERIAL);
        var second = row.at(-17, 65, 17);
        var target = new HologramControllerTarget.Projection(
            new NBTTagCompound(),
            java.util.Arrays.asList(row, second));
        var preparation = new HologramState.Preparation(target);
        SimpleAssert.that(preparation.step(2, Long.MAX_VALUE), "controller rows finish from the existing index");
        var state = preparation.result();
        var geometry = new HologramRenderGeometry(state);
        SimpleAssert.eq(1, state.compactViewport.descriptorCount(), "equal controller appearances share a descriptor");
        SimpleAssert.that(geometry.at(-31, 64, 17) == geometry.at(-17, 65, 17), "both locations expose one descriptor");
        SimpleAssert.eq(0, cacheSize(state.compactViewport), "controller rendering never allocates editor rows");
        var edit = geometry.editable(0);
        edit.targetStack.getTagCompound()
            .setString("name", "edited");
        edit.display(false)
            .setInteger("color", 7);
        var sibling = geometry.editable(1);
        SimpleAssert.eq(13, sibling.dx, "shared controller descriptors keep independently anchored coordinates");
        SimpleAssert.eq(1, sibling.dy, "shared controller descriptors keep local height");
        SimpleAssert.eq(
            "original",
            sibling.targetStack.getTagCompound()
                .getString("name"),
            "item NBT is isolated");
        SimpleAssert.eq(
            5,
            sibling.display(false)
                .getInteger("color"),
            "display NBT is isolated");
    }

    private static void detachedSiteIndex(NBTTagCompound root, HologramState expected) throws Exception {
        var site = (NBTTagCompound) root.copy();
        site.setBoolean("nativeSiteSnapshot", true);
        var preparation = new HologramState.Preparation(site);
        SimpleAssert.that(preparation.canDetachSiteIndex(4096), "large site accepts detached indexing");
        SimpleAssert.that(!preparation.canDetachCarriedIndex(), "a world site is not a carried selection");
        checkDetachedGeometry(preparation, expected);
        var retired = new HologramState.Preparation(site).detachSiteIndex(Long.MAX_VALUE);
        SimpleAssert.that(retired.finish(() -> false) == null, "closed screen cannot publish a detached site");

        var carried = (NBTTagCompound) root.copy();
        carried.setBoolean("controllerSelectionEditing", true);
        var unsigned = new HologramState.Preparation(carried);
        SimpleAssert.that(!unsigned.canDetachCarriedIndex(), "carried publication needs its selection request");
        carried.setLong("selectionRequestId", 19);
        var selection = new HologramState.Preparation(carried);
        SimpleAssert.that(
            selection.canDetachCarriedIndex() && !selection.canDetachSiteIndex(4096),
            "carried editor can index without claiming to be a physical site");
        checkDetachedGeometry(selection, expected);

        var abandoned = new HologramState.Preparation(carried).detachSiteIndex(Long.MAX_VALUE);
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        SimpleAssert.that(
            abandoned.finish(() -> attempts.getAndIncrement() == 0) == null && attempts.get() == 2,
            "a superseded selection stops between index batches without publishing");
    }

    private static void checkDetachedGeometry(HologramState.Preparation preparation, HologramState expected)
        throws Exception {
        var index = preparation.detachSiteIndex(Long.MAX_VALUE);
        SimpleAssert.that(index != null && preparation.isDetached(), "client hands over resolved descriptors");
        var result = new FutureTask<>(() -> index.finish(() -> true));
        var worker = new Thread(result, "test detached site index");
        worker.setDaemon(true);
        worker.start();
        HologramState actual = result.get(10, TimeUnit.SECONDS);
        SimpleAssert.eq(expected.cells.size(), actual.cells.size(), "detaching does not omit site coordinates");
        var expectedGeometry = new HologramRenderGeometry(expected);
        var actualGeometry = new HologramRenderGeometry(actual);
        SimpleAssert.eq(expectedGeometry.sections(), actualGeometry.sections(), "same render sections with worker");
        for (var section : actualGeometry.sections())
            actualGeometry.visit(section, 0, actualGeometry.sectionSize(section), (rank, x, y, z, descriptor) -> {
                SimpleAssert.eq(rank, expectedGeometry.ordinalAt(x, y, z), "worker preserves native coordinates");
                SimpleAssert.eq(
                    expectedGeometry.at(x, y, z).targetFacing,
                    descriptor.targetFacing,
                    "worker preserves native appearance");
            });
        SimpleAssert.eq(0, cacheSize(actual.compactViewport), "detached indexing allocates no editor cells");

    }

    static void assertNativeGeometry(HologramState state) {
        int before = state.nativeViewport.materializedCells();
        var geometry = new HologramRenderGeometry(state);
        int[] visited = { 0 };
        for (var section : geometry.sections())
            geometry.visit(section, 0, geometry.sectionSize(section), (ordinal, x, y, z, descriptor) -> {
                SimpleAssert.eq(ordinal, geometry.ordinalAt(x, y, z), "native geometry keeps original spatial ranks");
                SimpleAssert.that(
                    descriptor != null && geometry.at(x, y, z) == descriptor,
                    "native region visitation and neighbor queries resolve the same descriptor");
                visited[0]++;
            });
        SimpleAssert.eq(state.cells.size(), visited[0], "native geometry visits all native page ranks");
        SimpleAssert.eq(
            before,
            state.nativeViewport.materializedCells(),
            "native geometry never calls the positional editor cell list");
    }

    private static void patchDoesNotMaterializeUnchangedGeometry(HologramState state) throws Exception {
        NBTTagCompound patch = new NBTTagCompound();
        patch.setBoolean("partial", true);
        patch.setString("session", state.session);
        patch.setString("generation", state.data.getString("generation"));
        patch.setLong("baseRevision", 7);
        patch.setLong("planRevision", 8);
        patch.setInteger("cellCount", state.cells.size());
        NBTTagCompound row = new NBTTagCompound();
        row.setInteger("index", 0);
        row.setBoolean("annotationOnly", true);
        row.setString("prompt", "one sparse edit");
        NBTTagList rows = new NBTTagList();
        rows.appendTag(row);
        patch.setTag("cells", rows);
        var after = HologramState.apply(state, patch);
        var geometry = new HologramRenderGeometry(after);
        HologramRegionCache.Key changed = HologramRegionCache.key(state.cells.get(0));
        var before = cacheKeys(state.compactViewport);
        for (var section : geometry.sections()) if (!section.equals(changed))
            geometry.visit(section, 0, geometry.sectionSize(section), (ordinal, x, y, z, descriptor) -> {});
        SimpleAssert.eq(
            before,
            cacheKeys(state.compactViewport),
            "one annotation edit preserves primitive rendering of every unchanged section");
        SimpleAssert.eq("one sparse edit", after.cells.get(0).prompt, "the explicit edit remains visible");
        var edited = after.cells.get(0);
        SimpleAssert.eq(
            "one sparse edit",
            geometry.at(edited.x, edited.y, edited.z).prompt,
            "patched geometry uses the edited descriptor at its exact coordinate");
    }

    private static void emptyAndSparse() throws Exception {
        var empty = new HologramState(fixture(0, false));
        SimpleAssert.that(
            empty.cells.isEmpty() && empty.completeBaseline() && empty.minY == 0 && empty.maxY == 0,
            "empty compact source keeps anchor bounds without sentinel overflow");
        var sparse = new HologramState(fixture(4097, true));
        SimpleAssert.eq(4097, sparse.regions.regions.size(), "sparse source keeps all disjoint sections");
        SimpleAssert.eq(0, cacheSize(sparse.compactViewport), "sparse indexing does not materialize editor cells");
    }

    private static void legacyV1() throws Exception {
        NBTTagCompound legacy = new NBTTagCompound();
        legacy.setString("session", "v1-view");
        NBTTagList rows = new NBTTagList();
        for (int i = 0; i < 128; i++) {
            NBTTagCompound row = descriptor();
            row.setInteger("x", i - 64);
            row.setInteger("dx", i - 64);
            rows.appendTag(row);
        }
        legacy.setTag("cells", rows);
        var packed = HologramSnapshotCodec.decode(HologramSnapshotCodec.compressPacked(legacy));
        SimpleAssert.that(
            HologramSnapshotPalette.isPacked(packed) && !HologramSnapshotPalette.isCompact(packed),
            "legacy v1 descriptor reader stays explicitly supported");
        var state = new HologramState(packed);
        SimpleAssert.eq(128, state.cells.size(), "legacy v1 retains every row");
        SimpleAssert.eq(-64, state.cells.get(0).x, "legacy v1 negative coordinate semantics remain intact");
    }

    private static NBTTagCompound fixture(int count, boolean sparse) throws Exception {
        NBTTagCompound root = new NBTTagCompound();
        root.setString("session", "compact-view");
        root.setString("generation", "compact-view:7");
        root.setLong("planRevision", 7);
        root.setInteger("x", -120);
        root.setInteger("y", 64);
        root.setInteger("z", -510);
        root.setBoolean("structureProjection", true);
        root.setBoolean("localStandardController", true);
        root.setInteger(HologramSnapshotPalette.VERSION_KEY, HologramSnapshotPalette.VERSION);
        int[] positions = new int[count * 3], references = new int[count];
        int variants = Math.min(count, 65);
        for (int i = 0; i < count; i++) {
            positions[i * 3] = sparse ? i * 16 : (i % 64) - 32;
            positions[i * 3 + 1] = (i / 4096) - 2;
            positions[i * 3 + 2] = sparse ? 0 : (i / 64 % 64) - 32;
            references[i] = i % variants;
        }
        NBTTagList palette = new NBTTagList();
        for (int i = 0; i < variants; i++) {
            var row = descriptor();
            row.setInteger("targetFacing", i % 6);
            row.getCompoundTag("targetDisplay")
                .setInteger("texturePage", i / 16);
            row.getCompoundTag("targetDisplay")
                .setInteger("textureIndex", i % 16);
            palette.appendTag(row);
        }
        root.setIntArray(HologramSnapshotPalette.POSITIONS_KEY, positions);
        root.setIntArray(HologramSnapshotPalette.REFERENCES_KEY, references);
        root.setTag(HologramSnapshotPalette.PALETTE_KEY, palette);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream header = new DataOutputStream(bytes);
        header.writeInt(0x47545350);
        header.writeInt(HologramSnapshotPalette.VERSION);
        try (DataOutputStream output = new DataOutputStream(new GZIPOutputStream(bytes))) {
            CompressedStreamTools.write(root, output);
        }
        return HologramSnapshotCodec.decode(bytes.toByteArray());
    }

    private static NBTTagCompound descriptor() {
        NBTTagCompound row = new NBTTagCompound();
        row.setString("id", "minecraft:stone");
        row.setString("wantId", "minecraft:stone");
        row.setBoolean("inScope", true);
        row.setString("status", "satisfied");
        row.setString("role", "block");
        row.setString("renderKind", "block");
        row.setInteger("targetFacing", 4);
        var material = new ItemStack(Items.diamond, 3, 7);
        var tag = new NBTTagCompound();
        tag.setString("full", "preserved");
        material.setTagCompound(tag);
        row.setTag("targetStack", material.writeToNBT(new NBTTagCompound()));
        var display = new NBTTagCompound();
        display.setInteger("texturePage", 2);
        display.setInteger("textureIndex", 19);
        row.setTag("targetDisplay", display);
        return row;
    }

    private static int cacheSize(HologramCompactViewport viewport) throws Exception {
        var field = HologramCompactViewport.class.getDeclaredField("cache");
        field.setAccessible(true);
        return ((Map<?, ?>) field.get(viewport)).size();
    }

    private static java.util.Set<?> cacheKeys(HologramCompactViewport viewport) throws Exception {
        var field = HologramCompactViewport.class.getDeclaredField("cache");
        field.setAccessible(true);
        return new java.util.HashSet<>(((Map<?, ?>) field.get(viewport)).keySet());
    }
}
