// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.util.ForgeDirection;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.util.ProbeChunkTickets;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.ItemList;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.threads.RunnableMachineUpdate;
import gregtech.common.blocks.ItemMachines;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import tectech.thing.metaTileEntity.multi.godforge.structure.ForgeOfGodsStructureString;

/** Fixture-owned target and exact finite bill, independent of the client's prepared target. */
final class HologramDedicatedPaidTarget {

    private static final ExtendedFacing FACING = ExtendedFacing.NORTH_NORMAL_NONE;
    private static final int FORGE_OFFSET_A = 63, FORGE_OFFSET_B = 14, FORGE_OFFSET_C = 1;
    private static final int MAX_CHUNKS = 320;
    private final WorldServer world;
    private final HologramDedicatedPreviewSpec spec;
    private final int[] anchor;
    private final int metaId;
    private final List<ForgeChunkManager.Ticket> tickets = new ArrayList<>();
    private final List<Port> ports = new ArrayList<>();
    private final List<Cell> cells = new ArrayList<>();
    private final LinkedHashMap<Long, int[]> visibleSections = new LinkedHashMap<>();
    private final LongOpenHashSet pendingEvents;
    private boolean bodyOwned, controllerOwned;

    HologramDedicatedPaidTarget(WorldServer world, HologramDedicatedPreviewSpec spec, int[] anchor)
        throws ReflectiveOperationException {
        this.world = world;
        this.spec = spec;
        this.anchor = anchor;
        metaId = spec.controllerId();
        pendingEvents = new LongOpenHashSet(spec.expectedCells - 1);
    }

    int metaId() {
        return metaId;
    }

    void stageController(HologramFourMachineWorldFixture fixture) throws IOException {
        require(empty(anchor[0], anchor[1], anchor[2]), "Paid fixture controller position is occupied");
        controllerOwned = true;
        fixture.stageController(GregTechAPI.METATILEENTITIES[metaId].getStackForm(1), spec.controllerClass, FACING);
        require(!machine().mMachine, "Paid fixture controller is already formed");
    }

    List<ItemStack> stageBody() throws IOException {
        var settings = spec == HologramDedicatedPreviewSpec.CENTER ? HologramDedicatedPreviewSpec.centerSettings()
            : HologramLocalControllerCapture.toolSettings(null);
        int main = spec == HologramDedicatedPreviewSpec.CENTER ? HologramDedicatedPreviewSpec.CENTER_MAIN : 1;
        var trigger = HologramNativeTargetPlan.canonicalTrigger(main, settings.getCompoundTag("channels"));
        Set<ChunkCoordIntPair> chunks = new LinkedHashSet<>();
        chunks.add(new ChunkCoordIntPair(anchor[0] >> 4, anchor[2] >> 4));
        var bill = new LinkedHashMap<HologramBlueprintResources.ExactKey, ItemStack>();
        try (var plan = HologramNativeTargetPlan.compile(metaId, FACING, trigger, settings)) {
            for (var row : plan.cells()) {
                int x = Math.addExact(anchor[0], row.dx());
                int y = Math.addExact(anchor[1], row.dy());
                int z = Math.addExact(anchor[2], row.dz());
                require(y >= 0 && y < world.getHeight(), "Paid target exceeds the world height");
                chunks.add(new ChunkCoordIntPair(x >> 4, z >> 4));
                if (row.block() != Blocks.air) {
                    ItemStack item = row.material();
                    require(
                        item != null && item.getItem() != null && item.getMaxStackSize() > 0,
                        "Native target has a solid cell without a payable item");
                    item.stackSize = 1;
                    HologramValues.mergeStack(bill, item, item, (total, next) -> {
                        total.stackSize = Math.addExact(total.stackSize, next.stackSize);
                        return total;
                    });
                    require(pendingEvents.add(CoordinatePacker.pack(x, y, z)), "Duplicate native payable coordinate");
                    if (Math.abs((x >> 4) - (anchor[0] >> 4)) <= 1 && Math.abs((z >> 4) - (anchor[2] >> 4)) <= 1) {
                        long section = CoordinatePacker.pack(x >> 4, y >> 4, z >> 4);
                        visibleSections.computeIfAbsent(
                            section,
                            ignored -> new int[] { x, y, z, net.minecraft.block.Block.getIdFromBlock(row.block()),
                                row.metadata() });
                    }
                }
                cells.add(new Cell(x, y, z, row));
            }
        }
        require(pendingEvents.size() == spec.expectedCells - 1, "Native payable target size differs");
        require(chunks.size() <= MAX_CHUNKS, "Paid target exceeds the fixture chunk bound");
        retainChunks(chunks);
        for (var cell : cells) require(empty(cell.x, cell.y, cell.z), "Paid fixture target is not empty");
        bodyOwned = true;
        return new ArrayList<>(bill.values());
    }

