// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.function.Consumer;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.ItemList;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.api.threads.RunnableMachineUpdate;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.tileentities.machines.multi.MTEDistillationTower;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Owns a regular GT Distillation Tower with one real output hatch per layer. */
final class HologramDedicatedDistillationFixture implements AutoCloseable {

    private static final int ORIGINAL_HEIGHT = 4, TARGET_HEIGHT = 3, MODEL = 1126, CASING_META = 1;
    private static final int[] WATER = { 173, 239 };
    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final int[] anchor;
    private final long origin, neighbor, replacementCap;
    private final HologramDedicatedTopologyAudit.Member casing;
    private final Long2ObjectOpenHashMap<HologramDedicatedTopologyAudit.Member> source = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<HologramDedicatedTopologyAudit.Member> target = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet owned = new LongOpenHashSet();
    private final BaseMetaTileEntity[] outputs = new BaseMetaTileEntity[3];
    private final Field height;
    private final BaseMetaTileEntity controller;
    private final MTEDistillationTower machine;
    private boolean obstruction;
    private final LinkedHashSet<HologramFormedStructure.Piece> detachedCapChecks = new LinkedHashSet<>();

    HologramDedicatedDistillationFixture(WorldServer world, EntityPlayerMP actor,
        HologramFourMachineWorldFixture fixture) throws Exception {
        this(world, actor, fixture, false);
    }

    HologramDedicatedDistillationFixture(WorldServer world, EntityPlayerMP actor,
        HologramFourMachineWorldFixture fixture, boolean replay) throws Exception {
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        anchor = fixture.anchor();
        origin = key(0, 0, 0);
        neighbor = key(2, 2, 1);
        replacementCap = key(0, 2, 1);
        casing = new HologramDedicatedTopologyAudit.Member(
            GregTechAPI.sBlockCasings4,
            CASING_META,
            -1,
            -1,
            HologramBlockIdentity.materialStack(GregTechAPI.sBlockCasings4, CASING_META));
        require(casing.billedItem() != null, "The native Distillation Tower casing has no billed item");
        height = MTEDistillationTower.class.getDeclaredField("mHeight");
        height.setAccessible(true);

        for (int y = 0; y < ORIGINAL_HEIGHT; y++) for (int z = 0; z <= 2; z++) for (int x = -1; x <= 1; x++)
            require(empty(key(x, y, z)), "Private Distillation Tower footprint is not vacant");
        require(empty(neighbor), "Private Distillation Tower neighbor is not vacant");
        try {
            var controllerStack = ItemList.Distillation_Tower.get(1);
            require(controllerStack.getItemDamage() == MODEL, "Expected the registered ordinary Distillation Tower");
            var type = MTEDistillationTower.class.getName();
            if (replay) fixture.mountController(controllerStack, type, ExtendedFacing.NORTH_NORMAL_NONE);
            else fixture.stageController(controllerStack, type, ExtendedFacing.NORTH_NORMAL_NONE);
            controller = (BaseMetaTileEntity) world.getTileEntity(anchor[0], anchor[1], anchor[2]);
            machine = (MTEDistillationTower) controller.getMetaTileEntity();
            recordDevice(origin, controller, controllerStack);
            for (int y = 0; y < ORIGINAL_HEIGHT; y++) for (int z = 0; z <= 2; z++) for (int x = -1; x <= 1; x++) {
                long pos = key(x, y, z);
                if (pos == origin || x == 0 && z == 1 && y > 0 && y < ORIGINAL_HEIGHT - 1) continue;
                if (y > 0 && x == 1 && z == 1) {
                    outputs[y - 1] = mount(pos, ItemList.Hatch_Output_LV, ForgeDirection.EAST);
                } else if (y == 0 && x == -1 && z == 1) {
                    mount(pos, ItemList.Hatch_Input_LV, ForgeDirection.WEST);
                } else if (y == 0 && x == 1 && z == 0) {
                    mount(pos, ItemList.Hatch_Energy_LV, ForgeDirection.NORTH);
                } else if (y == 0 && x == 1 && z == 2) {
                    mount(pos, ItemList.Hatch_Maintenance, ForgeDirection.EAST);
                } else {
                    require(
                        world.setBlock(x(pos), y(pos), z(pos), casing.block(), CASING_META, 2),
                        "Could not mount casing");
                    source.put(pos, casing);
                    owned.add(pos);
                }
            }
            for (int i = 0; i < WATER.length; i++) {
                var base = outputs[i];
                var hatch = (MTEHatchOutput) base.getMetaTileEntity();
                var water = new FluidStack(FluidRegistry.WATER, WATER[i]);
                require(
                    hatch.setFilter(water.copy()) && hatch.storePartial(water, false) && water.amount == 0,
                    "The retained native output hatch did not store the test fluid");
                base.disableWorking();
                base.markDirty();
            }
            for (var entry : source.long2ObjectEntrySet())
                if (y(entry.getLongKey()) < anchor[1] + TARGET_HEIGHT) target.put(entry.getLongKey(), entry.getValue());
            target.put(replacementCap, casing);
            owned.add(replacementCap);
            require(
                source.size() == 34 && target.size() == 26 && source.get(replacementCap) == null,
                "Fixture does not describe the independent native 34-to-26 shape");
            require(
                world.setBlock(x(neighbor), y(neighbor), z(neighbor), Blocks.gold_block, 0, 2),
                "Could not stage the private neighboring block");
            owned.add(neighbor);
            machine.setStructureUpdateTime(1);
        } catch (Exception | LinkageError failure) {
            try {
                close();
            } catch (RuntimeException | LinkageError restoring) {
                failure.addSuppressed(restoring);
            }
            throw failure;
        }
    }

