// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.read;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.write;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerManager;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.event.world.ChunkWatchEvent;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Mask;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;
import com.mojang.authlib.GameProfile;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.network.handshake.NetworkDispatcher;
import cpw.mods.fml.relauncher.ReflectionHelper;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;

/** Dedicated-only wire and world witnesses. The fixture uses the same production workers and edit journal. */
public final class HologramDedicatedAssemblyProbe implements AutoCloseable {

    private static final String MODE = "gtmb.testlab.assembly";
    private static final int WIDTH = 20;
    private static final int CELLS = WIDTH * 2;
    private static final int SETTLE = 110;

    private final Path output;
    private final String run;
    private final boolean performanceOnly = HologramDedicatedPerformance.enabled();
    private final UUID actorId, secondId;
    private final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    private final Map<Operation, List<Frame>> recorded = new LinkedHashMap<>();
    private final Operation formedOperation;
    private final JsonArray actions = new JsonArray();
    private final JsonArray preparation = new JsonArray();
    private final List<int[]> floor = new ArrayList<>();
    private WorldServer world;
    private EntityPlayerMP actor;
    private FakePlayer second;
    private HologramDev10Fixture dev10;
    private HologramFourMachineWorldFixture areaFixture;
    private HologramFourMachineWorldFixture towerFixture;
    private HologramDedicatedDistillationFixture replayTower;
    private JsonObject towerExecution;
    private EmbeddedChannel secondTransport;
    private List<EntityPlayerMP> watched;
    private int watchX, watchZ;
    private int x, y, z, step, breakEvents, originalReplaySlot = -1;
    private long stepAt, replayAt, replayDeadline, formedCompleteAt;
    private UUID replayJob;
    private int replayIndex;
    private boolean cancelIssued, replaying, closed, duplicateInjected, watcherRecovered, wrongDimensionRejected;
    private boolean replayWaitingForChunks, replayComplete, towerStaged, towerRestored;
    private long maskBytes, maskPackets, secondMaskPackets;
    private Frame deliberateDuplicate;
    private JsonObject client;
    private HologramLightStudy lights;

