// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.github.bsideup.jabel.Desugar;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Test-only source and target oracle for one explicitly confirmed native topology edit. */
public final class HologramDedicatedTopologyAudit implements AutoCloseable {

    @Desugar
    record Member(Block block, int metadata, int model, int front, ItemStack billedItem) {

        boolean sameIdentity(Member other) {
            return other != null && block == other.block && metadata == other.metadata && model == other.model;
        }

        boolean sameState(Member other) {
            return sameIdentity(other) && (front < 0 || other.front < 0 || front == other.front);
        }

        boolean matches(World world, int x, int y, int z) {
            if (!world.blockExists(x, y, z) || world.getBlock(x, y, z) != block
                || world.getBlockMetadata(x, y, z) != metadata) return false;
            if (model < 0) return true;
            return world.getTileEntity(x, y, z) instanceof BaseMetaTileEntity device && device.getMetaTileID() == model
                && (front < 0 || device.getFrontFacing()
                    .ordinal() == front);
        }
    }

    private enum Change {
        ADD,
        REMOVE,
        SWAP,
        TURN
    }

    private static HologramDedicatedTopologyAudit current;
    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final boolean toAe;
    private final Long2ObjectMap<Member> source, target;
    private final Long2ObjectMap<Change> changes = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectMap<TileEntity> retained = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet union, removed = new LongOpenHashSet(), installed = new LongOpenHashSet();
    private final LongOpenHashSet writes = new LongOpenHashSet();
    private final Map<NBTTagCompound, Long> bill = new LinkedHashMap<>(), drops = new LinkedHashMap<>();
    private final NBTTagCompound before;
    private UUID request;
    private final boolean cancelAfterHarvest;
    private boolean accepted, nativeCancelRequested, changingFixture;
    private Long obstructed;
    private long firstInstall, lastRemove;
    private HologramConstructionJobs.Target active;
    private String issue = "";
    private int added, deleted, swapped, turned;
    private long firstWrite, lastWrite, beforeFirstOperation;
    private Map<NBTTagCompound, Long> held;

    HologramDedicatedTopologyAudit(WorldServer world, EntityPlayerMP actor, HologramFourMachineWorldFixture fixture,
        long controller, Long2ObjectMap<Member> source, Long2ObjectMap<Member> target, int recoveryDestination,
        boolean fund, boolean cancelAfterHarvest) throws Exception {
        require(
            current == null && !actor.capabilities.isCreativeMode
                && fixture.recoveryState()
                    .getBoolean("clear"),
            "The topology fixture needs one living survival actor and no pending recovery");
        require(
            recoveryDestination == 0 || recoveryDestination == 1,
            "This finite-stock topology witness supports pocket or AE recovery");
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        this.source = new Long2ObjectOpenHashMap<>(source);
        this.target = new Long2ObjectOpenHashMap<>(target);
        toAe = recoveryDestination == 1;
        this.cancelAfterHarvest = cancelAfterHarvest;
        require(
            source.containsKey(controller) && source.get(controller)
                .sameState(target.get(controller)),
            "The topology edit must retain the same controller");
        union = new LongOpenHashSet(source.keySet());
        union.addAll(target.keySet());
        for (long key : union) {
            var old = source.get(key);
            var next = target.get(key);
            if (!matches(old, key)) throw new IOException("The actual formed source differs at " + position(key));
            if (old != null && old.sameIdentity(next)) {
                if (old.block()
                    .hasTileEntity(old.metadata())) retained.put(key, world.getTileEntity(x(key), y(key), z(key)));
                if (!old.sameState(next)) {
                    changes.put(key, Change.TURN);
                    turned++;
                }
            } else if (next == null) {
                changes.put(key, Change.REMOVE);
                deleted++;
            } else {
                changes.put(key, old == null ? Change.ADD : Change.SWAP);
                if (old == null) added++;
                else swapped++;
                cost(bill, next);
            }
        }
        require(!changes.isEmpty(), "The topology oracle requires a real change");
        var supplies = new LinkedHashMap<NBTTagCompound, ItemStack>();
        for (var entry : changes.long2ObjectEntrySet()) {
            if (entry.getValue() != Change.ADD && entry.getValue() != Change.SWAP) continue;
            var item = target.get(entry.getLongKey())
                .billedItem();
            supplies.putIfAbsent(HologramFourMachineWorldAudit.identity(item), item);
        }
        var stock = ae(fixture.resources());
        var missing = new ArrayList<ItemStack>();
        bill.forEach((item, need) -> {
            long deficit = need - stock.getOrDefault(item, 0L);
            if (deficit > 0) {
                var stack = supplies.get(item)
                    .copy();
                stack.stackSize = Math.toIntExact(deficit);
                missing.add(stack);
            }
        });
        if (fund && !missing.isEmpty()) fixture.supply(missing, true);
        if (!fund) require(
            missing.size() == 1 && missing.get(0).stackSize == 1,
            "The stock guard must owe the single new native casing");
        before = fixture.resources();
        current = this;
    }