    private void retainChunks(Set<ChunkCoordIntPair> chunks) {
        ProbeChunkTickets.ensureRegistered();
        ForgeChunkManager.Ticket ticket = null;
        for (var coordinate : chunks) {
            int x = coordinate.chunkXPos, z = coordinate.chunkZPos;
            var chunk = world.theChunkProviderServer.loadChunk(x, z);
            require(
                chunk != null && !(chunk instanceof EmptyChunk)
                    && chunk.isChunkLoaded
                    && chunk.xPosition == x
                    && chunk.zPosition == z
                    && world.theChunkProviderServer.chunkExists(x, z),
                "Could not load the exact paid target chunk " + coordinate);
            if (ticket == null || ticket.getChunkListDepth() > 0 && ticket.getChunkList()
                .size() >= ticket.getChunkListDepth()) {
                ticket = ForgeChunkManager
                    .requestTicket(GTMiaoBlueprint.instance, world, ForgeChunkManager.Type.NORMAL);
                require(ticket != null, "Forge refused a paid target chunk ticket");
                tickets.add(ticket);
                ticket.getModData()
                    .setBoolean("gtmbTestLab", true);
            }
            ForgeChunkManager.forceChunk(ticket, coordinate);
            require(
                world.getPersistentChunks()
                    .containsEntry(coordinate, ticket) && world.getChunkFromChunkCoords(x, z) == chunk,
                "Could not retain the exact paid target chunk");
        }
    }

    int[][] visibleSections() {
        require(!visibleSections.isEmpty(), "No paid cells near the fixture actor");
        return visibleSections.values()
            .toArray(new int[0][]);
    }

    boolean recordEvent(int x, int y, int z) {
        return pendingEvents.remove(CoordinatePacker.pack(x, y, z));
    }

    int verifyWrites() {
        require(pendingEvents.isEmpty(), "Native Forge placement events did not cover the exact paid coordinates");
        int solid = 0;
        for (var cell : cells) {
            require(cell.matches(world), "Native paid target differs at " + cell.x + "," + cell.y + "," + cell.z);
            if (cell.block != Blocks.air) solid++;
        }
        return solid;
    }

    MTEEnhancedMultiBlockBase<?> machine() throws IOException {
        if (world.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity base
            && base.getMetaTileID() == metaId
            && base.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine
            && machine.getExtendedFacing() == FACING) return machine;
        throw new IOException("Owned paid controller identity or facing changed");
    }

