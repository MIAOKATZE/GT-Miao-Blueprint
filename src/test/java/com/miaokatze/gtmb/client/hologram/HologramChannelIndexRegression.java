// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.BitSet;
import java.util.Comparator;
import java.util.zip.GZIPOutputStream;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramNativeBlueprintStorage;
import com.miaokatze.gtmb.hologram.HologramSnapshotCodec;
import com.miaokatze.gtmb.hologram.HologramSnapshotPalette;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintCodecRegression;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

import gregtech.common.misc.GTStructureChannels;

/** Real v2 compact arrays and saved native descriptor spans. No client, GL, selection or bill mutation. */
public final class HologramChannelIndexRegression {

    private static final int ALL = Integer.MAX_VALUE;
    private static final int BACKGROUND = 5000;

    private HologramChannelIndexRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramChannelIndexRegression.class, args)) return;
        HologramChannelShortcutRegression.run();
        System.out
            .println("GTMB_CHANNEL_INDEX_PASS compact=5034 scopes=two layer=8 exact=16 reference=17 nativeEdits=true");
    }

    static void run() {
        try {
            compact();
            legacy();
            saved();
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    private static NBTTagCompound capability(ItemStack target, int[] offsets) {
        var cap = new NBTTagCompound();
        cap.setString("kind", "material");
        cap.setString("id", GTStructureChannels.HEATING_COIL.get());
        if (offsets != null) cap.setIntArray("coilOffsets", offsets);
        var option = new NBTTagCompound();
        option.setBoolean("present", true);
        option.setTag("item", target.writeToNBT(new NBTTagCompound()));
        var options = new NBTTagList();
        options.appendTag(option);
        cap.setTag("options", options);
        return cap;
    }

    private static void capability(NBTTagCompound metadata, NBTTagCompound cap) {
        var rows = new NBTTagList();
        rows.appendTag(cap);
        metadata.setTag("capabilities", rows);
    }

    private static NBTTagCompound cap(HologramState s) {
        return s.data.getTagList("capabilities", 10)
            .getCompoundTagAt(0);
    }

    private static NBTTagCompound descriptor(ItemStack target, String name, String... groups) {
        var row = new NBTTagCompound();
        row.setString("wantId", name);
        row.setString("status", "preview");
        row.setTag("targetStack", target.writeToNBT(new NBTTagCompound()));
        if (groups.length != 0) {
            row.setString("structureId", groups[0]);
            var ids = new NBTTagList();
            for (String g : groups) ids.appendTag(new NBTTagString(g));
            row.setTag("structureIds", ids);
        }
        return row;
    }

    private static NBTTagCompound group(String id, int x) {
        var row = new NBTTagCompound();
        row.setString("id", id);
        row.setString("name", "同名高炉");
        row.setInteger("x", x);
        row.setInteger("y", 64);
        row.setInteger("z", -18);
        row.setBoolean("enabled", true);
        return row;
    }

    private static HologramState compactSource(boolean broken) throws Exception {
        var n = new NBTTagCompound();
        n.setBoolean("virtual", true);
        n.setString("activeStructure", "A");
        n.setInteger("x", 120);
        n.setInteger("y", 64);
        n.setInteger("z", -18);
        n.setIntArray("selectedIndices", new int[] { 1, 3 });
        var groups = new NBTTagList();
        groups.appendTag(group("A", 120));
        groups.appendTag(group("B", 152));
        n.setTag("structures", groups);
        var wool = new ItemStack(Blocks.wool, 1, 2);
        var palette = new NBTTagList();
        palette.appendTag(descriptor(new ItemStack(Blocks.stone), "minecraft:stone"));
        palette.appendTag(descriptor(wool, "minecraft:wool", "A"));
        palette.appendTag(descriptor(wool, "minecraft:wool", "B"));
        // An intentionally shared member is a real member of both, unlike an equal material in B alone.
        palette.appendTag(descriptor(wool, "minecraft:wool", "A", "B"));
        var named = wool.copy();
        named.setStackDisplayName("another material");
        palette.appendTag(descriptor(named, "minecraft:wool", "A"));
        int[] xyz = new int[(BACKGROUND + 34) * 3], refs = new int[BACKGROUND + 34], offsets = new int[48];
        for (int i = 0; i < BACKGROUND; i++) xyz[i * 3] = 100 + i * 2;
        for (int i = 0; i < 16; i++) {
            int ring = i % 8, j = ring < 4 ? ring : ring + 1;
            int x = j % 3 - 1, y = i / 8 + 1, z = j / 3 - 2;
            offsets[i * 3] = x;
            offsets[i * 3 + 1] = y;
            offsets[i * 3 + 2] = z;
            for (int machine = 0; machine < 2; machine++) {
                int r = BACKGROUND + 16 * machine + i;
                xyz[3 * r] = x + 32 * machine;
                xyz[3 * r + 1] = y;
                xyz[3 * r + 2] = z;
                refs[r] = machine == 0 ? i == 15 ? 3 : 1 : 2;
            }
        }
        xyz[3 * (BACKGROUND + 32)] = 5;
        xyz[3 * (BACKGROUND + 33)] = 6;
        refs[BACKGROUND + 32] = 1;
        refs[BACKGROUND + 33] = 4;
        if (broken) offsets[0] += 32; // valid same material at B's coordinate is not proof for A
        capability(n, capability(wool, offsets));
        n.setInteger(HologramSnapshotPalette.VERSION_KEY, HologramSnapshotPalette.VERSION);
        n.setTag(HologramSnapshotPalette.PALETTE_KEY, palette);
        n.setIntArray(HologramSnapshotPalette.POSITIONS_KEY, xyz);
        n.setIntArray(HologramSnapshotPalette.REFERENCES_KEY, refs);
        var bytes = new ByteArrayOutputStream();
        var header = new DataOutputStream(bytes);
        header.writeInt(0x47545350);
        header.writeInt(HologramSnapshotPalette.VERSION);
        try (var output = new DataOutputStream(new GZIPOutputStream(bytes))) {
            CompressedStreamTools.write(n, output);
        }
        return new HologramState(HologramSnapshotCodec.decode(bytes.toByteArray()));
    }

    private static void compact() throws Exception {
        var index = new HologramChannelIndex();
        var s = compactSource(false);
        var cap = cap(s);
        check(s.compactViewport != null && s.cells.size() == 5034, "large real v2 publication");
        var before = s.data.copy();
        int created = s.compactViewport.materializedCells();
        var full = index.query(s, cap, "A", ALL, 0);
        check(full.ready() && full.exact() && full.total() == 16 && full.visibleCount() == 16, "all 16 proven");
        check(full == index.query(s, cap, "A", ALL, 0), "unchanged publication, cap and view do not rebuild");
        var bits = new BitSet();
        full.forEachMatch(bits::set);
        check(
            bits.nextSetBit(0) == BACKGROUND && bits.nextClearBit(BACKGROUND) == BACKGROUND + 16,
            "only this instance's late, declared ordinals");
        for (int y = 0; y <= 2; y++) {
            var band = index.query(s, cap, "A", y, 0);
            check(band.exact() && band.total() == 16 && band.visibleCount() == (y == 0 ? 0 : 8), "slice count");
            var on = new BitSet();
            band.forEachVisible(on::set);
            for (int i = 0; i < 16; i++) check(on.get(BACKGROUND + i) == (i / 8 + 1 == y), "visible slice rank");
        }
        var lower = index.query(s, cap, "A", 1, 0);
        var upper = index.query(s, cap, "A", 2, 0);
        for (int frame = 0; frame < 16; frame++) check(
            lower == index.query(s, cap, "A", 1, 0) && upper == index.query(s, cap, "A", 2, 0),
            "two simultaneous views do not reconstruct one another's slice");
        check(full.visibleCount() == 16 && full.visible(BACKGROUND + 15), "prior result is an immutable snapshot");
        check(
            index.query(s, cap, "B", ALL, 0)
                .total() == 0,
            "wrong target ID including overlapping members");
        check(
            index.query(s, cap, "同名高炉", ALL, 0)
                .total() == 0,
            "display title is not identity");
        check(
            index.query(s, cap, "A", ALL, 1)
                .total() == 0,
            "installed/site view is not a target");
        check(
            before.equals(s.data) && created == s.compactViewport.materializedCells(),
            "no NBT mutation or cell expansion");

        var switchOwner = new NBTTagCompound();
        switchOwner.setString("activeStructure", "B");
        var staleB = s.withMetadata(switchOwner);
        check(
            index.query(staleB, cap(s), "B", ALL, 0)
                .total() == 0,
            "stale capability on switched active source");
        check(
            new HologramChannelIndex().query(staleB, cap(s), "B", ALL, 0)
                .total() == 0,
            "a newly opened viewport also rejects A declarations on B");
        capability(switchOwner, (NBTTagCompound) cap.copy());
        var freshB = s.withMetadata(switchOwner);
        var inB = index.query(freshB, cap(freshB), "B", ALL, 0);
        check(
            inB.exact() && inB.total() == 16 && inB.contains(BACKGROUND + 16) && !inB.contains(BACKGROUND),
            "fresh B declaration uses B's anchor, not the equally named A");

        var changed = compactSource(true);
        check(
            index.query(changed, cap, "A", ALL, 0)
                .total() == 0,
            "same id, stale capability is not accepted");
        var ref = index.query(changed, cap(changed), "A", ALL, 0);
        check(
            !ref.exact() && ref.total() == 17
                && ref.contains(BACKGROUND + 15)
                && ref.contains(BACKGROUND + 32)
                && !ref.contains(BACKGROUND + 16)
                && !ref.contains(BACKGROUND + 33),
            "bounded source reference and exact NBT");
        check(changed.compactViewport.materializedCells() == 0, "reference over indexed membership stays lazy");
        var unknown = new NBTTagCompound();
        unknown.setBoolean("localStandardController", true);
        unknown.setString("nativeStage", "UNKNOWN");
        var closed = changed.withMetadata(unknown);
        check(
            index.query(closed, cap(closed), "A", ALL, 0)
                .total() == 0,
            "unverified source");
    }

    private static void legacy() {
        var root = new NBTTagCompound();
        root.setBoolean("localStandardController", true);
        var wool = new ItemStack(Blocks.wool, 1, 2);
        capability(root, capability(wool, null));
        var cells = new NBTTagList();
        for (int i = 0; i < 4120; i++) {
            var c = i % 1400 == 0 ? descriptor(wool, "minecraft:wool")
                : descriptor(new ItemStack(Blocks.stone), "minecraft:stone");
            c.setInteger("x", i);
            c.setInteger("dx", i);
            if (i == 1400) c.setBoolean("excluded", true);
            cells.appendTag(c);
        }
        root.setTag("cells", cells);
        var s = new HologramState(root);
        var index = new HologramChannelIndex();
        var target = cap(s);
        for (int i = 0; i < 20; i++) check(
            !index.query(s, target, "", ALL, 0)
                .ready(),
            "hover cannot scan legacy map");
        for (int i = 0; i < 32; i++) {
            var patch = new NBTTagCompound();
            patch.setIntArray("selectedIndices", new int[] { i });
            s = s.withMetadata(patch);
            index.prepare(s, 128);
            check(
                !index.query(s, target, "", ALL, 0)
                    .ready(),
                "partial totals are never published");
        }
        index.prepare(s, 128);
        var ready = index.query(s, target, "", ALL, 0);
        check(
            ready.ready() && !ready.exact() && ready.total() == 2 && ready.contains(0) && ready.contains(2800),
            "unindexed large source publishes after bounded preparation");
        check(
            index.query(s, target, "", 12, 0)
                .visibleCount() == 0,
            "hidden band has no matching postings");
        check(
            index.query(s, target, "", s.cells.get(0).dy, 0)
                .visibleCount() == 2,
            "visible band reuses matching postings");
    }

    private static void saved() throws Exception {
        // Write a portable fixture and open its actual native geometry through the existing library loader.
        var directory = Files.createTempDirectory("gtmb-channel-native-");
        final String uuid = "22222222-8888-4444-aaaa-121212121212", id = "local_" + uuid;
        try {
            var library = new HologramClientLibrary(directory);
            Files.createDirectories(library.directory());
            var text = new StringBuilder("{\"schema\":2,\"blueprint\":{\"schema\":2,\"id\":\"").append(id)
                .append("\",\"name\":\"channels\",\"authorName\":\"Fixture\",\"authorUuid\":\"")
                .append(uuid)
                .append(
                    "\",\"structures\":[{\"id\":\"A\",\"enabled\":true},{\"id\":\"B\",\"enabled\":true}],\"cells\":[");
            for (int i = 0; i < 620; i++) {
                if (i > 0) text.append(',');
                String block = i == 19 || i == 410 || i == 500 ? "minecraft:wool" : "minecraft:stone";
                text.append("{\"x\":")
                    .append(i)
                    .append(",\"y\":")
                    .append(i < 400 ? 1 : 2)
                    .append(",\"z\":0,\"block\":\"")
                    .append(block)
                    .append("\",\"item\":\"")
                    .append(block)
                    .append("\",\"count\":1,\"structureId\":\"")
                    .append(i == 500 ? "B" : "A")
                    .append("\"}");
            }
            text.append("]}}");
            HologramBlueprintArtifact.writePair(
                library.directory()
                    .resolve(id + ".json"),
                text.toString()
                    .getBytes(StandardCharsets.UTF_8),
                NativeBlueprintCodecRegression.png());
            var staged = library.prepareNativeUpgrade(id, () -> true);
            HologramNativeBlueprintStorage.activate(library.directory(), staged, staged.revision, () -> true);
            var doc = HologramLocalBlueprintWorkspace.openNativeEditorSource(library.readPrivateEditorSource(id), id);
            try {
                var draft = doc.nativeDraft();
                var spans = new HologramNativeViewport.Index(draft.space(), () -> true);
                var meta = doc.nativeEditorMetadata();
                meta.setString("activeStructure", "A");
                capability(meta, capability(new ItemStack(Blocks.wool), null));
                var s = HologramLocalBlueprintWorkspace.nativeView(meta, draft, spans, null);
                var index = new HologramChannelIndex();
                var bill = s.nativeViewport.material(0, 0, -1, new int[0]);
                var theory = bill.theory()
                    .copy();
                int reads = s.nativeViewport.materializedCells();
                var both = index.query(s, cap(s), "A", ALL, 0);
                check(
                    both.ready() && !both.exact() && both.total() == 2 && both.visibleCount() == 2,
                    "native variant spans");
                int first = draft.space()
                    .atPosition(19, 1, 0).ordinal;
                int second = draft.space()
                    .atPosition(410, 2, 0).ordinal;
                var one = index.query(s, cap(s), "A", 2, 0);
                check(one.visibleCount() == 1 && one.visible(second) && !one.visible(first), "native sparse layer");
                check(reads == s.nativeViewport.materializedCells(), "no native positional rows for material spans");
                check(
                    bill == s.nativeViewport.material(0, 0, -1, new int[0]) && theory.equals(bill.theory()),
                    "highlighting neither recalculates nor mutates the material bill");
                var edit = new NBTTagCompound();
                edit.setInteger("selected", second);
                edit.setBoolean("excluded", true);
                doc.apply("editCellFlags", edit);
                var revised = HologramLocalBlueprintWorkspace
                    .nativeView(meta, doc.nativeDraft(), spans, s.nativeViewport);
                var after = index.query(revised, cap(revised), "A", ALL, 0);
                check(
                    after.total() == 1 && after.contains(first) && !after.contains(second),
                    "sparse native override wins");
                check(both.total() == 2 && revised.nativeViewport.materializedCells() == 0, "prior source unchanged");
            } finally {
                doc.closeNative();
            }
        } finally {
            try (var paths = Files.walk(directory)) {
                for (var file : paths.sorted(Comparator.reverseOrder())
                    .toArray(java.nio.file.Path[]::new)) Files.deleteIfExists(file);
            }
        }
    }
}