    void begin(UUID replacementRequest) throws Exception {
        require(request == null && replacementRequest != null, "Expected exactly one real topology confirmation");
        unchangedBeforeWrite();
        request = replacementRequest;
    }

    void admit(UUID replacementRequest) throws Exception {
        require(
            request != null && request.equals(replacementRequest) && !accepted,
            "Native acceptance differs from the actual confirmed topology request");
        unchangedBeforeWrite();
        accepted = true;
    }

    void stageObstruction(long key, Runnable stage) {
        require(
            request != null && obstructed == null && changes.get(key) == Change.ADD,
            "The independent obstruction must occupy one newly required native cell");
        changingFixture = true;
        try {
            stage.run();
            obstructed = key;
        } finally {
            changingFixture = false;
        }
    }

    private void unchangedBeforeWrite() throws Exception {
        var live = fixture.resources();
        require(
            issue.isEmpty() && writes.isEmpty()
                && inventory(live).equals(inventory(before))
                && ae(live).equals(ae(before))
                && ground(live).equals(ground(before)),
            "Previewing or confirming the topology wrote a member or changed the materials");
    }

    JsonObject difference() {
        var out = new JsonObject();
        out.addProperty("sourceCells", source.size());
        out.addProperty("targetCells", target.size());
        out.addProperty("added", added);
        out.addProperty("removed", deleted);
        out.addProperty("swapped", swapped);
        out.addProperty("turned", turned);
        out.addProperty("changed", swapped + turned);
        return out;
    }

    void worldWrite(World observed, int x, int y, int z) {
        if (observed != world || changingFixture) return;
        long key = CoordinatePacker.pack(x, y, z);
        if (!accepted && union.contains(key)) refuse("Preview or admission wrote a watched cell");
        if (active != null && !changes.containsKey(key)) refuse("The native operation wrote outside its changed cells");
        if (union.contains(key) && !changes.containsKey(key)) refuse("The native job rewrote a retained member");
        if (changes.containsKey(key)) {
            writes.add(key);
            lastWrite = System.nanoTime();
            if (firstWrite == 0) firstWrite = lastWrite;
        }
    }

    public static void entering(Object job, Object cell) {
        var audit = current;
        if (audit == null || !audit.owns((HologramConstructionJobs.Job) job)) return;
        audit.active = (HologramConstructionJobs.Target) cell;
        var actual = (HologramConstructionJobs.Job) job;
        if (audit.active.controller || !audit.changes.containsKey(key(audit.active)))
            audit.refuse("The native job tried to operate on the controller or an unchanged cell");
        if (audit.held != null) return;
        try {
            var first = audit.fixture.resources();
            audit.held = delta(ae(first), ae(audit.before));
            audit.beforeFirstOperation = System.nanoTime();
            audit.held.replaceAll((item, quantity) -> -quantity);
            require(
                actual.prepaid != null && audit.held.equals(audit.bill) && audit.writes.isEmpty(),
                "The full native bill was not already held before the first operation");
            require(
                inventory(first).equals(inventory(audit.before)) && ground(first).equals(ground(audit.before)),
                "The first operation did not use only the finite AE stock");
        } catch (Exception | LinkageError error) {
            audit.refuse(error.toString());
        }
    }

    public static void harvested(EntityPlayerMP player, World world, int x, int y, int z, Object value) {
        var audit = current;
        if (audit == null || audit.active == null || audit.actor != player || audit.world != world) return;
        long key = CoordinatePacker.pack(x, y, z);
        var change = audit.changes.get(key);
        var result = (HologramDemolition.Removal) value;
        if (key != key(audit.active) || change != Change.REMOVE && change != Change.SWAP) {
            audit.refuse("An addition or foreign cell was harvested by the topology job");
            return;
        }
        if (result.removed) {
            audit.lastRemove = System.nanoTime();
            if (!audit.removed.add(key) || audit.installed.contains(key))
                audit.refuse("An original was removed twice or after its replacement");
        }
        for (var item : result.drops) HologramFourMachineWorldAudit.add(audit.drops, item);
    }

