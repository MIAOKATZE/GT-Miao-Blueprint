// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChunkCoordinates;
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

/** Native membership ground truth for explicitly invoked center fixtures. */
final class HologramTestLabSitePlan implements AutoCloseable {

    @com.github.bsideup.jabel.Desugar
    private record Piece(String name, int a, int b, int c) {}

    private final BaseMetaTileEntity live;
    private final World source;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final ExtendedFacing facing;
    private final NBTTagCompound settings;
    private final NBTTagCompound controllerConfiguration = new NBTTagCompound();
    private final Long2ObjectLinkedOpenHashMap<SceneCell> scene = new Long2ObjectLinkedOpenHashMap<>();
    private final HologramNativeExecutionRows cells = new HologramNativeExecutionRows();
    private final NBTTagList hatches = new NBTTagList();
    private final Map<IStructureElement<?>, Boolean> optionalWater = new IdentityHashMap<>();
    private List<HologramNativeTargetPlan.Cell> frozenCells = Collections.emptyList();
    private HologramFormedStructure.Proof proof;
    private Iterator<Piece> pieces;
    private ItemStack trigger;
    private int nonAir;
    private long cellReads, validationReads, tileNbtCaptures, nativeCalls;
    private long captureNanos, validationNanos;
    private boolean closed, complete;
    private String failure = "";

    private HologramTestLabSitePlan(BaseMetaTileEntity live, NBTTagCompound requested) throws IOException {
        if (live == null || !(live.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>found))
            throw new IOException("控制器不支持原生成员读取。");
        this.live = live;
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

    static HologramTestLabSitePlan begin(BaseMetaTileEntity live, NBTTagCompound requested) throws IOException {
        return new HologramTestLabSitePlan(live, requested);
    }

    boolean advance(long deadline) throws IOException {
        if (closed) throw new IOException("The Testlab source observation is closed");
        if (complete) return true;
        if (System.nanoTime() >= deadline) return false;
        requireIdentity();
        try {
            if (pieces == null) beginReading();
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
            if (scene.isEmpty()) return fail("NATIVE_SITE_FORMATION_EMPTY");
            if (!proof.sameFormation(HologramFormedStructure.current(machine)))
                return fail("NATIVE_SITE_FORMATION_CHANGED");
            if (proof.portCount() >= 0 && hatches.tagCount() != proof.portCount())
                return fail("NATIVE_SITE_FORMATION_PORTS_OUTSIDE_LAYOUT");
            return finish();
        } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            return fail(
                unsupported.getMessage() == null ? unsupported.getClass()
                    .getSimpleName() : unsupported.getMessage());
        }
    }

    private void beginReading() throws IOException, ReflectiveOperationException {
        if (!machine.mMachine) throw new IOException("NATIVE_SITE_UNFORMED");
        long start = System.nanoTime();
        proof = HologramFormedStructure.current(machine);
        Set<Piece> layout = new LinkedHashSet<>();
        BiConsumer<String, ChunkCoordinates> addPiece = (name, origin) -> {
            if (name == null || name.isEmpty()
                || origin == null
                || !layout.add(new Piece(name, origin.posX, origin.posY, origin.posZ)))
                throw new IllegalArgumentException("NATIVE_SITE_FORMATION_INVALID_PIECE");
        };
        var result = (NBTTagCompound) machine.getClass()
            .getMethod("visitFormedStructure", BiConsumer.class)
            .invoke(machine, addPiece);
        if (result == null || result.getLong("revision") != proof.revision() || layout.isEmpty())
            throw new IOException("NATIVE_SITE_FORMATION_CHANGED");
        pieces = layout.iterator();
        captureNanos += System.nanoTime() - start;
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
        captureConfiguration();
        trigger = HologramNativeTargetPlan.canonicalTrigger(proof.main(), proof.channels());
    }

    private void captureConfiguration() throws IOException {
        HologramNativeConfiguration.capture(live, null, controllerConfiguration);
        settings.setTag("siteControllerConfiguration", controllerConfiguration.copy());
        settings
            .setBoolean("siteControllerCopyRequiresPlayer", machine instanceof gregtech.api.interfaces.IDataCopyable);
    }

    private boolean finish() throws IOException {
        if (!machine.mMachine || !HologramNativeConfiguration.matches(live, null, controllerConfiguration))
            return fail("NATIVE_SITE_CONTROLLER_CHANGED");
        settings.setTag("nativeHatchChoices", hatches);
        settings.setBoolean("siteKnown", true);
        settings.setInteger("siteUnknown", 0);
        settings.setInteger("siteNonAir", nonAir);
        settings.setInteger("siteFootprintCells", cells.size());
        frozenCells = cells.view();
        complete = true;
        publishMetrics();
        return true;
    }

    private <T> void readPiece(IStructureDefinition<T> definition, T context, Piece piece) throws IOException {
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
    private void readPiece(Piece piece) throws IOException {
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
        return true;
    }

    private void publishMetrics() {
        settings.setLong("siteNativeCalls", nativeCalls);
        settings.setLong("siteNativeCaptureCalls", 0);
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

    boolean readCell(int x, int y, int z) {
        return scene.containsKey(CoordinatePacker.pack(x, y, z));
    }

    @Override
    public void close() {
        closed = true;
        pieces = null;
        scene.clear();
    }
}