    boolean formedBeforeEdit() throws IllegalAccessException {
        return nativeHeight() == ORIGINAL_HEIGHT && outputOrder(ORIGINAL_HEIGHT);
    }

    void stageReplay(JsonObject execution) {
        var removed = execution.getAsJsonArray("removedAppearances");
        var installed = execution.getAsJsonArray("installedAppearances");
        require(
            removed.size() == execution.get("committedRemovals")
                .getAsInt() && installed.size()
                    == execution.get("committedTargets")
                        .getAsInt()
                && removed.size() > 0
                && installed.size() > 0,
            "Replay requires the complete native replacement receipt");
        for (var appearance : removed) {
            var row = appearance.getAsJsonArray();
            long pos = replayPosition(row);
            var member = source.get(pos);
            require(
                target.get(pos) == null && recordedAs(row, member) && member.matches(world, x(pos), y(pos), z(pos)),
                "Replay removal did not match the original native member at " + position(pos));
            require(world.setBlockToAir(x(pos), y(pos), z(pos)), "Could not stage a committed removal for replay");
        }
        for (var appearance : installed) {
            var row = appearance.getAsJsonArray();
            long pos = replayPosition(row);
            var member = target.get(pos);
            require(
                source.get(pos) == null && recordedAs(row, member) && member.model() < 0 && empty(pos),
                "Replay installation did not match the committed native casing at " + position(pos));
            require(
                world.setBlock(x(pos), y(pos), z(pos), member.block(), member.metadata(), 3),
                "Could not stage a committed installation for replay");
        }
        for (long pos : owned) {
            if (pos == neighbor) continue;
            var member = target.get(pos);
            require(
                member == null ? empty(pos) : member.matches(world, x(pos), y(pos), z(pos)),
                "Replay staged a different native tower state at " + position(pos));
        }
        verifyRetainedEquipment();
    }

    private static long replayPosition(JsonArray row) {
        return CoordinatePacker.pack(
            row.get(0)
                .getAsInt(),
            row.get(1)
                .getAsInt(),
            row.get(2)
                .getAsInt());
    }

    private static boolean recordedAs(JsonArray row, HologramDedicatedTopologyAudit.Member member) {
        return member != null && Block.getIdFromBlock(member.block()) == row.get(3)
            .getAsInt()
            && member.metadata() == row.get(4)
                .getAsInt()
            && Math.max(0, member.model()) == row.get(5)
                .getAsInt();
    }

    BaseMetaTileEntity controller() {
        return controller;
    }

    int sourceHeight() throws IllegalAccessException {
        return nativeHeight();
    }

