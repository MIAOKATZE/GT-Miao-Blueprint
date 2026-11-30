// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity;

import appeng.api.AEApi;
import appeng.items.contents.WirelessTerminalViewCells;
import appeng.items.storage.ItemViewCell;
import appeng.util.item.AEItemStack;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Finite non-OP EBF builds. Only fixture seeding/restoration touches the server world directly. */
public final class HologramDedicatedConstructionProbe {

    public static final String PROFILE = "gtmb.testlab.dedicatedConstruction";
    public static final int SOURCE_CASES = 3;
    public static final String SCENARIO = System.getProperty("gtmb.testlab.dedicatedScenario", "stock");
    public static final boolean STOCK_AFTER_CENTER = Boolean.getBoolean("gtmb.testlab.stockAfterCenter");
    private static HologramDedicatedConstructionProbe live;
    private final boolean checkViewCell = Boolean.getBoolean("gtmb.testlab.dedicatedViewCell");
    private final Path output;
    private final String run;
    private final UUID actorId;
    private final JsonArray samples = new JsonArray();
    private HologramFourMachineWorldFixture fixture;
    private HologramCenterNeighborRuntimeProbe center;
    private JsonObject centerObservation;
    private int[] centerAnchor;
    private long proofReadyTime;
    private boolean outerChunksRequested;
    private WorldServer world;
    private EntityPlayerMP actor;
    private List<ItemStack> stock;
    private List<int[]> positions;
    private HologramMaterials.Settings sources;
    private int arm;
    private long publications, publishNanos;
    private boolean staged, finished;

    private HologramDedicatedConstructionProbe() throws Exception {
        output = directory();
        run = UUID.fromString(System.getProperty("miaotest.host.runId"))
            .toString();
        actorId = UUID.fromString(System.getProperty("miaotest.host.actorUuid"));
        require(
            run.equals(
                read(output.resolve("owner.json")).get("runId")
                    .getAsString()),
            "Evidence owner mismatch");
        Path save = Paths.get(System.getProperty("miaotest.host.worldPath"))
            .toRealPath();
        require(
            save.getFileName()
                .toString()
                .equals("MiaoHost-" + run)
                && run.equals(
                    read(save.resolve(".miaotest-host-owner.json")).get("runId")
                        .getAsString()),
            "Exact owned test save required");
    }

    public static void install() throws Exception {
        if (!Boolean.getBoolean(PROFILE)) return;
        require(
            MinecraftServer.getServer()
                .isDedicatedServer() && live == null,
            "Dedicated fixture required");
        live = new HologramDedicatedConstructionProbe();
        FMLCommonHandler.instance()
            .bus()
            .register(live);
    }

