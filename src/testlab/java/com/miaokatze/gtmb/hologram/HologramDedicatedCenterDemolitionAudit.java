// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.BlockEvent;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Owns one remote demolition witness after the paid 6/6 center has naturally formed. */
public final class HologramDedicatedCenterDemolitionAudit implements AutoCloseable {

    private static final String SITE_CHANGED = "原生拆除检查期间源格或操作上下文发生变化。";
    private static final String FORMATION_INVALIDATED = "NATIVE_SITE_FORMATION_UNAVAILABLE";
    private static volatile HologramDedicatedCenterDemolitionAudit live;

    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final HologramFormedStructure.Layout initialFormation;
    private final GameType originalGameType;
    private final LongOpenHashSet members;
    private final LongOpenHashSet removed = new LongOpenHashSet(), written = new LongOpenHashSet();
    private final Map<NBTTagCompound, Long> drops = new LinkedHashMap<>();
    private final JsonObject ready = new JsonObject(), first = new JsonObject();
    private final JsonObject failedCell = new JsonObject();
    private final long started = System.nanoTime(), origin;
    private final int[] anchor, neighbor, expectedFirst;
    private final boolean baseline, creative;
    private final int destination;
    private final NBTTagCompound before;
    private UUID request;
    private HologramStockNativeWire.Key prepareKey, admissionKey;
    private HologramFormedStructure.Layout preparedFormation, admittedFormation;
    private HologramFormedStructure.Proof firstFormation;
    private HologramStockNativeWire.Reply terminal;
    private JsonObject clientReceipt;
    private String failure = "", nativeFailure = "";
    private long preparedRevision, lastRemoved, activePosition;
    private Block attemptedBlock;
    private int attemptedMetadata;
    private int nativeAttempts, breakEvents, expiredBeforeWrite, neighborWrites, looseSpawns;
    private int settles, returnedSettles;
    private boolean inRemoval, inSettlement, neighborOwned, registered;