    public static void operated(Object job, Object cell, Object outcome) {
        var audit = current;
        if (audit == null || !audit.owns((HologramConstructionJobs.Job) job)) return;
        var row = (HologramConstructionJobs.Target) cell;
        audit.active = null;
        if (outcome != HologramNativeConstruction.Outcome.PLACED) return;
        long key = key(row);
        var change = audit.changes.get(key);
        if (change == Change.REMOVE) {
            if (!audit.removed.contains(key)) audit.refuse("Removal did not complete through native harvest");
            if (audit.cancelAfterHarvest && audit.removed.size() == 1 && audit.installed.isEmpty()) {
                audit.nativeCancelRequested = HologramConstructionJobs.stopByPlayer(audit.actor, audit.request);
                if (!audit.nativeCancelRequested)
                    audit.refuse("Failed to stop the live native job after first harvest");
            }
            return;
        }
        if (audit.firstInstall == 0) audit.firstInstall = System.nanoTime();
        if (change == null || change == Change.SWAP && !audit.removed.contains(key)
            || !audit.installed.add(key)
            || !audit.matches(audit.target.get(key), key))
            audit.refuse("Committed placement disagreed with the independent target or operation order");
    }

    private boolean owns(HologramConstructionJobs.Job job) {
        return request != null && actor == job.player
            && request.equals(job.request)
            && job.source.operation() == HologramStockNativeWire.Operation.REPLACE;
    }

    long lastWriteNanos() {
        return lastWrite;
    }

    JsonObject verifyComplete() throws Exception {
        require(
            accepted && removed.size() == deleted + swapped
                && installed.size() == added + swapped + turned
                && writes.size() == changes.size()
                && held != null,
            "The acknowledged edit did not commit its whole delta");
        return verifyPartial(removed.size(), installed.size());
    }

    JsonObject verifyStopped(boolean cancelled) throws Exception {
        if (cancelled) require(
            accepted && nativeCancelRequested && held != null && firstInstall == 0,
            "Cancellation was not observed between live native harvest and placement");
        else require(
            writes.isEmpty() && (obstructed != null || held == null) && !nativeCancelRequested,
            "The obstruction caused a construction write or missing stock reached the first operation");
        return verifyPartial(cancelled ? 1 : 0, 0);
    }

    JsonObject verifyPartial(int committedRemovals, int committedTargets) throws Exception {
        require(request != null && issue.isEmpty(), "Topology witness was not admitted or disagreed " + issue);
        require(
            removed.size() == committedRemovals && installed.size() == committedTargets,
            "Unexpected partial counts");
        if (committedRemovals != 0 || committedTargets != 0) require(
            beforeFirstOperation > 0 && beforeFirstOperation <= firstWrite && firstWrite <= lastWrite,
            "The observed world writes did not follow the full native prepayment");
        Map<NBTTagCompound, Long> paid = new LinkedHashMap<>();
        for (long key : installed) if (changes.get(key) != Change.TURN) cost(paid, target.get(key));
        for (long key : union) {
            var expected = installed.contains(key) ? target.get(key) : removed.contains(key) ? null : source.get(key);
            if (obstructed != null && key == obstructed) {
                require(
                    world.getBlock(x(key), y(key), z(key)) == Blocks.diamond_block,
                    "The obstruction at the new native cell was removed");
            } else if (!matches(expected, key)) {
                throw new IOException("The actual terminal member differs at " + position(key));
            }
        }
        for (var entry : retained.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            require(
                world.getTileEntity(x(key), y(key), z(key)) == entry.getValue(),
                "Retained equipment was recreated");
        }
        var after = fixture.resources();
        var expectedAe = new LinkedHashMap<NBTTagCompound, Long>();
        paid.forEach((item, quantity) -> expectedAe.put(item, -quantity));
        if (toAe) drops.forEach((item, quantity) -> expectedAe.merge(item, quantity, Long::sum));
        expectedAe.values()
            .removeIf(quantity -> quantity == 0);
        require(delta(ae(after), ae(before)).equals(expectedAe), "Finite AE debit and recovery do not reconcile");
        require(
            delta(inventory(after), inventory(before)).equals(toAe ? java.util.Collections.emptyMap() : drops),
            "Pocket recovery differed from the actual native drops");
        require(
            ground(after).equals(ground(before)) && fixture.recoveryState()
                .getBoolean("clear"),
            "The terminal job left loose items or pending native recovery");
        var result = difference();
        result.addProperty("request", request.toString());
        result.addProperty("accepted", accepted);
        result.addProperty("nativeCancelRequested", nativeCancelRequested);
        result.addProperty("obstructionIntact", obstructed != null);
        result.addProperty("actualPaidItems", items(paid));
        result.addProperty("actualRecoveredItems", items(drops));
        result.addProperty("firstInstallNanos", firstInstall);
        result.addProperty("lastRemoveNanos", lastRemove);
        result.addProperty("committedRemovals", removed.size());
        result.addProperty("committedTargets", installed.size());
        result.addProperty("retainedDeviceIdentities", retained.size());
        result.addProperty("paidBeforeFirstOperation", held != null);
        result.addProperty(
            "fullBill",
            HologramFourMachineWorldAudit.counts(bill)
                .toString());
        result.addProperty(
            "actualPaid",
            HologramFourMachineWorldAudit.counts(paid)
                .toString());
        result.addProperty(
            "actualRecovered",
            HologramFourMachineWorldAudit.counts(drops)
                .toString());
        result.addProperty("exactMaterialLedger", true);
        result.addProperty("nativeRecoveryClear", true);
        if (nativeCancelRequested)
            result.addProperty("cancelBoundary", "Native server stopByPlayer after the first successful harvest");
        result.addProperty("firstWriteNanos", firstWrite);
        result.addProperty("lastWriteNanos", lastWrite);
        result.addProperty("prepaidObservedNanos", beforeFirstOperation);
        if (HologramDedicatedAssemblyProbe.enabled()
            && "shape-tower".equals(HologramDedicatedConstructionProbe.formedAction())) {
            result.add("removedAppearances", appearances(removed, source));
            result.add("installedAppearances", appearances(installed, target));
        }
        return result;
    }

