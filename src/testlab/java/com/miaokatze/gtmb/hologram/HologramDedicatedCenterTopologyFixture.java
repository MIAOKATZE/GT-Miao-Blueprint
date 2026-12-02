// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchInput;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.api.threads.RunnableMachineUpdate;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Reads the installed center's authored pieces without invoking GTMB preview or construction. */
final class HologramDedicatedCenterTopologyFixture implements AutoCloseable {

    private static final String PIECES = "/assets/gtsr/orecenter/";
    private final WorldServer world;
    private final HologramDedicatedPaidTarget paid;
    private final int[] anchor;
    private final BaseMetaTileEntity controller;
    private final Class<?> centerType;
    private final long origin, sentinel;
    private final List<Port> ports = new ArrayList<>();
    private final LongOpenHashSet owned = new LongOpenHashSet();
    private Long2ObjectMap<HologramDedicatedTopologyAudit.Member> initial, edited;
    private boolean sentinelOwned, modified;

    HologramDedicatedCenterTopologyFixture(WorldServer world, HologramDedicatedPaidTarget paid, int[] anchor,
        int targetMain, int targetSectors) throws Exception {
        this.world = world;
        this.paid = paid;
        this.anchor = anchor.clone();
        origin = key(0, 0, 0);
        sentinel = key(3, 1, -2);
        controller = (BaseMetaTileEntity) world.getTileEntity(anchor[0], anchor[1], anchor[2]);
        require(
            controller != null && controller.getMetaTileEntity() == paid.machine(),
            "The original paid controller is unavailable");
        centerType = controller.getMetaTileEntity()
            .getClass();
        var bound = paid.formedBoundPorts();
        for (var entry : bound) {
            var row = entry.getAsJsonObject();
            long pos = key(
                row.get("x")
                    .getAsInt(),
                row.get("y")
                    .getAsInt(),
                row.get("z")
                    .getAsInt());
            var port = (BaseMetaTileEntity) world.getTileEntity(x(pos), y(pos), z(pos));
            require(
                port != null && port.getMetaTileID() == row.get("meta")
                    .getAsInt(),
                "The native fixture port registration disagrees with the world");
            ports.add(
                new Port(
                    port,
                    pos,
                    row.get("facing")
                        .getAsInt(),
                    row.get("role")
                        .getAsString()));
        }
        require(ports.size() == 4, "Expected four separate native center ports");
        initial = members(6, 6);
        edited = members(targetMain, targetSectors);
        owned.addAll(initial.keySet());
        owned.addAll(edited.keySet());
        require(!owned.contains(sentinel) && empty(sentinel), "Center neighbor overlaps a native piece");
        try {
            for (var port : ports) port.seed();
            require(
                world.setBlock(x(sentinel), y(sentinel), z(sentinel), Blocks.gold_block, 0, 2),
                "Could not stage the independent center neighbor");
            sentinelOwned = true;
        } catch (RuntimeException | LinkageError failure) {
            try {
                close();
            } catch (RuntimeException | LinkageError restoring) {
                failure.addSuppressed(restoring);
            }
            throw failure;
        }
    }

    long origin() {
        return origin;
    }

    BaseMetaTileEntity controller() {
        return controller;
    }

    Long2ObjectMap<HologramDedicatedTopologyAudit.Member> source(int arm) {
        return arm == 1 ? initial : edited;
    }

    Long2ObjectMap<HologramDedicatedTopologyAudit.Member> target(int arm) {
        return arm == 1 ? edited : initial;
    }

    void expectWrites() {
        modified = true;
    }

    JsonObject verifyRetained() throws Exception {
        require(
            world.getTileEntity(anchor[0], anchor[1], anchor[2]) == controller
                && world.getBlock(x(sentinel), y(sentinel), z(sentinel)) == Blocks.gold_block,
            "The center controller or the independent neighbor changed");
        JsonArray payloads = new JsonArray();
        for (var port : ports) payloads.add(port.verify());
        require(
            paid.formedBoundPorts()
                .size() == ports.size(),
            "The exact four ports did not bind to the naturally reformed controller");
        JsonObject result = new JsonObject();
        result.add("retainedPorts", payloads);
        result.addProperty("neighborIntact", true);
        return result;
    }