    // These ports are mounted only after verifying the paid body. They never enter the payment or write window.
    void installFormationPorts(EntityPlayerMP actor) throws IOException {
        var offsets = new ArrayList<int[]>();
        if (spec == HologramDedicatedPreviewSpec.FORGE) {
            String[] layer = ForgeOfGodsStructureString.BEAM_SHAFT[0];
            for (int b = 0; b < layer.length && offsets.size() < 3; b++) {
                for (int a = 0; a < layer[b].length() && offsets.size() < 3; a++) {
                    if (layer[b].charAt(a) != 'A') continue;
                    int[] offset = new int[3];
                    FACING
                        .getWorldOffset(new int[] { a - FORGE_OFFSET_A, b - FORGE_OFFSET_B, -FORGE_OFFSET_C }, offset);
                    offsets.add(offset);
                }
            }
            require(offsets.size() == 3, "Native forge shaft did not declare three formation ports");
        } else {
            for (int x : new int[] { 3, -3, 5, -5 }) offsets.add(new int[] { x, 0, 0 });
        }
        ItemList[] items = { ItemList.Hatch_Input_LV, ItemList.Hatch_Input_Bus_LV, ItemList.Hatch_Output_Bus_LV,
            ItemList.Hatch_Output_LV };
        for (int i = 0; i < offsets.size(); i++) {
            int[] offset = offsets.get(i);
            int x = anchor[0] + offset[0], y = anchor[1] + offset[1], z = anchor[2] + offset[2];
            var before = world.getBlock(x, y, z);
            require(
                world.getTileEntity(x, y, z) == null
                    && (spec == HologramDedicatedPreviewSpec.FORGE ? before != Blocks.air
                        : before == Blocks.air
                            || before == GregTechAPI.sBlockCasings3 && world.getBlockMetadata(x, y, z) == 10),
                "Unexpected native formation port site");
            ItemStack stack = items[i].get(1);
            int id = stack.getItemDamage();
            require(
                ((ItemMachines) stack.getItem()).placeBlockAt(
                    stack,
                    actor,
                    world,
                    x,
                    y,
                    z,
                    ForgeDirection.NORTH.ordinal(),
                    .5f,
                    .5f,
                    .5f,
                    GregTechAPI.METATILEENTITIES[id].getTileEntityBaseType()),
                "Native formation port placement failed");
            var port = new Port(x, y, z, id);
            ports.add(port);
            require(port.matches(world), "Native formation port identity differs");
        }
        if (spec == HologramDedicatedPreviewSpec.FORGE) machine().setStructureUpdateTime(1);
    }

    int formationPorts() {
        return ports.size();
    }

    LongOpenHashSet formedBodyPositions() {
        require(
            spec == HologramDedicatedPreviewSpec.CENTER && ports.size() == 4,
            "Expected four native ports in the owned six-sector body");
        var positions = new LongOpenHashSet(spec.expectedCells);
        positions.add(CoordinatePacker.pack(anchor[0], anchor[1], anchor[2]));
        for (var cell : cells) if (cell.block != Blocks.air) require(
            positions.add(CoordinatePacker.pack(cell.x, cell.y, cell.z)),
            "Duplicate solid paid body coordinate");
        for (var port : ports) positions.add(CoordinatePacker.pack(port.x, port.y, port.z));
        require(positions.size() == 160_544, "Owned center has a different actual solid member count");
        return positions;
    }