    public static void stop() {
        if (live == null) return;
        FMLCommonHandler.instance()
            .bus()
            .unregister(live);
        if (!live.finished) live.fail(new IllegalStateException("Owned server stopped before the fixture completed"));
        live = null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void tick(TickEvent.ServerTickEvent event) {
        if (finished || event.phase != TickEvent.Phase.END) return;
        try {
            var server = MinecraftServer.getServer();
            var connected = server.getConfigurationManager().playerEntityList;
            if (connected.isEmpty() && actor == null) return;
            require(connected.size() == 1 && connected.get(0) instanceof EntityPlayerMP, "Exact single actor required");
            var current = (EntityPlayerMP) connected.get(0);
            require(
                actorId.equals(current.getUniqueID()) && !current.canCommandSenderUseCommand(2, "miaotest"),
                "Unexpected actor or business OP permission");
            if (actor == null) {
                actor = current;
                world = server.worldServerForDimension(0);
                require(actor.worldObj == world, "Actor is outside owned overworld");
            }
            if (!SCENARIO.equals("stock") && centerObservation == null) {
                centerTick();
                return;
            }
            if (!staged) stage();
            var result = output.resolve("client-" + arm + ".json");
            if (Files.isRegularFile(result)) observe(read(result));
        } catch (Exception | LinkageError failure) {
            fail(failure);
        }
    }

    private void fail(Throwable failure) {
        finished = true;
        var report = new JsonObject();
        report.addProperty("runId", run);
        report.addProperty("actor", actorId.toString());
        report.addProperty("passed", false);
        report.add("samples", samples);
        boolean restored = fixture == null || fixture.isClosed();
        if (center != null) try {
            center.close();
        } catch (Exception restoring) {
            failure.addSuppressed(restoring);
            restored = false;
        }
        if (!restored) try {
            var restoration = fixture.restore();
            restored = !restoration.getBoolean("cleanupPending") && (restoration.getBoolean("inventoryAndSlotRestored")
                || restoration.getBoolean("originalStateUnchanged"));
        } catch (Exception restoring) {
            failure.addSuppressed(restoring);
        }
        report.addProperty("restored", restored);
        report.addProperty("error", failure.toString());
        try {
            write(output.resolve("server-result.json"), report);
        } catch (Exception publishing) {
            failure.addSuppressed(publishing);
        }
        GTMiaoBlueprint.LOG.error("Owned dedicated placement fixture failed", failure);
    }

    private void centerTick() throws Exception {
        if (SCENARIO.equals("center-seed")) {
            if (center == null) {
                var spawn = world.getSpawnPoint();
                center = HologramCenterNeighborRuntimeProbe.beginSavedSiteSeed(
                    world,
                    actor,
                    spawn.posX + 512,
                    96,
                    spawn.posZ,
                    output.resolve("actor-center-seed.txt"));
            }
            center.tick(
                System.nanoTime() + Duration.ofMillis(5)
                    .toNanos());
            if (!center.done()) return;
            var record = center.result();
            require(record.getBoolean("passed"), "Original .99 center seed failed: " + record);
            center.finishOwnedSaveSeed();
            var seed = new JsonObject();
            seed.add(
                "anchor",
                new Gson().toJsonTree(
                    new int[] { record.getInteger("anchorX"), record.getInteger("anchorY"),
                        record.getInteger("anchorZ") }));
            for (String key : new String[] { "controllerId", "actorStandingZ", "measurementPaintAfter" })
                seed.addProperty(key, record.getInteger(key));
            seed.add("measurementPaintOffset", new Gson().toJsonTree(record.getIntArray("measurementPaintOffset")));
            seed.addProperty("nativeRecord", record.toString());
            completeCenter(seed);
            return;
        }
        if (!staged) {
            var online = output.resolve("center-player-online.json");
            if (!Files.isRegularFile(online)) return;
            var login = read(online);
            require(
                run.equals(
                    login.get("runId")
                        .getAsString())
                    && actorId.toString()
                        .equals(
                            login.get("actor")
                                .getAsString()),
                "Established center connection belongs to another actor or run");
            var seed = read(output.resolve("center-input.json"));
            centerAnchor = coordinates(seed.getAsJsonArray("anchor"));
            fixture = new HologramFourMachineWorldFixture(world, actor, actorId, output.resolve("actor-center.snbt"));
            fixture.prepare(false);
            ItemStack tool = actor.getHeldItem();
            HologramService.initializeHeldProjectorIdentity(actor, world, fixture.toolSlot(), tool);
            tool.getTagCompound()
                .setInteger("gtitHologramMain", 1);
            String identity = UUID.fromString(
                tool.getTagCompound()
                    .getString(HologramSessionKeys.TOOL_ID))
                .toString();
            actor.inventoryContainer.detectAndSendChanges();
            actor.playerNetServerHandler.setPlayerLocation(
                centerAnchor[0] + .5,
                centerAnchor[1],
                centerAnchor[2] + seed.get("actorStandingZ")
                    .getAsInt() + .5,
                0F,
                0F);
            world.getPlayerManager()
                .updatePlayerPertinentChunks(actor);
            seed.addProperty("runId", run);
            seed.addProperty("slot", fixture.toolSlot());
            seed.addProperty("tool", identity);
            write(output.resolve("center-open.json"), seed);
            staged = true;
        }
        var openWitness = output.resolve("center-open-before-outer-chunks.json");
        if (!outerChunksRequested && Files.isRegularFile(openWitness)) {
            var visible = read(openWitness);
            require(
                run.equals(
                    visible.get("runId")
                        .getAsString()),
                "Center open witness belongs to another run");
            var players = MinecraftServer.getServer()
                .getConfigurationManager();
            require(players.getViewDistance() == 3, "Reload must begin with only the nearby player chunks");
            players.func_152611_a(16);
            outerChunksRequested = true;
        }
        var tile = world.getTileEntity(centerAnchor[0], centerAnchor[1], centerAnchor[2]);
        if (proofReadyTime == 0 && tile instanceof BaseMetaTileEntity base && base.getMetaTileEntity() != null) {
            var machine = base.getMetaTileEntity();
            var proof = machine.getClass()
                .getMethod("visitFormedStructure", BiConsumer.class)
                .invoke(machine, (Object) null);
            if (proof instanceof NBTTagCompound tag) {
                proofReadyTime = System.currentTimeMillis();
                var ready = new JsonObject();
                ready.addProperty("epochMillis", proofReadyTime);
                ready.addProperty("proof", tag.toString());
                write(output.resolve("center-proof-ready.json"), ready);
            }
        }
        var observation = output.resolve("center-client-observation.json");
        if (!Files.isRegularFile(observation)) return;
        var client = read(observation);
        require(
            run.equals(
                client.get("runId")
                    .getAsString()),
            "Center observation run identity differs");
        var restoration = fixture.restore();
        require(
            !restoration.getBoolean("cleanupPending") && restoration.getBoolean("inventoryAndSlotRestored"),
            "Actor restoration failed after center observation");
        completeCenter(client);
    }

    private void completeCenter(JsonObject observation) throws Exception {
        if (STOCK_AFTER_CENTER && !SCENARIO.equals("center-seed")) {
            centerObservation = observation;
            fixture = null;
            staged = false;
            write(output.resolve("server-center-complete.json"), observation);
            return;
        }
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("actor", actorId.toString());
        result.addProperty("passed", true);
        result.addProperty("restored", true);
        result.add("artifact", artifact());
        result.add("center", observation);
        write(output.resolve("server-result.json"), result);
        finished = true;
    }

    public static int[] coordinates(JsonArray position) {
        return new int[] { position.get(0)
            .getAsInt(),
            position.get(1)
                .getAsInt(),
            position.get(2)
                .getAsInt() };
    }

    private void stage() throws Exception {
        boolean ae = sourceMask(arm) == 4;
        if (fixture == null) {
            fixture = new HologramFourMachineWorldFixture(
                world,
                actor,
                actorId,
                output.resolve("actor-" + arm + ".snbt"));
            fixture.prepare(ae);
            fixture.stageController(HologramFourMachineSpec.EBF, ExtendedFacing.NORTH_NORMAL_NONE);
        }
        if (ae && !fixture.bankReady()) return;
        var anchor = fixture.anchor();
        positions = new ArrayList<>();
        for (int dy = 0; dy < 4; dy++) for (int dz = 0; dz < 3; dz++) for (int dx = -1; dx < 2; dx++) {
            if (dx == 0 && (dy == 0 && dz == 0 || dy > 0 && dy < 3 && dz == 1)) continue;
            int[] p = { anchor[0] + dx, anchor[1] + dy, anchor[2] + dz };
            require(world.isAirBlock(p[0], p[1], p[2]), "EBF body fixture must start empty");
            positions.add(p);
        }
        require(positions.size() == 33, "Unexpected stock fixture count");
        stock = Arrays.asList(
            new ItemStack(block("gt.blockcasings"), 16, 11),
            new ItemStack(block("gt.blockcasings5"), 16, 0),
            GregTechAPI.METATILEENTITIES[91].getStackForm(1));
        sources = new HologramMaterials.Settings();
        sources.main = arm == 0;
        sources.containers = arm == 1;
        sources.me = ae;
        int slot = fixture.toolSlot();
        ItemStack tool = actor.inventory.getStackInSlot(slot);
        require(tool != null && tool.getItem() == ProjectorRegistry.projector, "Owned stock projector slot changed");
        // Bank discovery finishes on a later tick. An earlier arm's selection packet can arrive in between.
        if (actor.inventory.currentItem != slot) {
            actor.inventory.currentItem = slot;
            actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(slot));
        }
        HologramMaterials.write(tool, sources);
        HologramService.initializeHeldProjectorIdentity(actor, world, slot, tool);
        require(
            tool.getTagCompound()
                .hasKey(HologramSessionKeys.TOOL_ID, 8),
            "Native held tool identity unavailable");
        if (sources.main || ae) fixture.supply(stock, ae);
        else {
            Item backpack = GameRegistry.findItem("Backpack", "backpack");
            require(backpack != null, "Registered native Backpack item unavailable");
            var bag = new ItemStack(backpack, 1, 200);
            Class.forName("de.eydamos.backpack.saves.BackpackSave")
                .getConstructor(ItemStack.class)
                .newInstance(bag);
            for (ItemStack item : stock) require(
                HologramBackpackMaterials.insert(bag, actor, item.copy()) == 0,
                "Finite stock must fit native Backpack");
            fixture.supply(java.util.Collections.singletonList(bag), false);
        }
        for (ItemStack item : stock) require(
            context().countLong(item, Long.MAX_VALUE) == item.stackSize,
            "Actual initial exclusive source differs");
        if (ae) {
            var expected = new LinkedHashMap<NBTTagCompound, Long>();
            for (ItemStack item : stock) HologramFourMachineWorldAudit.add(expected, item);
            require(aeStock().equals(expected), "Independent native ME bank did not receive exactly the fixture stock");
            if (checkViewCell) verifyNativeViewCell(expected);
        }
        fixture.watch(positions.toArray(new int[0][]), sourceName());
        publications = HologramConstructionJournal.publications;
        publishNanos = HologramConstructionJournal.publishNanos;
        var ready = new JsonObject();
        ready.addProperty("runId", run);
        ready.addProperty("actor", actorId.toString());
        ready.add("anchor", new Gson().toJsonTree(anchor));
        ready.addProperty("slot", fixture.toolSlot());
        ready.addProperty(
            "tool",
            tool.getTagCompound()
                .getString(HologramSessionKeys.TOOL_ID));
        ready.addProperty("sources", sourceMask(arm));
        write(output.resolve("server-" + arm + ".json"), ready);
        staged = true;
    }

