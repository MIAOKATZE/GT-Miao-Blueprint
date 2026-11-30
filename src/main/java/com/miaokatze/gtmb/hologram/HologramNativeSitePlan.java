// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** A single native formed footprint, validated against the current controller and world. */
final class HologramNativeSitePlan implements AutoCloseable {

    private static final Map<World, Set<HologramNativeSitePlan>> OPEN_DISPLAYS = new IdentityHashMap<>();
    private static volatile boolean displaysOpen;
    private final BaseMetaTileEntity live;
    private final Thread thread = Thread.currentThread();
    private final long started = System.nanoTime();
    private final World source;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final ExtendedFacing facing;
    private final NBTTagCompound settings;
    private final NBTTagCompound controllerConfiguration = new NBTTagCompound();
    private final Long displayRevision;
    private HologramNativeSiteSnapshot snapshot;
    private Long2ObjectLinkedOpenHashMap<SceneCell> scene = new Long2ObjectLinkedOpenHashMap<>();
    private final LongOpenHashSet columns = new LongOpenHashSet();
    private final List<HologramNativeTargetPlan.Cell> mutableTiles = new ArrayList<>();
    private final List<HologramNativeTargetPlan.Cell> cells = new ArrayList<>();
    private final NBTTagList hatches = new NBTTagList();
    private final HologramLocalControllerSite materialEvidence = new HologramLocalControllerSite();
    private final Map<IStructureElement<?>, Boolean> optionalWater = new IdentityHashMap<>();
    private List<HologramNativeTargetPlan.Cell> frozenCells = Collections.emptyList();
    private Iterator<Map.Entry<HologramNativeTargetPlan.Offset, IStructureElement<?>>> memberCursor;
    private Iterator<Long2ObjectMap.Entry<SceneCell>> validation;
    private HologramFormedStructure.Proof proof;
    private Iterator<HologramFormedStructure.Piece> pieces;
    private ItemStack trigger;
    private int phase, nonAir;
    private long cellReads, validationReads, tileNbtCaptures, nativeCalls, captureCalls;
    private long captureNanos, validationNanos;
    private boolean closed, complete, accepted;
    private boolean unknownTile;
    private volatile boolean readsetChanged;
    private String failure = "";

    static HologramNativeSitePlan begin(BaseMetaTileEntity live, NBTTagCompound requested) throws IOException {
        return open(live, requested, null);
    }

    static HologramNativeSitePlan beginDisplay(BaseMetaTileEntity live, NBTTagCompound requested, long revision)
        throws IOException {
        return open(live, requested, revision);
    }

    private static HologramNativeSitePlan open(BaseMetaTileEntity live, NBTTagCompound requested, Long revision)
        throws IOException {
        var site = new HologramNativeSitePlan(live, requested, revision);
        synchronized (OPEN_DISPLAYS) {
            OPEN_DISPLAYS.computeIfAbsent(site.source, ignored -> Collections.newSetFromMap(new IdentityHashMap<>()))
                .add(site);
            displaysOpen = true;
        }
        return site;
    }

    static void displayWorldChanged(World world, int x, int y, int z, boolean column, boolean notification) {
        if (!displaysOpen || world.isRemote) return;
        synchronized (OPEN_DISPLAYS) {
            var sites = OPEN_DISPLAYS.get(world);
            if (sites == null) return;
            for (var site : sites) {
                if (site.thread != Thread.currentThread()) {
                    site.readsetChanged = true;
                    continue;
                }
                if (column) {
                    site.readsetChanged |= site.columns.contains(columnKey(x, z));
                    continue;
                }
                if (x == site.live.xCoord && y == site.live.yCoord && z == site.live.zCoord) {
                    // Native controller identity and configuration are checked again at the publication boundary.
                    site.readsetChanged |= !notification;
                    continue;
                }
                if (site.scene == null || !HologramNativePreviewWorld.packable(x, y, z)) continue;
                var cell = site.scene.get(CoordinatePacker.pack(x, y, z));
                if (cell == null) continue;
                site.readsetChanged |= !notification || !cell.matchesNotification(site.cells, world, x, y, z);
            }
        }
    }