    HologramDedicatedAssemblyProbe(Path output, String run, UUID actorId) {
        this.output = output;
        this.run = run;
        this.actorId = actorId;
        secondId = UUID.nameUUIDFromBytes(("GTMB-assembly-" + run).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        formedOperation = HologramDedicatedConstructionProbe.formedDemolition() ? Operation.STRUCTURE_DEMOLISH
            : !HologramDedicatedConstructionProbe.formedTopologyAction()
                .isEmpty() ? Operation.REPLACE : null;
        require(
            HologramAnimationConfig.enabled() == expected(),
            "Linux server did not load the animation configuration");
    }

    public static boolean enabled() {
        return System.getProperty(MODE) != null;
    }

    public static boolean expected() {
        return "on".equals(System.getProperty(MODE));
    }

    public static boolean area() {
        return dev10() || "assembly-area".equals(System.getProperty("gtmb.testlab.dedicatedScenario"));
    }

    public static boolean dev10() {
        return "assembly-dev10".equals(System.getProperty("gtmb.testlab.dedicatedScenario"));
    }

    private static boolean observeTiming() {
        return dev10() || Boolean.getBoolean("gtmb.hologram.placementTiming");
    }

    void attach(WorldServer world, EntityPlayerMP actor) throws Exception {
        this.world = world;
        this.actor = actor;
        if (observeTiming()) HologramAssemblyWire.observeTiming((id, phase, tick) -> {
            var event = new JsonObject();
            event.addProperty("job", id.toString());
            event.addProperty("phase", phase);
            event.addProperty("worldTick", tick);
            event.addProperty("serverNanos", System.nanoTime());
            preparation.add(event);
        });
        HologramAssemblyWire.observe(this::sent);
        HologramAssemblyWire.observeMasks(this::masked);
        if (area() && !dev10()) MinecraftForge.EVENT_BUS.register(this);
        if (!expected() || !area() && !HologramDedicatedConstructionProbe.carried() && formedOperation == null) return;
        require(HologramAssemblyWire.registered(), "Registered visual channel unavailable");
        second = FakePlayerFactory.get(world, new GameProfile(secondId, "GTMBFxWitness"));
        second.setPosition(actor.posX + 8192, actor.posY, actor.posZ);
        // Forge's PLAYER selector produces no dispatch when the bound channel has no handshake dispatcher.
        secondTransport = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        var manager = new NetworkManager(false);
        ReflectionHelper.findField(NetworkManager.class, "channel", "field_150746_k")
            .set(manager, secondTransport);
        require(
            manager.channel() == secondTransport && secondTransport.attr(NetworkDispatcher.FML_DISPATCHER)
                .get() == null,
            "The simulated subscriber must have a live channel without a play handshake");
        second.playerNetServerHandler = new NetHandlerPlayServer(MinecraftServer.getServer(), manager, second) {

            @Override
            public void sendPacket(Packet packet) {}
        };
        world.playerEntities.add(second);
    }

    private void sent(EntityPlayerMP recipient, Frame frame) {
        var id = recipient.getUniqueID();
        if (!id.equals(actorId) && !id.equals(secondId) || frame == deliberateDuplicate) return;
        var sample = deliveries.computeIfAbsent(
            frame.job(),
            ignored -> new Delivery(frame.operation(), replaying, frame.groups(), !performanceOnly));
        sample.record(id.equals(actorId), frame);
        if (replaying && replayJob == null) replayJob = frame.job();
        if (id.equals(actorId) && !replaying && (area() || HologramDedicatedConstructionProbe.carried())) {
            recorded.computeIfAbsent(frame.operation(), ignored -> new ArrayList<>())
                .add(frame);
        }
        if (id.equals(actorId) && !replaying
            && frame.operation() == formedOperation
            && world.getPlayerManager()
                .isPlayerWatchingChunk(actor, frame.chunkX(), frame.chunkZ())) {
            var selected = recorded.computeIfAbsent(formedOperation, ignored -> new ArrayList<>());
            if (selected.isEmpty() || selected.size() < 24 && selected.get(0)
                .job()
                .equals(frame.job())) selected.add(frame);
        }
    }

    private void masked(EntityPlayerMP recipient, Mask mask) {
        if (recipient.getUniqueID()
            .equals(secondId)) {
            secondMaskPackets++;
            return;
        }
        if (!recipient.getUniqueID()
            .equals(actorId)) return;
        maskPackets++;
        if (performanceOnly) return;
        var wire = Unpooled.buffer();
        try {
            new HologramAssemblyWire.MaskPacket(mask).toBytes(wire);
            maskBytes += wire.readableBytes();
        } finally {
            wire.release();
        }
    }

    void serverTick(long span) {
        if (dev10 != null) dev10.serverTick(span);
    }

    boolean advanceArea() throws Exception {
        if (dev10()) {
            if (dev10 == null) {
                dev10 = new HologramDev10Fixture(world, actor, output);
                var ready = dev10.stage();
                ready.addProperty("runId", run);
                write(output.resolve("server-2.json"), ready);
            }
            if (!Files.isRegularFile(output.resolve("client-2.json"))) return false;
            requireMarker("client-2.json");
            if (expected() && watched == null) {
                if (!world.getPlayerManager()
                    .isPlayerWatchingChunk(actor, dev10.chunkX(), dev10.chunkZ())) return false;
                subscribe(dev10.chunkX(), dev10.chunkZ(), false);
            }
            return dev10.advance() && replayFinished();
        }
        if (areaFixture == null) stageArea();
        if (!Files.isRegularFile(output.resolve("client-2.json"))) return false;
        requireMarker("client-2.json");
        long now = world.getTotalWorldTime();
        if (stepAt != 0 && now - stepAt < SETTLE) {
            if (step == 1 && expected() && !duplicateInjected) exerciseActiveWatch();
            return false;
        }
        switch (step) {
            case 0 -> {
                if (expected() && watched == null) {
                    int far = (x + WIDTH - 1) >> 4;
                    if (!world.getPlayerManager()
                        .isPlayerWatchingChunk(actor, far, z >> 4)) return false;
                    subscribe(far, z >> 4, false);
                }
                placeBlueprint();
                stepAt = now;
            }
            case 1 -> {
                require(
                    siteCount() == CELLS && stock() == 0 && HologramConstructionJobs.find(actor) == null,
                    "Native saved blueprint did not place and pay for all cells");
                action("BLUEPRINT", CELLS, 0, true);
                cutAndDuplicate();
                stepAt = now;
            }
            case 2 -> {
                pasteAndDuplicate();
                stepAt = now;
            }
            case 3 -> {
                if (!watchNativeAt(x, z)) return false;
                require(
                    siteCount() == CELLS && stock() == 0,
                    "Clipboard placement consumed stock or lost native cells");
                action("PASTE", CELLS, 0, true);
                var selection = new HologramAreaSelection();
                selection.point(1, x, y, z);
                selection.point(2, x + WIDTH - 1, y + 1, z);
                var request = request("demolish");
                request.setString("id", "");
                request.setTag("areaSelection", selection.snapshot());
                request.setInteger("demolitionDestination", 0);
                var response = HologramCutService.execute(actor, request);
                require(
                    response.getBoolean("success") && response.getBoolean("demolitionActive"),
                    "Ordinary demolition protocol did not admit the completed selection: " + response);
                stepAt = now;
            }
            case 4 -> {
                int remaining = siteCount();
                require(
                    cancelIssued && remaining > 0 && remaining < CELLS && HologramConstructionJobs.find(actor) == null,
                    "Area demolition cancellation did not settle a strict partial edit");
                require(returnedStock() == CELLS - remaining, "Cancelled demolition drops did not settle exactly");
                action("AREA_DEMOLISH", CELLS - remaining, returnedStock(), true);
                require(watcherRecovered || !expected(), "Watcher did not leave and re-enter the live edit");
                stepAt = 0;
            }
            case 5 -> {
                if (!replayFinished()) return false;
                if (Boolean.getBoolean("gtmb.testlab.lightStudy")) {
                    if (lights == null) lights = new HologramLightStudy(world, x, z);
                    if (!lights.step()) return false;
                }
                closeArea();
                return true;
            }
            default -> throw new IllegalStateException("Unexpected assembly area phase");
        }
        if (step == 1 && expected()) verifyRecorded(Operation.BLUEPRINT, CELLS);
        if (step == 2 && expected()) verifyRecorded(Operation.CUT, CELLS);
        if (step == 3 && expected()) verifyRecorded(Operation.PASTE, CELLS);
        if (step == 4 && expected()) verifyRecorded(Operation.AREA_DEMOLISH, CELLS - siteCount());
        step++;
        return false;
    }

    private void stageArea() throws Exception {
        areaFixture = new HologramFourMachineWorldFixture(world, actor, actorId, output.resolve("actor-assembly.snbt"));
        areaFixture.preparePreview();
        var anchor = areaFixture.anchor();
        x = anchor[0] + 4;
        y = anchor[1];
        z = anchor[2];
        areaFixture.standAt(x + WIDTH / 2, y + 2, z - 20);
        actor.playerNetServerHandler.setPlayerLocation(actor.posX, actor.posY, actor.posZ, 0, 2);
        for (int dx = -2; dx < WIDTH + 2; dx++) for (int dz = -3; dz <= 3; dz++) {
            require(world.isAirBlock(x + dx, y - 1, z + dz), "Assembly review floor was occupied");
            require(world.setBlock(x + dx, y - 1, z + dz, Blocks.stone, 0, 3), "Could not set review floor");
            floor.add(new int[] { x + dx, y - 1, z + dz });
        }
        require(siteCount() == 0 && stock() == 0, "Assembly site or finite stock was not empty");
        var ready = marker();
        ready.addProperty("x", actor.posX);
        ready.addProperty("z", actor.posZ);
        ready.addProperty("floorX", x + WIDTH / 2);
        ready.addProperty("floorY", y - 1);
        ready.addProperty("floorZ", z);
        write(output.resolve("server-2.json"), ready);
    }

    private void placeBlueprint() throws Exception {
        var preset = new HologramPresets.Preset();
        preset.schema = 2;
        preset.name = "Owned two-chunk assembly fixture";
        preset.id = run;
        for (int dx = 0; dx < WIDTH; dx++) for (int dy = 0; dy < 2; dy++) {
            var cell = HologramPresets.cell(new ItemStack(Blocks.planks), dx, dy, 0, -1, false);
            cell.block = "minecraft:planks";
            preset.cells.add(cell);
        }
        var settings = HologramMaterials.read(actor.getHeldItem());
        settings.main = true;
        settings.containers = false;
        settings.me = false;
        HologramMaterials.write(actor.getHeldItem(), settings);
        areaFixture.supply(Collections.singletonList(new ItemStack(Blocks.planks, CELLS)), false);
        var session = new HologramSession(actor, x, y, z, false, 2);
        session.virtual = true;
        session.virtualPlacement = true;
        session.virtualLocked = true;
        session.virtualPreset = preset;
        HologramBlueprintProjection.populateVirtual(session);
        require(
            session.capture != null && session.capture.cells.size() == CELLS,
            "The production blueprint source did not resolve all fixture cells");
        for (int i = 0; i < CELLS; i++) session.work.add(i);
        // Enter the production placement worker at its reviewed, immutable plan boundary.
        HologramPlacementJobs.begin(session, null);
        require(
            HologramConstructionJobs.find(actor) != null,
            "Blueprint placement was not admitted: " + session.status);
    }

    private void cutAndDuplicate() throws Exception {
        var request = request("cut");
        request.setInteger("x1", x);
        request.setInteger("x2", x + WIDTH - 1);
        request.setInteger("y1", y);
        request.setInteger("y2", y + 1);
        request.setInteger("z1", z);
        request.setInteger("z2", z);
        var response = HologramCutService.execute(actor, request);
        require(response.getBoolean("success") && siteCount() == 0, "Native cut was not committed: " + response);
        var duplicate = HologramCutService.execute(actor, request);
        require(
            duplicate.getBoolean("success") && "already_completed".equals(duplicate.getString("code"))
                && clipboard().tagCount() == 1
                && stock() == 0,
            "Duplicate cut changed the world, stock or clipboard");
        action("CUT", CELLS, 0, true);
    }

    private void pasteAndDuplicate() throws Exception {
        var entry = clipboard().getCompoundTagAt(0);
        var request = request("paste");
        request.setString("id", entry.getString("id"));
        request.setLong("entrySequence", entry.getLong("sequence"));
        request.setInteger("originX", x);
        request.setInteger("originY", y);
        request.setInteger("originZ", z);
        var response = HologramCutService.execute(actor, request);
        require(response.getBoolean("success") && siteCount() == CELLS, "Native paste was not committed: " + response);
        var duplicate = HologramCutService.execute(actor, request);
        require(
            duplicate.getBoolean("success") && "already_completed".equals(duplicate.getString("code"))
                && clipboard().tagCount() == 0,
            "Duplicate paste changed the world or clipboard");
    }

    private net.minecraft.nbt.NBTTagList clipboard() throws Exception {
        return new HologramCutStorage(HologramCutService.saveRoot(), actorId).load()
            .getTagList("entries", 10);
    }

    private static NBTTagCompound request(String action) {
        var request = new NBTTagCompound();
        request.setString(
            "requestId",
            UUID.randomUUID()
                .toString());
        request.setString("action", action);
        return request;
    }

    private void action(String name, int changed, int inInventory, boolean verified) {
        var proof = new JsonObject();
        proof.addProperty("operation", name);
        proof.addProperty("driver", "owned server fixture invokes the production entry for the connected operator");
        proof.addProperty("changedCells", changed);
        proof.addProperty("recoveredStock", inInventory);
        proof.addProperty("verified", verified);
        actions.add(proof);
    }

    private int siteCount() {
        int count = 0;
        for (int dx = 0; dx < WIDTH; dx++) for (int dy = 0; dy < 2; dy++) {
            Block block = world.getBlock(x + dx, y + dy, z);
            require(block == Blocks.air || block == Blocks.planks, "An unexpected block occupied the review site");
            if (block == Blocks.planks) count++;
        }
        return count;
    }

    private int stock() {
        int count = 0;
        for (var item : actor.inventory.mainInventory)
            if (item != null && item.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.planks)
                && item.getItemDamage() == 0) count += item.stackSize;
        return count;
    }