    private void verifyNativeViewCell(Map<NBTTagCompound, Long> original) throws Exception {
        var terminal = actor.inventory.getStackInSlot(34);
        var cells = new WirelessTerminalViewCells(terminal);
        var card = AEApi.instance()
            .definitions()
            .items()
            .viewCell()
            .maybeStack(1)
            .get();
        ((ItemViewCell) card.getItem()).getConfigAEInventory(card)
            .putAEStackInSlot(0, AEItemStack.create(stock.get(0)));
        cells.setInventorySlotContents(0, card);
        try {
            require(
                context().countLong(stock.get(0), Long.MAX_VALUE) == 16
                    && context().countLong(stock.get(1), Long.MAX_VALUE) == 0
                    && aeStock().equals(original),
                "Native View Cell did not filter the actual bank without consuming stock");
        } finally {
            cells.setInventorySlotContents(0, null);
        }
    }

    private HologramMaterials.Context context() {
        return new HologramMaterials.Context(actor, sources, fixture.toolSlot());
    }

    public static int sourceMask(int arm) {
        return 1 << arm;
    }

    private String sourceName() {
        return switch (sourceMask(arm)) {
            case 1 -> "main-only";
            case 2 -> "backpack-only";
            case 4 -> "ae-only";
            default -> throw new IllegalStateException("Unexpected fixture material source");
        };
    }