    private static long columnKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private HologramNativeSitePlan(BaseMetaTileEntity live, NBTTagCompound requested, Long displayRevision)
        throws IOException {
        if (live == null || !(live.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>found))
            throw new IOException("控制器不支持原生成员读取。");
        this.live = live;
        this.displayRevision = displayRevision;
        machine = found;
        source = live.getWorldObj();
        facing = found.getExtendedFacing();
        settings = (NBTTagCompound) requested.copy();
        settings.removeTag("siteActualBlocks");
        settings.removeTag("nativeHatchChoices");
        settings.setBoolean("siteUsedConfirmedConfiguration", false);
        settings.setBoolean("siteMainRecovered", false);
        settings.setBoolean("siteInheritedParameters", true);
    }

    boolean advance(long deadline) throws IOException {
        if (closed) throw new IOException("原生现场读取已取消。");
        while (!complete && System.nanoTime() < deadline) {
            requireIdentity();
            if (readsetChanged) return fail("NATIVE_SITE_READSET_CHANGED");
            try {
                if (phase == 0) {
                    if (!machine.mMachine) return fail("NATIVE_SITE_UNFORMED");
                    long start = System.nanoTime();
                    boolean provider = HologramFormedStructure.supported(machine);
                    int declaredMembers;
                    try {
                        captureCalls++;
                        if (provider) {
                            var layout = HologramFormedStructure.layout(machine);
                            proof = layout.proof();
                            pieces = layout.pieces()
                                .iterator();
                            declaredMembers = proof.members();
                            settings.setInteger("main", proof.main());
                            settings.setTag(
                                "channels",
                                proof.channels()
                                    .copy());
                            settings.setBoolean("siteMainRecovered", true);
                            settings.setBoolean("siteInheritedParameters", !proof.configurationExact());
                            settings.setBoolean("siteFormationProvider", true);
                            settings.setBoolean("siteShapeConfigurationExact", proof.configurationExact());
                            if (!proof.requiredChannels()
                                .hasNoTags())
                                settings.setTag(
                                    "siteRequiredChannels",
                                    proof.requiredChannels()
                                        .copy());
                        } else {
                            var captured = HologramNativeSiteCapture.capture(live);
                            if (!captured.complete()) return fail(captured.failure());
                            declaredMembers = captured.elements()
                                .size();
                            if (declaredMembers == 0) return fail("NATIVE_SITE_NO_MEMBERS");
                            memberCursor = captured.elements()
                                .entrySet()
                                .iterator();
                        }
                    } finally {
                        captureNanos += System.nanoTime() - start;
                    }
                    if (!machine.mMachine) return fail("NATIVE_SITE_UNFORMED");
                    captureConfiguration();
                    trigger = HologramNativeTargetPlan
                        .canonicalTrigger(settings.getInteger("main"), settings.getCompoundTag("channels"));
                    if (displayRevision != null) {
                        snapshot = provider
                            ? new HologramNativeSiteSnapshot(
                                live,
                                Math.max(4096, declaredMembers),
                                displayRevision,
                                true)
                            : new HologramNativeSiteSnapshot(live, declaredMembers, displayRevision);
                    }
                    if (HologramStockActionTrace.detailed()) HologramStockActionTrace.checkpoint(
                        "site.source",
                        displayRevision == null ? 0 : displayRevision,
                        start,
                        "provider=" + provider
                            + " members="
                            + declaredMembers
                            + (proof == null ? "" : " formation=" + proof.revision()));
                    phase = provider ? 3 : 1;
                } else if (phase == 3) {
                    while (pieces.hasNext() && System.nanoTime() < deadline) {
                        long start = System.nanoTime();
                        try {
                            nativeCalls++;
                            readPiece(pieces.next());
                        } finally {
                            validationNanos += System.nanoTime() - start;
                        }
                    }
                    if (pieces.hasNext()) return false;
                    pieces = null;
                    if (scene.isEmpty()) return fail("NATIVE_SITE_FORMATION_EMPTY");
                    if (!proof.sameFormation(HologramFormedStructure.current(machine)))
                        return fail("NATIVE_SITE_FORMATION_CHANGED");
                    if (proof.portCount() >= 0 && hatches.tagCount() != proof.portCount())
                        return fail("NATIVE_SITE_FORMATION_PORTS_OUTSIDE_LAYOUT");
                    return finish();
                } else if (phase == 1) {
                    while (memberCursor.hasNext() && System.nanoTime() < deadline) {
                        var member = memberCursor.next();
                        var at = member.getKey();
                        int x = live.xCoord + at.x(), y = live.yCoord + at.y(), z = live.zCoord + at.z();
                        SceneCell actual = read(x, y, z);
                        collect(at.x(), at.y(), at.z(), member.getValue(), actual);
                    }
                    if (memberCursor.hasNext()) return false;
                    memberCursor = null;
                    validation = scene.long2ObjectEntrySet()
                        .fastIterator();
                    phase = 2;
                } else if (phase == 2) {
                    while (validation.hasNext() && System.nanoTime() < deadline) {
                        var entry = validation.next();
                        long key = entry.getLongKey();
                        int x = CoordinatePacker.unpackX(key), y = CoordinatePacker.unpackY(key),
                            z = CoordinatePacker.unpackZ(key);
                        SceneCell actual = entry.getValue();
                        validationReads++;
                        if (!actual.current(source, x, y, z)) return fail("NATIVE_SITE_READSET_CHANGED");
                        actual.releaseEvidence();
                    }
                    if (validation.hasNext()) return false;
                    validation = null;
                    return finish();
                } else throw new IOException("原生现场读取阶段无效。");
            } catch (IOException | RuntimeException | LinkageError unsupported) {
                return fail(
                    unsupported.getMessage() == null ? unsupported.getClass()
                        .getSimpleName() : unsupported.getMessage());
            }
        }
        return complete;
    }