    private Long2ObjectMap<HologramDedicatedTopologyAudit.Member> members(int main, int sectors) throws IOException {
        var result = new Long2ObjectOpenHashMap<HologramDedicatedTopologyAudit.Member>(160_544);
        int tower = main == 6 ? 3 : 2;
        require((main == 5 || main == 6) && (sectors == 5 || sectors == 6), "Unexpected authored center setting");
        readPiece(result, "tower-service-" + tower);
        if (sectors == 6) readPiece(result, "outer-full");
        else for (int i = 0; i < sectors; i++) readPiece(result, "outer-" + i);
        for (var port : ports) {
            require(result.containsKey(port.position), "A native port must replace its authored casing");
            result.put(port.position, device(port.device));
        }
        require(result.put(origin, device(controller)) == null, "The authored body occupies the controller");
        require(result.size() == (sectors == 6 ? 160_544 : 136_393), "Unexpected authored center cardinality");
        return result;
    }

    private void readPiece(Long2ObjectMap<HologramDedicatedTopologyAudit.Member> output, String name)
        throws IOException {
        String asset = PIECES + name + ".gz";
        try (var raw = centerType.getResourceAsStream(asset)) {
            if (raw == null) throw new IOException("Installed Center does not contain " + asset);
            try (var input = new DataInputStream(new GZIPInputStream(raw))) {
                int paletteSize = input.readUnsignedShort();
                int count = input.readInt();
                if (paletteSize <= 0 || paletteSize > 256 || count <= 0 || count > 160_543)
                    throw new IOException("Unexpected authored piece header " + asset);
                var palette = new HologramDedicatedTopologyAudit.Member[paletteSize];
                for (int i = 0; i < palette.length; i++) {
                    byte[] registry = new byte[input.readUnsignedByte()];
                    input.readFully(registry);
                    String blockName = new String(registry, StandardCharsets.UTF_8);
                    Object resolved = Block.blockRegistry.getObject(blockName);
                    int meta = input.readUnsignedByte();
                    if (!(resolved instanceof Block block) || block == Blocks.air || meta > 15)
                        throw new IOException("Unresolved solid authored material " + blockName + "@" + meta);
                    var stack = HologramBlockIdentity.materialStack(block, meta);
                    if (stack == null) throw new IOException("Authored solid has no construction item " + blockName);
                    palette[i] = new HologramDedicatedTopologyAudit.Member(block, meta, -1, -1, stack);
                }
                var unique = new LongOpenHashSet(count);
                for (int i = 0; i < count; i++) {
                    // Installed NORTH_NORMAL_NONE center positions are relative to (0,2,-19).
                    long position = key(input.readShort(), input.readByte() - 2, input.readShort() + 19);
                    int material = input.readUnsignedByte();
                    if (material >= palette.length || !unique.add(position))
                        throw new IOException("Malformed authored center member " + asset);
                    var prior = output.putIfAbsent(position, palette[material]);
                    if (prior != null && !prior.sameState(palette[material]))
                        throw new IOException("Overlapping authored center pieces disagree " + asset);
                }
                if (input.read() != -1) throw new IOException("Trailing authored piece data " + asset);
            }
        }
    }

    private HologramDedicatedTopologyAudit.Member device(BaseMetaTileEntity device) {
        int x = device.xCoord, y = device.yCoord, z = device.zCoord;
        return new HologramDedicatedTopologyAudit.Member(
            world.getBlock(x, y, z),
            world.getBlockMetadata(x, y, z),
            device.getMetaTileID(),
            device.getFrontFacing()
                .ordinal(),
            device.getMetaTileEntity()
                .getStackForm(1));
    }

    private long key(int dx, int dy, int dz) {
        return CoordinatePacker.pack(anchor[0] + dx, anchor[1] + dy, anchor[2] + dz);
    }

    private static int x(long position) {
        return CoordinatePacker.unpackX(position);
    }

    private static int y(long position) {
        return CoordinatePacker.unpackY(position);
    }

    private static int z(long position) {
        return CoordinatePacker.unpackZ(position);
    }

    private boolean empty(long position) {
        return world.blockExists(x(position), y(position), z(position))
            && world.getBlock(x(position), y(position), z(position)) == Blocks.air
            && world.getTileEntity(x(position), y(position), z(position)) == null;
    }

    private void erase(long position) {
        require(
            world.setBlock(x(position), y(position), z(position), Blocks.air, 0, 2) && empty(position),
            "Could not erase an owned center fixture member");
    }

