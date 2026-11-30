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
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IItemSource;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.api.threads.RunnableMachineUpdate;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** One native membership capture, or one publicly identified center layout. Never searches tool parameters. */
final class HologramNativeSitePlan implements AutoCloseable {

    private static final ThreadLocal<HologramNativeSitePlan> ACTIVE = new ThreadLocal<>();
    private static final Map<World, Set<HologramNativeSitePlan>> OPEN_DISPLAYS = new IdentityHashMap<>();
    private static volatile boolean displaysOpen;
    private static final IItemSource NO_MATERIALS = (predicate, simulate, count) -> {
        throw new IllegalStateException("NATIVE_SITE_CENTER_LAYOUT_REJECTED");
    };

    private final BaseMetaTileEntity live;
    private final Thread thread = Thread.currentThread();
    private final World source;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final ExtendedFacing facing;
    private final NBTTagCompound settings;
    private final NBTTagCompound controllerConfiguration = new NBTTagCompound();
    private final Long displayRevision;
    private HologramNativeSiteSnapshot snapshot;
    private final Map<HologramNativeTargetPlan.Offset, IStructureElement<?>> members = new LinkedHashMap<>();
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
    private HologramOreCenterSiteAccess.State center;
    private BaseMetaTileEntity candidate;
    private SiteWorld mirror;
    private ISurvivalConstructable constructable;
    private ISurvivalBuildEnvironment acceptance;
    private ItemStack trigger;
    private int phase, nativeRounds, nonAir;
    private long cellReads, validationReads, tileNbtCaptures, nativeCalls, captureCalls;
    private long captureNanos, acceptanceNanos;
    private boolean closed, complete, accepted;
    private boolean unknownTile;
    private volatile boolean readsetChanged;
    private String failure = "";

    static HologramNativeSitePlan begin(BaseMetaTileEntity live, NBTTagCompound requested) throws IOException {
        return new HologramNativeSitePlan(live, requested, null);
    }