    HologramDedicatedTopologyAudit prepareSurvivalEdit(boolean fund, boolean cancelAfterHarvest) throws Exception {
        require(formedBeforeEdit() && fixture.bankReady(), "The private tower or finite AE storage is not ready");
        return new HologramDedicatedTopologyAudit(
            world,
            actor,
            fixture,
            origin,
            source,
            target,
            0,
            fund,
            cancelAfterHarvest);
    }

    void observeDetachedCapCheck(Object checked, String name, int a, int b, int c) {
        if (checked instanceof MTEDistillationTower && checked != machine)
            detachedCapChecks.add(new HologramFormedStructure.Piece(name, a, b, c));
    }

    /** Probe the native read-only preparation against an early roof; the live controller does not recheck on demand. */
    JsonObject verifyEarlyCap(Consumer<Boolean> observeWrites) throws Exception {
        require(formedBeforeEdit() && empty(replacementCap), "The natural four-floor tower was not ready");
        var oldRoof = new LongOpenHashSet();
        for (int z = 0; z <= 2; z++) for (int x = -1; x <= 1; x++) oldRoof.add(key(x, ORIGINAL_HEIGHT - 1, z));
        require(oldRoof.size() == 9 && oldRoofIntact(oldRoof), "The original nine roof members were not present");
        var before = fixture.resources();
        var result = new JsonObject();
        require(
            world.setBlock(x(replacementCap), y(replacementCap), z(replacementCap), casing.block(), CASING_META, 2),
            "Could not place the owned early third-floor cap");
        try {
            result.addProperty("liveFormed", machine.mMachine);
            result.addProperty("liveStructureChanged", machine.mStructureChanged);
            result.addProperty("liveHeight", height.getInt(machine) + 1);
            var tracker = ((HologramFormedStructure.Tracked) (Object) machine).gtmbFormationTracker();
            result.addProperty("trackedRevision", tracker.revision(machine.getExtendedFacing()));
            var tracked = tracker.pieces(machine.getExtendedFacing());
            result.add(
                "liveSuccessfulPieces",
                new Gson().toJsonTree(tracked == null ? Collections.emptyList() : tracked));

            HologramFormedStructure.Layout layout = null;
            String unavailable = "";
            try {
                layout = HologramFormedStructure.layout(machine);
            } catch (IOException invalid) {
                unavailable = invalid.getMessage();
            }
            var projection = new HologramStockNativeWire.Projection(
                controller.getMetaTileID(),
                HologramStockNativeWire.Operation.DEMOLISH,
                Collections.emptyMap(),
                Collections.emptyList(),
                0,
                1);
            // Direct server-side preparation with no network request or player admission.
            var recipe = new HologramStockNativeEntry.Intent(
                null,
                anchor[0],
                anchor[1],
                anchor[2],
                ForgeDirection.NORTH.ordinal(),
                fixture.toolSlot(),
                machine.getExtendedFacing()
                    .ordinal(),
                1,
                false,
                false,
                0,
                projection);
            observeWrites.accept(true);
            int authorized = 0;
            String refusal = "";
            try (var preparation = new HologramFormedActionPreparation(
                controller,
                machine,
                recipe,
                new NBTTagCompound())) {
                require(
                    preparation.advance(System.nanoTime() + 200_000_000L),
                    "Small read-only cap probe did not settle");
                var plan = preparation.demolition();
                require(plan != null, "Native preparation gave no result");
                authorized = plan.members()
                    .size();
                for (var member : plan.members()) require(
                    !oldRoof.contains(CoordinatePacker.pack(member.x(), member.y(), member.z())),
                    "The retained fourth-floor roof gained stale demolition authority");
            } catch (IOException denied) {
                refusal = denied.getMessage();
            } finally {
                observeWrites.accept(false);
            }
            if (layout == null) require(
                authorized == 0 && !unavailable.isEmpty() && unavailable.equals(refusal),
                "Invalidated GT source unexpectedly granted demolition authority");
            else if (layout.pieces()
                .size() == ORIGINAL_HEIGHT)
                require(
                    authorized == 0 && HologramFormedStructure.CHANGED_FOOTPRINT.equals(refusal)
                        && detachedCapChecks.size() == TARGET_HEIGHT,
                    "The cached four-floor authority did not reject the new three-floor native check");
            else require(
                layout.pieces()
                    .size() == TARGET_HEIGHT && authorized == target.size()
                    && refusal.isEmpty(),
                "Natural three-floor authority did not identify exactly its own members");
            result.addProperty("liveLayoutValid", layout != null);
            result.addProperty(
                "liveLayoutPieces",
                layout == null ? 0
                    : layout.pieces()
                        .size());
            result.add("detachedSuccessfulPieces", new Gson().toJsonTree(detachedCapChecks));
            result.addProperty("authorizedMembers", authorized);
            result.addProperty("authorizedFourthFloorMembers", 0);
            result.addProperty("refusal", refusal);
            require(oldRoofIntact(oldRoof), "Read-only preparation modified original roof members");
        } finally {
            require(
                world.setBlockToAir(x(replacementCap), y(replacementCap), z(replacementCap)) && empty(replacementCap),
                "Could not restore the owned early cap position");
        }
        var after = fixture.resources();
        require(
            oldRoofIntact(oldRoof) && !HologramConstructionJobs.active(actor)
                && fixture.recoveryState()
                    .getBoolean("clear")
                && before.getTag("inventory")
                    .equals(after.getTag("inventory"))
                && before.getTag("looseItems")
                    .equals(after.getTag("looseItems"))
                && before.getCompoundTag("ae")
                    .getTag("items")
                    .equals(
                        after.getCompoundTag("ae")
                            .getTag("items")),
            "The read-only stale proof changed the original roof, inventory, AE or pending work");
        result.addProperty("originalRoofCellsPreserved", oldRoof.size());
        result.addProperty("capRestored", true);
        result.addProperty("materialLedgerUnchanged", true);
        return result;
    }