    private Map<NBTTagCompound, Long> aeStock() throws Exception {
        var snapshot = fixture.resources()
            .getCompoundTag("ae");
        require(
            snapshot.getBoolean("actualGridPowered") && snapshot.getBoolean("actualFinitePowerPositive"),
            "Independent wireless ME bank must remain powered");
        var rows = snapshot.getTagList("items", 10);
        var items = new LinkedHashMap<NBTTagCompound, Long>();
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = (NBTTagCompound) rows.getCompoundTagAt(i)
                .copy();
            long count = row.getLong("amount");
            row.removeTag("amount");
            items.put(row, count);
        }
        return items;
    }

    private void observe(JsonObject client) throws Exception {
        require(
            run.equals(
                client.get("runId")
                    .getAsString())
                && client.get("placed")
                    .getAsInt() == 33
                && client.get("begins")
                    .getAsInt() == 1
                && client.get("sources")
                    .getAsInt() == sourceMask(arm),
            "Actual TCP terminal result differs");
        var measured = new JsonObject();
        measured.addProperty("sources", sourceName());
        measured.addProperty("publications", HologramConstructionJournal.publications - publications);
        measured.addProperty("publishNanos", HologramConstructionJournal.publishNanos - publishNanos);
        for (ItemStack item : stock)
            require(context().countLong(item, Long.MAX_VALUE) == 0, "Exclusive source was not actually debited");
        if (sources.me) {
            require(aeStock().isEmpty(), "Independent live ME bank still contains native construction stock");
            measured.addProperty("exactNativeAeBankDebit", true);
            measured.addProperty("nativeViewCellVerified", checkViewCell);
        }
        var writes = fixture.worldWrites();
        require(
            writes.getBoolean("complete") && writes.getTagList("writes", 10)
                .tagCount() == 33,
            "Expected 33 exact passive world writes, got " + writes);
        for (int[] p : positions) {
            int dy = p[1] - fixture.anchor()[1];
            boolean muffler = p[0] == fixture.anchor()[0] && dy == 3 && p[2] == fixture.anchor()[2] + 1;
            boolean casing = dy == 0 || dy == 3;
            if (muffler) require(
                world.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity base && base.getMetaTileID() == 91,
                "Incorrect actual muffler");
            else require(
                world.getBlock(p[0], p[1], p[2]) == block(casing ? "gt.blockcasings" : "gt.blockcasings5")
                    && world.getBlockMetadata(p[0], p[1], p[2]) == (casing ? 11 : 0),
                "Incorrect actual stock body");
        }
        measured.addProperty("writes", 33);
        measured.addProperty("deducted", 33);
        measured.add("client", client);
        var restoration = fixture.restore();
        require(
            !restoration.getBoolean("cleanupPending") && restoration.getBoolean("inventoryAndSlotRestored"),
            "Original actor did not restore");
        for (int[] p : positions) require(world.setBlockToAir(p[0], p[1], p[2]), "Could not retire owned fixture body");
        var anchor = fixture.anchor();
        require(world.setBlockToAir(anchor[0], anchor[1], anchor[2]), "Could not retire owned controller");
        measured.addProperty("restored", true);
        samples.add(measured);
        fixture = null;
        if (++arm == SOURCE_CASES) {
            var result = new JsonObject();
            result.addProperty("runId", run);
            result.addProperty("actor", actorId.toString());
            result.addProperty("passed", true);
            result.addProperty("restored", true);
            result.add("samples", samples);
            if (centerObservation != null) result.add("center", centerObservation);
            result.add("artifact", artifact());
            write(output.resolve("server-result.json"), result);
            finished = true;
        } else staged = false;
    }

    private static Block block(String name) {
        Block block = GameRegistry.findBlock("gregtech", name);
        require(block != null, "Required stock GregTech block unavailable " + name);
        return block;
    }

    public static Path directory() throws Exception {
        return Paths.get(System.getProperty("miaotest.host.receiptDir"))
            .toRealPath();
    }

    public static JsonObject artifact() {
        return new Gson().toJsonTree(
            ArtifactIdentity.capture(GTMiaoBlueprint.class)
                .asMap())
            .getAsJsonObject();
    }

    public static JsonObject read(Path file) throws Exception {
        return new JsonParser().parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8))
            .getAsJsonObject();
    }

    public static void write(Path file, JsonObject value) throws Exception {
        var temporary = Files.createTempFile(
            file.getParent(),
            file.getFileName()
                .toString(),
            ".pending");
        Files.write(
            temporary,
            new Gson().toJson(value)
                .getBytes(StandardCharsets.UTF_8));
        Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
    }

    public static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }
}