    private int returnedStock() {
        int count = stock();
        for (var drop : drops()) {
            ItemStack item = drop.getEntityItem();
            require(
                item != null && item.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.planks)
                    && item.getItemDamage() == 0,
                "Unexpected recovery item");
            count += item.stackSize;
        }
        return count;
    }

    private List<EntityItem> drops() {
        return world.getEntitiesWithinAABB(
            EntityItem.class,
            AxisAlignedBB.getBoundingBox(
                actor.posX - 3,
                actor.posY - 2,
                actor.posZ - 3,
                actor.posX + 3,
                actor.posY + 3,
                actor.posZ + 3));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void breakEvent(BlockEvent.BreakEvent event) {
        if (event.world == world && event.getPlayer() == actor
            && step == 4
            && !event.isCanceled()
            && ++breakEvents == 2) {
            require(HologramDemolition.active(actor), "Cancellation did not reach the live demolition");
            var request = request("demolitionCancel");
            request.setString("id", "");
            var response = HologramCutService.execute(actor, request);
            require(response.getBoolean("success"), "Ordinary demolition cancellation protocol failed: " + response);
            cancelIssued = true;
        }
    }

    private void verifyRecorded(Operation operation, int exact) throws Exception {
        var frames = recorded.getOrDefault(operation, Collections.emptyList());
        Set<String> cells = new LinkedHashSet<>();
        for (var frame : frames) for (var cell : frame.cells()) {
            require(
                cell.blockId() == Block.getIdFromBlock(Blocks.planks) && cell.meta() == 0
                    && cell.machine() == 0
                    && cells.add(cell.x() + "," + cell.y() + "," + cell.z()),
                "Published area appearance was wrong or duplicated");
        }
        require(cells.size() == exact, operation + " changed " + exact + " cells but published " + cells.size());
        require(
            operation != Operation.BLUEPRINT || watcherRecovered,
            "Long blueprint did not prove both watcher regions");
    }

    private void exerciseActiveWatch() throws Exception {
        var frames = recorded.getOrDefault(Operation.BLUEPRINT, Collections.emptyList());
        if (frames.stream()
            .map(Frame::chunkX)
            .distinct()
            .count() != 2) return;
        var first = frames.get(0);
        var proof = deliveries.get(first.job());
        require(
            proof.secondChunks.equals(Collections.singleton(watchX + "," + watchZ))
                && proof.actorParts.size() == frames.size(),
            "Observer received the unwatched end or operator received duplicated parts");
        deliberateDuplicate = frames.get(frames.size() - 1);
        try {
            HologramAssemblyWire.send(actor, deliberateDuplicate);
        } finally {
            deliberateDuplicate = null;
        }
        duplicateInjected = true;
        int priorDeliveries = proof.secondPackets;
        unsubscribe();
        int dimension = second.dimension;
        second.dimension = Integer.MIN_VALUE;
        try {
            subscribe(x >> 4, z >> 4, true);
            require(proof.secondPackets == priorDeliveries, "The wire delivered to a different dimension");
            wrongDimensionRejected = true;
        } finally {
            second.dimension = dimension;
        }
        unsubscribe();
        subscribe(x >> 4, z >> 4, true);
        require(proof.secondPackets > priorDeliveries, "Late entry did not deliver the active group");
        int afterNear = proof.secondPackets;
        unsubscribe();
        subscribe((x + WIDTH - 1) >> 4, z >> 4, true);
        require(
            proof.secondPackets > afterNear && proof.secondChunks.size() == 2,
            "Re-entry did not resume the group on the original end");
        watcherRecovered = true;
    }

    boolean replayCarried() throws Exception {
        if (expected() && replayAt == 0 && originalReplaySlot < 0) {
            // Carried controller confirmation submits a locked local blueprint, not a stock-controller request.
            require(
                recorded.isEmpty() || recorded.containsKey(Operation.BLUEPRINT),
                "Unexpected carried assembly kind: " + recorded.keySet());
            var frames = recorded.get(Operation.BLUEPRINT);
            if (frames == null || frames.isEmpty()) return false;
            var first = frames.get(0);
            var proof = deliveries.get(first.job());
            require(proof.cells == 34, "The carried construction did not publish exactly 34 placed appearances");
            if (HologramAssemblyEffects.active(first.job()) || !watchNativeChunk(first.chunkX(), first.chunkZ()))
                return false;
        }
        return replayFinished();
    }

    boolean replayFormed() throws Exception {
        if (!expected() || formedOperation == null) return true;
        long now = world.getTotalWorldTime();
        if (formedCompleteAt == 0) formedCompleteAt = now;
        var frames = recorded.get(formedOperation);
        if (frames == null || frames.isEmpty()) {
            require(now - formedCompleteAt < 140, "No local part of the native formed edit reached the viewer");
            return false;
        }
        if (originalReplaySlot < 0 && deliveries.keySet()
            .stream()
            .anyMatch(HologramAssemblyEffects::active)) return false;
        if (watched == null) {
            var first = frames.get(0);
            subscribe(first.chunkX(), first.chunkZ(), false);
        }
        return replayFinished();
    }

    boolean settledPaid(UUID request) {
        return !expected() || request == null || !HologramAssemblyEffects.active(request);
    }

    void rememberTower(HologramFourMachineWorldFixture fixture, JsonObject execution) {
        if (!expected()) return;
        require(towerExecution == null, "A replay end state was already selected");
        towerFixture = fixture;
        towerExecution = execution;
    }

    private boolean replayFinished() throws Exception {
        if (!expected() || replayComplete) return true;
        if (originalReplaySlot < 0) {
            originalReplaySlot = actor.inventory.currentItem;
            int empty = -1;
            for (int i = 0; i < 9; i++) if (actor.inventory.getStackInSlot(i) == null) {
                empty = i;
                break;
            }
            require(empty >= 0, "No empty hotbar slot for the observation round");
            select(empty);
            write(output.resolve("server-89.json"), marker());
            return false;
        }
        if (!Files.isRegularFile(output.resolve("client-89.json"))) return false;
        require(
            requireMarker("client-89.json").get("spectatorEmptyHand")
                .getAsBoolean(),
            "Observer held an item");
        long now = world.getTotalWorldTime();
        if (replayAt == 0) {
            replaying = true;
            replayAt = now;
            prepareReplay();
            return false;
        }
        if (replayWaitingForChunks) {
            if (now - replayAt < 12) return false;
            replayWaitingForChunks = false;
            replayAt = now;
            replayNext();
            return false;
        }
        if (now - replayAt < SETTLE) return false;
        if (replayJob == null || HologramAssemblyEffects.active(replayJob)) {
            require(now < replayDeadline, "The current replay did not complete its recorded native span");
            return false;
        }
        if (replayIndex < recorded.size()) {
            replayAt = now;
            prepareReplay();
            return false;
        }
        closeReplayTower();
        select(originalReplaySlot);
        replaying = false;
        replayComplete = true;
        return true;
    }

    private void prepareReplay() throws Exception {
        if (towerExecution != null) {
            require(replayIndex == 0 && replayTower == null, "Only the audited, successful tower arm can replay");
            replayTower = new HologramDedicatedDistillationFixture(world, actor, towerFixture, true);
            replayTower.stageReplay(towerExecution);
            towerStaged = true;
            replayWaitingForChunks = true;
            return;
        }
        if (!area()) {
            replayNext();
            return;
        }
        var frames = new ArrayList<>(recorded.values()).get(replayIndex);
        var operation = frames.get(0)
            .operation();
        if (dev10()) {
            dev10.replay(operation);
            replayWaitingForChunks = true;
            return;
        }
        var block = operation == Operation.CUT ? Blocks.air : Blocks.planks;
        for (int dx = 0; dx < WIDTH; dx++)
            for (int dy = 0; dy < 2; dy++) world.setBlock(x + dx, y + dy, z, block, 0, 3);
        if (operation == Operation.AREA_DEMOLISH)
            for (var frame : frames) for (var cell : frame.cells()) world.setBlockToAir(cell.x(), cell.y(), cell.z());
        replayWaitingForChunks = true;
    }

    private void replayNext() {
        var frames = new ArrayList<>(recorded.values()).get(replayIndex++);
        long first = frames.stream()
            .mapToLong(Frame::startTick)
            .min()
            .getAsLong();
        long last = frames.stream()
            .mapToLong(Frame::endTick)
            .max()
            .getAsLong();
        replayJob = null;
        replayDeadline = replayAt + Math.max(SETTLE, last - first) + 120;
        HologramAssemblyEffects.replay(world, secondId, frames);
    }

    private void select(int slot) {
        actor.inventory.currentItem = slot;
        actor.playerNetServerHandler.sendPacket(new net.minecraft.network.play.server.S09PacketHeldItemChange(slot));
    }

    boolean watchNativeAt(int x, int z) throws Exception {
        return watchNativeChunk(x >> 4, z >> 4);
    }

    private boolean watchNativeChunk(int cx, int cz) throws Exception {
        if (!expected() || watched != null && cx == watchX && cz == watchZ) return true;
        if (!world.getPlayerManager()
            .isPlayerWatchingChunk(actor, cx, cz)) return false;
        unsubscribe();
        subscribe(cx, cz, false);
        return true;
    }

    @SuppressWarnings("unchecked")
    private void subscribe(int cx, int cz, boolean announce) throws Exception {
        var manager = world.getPlayerManager();
        Method find = ReflectionHelper.findMethod(
            PlayerManager.class,
            manager,
            new String[] { "getOrCreateChunkWatcher", "func_72690_a" },
            int.class,
            int.class,
            boolean.class);
        Object instance = find.invoke(manager, cx, cz, false);
        require(
            instance != null && manager.isPlayerWatchingChunk(actor, cx, cz),
            "The real viewer did not yet receive the fixture chunk");
        watched = (List<EntityPlayerMP>) ReflectionHelper
            .findField(instance.getClass(), "playersWatchingChunk", "field_73263_b")
            .get(instance);
        require(watched.add(second), "Could not attach the Testlab watcher to the native PlayerManager");
        watchX = cx;
        watchZ = cz;
        require(manager.isPlayerWatchingChunk(second, cx, cz), "Native PlayerManager rejected the Testlab watcher");
        if (announce) MinecraftForge.EVENT_BUS.post(new ChunkWatchEvent.Watch(new ChunkCoordIntPair(cx, cz), second));
    }

    private void unsubscribe() {
        if (watched == null) return;
        require(watched.remove(second), "The Testlab watcher was unexpectedly gone");
        require(
            !world.getPlayerManager()
                .isPlayerWatchingChunk(second, watchX, watchZ),
            "Native watcher removal failed");
        watched = null;
        MinecraftForge.EVENT_BUS.post(new ChunkWatchEvent.UnWatch(new ChunkCoordIntPair(watchX, watchZ), second));
    }

    private void verifyLiveWatcher() {
        if (!expected()) return;
        if (dev10()) {
            requireLiveWatcher(Operation.BLUEPRINT, Operation.AREA_DEMOLISH, Operation.REPLACE);
        } else if (area()) {
            requireLiveWatcher(Operation.BLUEPRINT, Operation.CUT, Operation.PASTE, Operation.AREA_DEMOLISH);
        } else if (HologramDedicatedConstructionProbe.carried()) {
            requireLiveWatcher(Operation.BLUEPRINT);
        } else if (formedOperation == Operation.STRUCTURE_DEMOLISH
            || "shape-tower".equals(HologramDedicatedConstructionProbe.formedAction())) {
                requireLiveWatcher(formedOperation);
            }
    }

    private void requireLiveWatcher(Operation... operations) {
        for (var operation : operations) require(
            deliveries.values()
                .stream()
                .anyMatch(
                    row -> !row.replay && row.operation == operation && row.actorPackets > 0 && row.secondPackets > 0),
            "No common live job reached the operator and the native watcher for " + operation);
    }

    boolean receiptReady() throws Exception {
        if (client != null) return true;
        verifyLiveWatcher();
        var server = output.resolve("server-90.json");
        if (!Files.isRegularFile(server)) write(server, marker());
        if (!Files.isRegularFile(output.resolve("client-90.json"))) return false;
        client = requireMarker("client-90.json");
        require(
            client.get("animationEnabled")
                .getAsBoolean() == expected(),
            "Client did not prove the config value");
        require(
            expected() ? !deliveries.isEmpty() && client.get("effectFrames")
                .getAsInt() > 0
                : deliveries.isEmpty() && client.get("effectFrames")
                    .getAsInt() == 0,
            "Assembly wire and rendered frames disagree with the selected configuration");
        return true;
    }

    private JsonObject marker() {
        var value = new JsonObject();
        value.addProperty("runId", run);
        return value;
    }

    private JsonObject requireMarker(String name) throws Exception {
        var marker = read(output.resolve(name));
        require(
            run.equals(
                marker.get("runId")
                    .getAsString()),
            "Assembly receipt belongs to another run: " + name);
        return marker;
    }

    JsonObject diagnostics() {
        var result = marker();
        result.addProperty("animationEnabled", HologramAnimationConfig.enabled());
        result.addProperty("actor", actorId.toString());
        result.addProperty("secondActor", secondId.toString());
        result.addProperty("secondActorMode", second == null ? "disabled" : "native-watcher-test-identity");
        result.addProperty("watcherRestored", closed);
        result.addProperty("actorMaskPackets", maskPackets);
        var traffic = client != null && client.has("animationTraffic") ? client.getAsJsonObject("animationTraffic")
            : null;
        if (!performanceOnly || traffic != null) result.addProperty(
            "actorMaskPayloadBytes",
            traffic == null ? maskBytes
                : traffic.getAsJsonObject("maskS2C")
                    .get("payloadBytes")
                    .getAsLong());
        result.addProperty("secondMaskPackets", secondMaskPackets);
        result.addProperty("watcherLeftAndReentered", watcherRecovered);
        result.addProperty("differentDimensionRejected", wrongDimensionRejected);
        result.addProperty("duplicateWireInjected", duplicateInjected);
        result.addProperty("cancelIssued", cancelIssued);
        if (towerExecution != null) {
            result.addProperty("towerReplayEndStateStaged", towerStaged);
            result.addProperty("towerReplayFootprintRestored", towerRestored);
        }
        result.add("actions", actions);
        if (lights != null) result.add("lighting", lights.rows);
        if (observeTiming()) result.add("serverPreparation", preparation);
        if (dev10 != null) {
            result.add("dev10", dev10.checks());
            result.add("dev10Origin", new Gson().toJsonTree(dev10.origin()));
        }
        var jobs = new JsonArray();
        for (var entry : deliveries.entrySet()) {
            var row = entry.getValue()
                .receipt(entry.getKey());
            if (performanceOnly) {
                row.remove("actorBytes");
                if (traffic != null && deliveries.size() == 1) row.add(
                    "actorBytes",
                    traffic.getAsJsonObject("visualS2C")
                        .get("payloadBytes"));
            }
            jobs.add(row);
        }
        result.add("jobs", jobs);
        if (client != null) result.add("client", client);
        return result;
    }

    private void closeArea() throws Exception {
        if (areaFixture == null || areaFixture.isClosed()) return;
        var running = HologramConstructionJobs.find(actor);
        if (running != null) {
            running.finish(HologramConstructionJobs.End.CANCELLED, "Owned Testlab is restoring the fixture");
            require(HologramConstructionJobs.find(actor) == null, "Owned edit has not completed native cancellation");
        }
        if (originalReplaySlot >= 0) select(originalReplaySlot);
        var entries = clipboard();
        if (entries.tagCount() == 1) {
            var entry = entries.getCompoundTagAt(0);
            var undo = request("undo");
            undo.setString("id", entry.getString("id"));
            undo.setLong("entrySequence", entry.getLong("sequence"));
            require(
                HologramCutService.execute(actor, undo)
                    .getBoolean("success"),
                "Native clipboard undo did not restore");
        }
        require(clipboard().tagCount() == 0, "Owned clipboard has an unreturned item");
        if (step > 0) {
            for (var drop : drops()) drop.setDead();
            for (int dx = 0; dx < WIDTH; dx++) for (int dy = 0; dy < 2; dy++) world.setBlockToAir(x + dx, y + dy, z);
            require(siteCount() == 0, "Owned assembly site did not restore");
        }
        for (int[] position : floor) world.setBlockToAir(position[0], position[1], position[2]);
        floor.clear();
        var restoration = areaFixture.restore();
        require(
            restoration.getBoolean("inventoryAndSlotRestored") && restoration.getBoolean("positionAndRotationRestored")
                && !restoration.getBoolean("cleanupPending"),
            "Actor inventory and exact camera did not restore");
    }

    @Override
    public void close() throws Exception {
        if (closed) return;
        HologramAssemblyWire.observe(null);
        if (observeTiming()) HologramAssemblyWire.observeTiming(null);
        HologramAssemblyWire.observeMasks(null);
        if (second != null) {
            unsubscribe();
            require(world.playerEntities.remove(second), "The Testlab observer was unexpectedly gone");
        }
        if (secondTransport != null) require(!secondTransport.finish(), "The simulated channel retained packets");
        if (area() && !dev10() && world != null) MinecraftForge.EVENT_BUS.unregister(this);
        if (dev10 != null) dev10.close();
        closeReplayTower();
        if (lights != null) lights.close();
        closeArea();
        closed = true;
    }

    private void closeReplayTower() {
        if (replayTower == null) return;
        replayTower.close();
        replayTower = null;
        towerRestored = true;
    }

    private static final class Delivery {

        private static final Gson GSON = new Gson();
        private final Operation operation;
        private final boolean replay;
        private final int groups;
        private final Set<String> actorParts = new LinkedHashSet<>(), secondParts = new LinkedHashSet<>();
        private final Set<String> actorChunks = new LinkedHashSet<>(), secondChunks = new LinkedHashSet<>();
        private long bytes, cells;
        private int actorPackets, secondPackets;
        private final boolean traceTower, measurePayload;
        private final JsonArray removed = new JsonArray(), installed = new JsonArray();
        private long lastCrushContact, firstDropContact = Long.MAX_VALUE, firstContact = Long.MAX_VALUE;

        Delivery(Operation operation, boolean replay, int groups, boolean measurePayload) {
            this.operation = operation;
            this.replay = replay;
            this.measurePayload = measurePayload;
            this.groups = groups;
            traceTower = operation == Operation.REPLACE
                && "shape-tower".equals(HologramDedicatedConstructionProbe.formedAction());
        }

        void record(boolean actor, Frame frame) {
            String chunk = frame.chunkX() + "," + frame.chunkZ();
            String part = chunk + "/" + frame.group() + "/" + frame.motion() + "/" + frame.part();
            if (actor) {
                actorChunks.add(chunk);
                actorParts.add(part);
                firstContact = Math.min(firstContact, frame.contactTick());
                actorPackets++;
                cells += frame.cells()
                    .size();
                if (traceTower) {
                    var output = frame.motion() == Motion.CRUSH ? removed : installed;
                    for (var cell : frame.cells()) output.add(
                        GSON.toJsonTree(
                            new int[] { cell.x(), cell.y(), cell.z(), cell.blockId(), cell.meta(), cell.machine() }));
                    if (frame.motion() == Motion.CRUSH)
                        lastCrushContact = Math.max(lastCrushContact, frame.contactTick());
                    else firstDropContact = Math.min(firstDropContact, frame.contactTick());
                }
                if (measurePayload) {
                    var wire = Unpooled.buffer();
                    try {
                        new HologramAssemblyWire.FramePacket(frame).toBytes(wire);
                        bytes += wire.readableBytes();
                    } finally {
                        wire.release();
                    }
                }
            } else {
                secondChunks.add(chunk);
                secondParts.add(part);
                secondPackets++;
            }
        }

        JsonObject receipt(UUID id) {
            var result = new JsonObject();
            result.addProperty("job", id.toString());
            result.addProperty("operation", operation.name());
            result.addProperty("replay", replay);
            result.addProperty("groups", groups);
            result.addProperty("firstContact", firstContact);
            result.addProperty("actorPackets", actorPackets);
            result.addProperty("actorUniqueParts", actorParts.size());
            result.addProperty("actorBytes", bytes);
            result.addProperty("actorCells", cells);
            result.addProperty("secondPackets", secondPackets);
            result.addProperty("secondUniqueParts", secondParts.size());
            result.add("actorChunks", new com.google.gson.Gson().toJsonTree(actorChunks));
            result.add("secondChunks", new com.google.gson.Gson().toJsonTree(secondChunks));
            if (traceTower) {
                result.add("removedAppearances", removed);
                result.add("installedAppearances", installed);
                if (lastCrushContact > 0) result.addProperty("lastCrushContact", lastCrushContact);
                if (firstDropContact < Long.MAX_VALUE) result.addProperty("firstDropContact", firstDropContact);
            }
            return result;
        }
    }
}