    private boolean oldRoofIntact(LongOpenHashSet roof) {
        for (long member : roof) if (!source.get(member)
            .matches(world, x(member), y(member), z(member))) return false;
        return true;
    }

    void prepareObstruction(HologramDedicatedTopologyAudit audit) {
        audit.stageObstruction(replacementCap, () -> {
            require(!obstruction && empty(replacementCap), "The new cap coordinate was not originally empty");
            boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
            RunnableMachineUpdate.setCurrentThreadEnabled(false);
            try {
                require(
                    world.setBlock(x(replacementCap), y(replacementCap), z(replacementCap), Blocks.diamond_block, 0, 2),
                    "The independent actor could not obstruct the new cap");
                obstruction = true;
            } finally {
                RunnableMachineUpdate.setCurrentThreadEnabled(updates);
            }
        });
    }

    boolean formedAfterEdit() throws IllegalAccessException {
        return nativeHeight() == TARGET_HEIGHT && outputOrder(TARGET_HEIGHT);
    }

    JsonObject verifyReformed() throws IllegalAccessException {
        require(formedAfterEdit(), "The expected three-layer tower has not naturally formed");
        verifyRetainedEquipment();
        require(
            casing.matches(world, x(replacementCap), y(replacementCap), z(replacementCap)),
            "The target cap is not in the expected native cell");
        for (int z = 0; z <= 2; z++) for (int x = -1; x <= 1; x++)
            require(empty(key(x, ORIGINAL_HEIGHT - 1, z)), "The fourth native layer was not physically removed");
        require(empty(key(0, 1, 1)), "The first internal air cell was modified");
        var result = new JsonObject();
        result.addProperty("sourceHeight", ORIGINAL_HEIGHT);
        result.addProperty("targetHeight", TARGET_HEIGHT);
        result.addProperty("retainedOutputHatches", 2);
        result.addProperty("retainedLowerWater", WATER[0]);
        result.addProperty("retainedUpperWater", WATER[1]);
        result.addProperty("newCap", position(replacementCap));
        result.addProperty("nativeFormedNanos", System.nanoTime());
        result.addProperty("neighborIntact", true);
        return result;
    }

    void verifyRetainedEquipment() {
        require(
            world.getTileEntity(anchor[0], anchor[1], anchor[2]) == controller
                && world.getBlock(x(neighbor), y(neighbor), z(neighbor)) == Blocks.gold_block,
            "The original controller or adjacent world differs");
        for (int i = 0; i < WATER.length; i++) {
            var base = outputs[i];
            var old = (MTEHatchOutput) base.getMetaTileEntity();
            require(
                world.getTileEntity(base.xCoord, base.yCoord, base.zCoord) == base
                    && base.getFrontFacing() == ForgeDirection.EAST
                    && old.isFluidLocked()
                    && old.getFilter() != null
                    && old.getFilter()
                        .getFluid() == FluidRegistry.WATER
                    && old.getFluid() != null
                    && old.getFluid()
                        .isFluidEqual(new FluidStack(FluidRegistry.WATER, 1))
                    && old.getFluidAmount() == WATER[i],
                "The retained layered output hatch changed payload or identity");
        }
    }