    HologramDedicatedCenterDemolitionAudit(WorldServer world, EntityPlayerMP actor,
        HologramFourMachineWorldFixture fixture, HologramDedicatedPaidTarget target,
        HologramFormedStructure.Proof proof, String run, String action) throws Exception {
        require(live == null, "Another demolition witness is live");
        baseline = "creative-baseline".equals(action);
        creative = baseline || "creative-demolish".equals(action);
        require(creative || "survival-demolish".equals(action), "Unknown center demolition arm");
        require(
            proof != null && proof.configurationExact()
                && proof.main() == 6
                && proof.channels()
                    .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL) == 6
                && proof.portCount() == 4,
            "Demolition requires a naturally formed paid 6/6 center");
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        machine = target.machine();
        originalGameType = actor.theItemInWorldManager.getGameType();
        require(
            originalGameType == GameType.SURVIVAL && !actor.capabilities.isCreativeMode,
            "Expected the original noncreative paid fixture actor");
        members = target.formedBodyPositions();
        anchor = fixture.anchor();
        origin = packed(anchor);
        require(
            members.size() == HologramDedicatedPreviewSpec.CENTER.expectedCells && members.contains(origin),
            "The fixture must witness all real six-sector members and the controller");
        neighbor = new int[] { anchor[0] + 3, anchor[1] + 1, anchor[2] - 2 };
        expectedFirst = new int[3];
        machine.getExtendedFacing()
            .getWorldOffset(new int[] { -11, -15, -3 }, expectedFirst);
        for (int i = 0; i < 3; i++) expectedFirst[i] += anchor[i];
        destination = creative ? 0 : 1;
        try {
            require(
                !members.contains(packed(neighbor)) && empty(neighbor[0], neighbor[1], neighbor[2]),
                "Adjacent sentry is not outside the owned native declaration in loaded air");
            require(
                world.setBlock(neighbor[0], neighbor[1], neighbor[2], Blocks.gold_block, 0, 2),
                "Could not stage the adjacent sentry in the owned test save");
            neighborOwned = true;
            initialFormation = currentFormation();
            require(
                proof.sameFormation(initialFormation.proof()) && proof.members() == initialFormation.proof()
                    .members(),
                "Adjacent sentry changed the accepted native formation");
            if (creative) actor.setGameType(GameType.CREATIVE);
            before = fixture.resources();
            require(
                fixture.recoveryState()
                    .getBoolean("clear"),
                "Earlier paid work still owns recovery");
            ready.addProperty("runId", run);
            ready.addProperty("action", action);
            ready.addProperty(
                "actor",
                actor.getUniqueID()
                    .toString());
            ready.add("anchor", new Gson().toJsonTree(anchor));
            ready.addProperty("slot", fixture.toolSlot());
            ready.addProperty("metaId", target.metaId());
            ready.addProperty("sourceMain", 6);
            ready.addProperty("sourceSectors", 6);
            ready.addProperty("formationRevision", proof.revision());
            ready.addProperty("bodyCells", members.size() - 1);
            ready.addProperty("controllerCells", 1);
            ready.addProperty("destination", destination);
            ready.addProperty("creative", creative);
            MinecraftForge.EVENT_BUS.register(this);
            registered = true;
            live = this;
        } catch (Exception | LinkageError error) {
            close();
            throw error;
        }
    }

    JsonObject ready() {
        return ready;
    }

    void replySubmitted(HologramStockNativeWire.Reply reply) {
        var key = reply.key()
            .request();
        if (request == null && reply.phase() == Phase.CAPABLE && reply.observation() != null) {
            var observation = reply.observation();
            var data = observation.siteSettings();
            if (observation.controller() == ready.get("metaId")
                .getAsInt() && observation.x() == anchor[0]
                && observation.y() == anchor[1]
                && observation.z() == anchor[2]
                && data.hasKey(HologramStockNativeWire.DEMOLITION_BODY_COUNT, 3)
                && data.getInteger(HologramStockNativeWire.DEMOLITION_DESTINATION) == destination) {
                if (data.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT) != members.size() - 1
                    || data.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) != 1
                    || data.func_150296_c()
                        .size() != 3
                    || observation.stage() != HologramStockNativeWire.Stage.FORMED
                    || reply.siteSnapshot() != null) {
                    fail("Demolition preview returned an unexpected scope or geometry");
                    return;
                }
                try {
                    preparedFormation = requireInitialLayout();
                    prepareKey = reply.key();
                    preparedRevision = observation.targetRevision();
                } catch (IOException | RuntimeException | LinkageError unavailable) {
                    fail("Could not independently verify the prepared native formation " + unavailable);
                }
            }
        }
        if (reply.phase() == Phase.ACCEPTED) {
            if (request == null && preparedRevision > 0 && prepareKey != null) {
                request = key;
                admissionKey = reply.key();
                try {
                    admittedFormation = requireInitialLayout();
                    require(
                        !prepareKey.request()
                            .equals(key) && admissionKey.sequence() > prepareKey.sequence()
                            && preparedFormation.proof()
                                .sameFormation(admittedFormation.proof()),
                        "The live admission did not preserve the exact prepared formation");
                } catch (IOException | RuntimeException | LinkageError unavailable) {
                    fail("Could not independently verify the admitted native formation " + unavailable);
                }
            } else if (!key.equals(request)) fail("More than one demolition request was admitted");
        }
        if (key.equals(request) && (reply.phase() == Phase.COMPLETE || reply.phase() == Phase.STOPPED
            || reply.phase() == Phase.REFUSED
            || reply.phase() == Phase.RECOVERY_PENDING)) terminal = reply;
    }

    private HologramFormedStructure.Layout currentFormation() throws IOException {
        var controller = HologramFormedMember.loadedController(world, anchor[0], anchor[1], anchor[2]);
        require(
            controller != null && controller == machine.getBaseMetaTileEntity()
                && controller.getMetaTileEntity() == machine,
            "The native witness did not read the original controller");
        var layout = HologramFormedStructure.layout(machine);
        require(
            layout.proof() != null && layout.proof()
                .configurationExact()
                && !layout.pieces()
                    .isEmpty(),
            "The native witness needs the exact formed center and its accepted pieces");
        return layout;
    }

    private HologramFormedStructure.Layout requireInitialLayout() throws IOException {
        var layout = currentFormation();
        var current = layout.proof();
        var initial = initialFormation.proof();
        require(
            layout.definition() == initialFormation.definition() && layout.facing() == initialFormation.facing()
                && layout.pieces()
                    .equals(initialFormation.pieces())
                && current.main() == initial.main()
                && current.channels()
                    .equals(initial.channels())
                && current.portCount() == initial.portCount()
                && current.members() == initial.members()
                && current.requiredChannels()
                    .equals(initial.requiredChannels()),
            "The exact confirmed native pieces or settings changed after the fixture was formed");
        return layout;
    }

    void worldWrite(World observed, int x, int y, int z) {
        if (observed != world) return;
        long key = CoordinatePacker.pack(x, y, z);
        if (key == packed(neighbor)) neighborWrites++;
        if (members.contains(key)) {
            if (request == null) expiredBeforeWrite++;
            written.add(key);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void beforeBreak(BlockEvent.BreakEvent event) {
        if (!ownsEvent(event)) return;
        breakEvents++;
        if (activePosition == CoordinatePacker.pack(event.x, event.y, event.z) && attemptedBlock == null) {
            attemptedBlock = event.block;
            attemptedMetadata = event.blockMetadata;
        }
        if (nativeAttempts == 0) {
            first.addProperty("forgeEntered", true);
            first.addProperty("canceledBefore", event.isCanceled());
            first.addProperty("sourceIntactBeforeEvent", sameEventSource(event));
            recordProof("before");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void afterBreak(BlockEvent.BreakEvent event) {
        if (ownsEvent(event) && nativeAttempts == 0) {
            first.addProperty("forgeReturned", true);
            first.addProperty("canceledAfter", event.isCanceled());
            first.addProperty("sourceIntactAfterEvent", sameEventSource(event));
            recordProof("after");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void escapedDrop(EntityJoinWorldEvent event) {
        if (event.world == world && (inRemoval || inSettlement)
            && !event.isCanceled()
            && event.entity instanceof EntityItem) looseSpawns++;
    }

    private boolean ownsEvent(BlockEvent.BreakEvent event) {
        return inRemoval && event.world == world && event.getPlayer() == actor;
    }

    private boolean sameEventSource(BlockEvent.BreakEvent event) {
        return world.getBlock(event.x, event.y, event.z) == event.block
            && world.getBlockMetadata(event.x, event.y, event.z) == event.blockMetadata;
    }

    private void recordProof(String name) {
        try {
            var proof = HologramFormedStructure.current(machine);
            first.addProperty(name + "FormationRevision", proof.revision());
            if ("before".equals(name)) firstFormation = proof;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            first.addProperty(name + "FormationRevision", -1);
            first.addProperty(name + "FormationReason", unavailable.getMessage());
        }
    }

    public static void removalEntered(EntityPlayerMP actor, World world, int x, int y, int z, boolean whole) {
        var audit = live;
        if (audit == null || !audit.ownsRemoval(actor, world, whole)) return;
        if (audit.inRemoval) audit.fail("Unexpected nested native removal");
        audit.inRemoval = true;
        audit.activePosition = CoordinatePacker.pack(x, y, z);
        audit.attemptedBlock = null;
        if (audit.nativeAttempts == 0) {
            audit.first.add("position", new Gson().toJsonTree(new int[] { x, y, z }));
            audit.first.addProperty("block", Block.blockRegistry.getNameForObject(world.getBlock(x, y, z)));
            audit.first.addProperty("metadata", world.getBlockMetadata(x, y, z));
        }
    }

    public static void firstCheck(String name, boolean value) {
        var audit = live;
        if (audit != null && audit.inRemoval && audit.nativeAttempts == 0) audit.first.addProperty(name, value);
    }

    public static void firstPostCheck(boolean value) {
        var audit = live;
        if (audit == null || !audit.inRemoval || audit.nativeAttempts != 0) return;
        audit.first.addProperty(
            audit.first.has("exactSourceAfterPost") ? "sourceOwnedAfterPost" : "exactSourceAfterPost",
            value);
    }

    public static void removalReturned(EntityPlayerMP actor, World world, int x, int y, int z, boolean whole,
        Object result) {
        var audit = live;
        if (audit == null || !audit.ownsRemoval(actor, world, whole)) return;
        audit.inRemoval = false;
        var removal = (HologramDemolition.Removal) result;
        String error = removal.failure == null ? ""
            : removal.failure.getClass()
                .getName() + ": " + removal.failure.getMessage();
        if (audit.nativeAttempts++ == 0) {
            audit.first.addProperty("removed", removal.removed);
            audit.first.addProperty("error", error);
        }
        if (!error.isEmpty() && audit.nativeFailure.isEmpty())
            audit.nativeFailure = x + "," + y + "," + z + " " + error;
        if (!removal.removed || !error.isEmpty()) audit.recordFailedCell(x, y, z, removal.removed, error);
        if (removal.removed) audit.recordRemoved(x, y, z);
        for (var drop : removal.drops) HologramFourMachineWorldAudit.add(audit.drops, drop);
    }

    private void recordFailedCell(int x, int y, int z, boolean removedByNative, String error) {
        if (failedCell.has("position")) return;
        failedCell.add("position", new Gson().toJsonTree(new int[] { x, y, z }));
        failedCell.addProperty("attempt", nativeAttempts);
        failedCell.addProperty("removed", removedByNative);
        failedCell.addProperty("error", error);
        if (attemptedBlock != null) {
            failedCell.addProperty("block", Block.blockRegistry.getNameForObject(attemptedBlock));
            failedCell.addProperty("metadata", attemptedMetadata);
        }
        try {
            var provider = world.theChunkProviderServer;
            var chunk = provider == null ? null
                : HologramCutWorld.loadedNativeChunk(world, provider.loadedChunkHashMap, x >> 4, z >> 4);
            failedCell.addProperty("loadedAtReturn", chunk != null);
            if (chunk == null) return;
            int localX = x & 15, localZ = z & 15;
            String block = Block.blockRegistry.getNameForObject(chunk.getBlock(localX, y, localZ));
            int metadata = chunk.getBlockMetadata(localX, y, localZ);
            var tile = chunk.chunkTileEntityMap.get(new ChunkPosition(localX, y, localZ));
            failedCell.addProperty("currentBlock", block);
            failedCell.addProperty("currentMetadata", metadata);
            failedCell.addProperty(
                "currentTileClass",
                tile == null ? ""
                    : tile.getClass()
                        .getName());
            if (attemptedBlock == null) {
                failedCell.addProperty("block", block);
                failedCell.addProperty("metadata", metadata);
            }
        } catch (RuntimeException | LinkageError unavailable) {
            failedCell.addProperty("readError", unavailable.toString());
        }
    }

    private boolean ownsRemoval(EntityPlayerMP player, World observed, boolean whole) {
        return whole && player == actor && world == observed && request != null && terminal == null;
    }

    private void recordRemoved(int x, int y, int z) {
        long key = CoordinatePacker.pack(x, y, z);
        if (!members.contains(key) || !removed.add(key)) fail("Removal escaped or repeated a confirmed member");
        if (key == origin && removed.size() != members.size()) fail("Controller was removed before the machine body");
        lastRemoved = key;
    }

    public static void settlement(EntityPlayerMP actor, UUID request, boolean entering) {
        var audit = live;
        if (audit == null || audit.actor != actor || !request.equals(audit.request)) return;
        audit.inSettlement = entering;
        if (!entering) {
            audit.returnedSettles++;
            return;
        }
        audit.settles++;
        try {
            audit.requireNoDelivery(audit.fixture.resources());
        } catch (Exception | LinkageError failed) {
            audit.fail(failed.toString());
        }
    }

    private void requireNoDelivery(NBTTagCompound current) {
        require(
            ae(current).equals(ae(before)) && current.getTag("inventory")
                .equals(before.getTag("inventory"))
                && current.getTag("looseItems")
                    .equals(before.getTag("looseItems")),
            "Items were delivered before terminal settlement");
    }

    private static NBTTagList ae(NBTTagCompound resources) {
        return resources.getCompoundTag("ae")
            .getTagList("items", 10);
    }

    private static Map<NBTTagCompound, Long> counts(NBTTagList rows) {
        var result = new LinkedHashMap<NBTTagCompound, Long>();
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = (NBTTagCompound) rows.getCompoundTagAt(i)
                .copy();
            long amount = row.getLong("amount");
            row.removeTag("amount");
            result.put(row, amount);
        }
        return result;
    }

    private boolean empty(int x, int y, int z) {
        return world.blockExists(x, y, z) && world.getBlock(x, y, z) == Blocks.air
            && world.getTileEntity(x, y, z) == null;
    }

    private void fail(String detail) {
        if (failure.isEmpty()) failure = detail;
    }

    void requirePendingHealthy() {
        require(System.nanoTime() - started < 600_000_000_000L, "Timed out waiting for native center demolition");
        require(failure.isEmpty(), failure);
        require(expiredBeforeWrite == 0 && neighborWrites == 0, "Confirmation or neighboring world scope changed");
    }

    private JsonObject formationWitness() {
        var witness = new JsonObject();
        witness.add("initial", describeFormation(initialFormation));
        if (preparedFormation != null) {
            var prepared = describeFormation(preparedFormation);
            prepared.addProperty(
                "request",
                prepareKey.request()
                    .toString());
            prepared.addProperty("sequence", prepareKey.sequence());
            prepared.addProperty("targetRevision", preparedRevision);
            witness.add("prepared", prepared);
        }
        if (admittedFormation != null) {
            var admitted = describeFormation(admittedFormation);
            admitted.addProperty(
                "request",
                admissionKey.request()
                    .toString());
            admitted.addProperty("sequence", admissionKey.sequence());
            witness.add("admitted", admitted);
        }
        return witness;
    }

    private static JsonObject describeFormation(HologramFormedStructure.Layout formation) {
        var proof = formation.proof();
        var layout = new JsonObject();
        layout.addProperty("main", proof.main());
        layout.addProperty("exact", proof.configurationExact());
        layout.addProperty("ports", proof.portCount());
        layout.addProperty("nativeMembers", proof.members());
        layout.addProperty(
            "facing",
            formation.facing()
                .ordinal());
        layout.addProperty(
            "definition",
            formation.definition()
                .getClass()
                .getName());
        layout.addProperty(
            "requiredChannels",
            proof.requiredChannels()
                .toString());
        var channels = new JsonObject();
        for (Object key : proof.channels()
            .func_150296_c())
            channels.addProperty(
                (String) key,
                proof.channels()
                    .getInteger((String) key));
        layout.add("channels", channels);
        var pieces = new JsonArray();
        for (var piece : formation.pieces()) {
            var node = new JsonObject();
            node.addProperty("name", piece.name());
            node.addProperty("a", piece.a());
            node.addProperty("b", piece.b());
            node.addProperty("c", piece.c());
            pieces.add(node);
        }
        layout.add("pieces", pieces);
        var snapshot = new JsonObject();
        snapshot.addProperty("revision", proof.revision());
        snapshot.add("layout", layout);
        return snapshot;
    }

    JsonObject diagnostics() {
        var result = new JsonObject();
        result.add("ready", ready);
        result.add("formationWitness", formationWitness());
        result.add("firstNativeCell", first);
        result.addProperty("nativeAttempts", nativeAttempts);
        result.addProperty("forgeBreakEvents", breakEvents);
        result.addProperty("nativeRemoved", removed.size());
        result.addProperty("worldWrittenCells", written.size());
        result.addProperty("writesBeforeAccepted", expiredBeforeWrite);
        result.addProperty("neighborWrites", neighborWrites);
        result.addProperty("settlements", settles);
        result.addProperty("settlementsReturned", returnedSettles);
        result.addProperty("capturedDropKinds", drops.size());
        result.addProperty(
            "capturedDropItems",
            drops.values()
                .stream()
                .mapToLong(Long::longValue)
                .sum());
        result.addProperty("looseItemSpawns", looseSpawns);
        result.addProperty("failure", failure);
        result.addProperty("nativeFailure", nativeFailure);
        if (failedCell.has("position")) result.add("failedNativeCell", failedCell);
        if (clientReceipt != null) result.add("client", clientReceipt);
        if (request != null) result.addProperty("request", request.toString());
        if (terminal != null) {
            result.addProperty(
                "phase",
                terminal.phase()
                    .name());
            result.addProperty("terminalCount", terminal.placed());
            result.addProperty("terminalReason", terminal.reason());
        }
        return result;
    }

    JsonObject verify(JsonObject client) throws Exception {
        clientReceipt = client;
        requirePendingHealthy();
        require(
            request != null && terminal != null
                && prepareKey != null
                && admittedFormation != null
                && prepareKey.request()
                    .toString()
                    .equals(
                        client.get("prepareRequest")
                            .getAsString())
                && request.toString()
                    .equals(
                        client.get("request")
                            .getAsString())
                && ready.get("runId")
                    .equals(client.get("runId"))
                && ready.get("actor")
                    .equals(client.get("actor"))
                && ready.get("action")
                    .equals(client.get("action"))
                && ready.get("anchor")
                    .equals(client.get("anchor"))
                && preparedRevision == client.get("targetRevision")
                    .getAsLong()
                && destination == client.get("destination")
                    .getAsInt()
                && terminal.placed() == client.get("count")
                    .getAsInt()
                && terminal.phase()
                    .name()
                    .equals(
                        client.get("phase")
                            .getAsString()),
            "Client result does not belong to the selected formed center and confirmed native request");
        require(
            first.has("position")
                && Arrays.equals(expectedFirst, new Gson().fromJson(first.get("position"), int[].class))
                && "chisel:factoryblock".equals(
                    first.get("block")
                        .getAsString())
                && first.get("metadata")
                    .getAsInt() == 3
                && booleanValue("forgeEntered")
                && booleanValue("forgeReturned")
                && !booleanValue("canceledBefore")
                && !booleanValue("canceledAfter")
                && booleanValue("sourceIntactBeforeEvent")
                && booleanValue("sourceIntactAfterEvent")
                && booleanValue("sourceOwnedBeforePost")
                && booleanValue("exactSourceAfterPost")
                && firstFormation != null
                && admittedFormation.proof()
                    .sameFormation(firstFormation)
                && firstFormation.members() == admittedFormation.proof()
                    .members()
                && first.get("afterFormationRevision")
                    .getAsLong() == -1
                && first.has("afterFormationReason")
                && FORMATION_INVALIDATED.equals(
                    first.get("afterFormationReason")
                        .getAsString()),
            "The independent Forge event did not invalidate the original tower proof with the original cell intact");
        require(settles == 1 && returnedSettles == 1 && looseSpawns == 0, "Missing unique terminal settlement");
        var after = fixture.resources();
        require(
            after.getTag("inventory")
                .equals(before.getTag("inventory")),
            "Terminal demolition changed the actor inventory or its item NBT");
        if (baseline) {
            require(
                terminal.phase() == Phase.STOPPED && terminal.placed() == 0
                    && nativeAttempts == 1
                    && breakEvents == 1
                    && removed.isEmpty()
                    && written.isEmpty()
                    && drops.isEmpty()
                    && !booleanValue("removed")
                    && first.has("sourceOwnedAfterPost")
                    && !booleanValue("sourceOwnedAfterPost")
                    && nativeFailure.endsWith(SITE_CHANGED),
                "The baseline took a different native branch than the player report");
            requireNoDelivery(after);
        } else {
            require(
                terminal.phase() == Phase.COMPLETE && terminal.placed() == members.size()
                    && nativeAttempts == members.size()
                    && breakEvents == members.size()
                    && removed.size() == members.size()
                    && written.size() == members.size()
                    && lastRemoved == origin
                    && nativeFailure.isEmpty()
                    && booleanValue("sourceOwnedAfterPost")
                    && booleanValue("removed"),
                "The candidate did not remove the confirmed machine and controller completely");
            for (long key : members) require(
                empty(CoordinatePacker.unpackX(key), CoordinatePacker.unpackY(key), CoordinatePacker.unpackZ(key)),
                "A confirmed member or tile remained after the native job");
            if (creative) {
                require(drops.isEmpty(), "Creative demolition emitted captured material");
                requireNoDelivery(after);
            } else {
                var recovered = counts(ae(after));
                counts(ae(before)).forEach((item, amount) -> recovered.merge(item, -amount, Long::sum));
                recovered.values()
                    .removeIf(amount -> amount == 0);
                require(
                    !drops.isEmpty() && recovered.equals(drops)
                        && after.getTag("looseItems")
                            .equals(before.getTag("looseItems")),
                    "The selected AE destination did not receive exactly the native captured drops");
            }
        }
        require(
            world.getBlock(neighbor[0], neighbor[1], neighbor[2]) == Blocks.gold_block
                && world.getBlockMetadata(neighbor[0], neighbor[1], neighbor[2]) == 0,
            "The adjacent sentry changed during demolition");
        require(
            fixture.recoveryState()
                .getBoolean("clear"),
            "The terminal job left work or recovery pending");
        require(
            client.get("admitted")
                .getAsBoolean()
                && client.get("confirmationClosed")
                    .getAsBoolean()
                && client.get("worldProjectionDraws")
                    .getAsLong() == 0,
            "The native confirmation did not close cleanly after admission and terminal reply");
        var result = diagnostics();
        result.addProperty("neighborIntact", true);
        result.addProperty("controllerLast", !baseline);
        result.addProperty("recoveryClear", true);
        result.addProperty("exactDelivery", true);
        result.addProperty("playerInventoryUnchanged", true);
        return result;
    }

    private boolean booleanValue(String field) {
        return first.has(field) && first.get(field)
            .getAsBoolean();
    }

    private static long packed(int[] p) {
        return CoordinatePacker.pack(p[0], p[1], p[2]);
    }

    @Override
    public void close() {
        if (live == this) live = null;
        if (registered) {
            MinecraftForge.EVENT_BUS.unregister(this);
            registered = false;
        }
        try {
            if (neighborOwned && world.blockExists(neighbor[0], neighbor[1], neighbor[2])
                && world.getBlock(neighbor[0], neighbor[1], neighbor[2]) == Blocks.gold_block
                && world.getBlockMetadata(neighbor[0], neighbor[1], neighbor[2]) == 0) {
                require(
                    world.setBlockToAir(neighbor[0], neighbor[1], neighbor[2]),
                    "Could not restore adjacent sentry");
                neighborOwned = false;
            }
        } finally {
            if (actor.theItemInWorldManager.getGameType() != originalGameType) actor.setGameType(originalGameType);
        }
    }
}
