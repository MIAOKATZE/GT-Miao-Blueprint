// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.apache.commons.lang3.tuple.Pair;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.StructureEvent.StructureElementVisitedEvent;
import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Confirmation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Projection;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import cpw.mods.fml.common.eventhandler.Event;
import cpw.mods.fml.common.eventhandler.EventBus;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.IEventListener;
import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchEnergy;
import gregtech.api.metatileentity.implementations.MTEHatchInput;
import gregtech.api.metatileentity.implementations.MTEHatchMaintenance;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.api.structure.StructureChecker;
import gregtech.api.structure.error.StructureError;
import gregtech.api.util.GTStructureUtility;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.misc.GTStructureChannels;
import gregtech.common.tileentities.machines.multi.MTEDistillationTower;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Standalone native tower contract. The real tower's static definition binds this process's casing registry. */
public final class HologramNativeTopologyRegression {

    private static final int TOWER = 32640, INPUT = 32641, ENERGY = 32642, MAINTENANCE = 32643, OUTPUT = 32644;
    private static final int REBUILT = 32645;
    private static final int ANCHOR_Y = 128;
    private static final ExtendedFacing FACING = ExtendedFacing.NORTH_NORMAL_NONE;

    private HologramNativeTopologyRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramNativeTopologyRegression.class, args)) return;
        Thread.currentThread()
            .setName("Server thread");
        HologramNativeSavedWorldRegression.withOfflineRegistries(() -> {
            try {
                verify();
            } catch (Exception failure) {
                throw new AssertionError("native distillation topology", failure);
            }
        });
        System.out.println("HologramNativeTopologyRegression PASS");
    }

    private static void verify() throws Exception {
        var unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        var proxy = (gregtech.common.GTProxy) unsafe.allocateInstance(gregtech.common.GTProxy.class);
        var preferences = gregtech.common.GTProxy.class.getDeclaredField("mClientPrefernces");
        preferences.setAccessible(true);
        preferences.set(proxy, new java.util.concurrent.ConcurrentHashMap<>());
        var previousProxy = gregtech.GTMod.proxy;
        gregtech.GTMod.proxy = proxy;
        var hint = com.gtnewhorizon.structurelib.StructureLib.class.getDeclaredField("blockHint");
        hint.setAccessible(true);
        hint.set(null, Blocks.glass);
        GregTechAPI.sBlockCasings4 = Blocks.stonebrick;
        var machines = new Block(Material.iron) {

            @Override
            public boolean hasTileEntity(int meta) {
                return true;
            }

            @Override
            public TileEntity createTileEntity(World world, int meta) {
                return new BaseMetaTileEntity();
            }
        };
        int id = 4094;
        while (Block.blockRegistry.containsId(id) || Item.itemRegistry.containsId(id)) id--;
        Block.blockRegistry.addObject(id, "gtmb:native_topology_test_machine", machines);
        Item.itemRegistry.addObject(id, "gtmb:native_topology_test_machine", new ItemMachines(machines));
        GregTechAPI.sBlockMachines = machines;
        TileEntity.addMapping(BaseMetaTileEntity.class, "gtmb:native_topology_test_machine");
        var description = new String[0];
        var textures = new ITexture[0][][];
        prototype(TOWER, new TrackedTower());
        prototype(REBUILT, new RebuildingMachine());
        prototype(INPUT, new MTEHatchInput("native_topology_input", 1, description, textures));
        prototype(ENERGY, new MTEHatchEnergy("native_topology_energy", 1, description, textures));
        prototype(MAINTENANCE, new MTEHatchMaintenance("native_topology_maintenance", 1, description, textures, false));
        prototype(OUTPUT, new MTEHatchOutput("native_topology_output", 1, description, textures));

        var busId = EventBus.class.getDeclaredField("busID");
        busId.setAccessible(true);
        int bus = busId.getInt(MinecraftForge.EVENT_BUS);
        var list = new Event().getListenerList();
        // The vanilla test bootstrap does not transform Forge event listener lists.
        IEventListener visits = event -> {
            if (event instanceof StructureElementVisitedEvent visit) HologramProjectorSimulation.visited(visit);
        };
        list.register(bus, EventPriority.NORMAL, visits);
        try {
            checkTower();
            checkRebuiltDefinition(unsafe);
        } finally {
            list.unregister(bus, visits);
            gregtech.GTMod.proxy = previousProxy;
        }
    }

    private static void checkRebuiltDefinition(sun.misc.Unsafe unsafe) throws Exception {
        var world = HologramLoadedFixtureWorld.create(unsafe, 0, 0);
        var chunks = HologramFormedMember.loadedIndex(world);
        // A recovered GTSR center carries its own item data but no GT power-panel ceiling.
        var dropped = new NBTTagCompound();
        dropped.setIntArray("CenterModules", new int[0]);
        var machine = (RebuildingMachine) HologramDetachedController.create(REBUILT, FACING, dropped);
        var base = (BaseMetaTileEntity) machine.getBaseMetaTileEntity();
        SimpleAssert.eq(0, machine.getPowerPanelMaxParallel(), "GT reads an absent item ceiling as zero");
        seed(world, chunks, 0, ANCHOR_Y, 0, GregTechAPI.sBlockMachines, 0, base);
        machine.mMachine = true;
        machine.mStructureChanged = false;
        machine.tracker.begin();
        machine.tracker.checked("main", 0, 0, 0);
        machine.tracker.finish(true, FACING);
        var layout = HologramFormedStructure.layout(machine);
        int builds = machine.builds;
        for (int i = 0; i < 100; i++) SimpleAssert.that(layout.current(machine), "equivalent stock proof remains live");
        SimpleAssert.eq(builds, machine.builds, "work slices never rebuild the live definition");
        layout.requireDefinition(machine);
        machine.shift = true;
        try {
            layout.requireDefinition(machine);
            throw new AssertionError("same piece name and generated skip character concealed a moved structure");
        } catch (IOException changed) {
            SimpleAssert
                .eq(HologramFormedStructure.CHANGED_FOOTPRINT, changed.getMessage(), "check navigation offsets");
        }
        machine.shift = false;
        var offsets = new int[4][3];
        for (int i = 0; i < offsets.length; i++) FACING.getWorldOffset(new int[] { i + 1, 0, 0 }, offsets[i]);
        for (int tier = 1; tier <= 2; tier++) {
            var blocks = new Block[] { tier == 1 ? Blocks.brick_block : Blocks.iron_block,
                tier == 1 ? Blocks.stonebrick : Blocks.gold_block, Blocks.stained_glass, Blocks.stained_glass };
            int[] metas = { 0, 0, 4, 8 };
            for (int i = 0; i < offsets.length; i++)
                seed(world, chunks, offsets[i][0], ANCHOR_Y, offsets[i][2], blocks[i], metas[i], null);
            for (int edit = 0; edit <= 4; edit++) {
                boolean demolition = edit == 0;
                boolean main = edit == 4;
                Map<String, Integer> channels = new java.util.HashMap<>();
                if ((edit & 1) != 0) channels.put("machine_casing", 2);
                if ((edit & 2) != 0) channels.put("glass", 14);
                var operation = demolition ? Operation.DEMOLISH : Operation.REPLACE;
                var request = new HologramStockNativeEntry.Intent(
                    new Key(UUID.randomUUID(), 1),
                    0,
                    ANCHOR_Y,
                    0,
                    2,
                    0,
                    FACING.ordinal(),
                    main ? 2 : 1,
                    main,
                    false,
                    1,
                    new Projection(REBUILT, operation, channels, Collections.emptyList(), 0, 1));
                try (var preparation = new HologramFormedActionPreparation(
                    base,
                    machine,
                    request,
                    new NBTTagCompound())) {
                    while (!preparation.advance(Long.MAX_VALUE)) {}
                    SimpleAssert.eq(0, machine.getPowerPanelMaxParallel(), "preparation leaves the live ceiling alone");
                    if (demolition) {
                        var plan = preparation.demolition();
                        SimpleAssert.eq(
                            5,
                            plan.members()
                                .size(),
                            "rebuilt source admits only the four parts and anchor");
                        plan.requireFirstWrite(machine);
                        machine.rename = true;
                        try {
                            plan.requireFirstWrite(machine);
                            throw new AssertionError("changed channel admitted before demolition");
                        } catch (IOException changed) {
                            SimpleAssert.eq(HologramFormedStructure.CHANGED_FOOTPRINT, changed.getMessage(), "channel");
                        }
                        machine.rename = false;
                        continue;
                    }
                    var plan = preparation.replacement();
                    boolean casing = tier == 1 && (main || channels.containsKey("machine_casing"));
                    boolean glass = main || channels.containsKey("glass");
                    SimpleAssert.eq(
                        (casing ? 2 : 0) + (glass ? 2 : 0),
                        preparation.rows()
                            .size(),
                        "exact edits only");
                    for (int i = 0; i < offsets.length; i++) {
                        var expected = (i < 2 ? casing : glass) ? HologramNativeReplacementPlan.Action.REPLACE
                            : HologramNativeReplacementPlan.Action.RETAIN;
                        SimpleAssert.eq(expected, plan.action(offsets[i][0], ANCHOR_Y, offsets[i][2]), "channel scope");
                        SimpleAssert.eq(blocks[i], world.getBlock(offsets[i][0], ANCHOR_Y, offsets[i][2]), "no writes");
                        SimpleAssert.eq(
                            metas[i],
                            world.getBlockMetadata(offsets[i][0], ANCHOR_Y, offsets[i][2]),
                            "the source keeps its actual tier");
                    }
                    for (var cell : preparation.rows()) if (cell.block() == Blocks.stained_glass)
                        SimpleAssert.eq(main ? 1 : 13, cell.metadata(), "master fallback or explicit glass index 14");
                    plan.requireFirstWrite();
                    machine.swap = true;
                    try {
                        plan.requireFirstWrite();
                        throw new AssertionError("changed material table admitted under the same shape");
                    } catch (IOException changed) {
                        SimpleAssert.eq(HologramFormedStructure.CHANGED_FOOTPRINT, changed.getMessage(), "stale tiers");
                    }
                    machine.swap = false;
                }
            }
        }
        machine.tracker.begin();
        machine.tracker.finish(false, FACING);
        SimpleAssert.that(!layout.current(machine), "loss of native proof retires the frozen layout");
    }

    /** Two material families on one channel and independent, mixed glass behind a GT trigger transform. */
    private static final class RebuildingMachine extends MTEDistillationTower
        implements HologramFormedStructure.Tracked {

        private final HologramFormedStructure.Tracker tracker = new HologramFormedStructure.Tracker();
        private int builds;
        private boolean shift, swap, rename;

        RebuildingMachine() {
            super("native_topology_rebuilt");
        }

        @Override
        public IMetaTileEntity newMetaEntity(IGregTechTileEntity tile) {
            return new RebuildingMachine();
        }

        @Override
        public HologramFormedStructure.Tracker gtmbFormationTracker() {
            return tracker;
        }

        @Override
        public IStructureDefinition<MTEDistillationTower> getStructureDefinition() {
            builds++;
            var glass = new ArrayList<Pair<Block, Integer>>();
            for (int meta = 0; meta < 14; meta++) glass.add(Pair.of(Blocks.stained_glass, meta));
            var casing = tiered(Blocks.brick_block, swap ? Blocks.dirt : Blocks.iron_block);
            var gear = tiered(Blocks.stonebrick, Blocks.gold_block);
            var glazing = StructureUtility.<MTEDistillationTower, Integer>ofBlocksTiered(
                (block, meta) -> block == Blocks.stained_glass ? meta : null,
                glass,
                -1,
                (t, m) -> {},
                t -> -1);
            return StructureDefinition.<MTEDistillationTower>builder()
                .addShape("main", new String[][] { { shift ? "~ ABCC" : "~ABCC" } })
                .addElement(
                    'A',
                    StructureUtility.withChannel(
                        "machine_casing",
                        StructureUtility.ofChain(StructureUtility.onElementPass(t -> {}, casing))))
                .addElement('B', StructureUtility.withChannel(rename ? "gear" : "machine_casing", gear))
                .addElement(
                    'C',
                    GTStructureUtility.triggerItemTransform(
                        ItemStack::copy,
                        StructureUtility.withChannel("glass", StructureUtility.lazy(t -> glazing))))
                .build();
        }

        private static IStructureElement<MTEDistillationTower> tiered(Block low, Block high) {
            return StructureUtility.ofBlocksTiered(
                (block, meta) -> block == low ? Integer.valueOf(1) : block == high ? Integer.valueOf(2) : null,
                java.util.Arrays.asList(Pair.of(low, 0), Pair.of(high, 0)),
                -1,
                (t, m) -> {},
                t -> -1);
        }

        @Override
        public void checkMachine(IGregTechTileEntity tile, ItemStack stack, List<StructureError> errors) {
            if (checkPiece("main", 0, 0, 0, errors)) HologramFormedStructure.recordDetachedPiece(this, "main", 0, 0, 0);
        }

        @Override
        public int survivalConstruct(ItemStack stack, int budget, ISurvivalBuildEnvironment env) {
            // Relay the ChannelDataAccessor return hook absent in the headless test bootstrap.
            for (String key : new String[] { "machine_casing", "glass" })
                HologramChannelTrace.record(stack, key, ChannelDataAccessor.withChannel(stack, key).stackSize, 1);
            buildPiece("main", stack, false, 0, 0, 0);
            return -1;
        }
    }

    private static void checkTower() throws Exception {
        var source = HologramNativeTargetPlan.freshController(TOWER, FACING);
        var tower = (MTEDistillationTower) source.getMetaTileEntity();
        var trigger = HologramNativeTargetPlan.canonicalTrigger(4, new NBTTagCompound());
        try (var original = new HologramNativeStructurePreview(source, tower, tower, false, trigger)) {
            var world = original.targetWorld();
            var outputs = new ArrayList<BaseMetaTileEntity>();
            for (int layer = 0; layer < 4; layer++) {
                var elements = tower.getStructureDefinition()
                    .getStructureFor(layer == 0 ? "base" : layer == 3 ? "topHint" : "layerHint");
                var cursor = new HologramStructureCursor(elements, 1, layer, 0);
                int solid = 0;
                while (cursor.done() < cursor.total()) {
                    var element = elements[cursor.done()];
                    var offset = cursor.declarationOffset(FACING);
                    if (offset == null || offset.x() == 0 && offset.y() == 0 && offset.z() == 0
                        || HologramElementCatalog.nativeAir(element)) continue;
                    int x = offset.x(), y = ANCHOR_Y + offset.y(), z = offset.z();
                    int id = layer == 0 ? switch (solid) {
                        case 0 -> INPUT;
                        case 1 -> ENERGY;
                        case 2 -> MAINTENANCE;
                        default -> -1;
                    } : solid == 0 ? OUTPUT : -1;
                    solid++;
                    if (id < 0) {
                        world.setBlock(x, y, z, GregTechAPI.sBlockCasings4, 1, 0);
                        continue;
                    }
                    world.setBlock(x, y, z, GregTechAPI.sBlockMachines, 0, 0);
                    var hatch = (BaseMetaTileEntity) world.getTileEntity(x, y, z);
                    hatch.setInitialValuesAsNBT(null, (short) id);
                    hatch.setFrontFacing(ForgeDirection.WEST);
                    if (id == OUTPUT) outputs.add(hatch);
                }
            }
            SimpleAssert.that(original.checkTargetStructure(), "the actual four-layer tower forms");
            SimpleAssert.that(
                tower.mOutputHatches.isEmpty() && tower.getOutputHatches(new FluidStack[3])
                    .size() == 3,
                "real GT distillation outputs bind per layer outside the generic output list");
            for (int index = 0; index < outputs.size(); index++) {
                var hatch = (MTEHatchOutput) outputs.get(index)
                    .getMetaTileEntity();
                SimpleAssert.eq(
                    300 + index,
                    hatch.fill(new FluidStack(FluidRegistry.WATER, 300 + index), true),
                    "the real output contains fluid");
            }

            var members = new Long2ObjectOpenHashMap<HologramFormedMember>();
            for (var cursor = world.currentPlacements(); cursor.hasNext();) {
                var p = cursor.next();
                var tile = p.tile() instanceof BaseMetaTileEntity base ? base : null;
                members.put(
                    CoordinatePacker.pack(p.x(), p.y(), p.z()),
                    member(p.x(), p.y(), p.z(), p.block(), p.meta(), tile, false));
            }
            var anchor = member(0, ANCHOR_Y, 0, GregTechAPI.sBlockMachines, 0, source, true);
            var tracker = new HologramFormedStructure.Tracker();
            tracker.begin();
            tracker.checked("base", 1, 0, 0);
            tracker.checked("layer", 1, 1, 0);
            tracker.checked("layer", 1, 2, 0);
            tracker.checked("layer", 1, 3, 0);
            tracker.finish(true, FACING);
            var layout = new HologramFormedStructure.Layout(
                tower.getStructureDefinition(),
                FACING,
                null,
                tracker.pieces(FACING));
            checkOrdinaryPreparation(members, layout, -18, -33);
            checkOrdinaryPreparation(members, layout, 19, 34);
            var effective = new NBTTagCompound();
            var channels = new NBTTagCompound();
            channels.setInteger(GTStructureChannels.STRUCTURE_HEIGHT.get(), 3);
            effective.setInteger("main", 4);
            effective.setTag("channels", channels);
            try (var target = HologramNativeTargetPlan.beginTopology(
                anchor,
                layout,
                HologramNativeTargetPlan.canonicalTrigger(4, channels),
                effective,
                members)) {
                while (!target.advance(Long.MAX_VALUE)) {}
                SimpleAssert.that(target.nativeFormed(), "the shortened target passes GT's complete structure check");
                var cells = target.cells();
                var physical = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
                for (var cell : cells) if (!cell.requiredAir())
                    physical.add(CoordinatePacker.pack(cell.dx(), ANCHOR_Y + cell.dy(), cell.dz()));
                SimpleAssert.eq(34, members.size() + 1, "the source has 34 physical cells including its anchor");
                SimpleAssert.eq(26, physical.size() + 1, "the target has 26 physical cells including its anchor");
                SimpleAssert.eq(
                    9L,
                    members.keySet()
                        .stream()
                        .filter(key -> !physical.contains(key.longValue()))
                        .count(),
                    "the old top has exactly nine obsolete members");
                SimpleAssert.eq(
                    1L,
                    physical.stream()
                        .filter(key -> !members.containsKey(key.longValue()))
                        .count(),
                    "exactly one cell moves into the new cap");
                var nextTower = (MTEDistillationTower) target.context();
                SimpleAssert.eq(
                    2,
                    nextTower.getOutputHatches(new FluidStack[3])
                        .size(),
                    "both retained hatches bind to their actual target layers");
                SimpleAssert.that(
                    cells.stream()
                        .noneMatch(cell -> cell.dy() >= 3),
                    "shortening deletes the old top layer");
                SimpleAssert.that(
                    cells.stream()
                        .anyMatch(
                            cell -> cell.dx() == 0 && cell.dy() == 2
                                && cell.dz() == 1
                                && cell.block() == GregTechAPI.sBlockCasings4),
                    "the native target locates its new solid top cap");
                SimpleAssert.that(
                    cells.stream()
                        .anyMatch(cell -> cell.dx() == 0 && cell.dy() == 1 && cell.dz() == 1 && cell.requiredAir()),
                    "the remaining inner air is explicit: " + target.elementAtOffset(0, 1, 1)
                        + " frozen air "
                        + cells.stream()
                            .filter(HologramNativeTargetPlan.Cell::requiredAir)
                            .collect(java.util.stream.Collectors.toList()));
                for (int index = 0; index < 2; index++) {
                    var old = outputs.get(index);
                    var replacement = cells.stream()
                        .filter(
                            cell -> cell.dx() == old.xCoord && cell.dy() == old.yCoord - ANCHOR_Y
                                && cell.dz() == old.zCoord)
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("Expected a retained tower output"));
                    SimpleAssert.that(
                        replacement.block() == GregTechAPI.sBlockMachines && replacement.material()
                            .getItemDamage() == OUTPUT && replacement.facing() == ForgeDirection.WEST.ordinal(),
                        "the target reuses the actual output model, coordinate and direction");
                    var hatch = (MTEHatchOutput) old.getMetaTileEntity();
                    SimpleAssert.eq(300 + index, hatch.getFluidAmount(), "the source hatch contents were untouched");
                    SimpleAssert.that(
                        world.getTileEntity(old.xCoord, old.yCoord, old.zCoord) == old,
                        "the source hatch identity was untouched");
                }
            }
        }
    }

    private static void checkOrdinaryPreparation(Long2ObjectOpenHashMap<HologramFormedMember> members,
        HologramFormedStructure.Layout layout, int x, int z) throws Exception {
        var unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        var world = HologramLoadedFixtureWorld.create(unsafe, x, z);
        var chunks = HologramFormedMember.loadedIndex(world);
        var base = HologramNativeTargetPlan.freshController(TOWER, FACING);
        var machine = (TrackedTower) base.getMetaTileEntity();
        machine.mMachine = true;
        machine.mStructureChanged = false;
        machine.tracker.begin();
        for (var piece : layout.pieces()) machine.tracker.checked(piece.name(), piece.a(), piece.b(), piece.c());
        machine.tracker.finish(true, FACING);
        seed(world, chunks, x, ANCHOR_Y, z, GregTechAPI.sBlockMachines, 0, base);
        for (var member : members.values()) {
            BaseMetaTileEntity hatch = null;
            if (member.metaTile() != null) {
                hatch = new BaseMetaTileEntity();
                hatch.setInitialValuesAsNBT(null, (short) member.metaId());
                hatch.setFrontFacing(ForgeDirection.getOrientation(member.facing()));
            }
            seed(world, chunks, x + member.x(), member.y(), z + member.z(), member.block(), member.metadata(), hatch);
        }
        var casing = members.values()
            .stream()
            .filter(member -> member.tile() == null)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected a casing in the source tower"));
        checkStockActions(base, machine, casing, x, z, false);
        var sideCasing = members.values()
            .stream()
            .filter(member -> member.tile() == null && member.y() == ANCHOR_Y + 3 && Math.abs(member.x()) == 1)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected an outer casing in the tower's top layer"));
        checkSparseReplacementReply(unsafe, world, machine, sideCasing, x, z);
        // Leave the tracked four-layer proof and the old roof untouched while adding a valid earlier cap.
        seed(world, chunks, x, ANCHOR_Y + 2, z + 1, GregTechAPI.sBlockCasings4, 1, null);
        checkStockActions(base, machine, casing, x, z, true);
        SimpleAssert.eq(
            9L,
            members.values()
                .stream()
                .filter(
                    member -> member.y() == ANCHOR_Y + 3
                        && world.getBlock(x + member.x(), member.y(), z + member.z()) == member.block())
                .count(),
            "the old top stays outside the refused operation");
        SimpleAssert.that(
            world.getTileEntity(x, ANCHOR_Y, z) == base && machine.mMachine,
            "ordinary PREPARE leaves the controller and live formation alone");
    }

    private static void checkSparseReplacementReply(sun.misc.Unsafe unsafe, HologramLoadedFixtureWorld world,
        TrackedTower machine, HologramFormedMember casing, int x, int z) throws Exception {
        var player = HologramLibraryServiceRegression.player(unsafe, world, UUID.randomUUID(), "SparseNative");
        var connection = player.playerNetServerHandler;
        var toolId = UUID.randomUUID();
        player.inventory.getCurrentItem()
            .setTagCompound(new NBTTagCompound());
        player.inventory.getCurrentItem()
            .getTagCompound()
            .setString(HologramSessionKeys.TOOL_ID, toolId.toString());
        HologramWorkspace.publishActionEndpoint(player, false);
        try {
            var key = new Key(UUID.randomUUID(), 6);
            long revision = 5;
            var choice = new HatchChoice(casing.x(), casing.y() - ANCHOR_Y, casing.z(), OUTPUT, -1);
            var projection = new Projection(
                TOWER,
                Operation.REPLACE,
                Collections.emptyMap(),
                Collections.singletonList(choice),
                0,
                revision);
            var confirmation = Confirmation.projection(
                key,
                player.dimension,
                toolId,
                x,
                ANCHOR_Y,
                z,
                2,
                0,
                FACING.ordinal(),
                1,
                false,
                false,
                7,
                projection);
            var request = HologramStockNativeWire.readRequest(HologramStockNativeWire.prepare(confirmation));
            var admission = HologramStockNativeEntry
                .inspect(HologramWorkspace.captureActionEndpoint(connection), request.confirmation(), Command.PREPARE);
            SimpleAssert.that(admission.submission() != null, "real PREPARE is admitted: " + admission.refusal());
            try (var preparation = new HologramNativeProjectionJob.Preparation(admission.submission(), null)) {
                while (!preparation.advance(Long.MAX_VALUE)) {}
                var snapshot = preparation.snapshot();
                var cells = HologramSnapshotPalette.compactSource(snapshot);
                SimpleAssert.that(
                    !snapshot.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL) && cells.size() == 1
                        && cells.x(0) == x + casing.x()
                        && cells.y(0) == casing.y()
                        && cells.z(0) == z + casing.z(),
                    "a real casing-to-hatch edit prepares exactly one sparse row at the signed world position");
                var reply = new Reply(key, Phase.CAPABLE, 0, "", preparation.observation(), snapshot);
                var received = HologramStockNativeWire.readReply(HologramStockNativeWire.writeReply(reply));
                var observation = received.observation();
                SimpleAssert.that(
                    observation.stage() == Stage.FORMED && observation.controller() == TOWER
                        && observation.targetRevision() == revision
                        && snapshot.getLong("nativeTargetRevision") == revision,
                    "formal CAPABLE and the snapshot describe the same formed target revision");
                var snapshotCounts = snapshot.getCompoundTag(HologramStockNativeWire.REPLACEMENT_DIFF);
                SimpleAssert.eq(
                    new HologramNativeReplacementPlan.Difference(34, 34, 0, 0, 1).tag(),
                    snapshotCounts,
                    "one physical swap has equal source and target scopes and changes one member");
                var settings = observation.siteSettings();
                SimpleAssert.eq(
                    snapshotCounts,
                    settings.getCompoundTag(HologramStockNativeWire.REPLACEMENT_DIFF),
                    "sparse CAPABLE must advertise the same counts as the compact snapshot");
                SimpleAssert.eq(
                    machine.tracker.revision(FACING),
                    settings.getLong(HologramStockNativeWire.FORMATION_REVISION),
                    "sparse CAPABLE carries the native proof revision used to prepare the edit");
            }
        } finally {
            HologramWorkspace.revokeActionEndpoint(player);
            connection.netManager.channel()
                .close();
        }
    }

    private static void checkStockActions(BaseMetaTileEntity base, TrackedTower machine, HologramFormedMember casing,
        int x, int z, boolean stale) throws Exception {
        for (var operation : new Operation[] { Operation.DEMOLISH, Operation.REPLACE }) {
            var config = new NBTTagCompound();
            if (operation == Operation.REPLACE) {
                var selection = new NBTTagCompound();
                selection.setInteger("x", casing.x());
                selection.setInteger("y", casing.y() - ANCHOR_Y);
                selection.setInteger("z", casing.z());
                selection.setString("item", "minecraft:stonebrick");
                selection.setInteger("meta", casing.metadata());
                var selected = new NBTTagList();
                selected.appendTag(selection);
                config.setTag(HologramStockNativeWire.REPLACEMENT_CHOICES, selected);
            }
            var request = new HologramStockNativeEntry.Intent(
                new Key(UUID.randomUUID(), 1),
                x,
                ANCHOR_Y,
                z,
                2,
                0,
                FACING.ordinal(),
                1,
                false,
                false,
                1,
                new Projection(TOWER, operation, Collections.emptyMap(), Collections.emptyList(), 0, 1, config));
            try (var preparation = new HologramFormedActionPreparation(base, machine, request, config)) {
                try {
                    while (!preparation.advance(Long.MAX_VALUE)) {}
                    if (stale) throw new AssertionError("A stale four-layer proof still admitted the old top");
                } catch (IOException refused) {
                    if (!stale) throw refused;
                    SimpleAssert.eq(
                        HologramFormedStructure.CHANGED_FOOTPRINT,
                        refused.getMessage(),
                        "the true detached check accepted fewer pieces than the cached installation");
                    SimpleAssert.that(
                        preparation.demolition() == null && preparation.replacement() == null,
                        "a changed native piece set grants no authority");
                    continue;
                }
                if (operation == Operation.DEMOLISH) {
                    var plan = preparation.demolition();
                    SimpleAssert.eq(
                        34,
                        plan.members()
                            .size(),
                        "ordinary demolition proves the whole live tower and leaves air");
                    SimpleAssert.that(
                        plan.members()
                            .get(33)
                            .controller(),
                        "ordinary demolition still schedules the controller last");
                } else {
                    SimpleAssert.that(
                        !preparation.replacement()
                            .topologyChange(),
                        "a shell selection keeps the native footprint");
                    SimpleAssert.eq(
                        0,
                        preparation.rows()
                            .size(),
                        "selecting the installed casing produces no construction operation");
                }
            }
        }
    }

    private static void seed(HologramLoadedFixtureWorld world, net.minecraft.util.LongHashMap chunks, int x, int y,
        int z, Block block, int meta, BaseMetaTileEntity tile) {
        var chunk = HologramCutWorld.loadedNativeChunk(world, chunks, x >> 4, z >> 4);
        var sections = chunk.getBlockStorageArray();
        if (sections[y >> 4] == null) sections[y >> 4] = new ExtendedBlockStorage(y & ~15, false);
        var section = sections[y >> 4];
        section.func_150818_a(x & 15, y & 15, z & 15, block);
        section.setExtBlockMetadata(x & 15, y & 15, z & 15, meta);
        if (tile != null) {
            tile.setWorldObj(world);
            tile.xCoord = x;
            tile.yCoord = y;
            tile.zCoord = z;
            chunk.chunkTileEntityMap.put(new ChunkPosition(x & 15, y, z & 15), tile);
        }
    }

    private static final class TrackedTower extends MTEDistillationTower implements HologramFormedStructure.Tracked {

        private static IStructureDefinition<MTEDistillationTower> observedDefinition;
        private final HologramFormedStructure.Tracker tracker = new HologramFormedStructure.Tracker();
        private boolean checking;

        TrackedTower() {
            super("native_topology_tower");
        }

        @Override
        public IMetaTileEntity newMetaEntity(IGregTechTileEntity tile) {
            return new TrackedTower();
        }

        @Override
        public HologramFormedStructure.Tracker gtmbFormationTracker() {
            return tracker;
        }

        @Override
        public void checkMachine(IGregTechTileEntity tile, ItemStack controllerSlot, List<StructureError> errors) {
            checking = true;
            try {
                super.checkMachine(tile, controllerSlot, errors);
            } finally {
                checking = false;
            }
        }

        @Override
        public IStructureDefinition<MTEDistillationTower> getStructureDefinition() {
            if (!checking) return super.getStructureDefinition();
            if (observedDefinition != null) return observedDefinition;
            var original = super.getStructureDefinition();
            observedDefinition = new IStructureDefinition<MTEDistillationTower>() {

                @Override
                public IStructureElement<MTEDistillationTower>[] getStructureFor(String name) {
                    return original.getStructureFor(name);
                }

                @Override
                public boolean isContainedInStructure(String name, int x, int y, int z) {
                    return original.isContainedInStructure(name, x, y, z);
                }

                @Override
                public void iterate(String name, World world, ExtendedFacing facing, int x, int y, int z, int a, int b,
                    int c, IStructureWalker<MTEDistillationTower> walker) {
                    original.iterate(name, world, facing, x, y, z, a, b, c, walker);
                    // Headless bootstrap has no mixins. Relay only the actual result of GT .277's final checkPiece
                    // walker.
                    if ((Object) walker instanceof StructureChecker check && check.success
                        && world.getTileEntity(x, y, z) instanceof BaseMetaTileEntity base)
                        HologramFormedStructure.recordDetachedPiece(base.getMetaTileEntity(), name, a, b, c);
                }
            };
            return observedDefinition;
        }
    }

    private static HologramFormedMember member(int x, int y, int z, Block block, int meta, BaseMetaTileEntity tile,
        boolean controller) {
        return new HologramFormedMember(
            x,
            y,
            z,
            null,
            block,
            meta,
            tile,
            tile == null ? null : tile.getMetaTileEntity(),
            tile == null ? -1 : tile.getMetaTileID(),
            tile == null ? -1 : HologramBlockIdentity.front(tile),
            controller);
    }

    private static void prototype(int id, IMetaTileEntity model) {
        var base = new BaseMetaTileEntity();
        model.setBaseMetaTileEntity(base);
        base.setMetaTileID((short) id);
        GregTechAPI.METATILEENTITIES[id] = model;
    }
}