    static HologramNativeSitePlan beginDisplay(BaseMetaTileEntity live, NBTTagCompound requested, long revision)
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
                    if (HologramOreCenterSiteAccess.supports(machine)) {
                        center = HologramOreCenterSiteAccess.read(live);
                        settings.setInteger("main", center.main());
                        var channels = new NBTTagCompound();
                        channels.setInteger("ore_center_sectors", center.sectorCount());
                        settings.setTag("channels", channels);
                        settings.setBoolean("siteMainRecovered", true);
                        settings.setBoolean("siteInheritedParameters", false);
                        settings.setInteger("siteNativeSectorMask", center.mask());
                        captureConfiguration();
                        trigger = HologramNativeTargetPlan
                            .canonicalTrigger(settings.getInteger("main"), settings.getCompoundTag("channels"));
                        startAcceptance();
                        phase = 3;
                    } else {
                        long start = System.nanoTime();
                        HologramNativeSiteCapture.Result captured;
                        try {
                            captureCalls++;
                            captured = HologramNativeSiteCapture.capture(live);
                        } finally {
                            captureNanos += System.nanoTime() - start;
                        }
                        if (!captured.complete() || !machine.mMachine) return fail(
                            captured.failure()
                                .isEmpty() ? "NATIVE_SITE_MEMBERS_UNAVAILABLE" : captured.failure());
                        for (var entry : captured.elements()
                            .entrySet()) addMember(entry.getKey(), entry.getValue());
                        if (members.isEmpty()) return fail("NATIVE_SITE_NO_MEMBERS");
                        captureConfiguration();
                        trigger = HologramNativeTargetPlan
                            .canonicalTrigger(settings.getInteger("main"), settings.getCompoundTag("channels"));
                        accepted = true;
                        memberCursor = members.entrySet()
                            .iterator();
                        phase = 1;
                    }
                } else if (phase == 3) {
                    if (!advanceAcceptance(deadline)) return false;
                    if (!accepted) return fail("NATIVE_SITE_CENTER_LAYOUT_REJECTED");
                    if (scene.isEmpty()) return fail("NATIVE_SITE_CENTER_EMPTY_LAYOUT");
                    if (displayRevision != null)
                        snapshot = new HologramNativeSiteSnapshot(live, scene.size(), displayRevision);
                    // GTSR's reviewed survival cursor reads only the selected layout's current coordinate.
                    // The final accepted readset is the layout, including actual substituted ports.
                    validation = scene.long2ObjectEntrySet()
                        .fastIterator();
                    phase = 2;
                } else if (phase == 1) {
                    if (displayRevision != null && snapshot == null)
                        snapshot = new HologramNativeSiteSnapshot(live, members.size(), displayRevision);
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
                        if (center != null && (x != live.xCoord || y != live.yCoord || z != live.zCoord))
                            collect(x - live.xCoord, y - live.yCoord, z - live.zCoord, null, actual);
                        actual.releaseEvidence();
                    }
                    if (validation.hasNext()) return false;
                    validation = null;
                    if (!machine.mMachine || !HologramNativeConfiguration.matches(live, null, controllerConfiguration))
                        return fail("NATIVE_SITE_CONTROLLER_CHANGED");
                    if (center != null) {
                        if (!center.equals(HologramOreCenterSiteAccess.read(live)))
                            return fail("NATIVE_SITE_CENTER_STATUS_CHANGED");
                        if (center.includesPortCount() && hatches.tagCount() != center.ports())
                            return fail("NATIVE_SITE_CENTER_PORTS_OUTSIDE_LAYOUT");
                    }
                    materialEvidence.publish(settings);
                    if (center == null) settings.setTag(
                        "channels",
                        settings.getCompoundTag("siteChannels")
                            .copy());
                    settings.setTag("nativeHatchChoices", hatches);
                    settings.setBoolean("siteKnown", accepted);
                    settings.setInteger("siteUnknown", 0);
                    settings.setInteger("siteNonAir", nonAir);
                    settings.setInteger("siteFootprintCells", cells.size());
                    // Collection ends permanently here. The baseline and display can borrow the frozen list.
                    frozenCells = Collections.unmodifiableList(cells);
                    complete = true;
                    publishMetrics();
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

    private BaseMetaTileEntity fresh() throws IOException {
        var fresh = HologramNativeTargetPlan.freshController(live.getMetaTileID(), facing, controllerConfiguration);
        fresh.xCoord = live.xCoord;
        fresh.yCoord = live.yCoord;
        fresh.zCoord = live.zCoord;
        return fresh;
    }

    private void addMember(HologramNativeTargetPlan.Offset at, IStructureElement<?> element) throws IOException {
        if (at.x() == 0 && at.y() == 0 && at.z() == 0) return;
        if (members.size() >= HologramBlueprintLimits.MAX_CELLS && !members.containsKey(at))
            throw new IOException("NATIVE_SITE_MEMBER_LIMIT");
        members.putIfAbsent(at, element);
    }

    private void startAcceptance() throws IOException {
        candidate = fresh();
        mirror = HologramResourceWorld.create(() -> new SiteWorld(candidate));
        candidate.setWorldObj(mirror);
        IConstructable nativeConstructable = HologramStructureDiscovery
            .localConstructable(candidate, candidate.getMetaTileEntity(), facing);
        if (!(nativeConstructable instanceof ISurvivalConstructable survival))
            throw new IOException("NATIVE_SITE_CENTER_NO_ACCEPTANCE");
        constructable = survival;
        // StructureLib obtains the actor when creating its walker and the source before each visit.
        // Block material access itself is denied, while already accepted native cells may be read.
        acceptance = ISurvivalBuildEnvironment.create(NO_MATERIALS, new HologramProjectorSimulation.Actor(mirror));
    }

    private boolean advanceAcceptance(long deadline) {
        while (System.nanoTime() < deadline) {
            if (++nativeRounds > 2000) return true;
            boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
            HologramNativeSitePlan previous = ACTIVE.get();
            long start = System.nanoTime();
            try {
                RunnableMachineUpdate.setCurrentThreadEnabled(false);
                ACTIVE.set(this);
                nativeCalls++;
                int result = constructable.survivalConstruct(trigger.copy(), 4096, acceptance);
                if (mirror.rejected || result < -1 || result > 0 || result == 0 && mirror.placementAttempted)
                    return true;
                if (result == -1) {
                    accepted = true;
                    return true;
                }
            } finally {
                acceptanceNanos += System.nanoTime() - start;
                if (previous == null) ACTIVE.remove();
                else ACTIVE.set(previous);
                RunnableMachineUpdate.setCurrentThreadEnabled(updates);
            }
        }
        return false;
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
        if (displayRevision != null) columns.add(columnKey(x >> 4, z >> 4));
        cellReads++;
        return found;
    }

    private void collect(int dx, int dy, int dz, IStructureElement<?> element, SceneCell actual) throws IOException {
        boolean requiredAir = actual.block == Blocks.air && HologramElementCatalog.nativeAir(element);
        // Successful optional visits stay in the readset, without granting material/removal targets.
        // Null center declarations retain their already accepted native geometry semantics.
        if (actual.block == Blocks.air && !requiredAir && !(center != null && element == null)) return;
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
        releaseNative();
        return true;
    }

    private void publishMetrics() {
        settings.setLong("siteNativeCalls", nativeCalls);
        settings.setLong("siteNativeCaptureCalls", captureCalls);
        settings.setLong("siteNativeCaptureNanos", captureNanos);
        settings.setLong("siteGeometryNanos", 0);
        settings.setLong("siteGeometryNativeCalls", 0);
        settings.setLong("siteAcceptanceNanos", acceptanceNanos);
        settings.setLong("siteUniqueCells", cellReads);
        settings.setLong("siteCellReads", cellReads + validationReads);
        settings.setLong("siteTileNbtCaptures", tileNbtCaptures);
        settings.setInteger("siteMainCandidates", 0);
        settings.setInteger("siteSizeSearchCandidates", 0);
        settings.setInteger("siteFixedParameterConfigurations", center == null ? 0 : 1);
    }

    // Existing placement instrumentation remains scoped to the one center acceptance mirror.
    static void placementAttempt(World world) {
        var active = ACTIVE.get();
        if (active != null && world == active.mirror) active.mirror.placementAttempted = true;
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

    private final class SiteWorld extends HologramResourceWorld {

        private final BaseMetaTileEntity anchor;
        private final Map<Long, TileEntity> copies = new LinkedHashMap<>();
        private boolean placementAttempted, rejected;

        SiteWorld(BaseMetaTileEntity anchor) {
            super(GregTechAPI.sBlockMachines, 0);
            this.anchor = anchor;
            tile = anchor;
        }

        private boolean anchor(int x, int y, int z) {
            return x == live.xCoord && y == live.yCoord && z == live.zCoord;
        }

        private SceneCell at(int x, int y, int z) {
            try {
                return read(x, y, z);
            } catch (IOException unavailable) {
                throw new IllegalStateException(unavailable);
            }
        }

        @Override
        boolean previewChunkExists(int x, int z) {
            return source.getChunkProvider()
                .chunkExists(x, z);
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return source.blockExists(x, y, z);
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            return at(x, y, z).block;
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            return at(x, y, z).meta;
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            if (anchor(x, y, z)) return anchor;
            SceneCell actual = at(x, y, z);
            if (actual.original == null) return null;
            long key = CoordinatePacker.pack(x, y, z);
            if (!copies.containsKey(key)) {
                try {
                    if (!actual.captured) tileNbtCaptures++;
                    var data = actual.fullData();
                    TileEntity copy = actual.block.createTileEntity(this, actual.meta);
                    if (copy == null || copy == actual.original) throw new IOException("NATIVE_SITE_TILE_FACTORY");
                    copy.setWorldObj(this);
                    copy.readFromNBT((NBTTagCompound) data.copy());
                    copy.setWorldObj(this);
                    copies.put(key, copy);
                } catch (IOException unsupported) {
                    throw new IllegalStateException(unsupported);
                }
            }
            return copies.get(key);
        }

        @Override
        public boolean setBlock(int x, int y, int z, Block block, int meta, int flags) {
            SceneCell actual = at(x, y, z);
            if (actual.block != block || actual.meta != meta) rejected = true;
            return !rejected;
        }

        @Override
        public boolean setBlockMetadataWithNotify(int x, int y, int z, int meta, int flags) {
            rejected |= at(x, y, z).meta != meta;
            return !rejected;
        }

        @Override
        public void setTileEntity(int x, int y, int z, TileEntity tile) {
            rejected = true;
        }

        @Override
        public void removeTileEntity(int x, int y, int z) {
            rejected = true;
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
        return new ReadSet(
            index,
            columns,
            frozenCells,
            mutableTiles,
            live,
            unknownTile || !HologramOreCenterSiteAccess.stablePorts(machine) ? null : center);
    }

    static final class ReadSet implements HologramLocalControllerCapture.PriorCellLookup {

        final Long2ObjectLinkedOpenHashMap<SceneCell> index;
        final LongOpenHashSet columns;
        final List<HologramNativeTargetPlan.Cell> cells, tiles;
        final List<HologramNativeTargetPlan.Cell> originalCells;
        final Map<Integer, HologramNativeTargetPlan.Cell> paints;
        final HologramOreCenterSiteAccess.State center;
        final NBTTagCompound controllerDisplay;
        final int x, y, z;

        ReadSet(Long2ObjectLinkedOpenHashMap<SceneCell> index, LongOpenHashSet columns,
            List<HologramNativeTargetPlan.Cell> cells, List<HologramNativeTargetPlan.Cell> tiles,
            BaseMetaTileEntity live, HologramOreCenterSiteAccess.State center) {
            this.index = index;
            this.columns = columns;
            this.cells = cells;
            originalCells = cells;
            paints = Collections.emptyMap();
            this.tiles = tiles;
            this.center = center;
            controllerDisplay = center == null ? null : HologramDisplaySnapshot.projection(live);
            x = live.xCoord;
            y = live.yCoord;
            z = live.zCoord;
            columns.add(columnKey(x >> 4, z >> 4));
        }

        private ReadSet(ReadSet prior, Map<Integer, HologramNativeTargetPlan.Cell> changes) {
            index = prior.index;
            columns = prior.columns;
            center = prior.center;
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
            var changes = currentPaints(controller);
            return changes != null && changes.isEmpty();
        }

        Map<Integer, HologramNativeTargetPlan.Cell> currentPaints(BaseMetaTileEntity controller) throws IOException {
            if (center == null || !center.equals(HologramOreCenterSiteAccess.read(controller))
                || !controllerDisplay.equals(HologramDisplaySnapshot.projection(controller))) return null;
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

        /** The reviewed center decides membership by native port identity. Only paint may differ on this fast path. */
        private NBTTagCompound needsPortablePaint(HologramNativeTargetPlan.Cell cell, World world, int x, int y,
            int z) {
            var previous = cell.display();
            if (center == null || previous == null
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

    private void releaseNative() {
        candidate = null;
        mirror = null;
        constructable = null;
        acceptance = null;
    }

    @Override
    public void close() {
        closed = true;
        if (displayRevision != null) synchronized (OPEN_DISPLAYS) {
            var active = OPEN_DISPLAYS.get(source);
            if (active != null && active.remove(this) && active.isEmpty()) OPEN_DISPLAYS.remove(source);
            displaysOpen = !OPEN_DISPLAYS.isEmpty();
        }
        releaseNative();
        memberCursor = null;
        validation = null;
        snapshot = null;
        if (scene != null) scene.clear();
        members.clear();
    }
}