    private void captureConfiguration() throws IOException {
        HologramNativeConfiguration.capture(live, null, controllerConfiguration);
        settings.setTag("siteControllerConfiguration", controllerConfiguration.copy());
        settings
            .setBoolean("siteControllerCopyRequiresPlayer", machine instanceof gregtech.api.interfaces.IDataCopyable);
    }

    private boolean finish() throws IOException {
        if (readsetChanged) return fail("NATIVE_SITE_READSET_CHANGED");
        if (!machine.mMachine || !HologramNativeConfiguration.matches(live, null, controllerConfiguration))
            return fail("NATIVE_SITE_CONTROLLER_CHANGED");
        materialEvidence.publish(settings);
        if (proof == null) settings.setTag(
            "channels",
            settings.getCompoundTag("siteChannels")
                .copy());
        settings.setTag("nativeHatchChoices", hatches);
        settings.setBoolean("siteKnown", true);
        settings.setInteger("siteUnknown", 0);
        settings.setInteger("siteNonAir", nonAir);
        settings.setInteger("siteFootprintCells", cells.size());
        frozenCells = Collections.unmodifiableList(cells);
        complete = accepted = true;
        publishMetrics();
        trace("site.validated");
        return true;
    }

    private <T> void readPiece(IStructureDefinition<T> definition, T context, HologramFormedStructure.Piece piece)
        throws IOException {
        String[] rejected = { null };
        definition.iterate(
            piece.name(),
            source,
            facing,
            live.xCoord,
            live.yCoord,
            live.zCoord,
            piece.a(),
            piece.b(),
            piece.c(),
            new IStructureWalker<>() {

                @Override
                public boolean visit(IStructureElement<T> element, World world, int x, int y, int z, int a, int b,
                    int c) {
                    if (x == live.xCoord && y == live.yCoord && z == live.zCoord) return true;
                    try {
                        if (readsetChanged) throw new IOException("NATIVE_SITE_READSET_CHANGED");
                        // A published piece supplies its scope. The native rule must still accept its current contents.
                        validationReads++;
                        if (!element.check(context, world, x, y, z))
                            throw new IOException("NATIVE_SITE_FORMATION_MEMBER_MISMATCH");
                        var actual = read(x, y, z);
                        if (!actual.visited) {
                            actual.visited = true;
                            if (actual.original != null) {
                                if (actual.original instanceof BaseMetaTileEntity tile
                                    && tile.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>)
                                    throw new IOException("NATIVE_SITE_FORMATION_OTHER_CONTROLLER");
                                actual.fullData();
                                tileNbtCaptures++;
                            }
                            collect(x - live.xCoord, y - live.yCoord, z - live.zCoord, element, actual);
                            actual.releaseEvidence();
                        } else if (actual.block == Blocks.air && HologramElementCatalog.nativeAir(element)
                            && actual.ordinal < 0) {
                                // An optional visit cannot erase a required-air declaration at the same position.
                                collect(x - live.xCoord, y - live.yCoord, z - live.zCoord, element, actual);
                            }
                        return true;
                    } catch (IOException unavailable) {
                        rejected[0] = unavailable.getMessage();
                        return false;
                    }
                }

                @Override
                public boolean blockNotLoaded(IStructureElement<T> element, World world, int x, int y, int z, int a,
                    int b, int c) {
                    rejected[0] = "NATIVE_SITE_UNLOADED_MEMBER";
                    return false;
                }
            });
        if (rejected[0] != null) throw new IOException(rejected[0]);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private void readPiece(HologramFormedStructure.Piece piece) throws IOException {
        var definition = machine.getStructureDefinition();
        if (definition == null) throw new IOException("NATIVE_SITE_FORMATION_NO_DEFINITION");
        readPiece((IStructureDefinition) definition, machine, piece);
    }

    private SceneCell read(int x, int y, int z) throws IOException {
        if (!HologramNativePreviewWorld.packable(x, y, z)) throw new IOException("NATIVE_SITE_UNLOADED_MEMBER");
        long key = CoordinatePacker.pack(x, y, z);
        SceneCell found = scene.get(key);
        if (found != null) return found;
        if (!source.blockExists(x, y, z)) throw new IOException("NATIVE_SITE_UNLOADED_MEMBER");
        if (scene.size() >= HologramBlueprintLimits.MAX_CELLS) throw new IOException("NATIVE_SITE_READSET_LIMIT");
        found = new SceneCell(source, x, y, z);
        scene.put(key, found);
        columns.add(columnKey(x >> 4, z >> 4));
        cellReads++;
        return found;
    }

    private void collect(int dx, int dy, int dz, IStructureElement<?> element, SceneCell actual) throws IOException {
        boolean requiredAir = actual.block == Blocks.air && HologramElementCatalog.nativeAir(element);
        // Successful optional visits stay in the readset, without granting material/removal targets.
        if (actual.block == Blocks.air && !requiredAir) return;
        if (HologramNativeSourceWater.optionalWater(actual.block) && allowsNativeAir(element)) return;
        if (actual.block != Blocks.air) nonAir++;
        boolean hatch = actual.original instanceof IGregTechTileEntity gt && gt.getMetaTileEntity() instanceof MTEHatch;
        if (hatch) {
            if (hatches.tagCount() >= 128) throw new IOException("NATIVE_SITE_HATCH_LIMIT");
            var row = new NBTTagCompound();
            row.setInteger("x", dx);
            row.setInteger("y", dy);
            row.setInteger("z", dz);
            row.setInteger("id", actual.machineId);
            row.setInteger("facing", actual.direction);
            row.setBoolean("siteNativeAccepted", true);
            row.setTag("item", actual.item.writeToNBT(new NBTTagCompound()));
            row.setTag("display", actual.display.copy());
            hatches.appendTag(row);
        }
        materialEvidence.observe(
            element,
            false,
            actual.block,
            actual.meta,
            actual.item,
            actual.direction,
            actual.block,
            actual.meta,
            actual.item,
            actual.direction,
            false,
            hatch);
        var cell = new HologramNativeTargetPlan.Cell(
            dx,
            dy,
            dz,
            actual.block,
            actual.meta,
            actual.item == null ? null : actual.item.copy(),
            actual.direction,
            actual.display == null ? null : (NBTTagCompound) actual.display.copy(),
            actual.data == null ? null : (NBTTagCompound) actual.data.copy(),
            element,
            trigger,
            requiredAir);
        actual.ordinal = cells.size();
        cells.add(cell);
        if (displayRevision != null && actual.block.hasTileEntity(actual.meta)) {
            if (hatch) mutableTiles.add(cell);
            else unknownTile = true;
        }
        if (snapshot != null) snapshot.append(cell);
    }

    private boolean allowsNativeAir(IStructureElement<?> element) {
        if (element == null) return false;
        Boolean cached = optionalWater.get(element);
        if (cached != null) return cached;
        var stability = new HologramElementCatalog.AirStability();
        HologramElementCatalog.nativeAir(element, stability); // records dynamic-wrapper cache restrictions
        boolean result = allowsNativeAir(element, new IdentityHashMap<>(), stability, 0);
        if (stability.reusable) optionalWater.put(element, result);
        return result;
    }

    private static boolean allowsNativeAir(IStructureElement<?> element,
        IdentityHashMap<IStructureElement<?>, Boolean> seen, HologramElementCatalog.AirStability stability, int depth) {
        if (element == null || depth > 12 || seen.size() >= 128 || seen.put(element, Boolean.TRUE) != null)
            return false;
        try {
            if (element instanceof IStructureElementChain<?>chain) {
                // Only reviewed native OR alternatives grant authority; never call a foreign fallbacks().
                var children = HologramDeclarationWrappers.nativeChainChildren(chain);
                if (children == null || children.length > 64) return false;
                for (var child : children) if (HologramElementCatalog.nativeAir(child, stability)
                    || allowsNativeAir(child, seen, stability, depth + 1)) return true;
                return false;
            }
            var declaration = HologramDeclarationAdapters.declaration(element);
            if (declaration != null && !declaration.backingAuthority) return false;
            return allowsNativeAir(HologramDeclarationWrappers.backing(element), seen, stability, depth + 1);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            stability.reusable = false;
            return false;
        }
    }

    private void requireIdentity() throws IOException {
        if (closed || live.isInvalid()
            || live.getWorldObj() != source
            || live.getMetaTileEntity() != machine
            || machine.getBaseMetaTileEntity() != live
            || machine.getExtendedFacing() != facing
            || !source.blockExists(live.xCoord, live.yCoord, live.zCoord)
            || source.getTileEntity(live.xCoord, live.yCoord, live.zCoord) != live
            || source.getBlock(live.xCoord, live.yCoord, live.zCoord) != GregTechAPI.sBlockMachines)
            throw new IOException("原生现场控制器、世界或朝向已变化。");
    }

    private boolean fail(String reason) {
        failure = reason == null || reason.isEmpty() ? "NATIVE_SITE_INCOMPLETE" : reason;
        settings.setBoolean("siteKnown", false);
        settings.setInteger("siteUnknown", 1);
        settings.setString("siteLastCandidateFailure", failure);
        cells.clear();
        frozenCells = Collections.emptyList();
        complete = true;
        publishMetrics();
        trace("site.rejected");
        return true;
    }

    private void publishMetrics() {
        settings.setLong("siteNativeCalls", nativeCalls);
        settings.setLong("siteNativeCaptureCalls", captureCalls);
        settings.setLong("siteNativeCaptureNanos", captureNanos);
        settings.setLong("siteGeometryNanos", 0);
        settings.setLong("siteGeometryNativeCalls", 0);
        settings.setLong("siteAcceptanceNanos", validationNanos);
        settings.setLong("siteUniqueCells", cellReads);
        settings.setLong("siteCellReads", cellReads + validationReads);
        settings.setLong("siteTileNbtCaptures", tileNbtCaptures);
        settings.setInteger("siteMainCandidates", 0);
        settings.setInteger("siteSizeSearchCandidates", 0);
        settings.setInteger("siteFixedParameterConfigurations", proof == null ? 0 : 1);
    }

    private void trace(String stage) {
        if (HologramStockActionTrace.detailed()) HologramStockActionTrace.checkpoint(
            stage,
            displayRevision == null ? 0 : displayRevision,
            started,
            "native=" + nativeCalls
                + " cells="
                + cellReads
                + " checks="
                + validationReads
                + " tileNbt="
                + tileNbtCaptures
                + " members="
                + frozenCells.size()
                + " reason="
                + failure);
    }

    private static final class SceneCell {

        final Block block;
        final int meta;
        TileEntity original;
        final int machineId, direction;
        ItemStack item;
        NBTTagCompound display;
        private NBTTagCompound data;
        private boolean captured;
        private int ordinal = -1;
        private boolean visited;

        SceneCell(World source, int x, int y, int z) {
            block = source.getBlock(x, y, z);
            meta = source.getBlockMetadata(x, y, z);
            original = block.hasTileEntity(meta) ? source.getTileEntity(x, y, z) : null;
            machineId = original instanceof IGregTechTileEntity gt ? gt.getMetaTileID() : -1;
            direction = original instanceof IGregTechTileEntity gt ? gt.getFrontFacing()
                .ordinal() : -1;
            item = original instanceof IGregTechTileEntity gt ? HologramGtNativeItemState.sample(block, gt)
                : HologramBlockIdentity.materialStack(block, meta);
            display = original instanceof IGregTechTileEntity ? HologramDisplaySnapshot.projection(original) : null;
        }

        NBTTagCompound fullData() throws IOException {
            if (!captured) {
                data = original == null ? null : HologramNativeCapture.capture(original);
                captured = true;
            }
            return data;
        }

        void releaseEvidence() {
            original = null;
            item = null;
            display = null;
            data = null;
        }

        boolean current(World source, int x, int y, int z) {
            if (!source.blockExists(x, y, z)) return false;
            if (source.getBlock(x, y, z) != block || source.getBlockMetadata(x, y, z) != meta) return false;
            if (original == null) return !block.hasTileEntity(meta) || source.getTileEntity(x, y, z) == null;
            if (source.getTileEntity(x, y, z) != original) return false;
            if (!(original instanceof IGregTechTileEntity gt)) return true;
            return gt.getMetaTileID() == machineId && gt.getFrontFacing()
                .ordinal() == direction && HologramValues.same(item, HologramGtNativeItemState.sample(block, gt));
        }

        boolean matchesNotification(List<HologramNativeTargetPlan.Cell> cells, World source, int x, int y, int z) {
            if (original != null) return current(source, x, y, z);
            if (ordinal >= 0) return matchesDisplay(source, cells.get(ordinal), x, y, z);
            return !block.hasTileEntity(meta) && source.blockExists(x, y, z)
                && source.getBlock(x, y, z) == block
                && source.getBlockMetadata(x, y, z) == meta;
        }
    }

    NBTTagCompound settings() {
        return (NBTTagCompound) settings.copy();
    }

    Set<HologramNativeTargetPlan.Offset> footprint() {
        Set<HologramNativeTargetPlan.Offset> offsets = new LinkedHashSet<>();
        for (var cell : frozenCells) offsets.add(new HologramNativeTargetPlan.Offset(cell.dx(), cell.dy(), cell.dz()));
        return Collections.unmodifiableSet(offsets);
    }

    List<HologramNativeTargetPlan.Cell> siteCells() {
        return frozenCells;
    }

    /** Reuse the proved readset's coordinate index, now stripped of live world and tile references. */
    ReadSet takePriorCellLookup() {
        if (!complete || !accepted || scene == null) return null;
        var index = scene;
        scene = null;
        return new ReadSet(index, columns, frozenCells, mutableTiles, live, proof, !unknownTile);
    }

    static final class ReadSet implements HologramLocalControllerCapture.PriorCellLookup {

        final Long2ObjectLinkedOpenHashMap<SceneCell> index;
        final LongOpenHashSet columns;
        final List<HologramNativeTargetPlan.Cell> cells, tiles;
        final List<HologramNativeTargetPlan.Cell> originalCells;
        final Map<Integer, HologramNativeTargetPlan.Cell> paints;
        final HologramFormedStructure.Proof proof;
        final boolean knownPortableTiles;
        final NBTTagCompound controllerDisplay;
        final int x, y, z;

        ReadSet(Long2ObjectLinkedOpenHashMap<SceneCell> index, LongOpenHashSet columns,
            List<HologramNativeTargetPlan.Cell> cells, List<HologramNativeTargetPlan.Cell> tiles,
            BaseMetaTileEntity live, HologramFormedStructure.Proof proof, boolean knownPortableTiles) {
            this.index = index;
            this.columns = columns;
            this.cells = cells;
            originalCells = cells;
            paints = Collections.emptyMap();
            this.tiles = tiles;
            this.proof = proof;
            this.knownPortableTiles = knownPortableTiles;
            controllerDisplay = proof == null ? null : HologramDisplaySnapshot.projection(live);
            x = live.xCoord;
            y = live.yCoord;
            z = live.zCoord;
            columns.add(columnKey(x >> 4, z >> 4));
        }

        private ReadSet(ReadSet prior, Map<Integer, HologramNativeTargetPlan.Cell> changes) {
            index = prior.index;
            columns = prior.columns;
            proof = prior.proof;
            knownPortableTiles = prior.knownPortableTiles;
            controllerDisplay = prior.controllerDisplay;
            x = prior.x;
            y = prior.y;
            z = prior.z;
            originalCells = prior.originalCells;
            var updated = new java.util.HashMap<>(prior.paints);
            updated.putAll(changes);
            paints = Collections.unmodifiableMap(updated);
            cells = new java.util.AbstractList<>() {

                @Override
                public int size() {
                    return originalCells.size();
                }

                @Override
                public HologramNativeTargetPlan.Cell get(int ordinal) {
                    var changed = paints.get(ordinal);
                    return changed != null ? changed : originalCells.get(ordinal);
                }
            };
            var currentTiles = new ArrayList<>(prior.tiles);
            currentTiles.replaceAll(cell -> {
                var changed = changes.get(ordinal(cell));
                return changed == null ? cell : changed;
            });
            tiles = Collections.unmodifiableList(currentTiles);
        }

        ReadSet painted(Map<Integer, HologramNativeTargetPlan.Cell> changes) {
            return new ReadSet(this, changes);
        }

        private int ordinal(HologramNativeTargetPlan.Cell cell) {
            return index.get(CoordinatePacker.pack(x + cell.dx(), y + cell.dy(), z + cell.dz())).ordinal;
        }

        @Override
        public void subtract(HologramNativeMaterialDelta.Builder recovery, int dx, int dy, int dz) {
            int bx = x + dx, by = y + dy, bz = z + dz;
            if (!HologramNativePreviewWorld.packable(bx, by, bz)) return;
            SceneCell entry = index.get(CoordinatePacker.pack(bx, by, bz));
            if (entry != null && entry.ordinal >= 0) {
                var cell = cells.get(entry.ordinal);
                recovery.remove(false, cell.block(), cell.material(), -1);
            }
        }

        boolean changed(World world, int x, int y, int z, boolean column, boolean notification) {
            if (column) return columns.contains(columnKey(x, z));
            if (x == this.x && y == this.y && z == this.z) return !notification;
            if (!HologramNativePreviewWorld.packable(x, y, z)) return false;
            SceneCell cell = index.get(CoordinatePacker.pack(x, y, z));
            if (cell == null) return false;
            if (!notification) return true;
            if (cell.ordinal >= 0 && needsPortablePaint(cells.get(cell.ordinal), world, x, y, z) != null) return false;
            return !cell.matchesNotification(cells, world, x, y, z);
        }

        boolean displayCurrent(BaseMetaTileEntity controller) throws IOException {
            if (!knownPortableTiles) return formationCurrent(controller);
            var changes = currentPaints(controller);
            return changes != null && changes.isEmpty();
        }

        private boolean formationCurrent(BaseMetaTileEntity controller) throws IOException {
            return proof != null && controller.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine
                && proof.sameFormation(HologramFormedStructure.current(machine))
                && controllerDisplay.equals(HologramDisplaySnapshot.projection(controller));
        }

        Map<Integer, HologramNativeTargetPlan.Cell> currentPaints(BaseMetaTileEntity controller) throws IOException {
            if (!knownPortableTiles || !formationCurrent(controller)) return null;
            World world = controller.getWorldObj();
            Map<Integer, HologramNativeTargetPlan.Cell> result = Collections.emptyMap();
            for (var cell : tiles) {
                int bx = x + cell.dx(), by = y + cell.dy(), bz = z + cell.dz();
                if (matchesDisplay(world, cell, bx, by, bz)) continue;
                var paint = needsPortablePaint(cell, world, bx, by, bz);
                if (paint == null) return null;
                if (result.isEmpty()) result = new LinkedHashMap<>();
                result.put(
                    ordinal(cell),
                    new HologramNativeTargetPlan.Cell(
                        cell.dx(),
                        cell.dy(),
                        cell.dz(),
                        cell.block(),
                        cell.metadata(),
                        cell.material(),
                        cell.facing(),
                        paint,
                        HologramNativeCapture.capture(world.getTileEntity(bx, by, bz)),
                        cell.element(),
                        cell.trigger(),
                        cell.requiredAir()));
            }
            return result;
        }

        /** The native formation revision still owns membership. Only paint may differ on this path. */
        private NBTTagCompound needsPortablePaint(HologramNativeTargetPlan.Cell cell, World world, int x, int y,
            int z) {
            var previous = cell.display();
            if (proof == null || previous == null
                || !world.blockExists(x, y, z)
                || world.getBlock(x, y, z) != cell.block()
                || world.getBlockMetadata(x, y, z) != cell.metadata()
                || !(world.getTileEntity(x, y, z) instanceof IGregTechTileEntity tile)
                || !(tile.getMetaTileEntity() instanceof MTEHatch)) return null;
            try {
                if (cell.material() == null
                    || !HologramValues.same(cell.material(), HologramGtNativeItemState.sample(cell.block(), tile)))
                    return null;
                var display = HologramDisplaySnapshot.projection((TileEntity) tile);
                if (!display.hasKey("color", 3) || !previous.hasKey("color", 3)
                    || display.getInteger("color") == previous.getInteger("color")) return null;
                NBTTagCompound expected = (NBTTagCompound) previous.copy();
                expected.setInteger("color", display.getInteger("color"));
                return display.equals(expected) ? display : null;
            } catch (RuntimeException | LinkageError unavailable) {
                return null;
            }
        }
    }

    private static boolean matchesDisplay(World world, HologramNativeTargetPlan.Cell cell, int x, int y, int z) {
        if (!world.blockExists(x, y, z) || world.getBlock(x, y, z) != cell.block()
            || world.getBlockMetadata(x, y, z) != cell.metadata()) return false;
        if (!cell.block()
            .hasTileEntity(cell.metadata())) return true;
        if (!(world.getTileEntity(x, y, z) instanceof IGregTechTileEntity tile) || cell.material() == null)
            return false;
        var display = cell.display();
        try {
            return tile.getMetaTileID() == cell.material()
                .getItemDamage() && display != null
                && display.equals(HologramDisplaySnapshot.projection((TileEntity) tile))
                && HologramValues.same(cell.material(), HologramGtNativeItemState.sample(cell.block(), tile));
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    NBTTagCompound takeDisplaySnapshot(NBTTagCompound settings) throws IOException {
        if (!complete || !accepted || readsetChanged || !this.settings.getBoolean("siteKnown") || snapshot == null)
            throw new IOException("NATIVE_SITE_DISPLAY_NOT_PROVED");
        var display = snapshot.finish(settings);
        snapshot = null;
        return display;
    }

    @Override
    public void close() {
        closed = true;
        synchronized (OPEN_DISPLAYS) {
            var active = OPEN_DISPLAYS.get(source);
            if (active != null && active.remove(this) && active.isEmpty()) OPEN_DISPLAYS.remove(source);
            displaysOpen = !OPEN_DISPLAYS.isEmpty();
        }
        pieces = null;
        memberCursor = null;
        validation = null;
        snapshot = null;
        if (scene != null) scene.clear();
    }
}