    @Override
    public void close() {
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
        RunnableMachineUpdate.setCurrentThreadEnabled(false);
        try {
            if (sentinelOwned) {
                require(
                    world.getBlock(x(sentinel), y(sentinel), z(sentinel)) == Blocks.gold_block,
                    "The independent center neighbor changed before restoration");
                erase(sentinel);
                sentinelOwned = false;
            }
            if (modified) {
                for (long position : owned) {
                    if (position == origin || empty(position)) continue;
                    var previous = initial.get(position);
                    var next = edited.get(position);
                    require(
                        previous != null && previous.matches(world, x(position), y(position), z(position))
                            || next != null && next.matches(world, x(position), y(position), z(position)),
                        "Unexpected contents at owned center coordinate " + x(
                            position) + "," + y(position) + "," + z(position));
                    erase(position);
                }
                require(
                    world.getTileEntity(anchor[0], anchor[1], anchor[2]) == controller,
                    "Center controller changed before restoration");
                erase(origin);
                modified = false;
            }
        } finally {
            RunnableMachineUpdate.setCurrentThreadEnabled(updates);
        }
    }

    private final class Port {

        private final BaseMetaTileEntity device;
        private final long position;
        private final int facing;
        private final String role;

        Port(BaseMetaTileEntity device, long position, int facing, String role) {
            this.device = device;
            this.position = position;
            this.facing = facing;
            this.role = role;
        }

        void seed() {
            device.disableWorking();
            switch (role) {
                case "fluidInput" -> {
                    var hatch = (MTEHatchInput) device.getMetaTileEntity();
                    require(
                        hatch.fill(new FluidStack(FluidRegistry.WATER, 173), true) == 173,
                        "The native center input hatch refused the sentinel fluid");
                }
                case "fluidOutput" -> {
                    var hatch = (MTEHatchOutput) device.getMetaTileEntity();
                    var fluid = new FluidStack(FluidRegistry.WATER, 239);
                    require(
                        hatch.setFilter(fluid.copy()) && hatch.storePartial(fluid, false) && fluid.amount == 0,
                        "The native center output hatch refused the sentinel fluid");
                }
                case "itemInput", "itemOutput" -> {
                    int count = role.equals("itemInput") ? 7 : 11;
                    require(device.getStackInSlot(0) == null, "Unexpected existing center bus inventory");
                    device.setInventorySlotContents(0, new ItemStack(Items.paper, count));
                }
                default -> throw new IllegalStateException("Unknown native port role " + role);
            }
            device.markDirty();
        }

        JsonObject verify() {
            require(
                world.getTileEntity(x(position), y(position), z(position)) == device && device.getFrontFacing()
                    .ordinal() == facing,
                "A retained center port was replaced or turned");
            int amount;
            switch (role) {
                case "fluidInput" -> {
                    var fluid = ((MTEHatchInput) device.getMetaTileEntity()).getFluid();
                    require(
                        fluid != null && fluid.getFluid() == FluidRegistry.WATER && fluid.amount == 173,
                        "The retained center input fluid changed");
                    amount = fluid.amount;
                }
                case "fluidOutput" -> {
                    var hatch = (MTEHatchOutput) device.getMetaTileEntity();
                    var fluid = hatch.getFluid();
                    require(
                        hatch.isFluidLocked() && hatch.getFilter() != null
                            && hatch.getFilter()
                                .getFluid() == FluidRegistry.WATER
                            && fluid != null
                            && fluid.getFluid() == FluidRegistry.WATER
                            && fluid.amount == 239,
                        "The retained center output fluid or filter changed");
                    amount = fluid.amount;
                }
                case "itemInput", "itemOutput" -> {
                    var stack = device.getStackInSlot(0);
                    require(
                        stack != null && stack.getItem() == Items.paper
                            && stack.stackSize == (role.equals("itemInput") ? 7 : 11),
                        "The retained center bus inventory changed");
                    amount = stack.stackSize;
                }
                default -> throw new IllegalStateException("Unknown native port role " + role);
            }
            var doc = new JsonObject();
            doc.addProperty("role", role);
            doc.addProperty("metaId", device.getMetaTileID());
            doc.addProperty("facing", facing);
            doc.addProperty("amount", amount);
            return doc;
        }
    }
}