    LongOpenHashSet formedPreviewPositions() throws IOException {
        require(
            spec == HologramDedicatedPreviewSpec.CENTER && ports.size() == 4,
            "Expected the owned six-sector body with four native ports");
        var positions = new LongOpenHashSet(cells.size());
        positions.add(CoordinatePacker.pack(anchor[0], anchor[1], anchor[2]));
        for (var cell : cells) positions.add(CoordinatePacker.pack(cell.x, cell.y, cell.z));
        for (var port : ports) positions.add(CoordinatePacker.pack(port.x, port.y, port.z));
        var settings = HologramDedicatedPreviewSpec.centerSettings();
        var channels = settings.getCompoundTag("channels");
        channels.setInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL, 5);
        var trigger = HologramNativeTargetPlan.canonicalTrigger(HologramDedicatedPreviewSpec.CENTER_MAIN, channels);
        try (var target = HologramNativeTargetPlan.compile(metaId, FACING, trigger, settings)) {
            for (var row : target.cells())
                positions.add(CoordinatePacker.pack(anchor[0] + row.dx(), anchor[1] + row.dy(), anchor[2] + row.dz()));
        }
        require(
            positions.size() >= spec.expectedCells && positions.size() < 200_000,
            "Unexpected six- and five-sector combined witness scope");
        return positions;
    }

    void verifyFormedPreviewBody() throws IOException {
        var nativePorts = new LongOpenHashSet(ports.size());
        for (var port : ports) {
            require(port.matches(world), "The preview changed a native formation port");
            nativePorts.add(CoordinatePacker.pack(port.x, port.y, port.z));
        }
        for (var cell : cells) if (!nativePorts.contains(CoordinatePacker.pack(cell.x, cell.y, cell.z)))
            require(cell.matches(world), "The preview changed a native six-sector member");
        require(machine().mMachine, "The original six-sector body is no longer naturally formed");
    }

    JsonArray formedPreviewBoundPorts() throws IOException {
        var machine = machine();
        require(machine.mMachine && ports.size() == 4, "Expected natural formation and all four fixture ports");
        var rows = new JsonArray();
        for (int i = 0; i < ports.size(); i++) {
            var port = ports.get(i);
            var candidate = world.getTileEntity(port.x, port.y, port.z);
            if (!(candidate instanceof IGregTechTileEntity tile) || tile.getMetaTileID() != port.metaId)
                throw new IOException("The exact fixture port is missing");
            var meta = tile.getMetaTileEntity();
            String role = switch (i) {
                case 0 -> machine.mInputHatches.contains(meta) ? "fluidInput" : "";
                case 1 -> machine.mInputBusses.contains(meta) ? "itemInput" : "";
                case 2 -> machine.mOutputBusses.contains(meta) ? "itemOutput" : "";
                case 3 -> machine.mOutputHatches.contains(meta) ? "fluidOutput" : "";
                default -> throw new IllegalStateException("Unexpected formation port index " + i);
            };
            require(!role.isEmpty(), "Fixture port is absent from its owning controller's standard native list");
            int facing = tile.getFrontFacing()
                .ordinal();
            require(facing >= 0 && facing < 6, "No valid front facing for the live fixture port");
            var row = new JsonObject();
            row.addProperty("x", port.x - anchor[0]);
            row.addProperty("y", port.y - anchor[1]);
            row.addProperty("z", port.z - anchor[2]);
            row.addProperty("meta", tile.getMetaTileID());
            row.addProperty("facing", facing);
            row.addProperty("role", role);
            rows.add(row);
        }
        return rows;
    }

    void clear() throws IOException {
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
        RunnableMachineUpdate.setCurrentThreadEnabled(false);
        try {
            for (var port : ports) {
                if (empty(port.x, port.y, port.z)) continue;
                require(port.matches(world), "Owned formation port changed");
                erase(port.x, port.y, port.z);
            }
            if (bodyOwned) {
                for (var cell : cells) {
                    if (empty(cell.x, cell.y, cell.z)) continue;
                    require(cell.matches(world), "Owned paid target cell changed");
                    erase(cell.x, cell.y, cell.z);
                }
            }
            if (controllerOwned && !empty(anchor[0], anchor[1], anchor[2])) {
                machine();
                erase(anchor[0], anchor[1], anchor[2]);
            }
        } finally {
            RunnableMachineUpdate.setCurrentThreadEnabled(updates);
            for (var ticket : tickets) ForgeChunkManager.releaseTicket(ticket);
            tickets.clear();
        }
    }

    private boolean empty(int x, int y, int z) {
        return world.blockExists(x, y, z) && world.getBlock(x, y, z) == Blocks.air
            && world.getTileEntity(x, y, z) == null;
    }

    private void erase(int x, int y, int z) {
        require(world.setBlock(x, y, z, Blocks.air, 0, 2) && empty(x, y, z), "Could not clear an owned paid cell");
    }

    private static final class Cell {

        final int x, y, z, gtId, facing, meta;
        final net.minecraft.block.Block block;

        Cell(int x, int y, int z, HologramNativeTargetPlan.Cell row) {
            this.x = x;
            this.y = y;
            this.z = z;
            block = row.block();
            meta = row.metadata();
            var item = row.material();
            gtId = item != null && item.getItem() instanceof ItemMachines ? item.getItemDamage() : -1;
            facing = row.facing();
        }

        boolean matches(WorldServer world) {
            if (!world.blockExists(x, y, z) || world.getBlock(x, y, z) != block) return false;
            if (block == Blocks.air) return world.getTileEntity(x, y, z) == null;
            if (world.getBlockMetadata(x, y, z) != meta) return false;
            return gtId < 0
                || world.getTileEntity(x, y, z) instanceof IGregTechTileEntity tile && tile.getMetaTileID() == gtId
                    && (facing < 0 || tile.getFrontFacing()
                        .ordinal() == facing);
        }
    }

    private static final class Port {

        final int x, y, z, metaId;

        Port(int x, int y, int z, int metaId) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.metaId = metaId;
        }

        boolean matches(WorldServer world) {
            return world.getTileEntity(x, y, z) instanceof IGregTechTileEntity tile && tile.getMetaTileID() == metaId;
        }
    }
}