    private static JsonArray appearances(LongOpenHashSet positions, Long2ObjectMap<Member> reference) {
        var result = new JsonArray();
        var gson = new Gson();
        for (long key : positions) {
            Member value = reference.get(key);
            result.add(
                gson.toJsonTree(
                    new int[] { x(key), y(key), z(key), Block.getIdFromBlock(value.block()), value.metadata(),
                        Math.max(0, value.model()) }));
        }
        return result;
    }

    private static long items(Map<NBTTagCompound, Long> items) {
        return items.values()
            .stream()
            .mapToLong(Long::longValue)
            .sum();
    }

    private static void cost(Map<NBTTagCompound, Long> counts, Member member) {
        require(member.billedItem() != null, "Native fixture target is missing its payable item");
        var item = member.billedItem()
            .copy();
        item.stackSize = 1;
        HologramFourMachineWorldAudit.add(counts, item);
    }

    private static Map<NBTTagCompound, Long> counts(NBTTagList entries) {
        var result = new LinkedHashMap<NBTTagCompound, Long>();
        for (int i = 0; i < entries.tagCount(); i++) {
            var row = (NBTTagCompound) entries.getCompoundTagAt(i)
                .copy();
            long amount = row.getLong("amount");
            row.removeTag("amount");
            result.put(row, amount);
        }
        return result;
    }

    private static Map<NBTTagCompound, Long> delta(Map<NBTTagCompound, Long> now, Map<NBTTagCompound, Long> old) {
        var result = new LinkedHashMap<>(now);
        old.forEach((item, quantity) -> result.merge(item, -quantity, Long::sum));
        result.values()
            .removeIf(quantity -> quantity == 0);
        return result;
    }

    private static Map<NBTTagCompound, Long> ae(NBTTagCompound resources) {
        return counts(
            resources.getCompoundTag("ae")
                .getTagList("items", 10));
    }

    private static Map<NBTTagCompound, Long> inventory(NBTTagCompound resources) {
        var projector = Item.itemRegistry.getNameForObject(ProjectorRegistry.projector);
        var terminal = ItemStack.loadItemStackFromNBT(
            resources.getCompoundTag("ae")
                .getCompoundTag("terminal"));
        var terminalItem = terminal == null ? "" : Item.itemRegistry.getNameForObject(terminal.getItem());
        var result = counts(resources.getTagList("inventory", 10));
        result.keySet()
            .removeIf(item -> projector.equals(item.getString("item")) || terminalItem.equals(item.getString("item")));
        return result;
    }

    private static Map<NBTTagCompound, Long> ground(NBTTagCompound resources) {
        return counts(resources.getTagList("looseItems", 10));
    }

    private void refuse(String reason) {
        if (issue.isEmpty()) issue = reason;
    }

    private boolean matches(Member member, long key) {
        int x = x(key), y = y(key), z = z(key);
        return member == null
            ? world.blockExists(x, y, z) && world.getBlock(x, y, z) == Blocks.air
                && world.getTileEntity(x, y, z) == null
            : member.matches(world, x, y, z);
    }

    private static long key(HologramConstructionJobs.Target row) {
        return CoordinatePacker.pack(row.x, row.y, row.z);
    }

    private static String position(long key) {
        return x(key) + "," + y(key) + "," + z(key);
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

    @Override
    public void close() {
        if (current == this) current = null;
    }
}