    private boolean outputOrder(int layers) {
        // Null recipe entries deliberately request the real hatches without the recipe-specific wrappers.
        var routes = machine.getOutputHatches(new FluidStack[ORIGINAL_HEIGHT - 1]);
        if (routes.size() != layers - 1) return false;
        for (int i = 0; i < routes.size(); i++) if (routes.get(i) != outputs[i].getMetaTileEntity()) return false;
        return true;
    }

    private int nativeHeight() throws IllegalAccessException {
        return machine.mMachine && !machine.mStructureChanged ? height.getInt(machine) + 1 : 0;
    }

    private BaseMetaTileEntity mount(long pos, ItemList model, ForgeDirection facing) {
        ItemStack stack = model.get(1);
        int id = stack.getItemDamage();
        require(
            ((ItemMachines) stack.getItem()).placeBlockAt(
                stack,
                actor,
                world,
                x(pos),
                y(pos),
                z(pos),
                facing.ordinal(),
                .5F,
                .5F,
                .5F,
                GregTechAPI.METATILEENTITIES[id].getTileEntityBaseType()),
            "Native tower hatch placement failed");
        var base = (BaseMetaTileEntity) world.getTileEntity(x(pos), y(pos), z(pos));
        require(base.getMetaTileID() == id, "Native tower hatch has the wrong identity");
        base.setOwnerName(actor.getCommandSenderName());
        base.setOwnerUuid(actor.getUniqueID());
        base.setFrontFacing(facing);
        recordDevice(pos, base, stack);
        return base;
    }

    private void recordDevice(long key, BaseMetaTileEntity device, ItemStack material) {
        source.put(
            key,
            new HologramDedicatedTopologyAudit.Member(
                world.getBlock(x(key), y(key), z(key)),
                world.getBlockMetadata(x(key), y(key), z(key)),
                device.getMetaTileID(),
                device.getFrontFacing()
                    .ordinal(),
                material.copy()));
        owned.add(key);
    }

    private long key(int dx, int dy, int dz) {
        return CoordinatePacker.pack(anchor[0] + dx, anchor[1] + dy, anchor[2] + dz);
    }

    private static String position(long key) {
        return CoordinatePacker.unpackX(key) + ","
            + CoordinatePacker.unpackY(key)
            + ","
            + CoordinatePacker.unpackZ(key);
    }

    private static int x(long key) {
        return CoordinatePacker.unpackX(key);
    }

    private static int y(long key) {
        return CoordinatePacker.unpackY(key);
    }

    private static int z(long key) {
        return CoordinatePacker.unpackZ(key);
    }

    private boolean empty(long key) {
        return world.blockExists(x(key), y(key), z(key)) && world.getBlock(x(key), y(key), z(key)) == Blocks.air
            && world.getTileEntity(x(key), y(key), z(key)) == null;
    }

    @Override
    public void close() {
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
        RunnableMachineUpdate.setCurrentThreadEnabled(false);
        try {
            for (long key : owned) {
                if (empty(key)) continue;
                var prior = source.get(key);
                var next = target.get(key);
                require(
                    key == neighbor && world.getBlock(x(key), y(key), z(key)) == Blocks.gold_block
                        || obstruction && key == replacementCap
                            && world.getBlock(x(key), y(key), z(key)) == Blocks.diamond_block
                        || prior != null && prior.matches(world, x(key), y(key), z(key))
                        || next != null && next.matches(world, x(key), y(key), z(key)),
                    "Unexpected contents on the private tower's owned fixture coordinate " + position(key));
                require(world.setBlockToAir(x(key), y(key), z(key)), "Could not remove an owned fixture placement");
            }
            owned.clear();
        } finally {
            RunnableMachineUpdate.setCurrentThreadEnabled(updates);
        }
    }
}
