// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.BlockEvent;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;

/** Dedicated native previews and finite non-OP EBF builds in an owned world. */
public final class HologramDedicatedConstructionProbe {

    public static final String PROFILE = "gtmb.testlab.dedicatedConstruction";
    public static final int SAMPLE_COUNT = 4;
    private static final String CANCELLATION = "gtmb.testlab.dedicatedCancellation";
    private static final int[] SOURCES = { 1, 2, 4, 6, 6 };
    private static final String[] SOURCE_NAMES = { "main-only", "backpack-only", "ae-only", "backpack-and-ae",
        "backpack-and-ae-cancelled-after-first" };
    private static HologramDedicatedConstructionProbe live;
    private final Path output;
    private final String run;
    private final UUID actorId;
    private final HologramDedicatedPreviewSpec preview;
    private final JsonArray samples = new JsonArray();
    private HologramFourMachineWorldFixture fixture;
    private WorldServer world;
    private EntityPlayerMP actor;
    private List<ItemStack> stock;
    private List<int[]> positions;
    private int arm;
    private int placementEvents;
    private long publications, publishNanos;
    private boolean staged, finished, cancellationIssued;
    private int previewControllerId = -1;
    private boolean previewAnchorOwned;

    private HologramDedicatedConstructionProbe() throws Exception {
        output = directory();
        run = UUID.fromString(System.getProperty("miaotest.host.runId"))
            .toString();
        actorId = UUID.fromString(System.getProperty("miaotest.host.actorUuid"));
        preview = Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED) ? HologramDedicatedPreviewSpec.selected()
            : null;
        require(preview == null || !Boolean.getBoolean(CANCELLATION), "Cold preview requires a preview-only job");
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
        if (Boolean.getBoolean(CANCELLATION)) MinecraftForge.EVENT_BUS.register(live);
    }

    public static void stop() {
        if (live == null) return;
        FMLCommonHandler.instance()
            .bus()
            .unregister(live);
        if (Boolean.getBoolean(CANCELLATION)) MinecraftForge.EVENT_BUS.unregister(live);
        if (!live.finished) live.fail(new IllegalStateException("Owned server stopped before the fixture completed"));
        live = null;
    }

    public static int sampleCount() {
        if (Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED)) return 1;
        return Boolean.getBoolean(CANCELLATION) ? SAMPLE_COUNT + 1 : SAMPLE_COUNT;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void cancelSecondPlacement(BlockEvent.PlaceEvent event) {
        if (finished || !staged || arm != SAMPLE_COUNT || event.world != world || event.player != actor) return;
        var job = HologramConstructionJobs.find(actor);
        if (job != null && ++placementEvents == 2)
            cancellationIssued = HologramConstructionJobs.cancel(actor, job.request);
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
            if (!staged && !(preview == null ? stage() : stagePreview())) return;
            var result = output.resolve("client-" + arm + ".json");
            if (Files.isRegularFile(result)) {
                var client = read(result);
                if (preview == null) observe(client);
                else observePreview(client);
            }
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
        if (!restored || previewAnchorOwned) try {
            if (preview != null) restored = restorePreview();
            else {
                var restoration = fixture.restore();
                restored = !restoration.getBoolean("cleanupPending")
                    && (restoration.getBoolean("inventoryAndSlotRestored")
                        || restoration.getBoolean("originalStateUnchanged"));
            }
        } catch (Exception restoring) {
            restored = false;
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

    private boolean stagePreview() throws Exception {
        require(!actor.playerNetServerHandler.netManager.isLocalChannel(), "Cold preview requires a remote TCP actor");
        previewControllerId = preview.controllerId();
        fixture = new HologramFourMachineWorldFixture(world, actor, actorId, output.resolve("actor-0.snbt"));
        fixture.preparePreview();
        var anchor = fixture.anchor();
        require(world.isAirBlock(anchor[0], anchor[1], anchor[2]), "Cold preview fixture anchor is occupied");
        previewAnchorOwned = true;
        fixture.stageController(
            GregTechAPI.METATILEENTITIES[previewControllerId].getStackForm(1),
            preview.controllerClass,
            ExtendedFacing.NORTH_NORMAL_NONE);
        int slot = fixture.toolSlot();
        HologramService.initializeHeldProjectorIdentity(actor, world, slot, actor.inventory.getStackInSlot(slot));
        actor.inventoryContainer.detectAndSendChanges();
        publications = HologramConstructionJournal.publications;
        var ready = new JsonObject();
        ready.addProperty("runId", run);
        ready.addProperty("actor", actorId.toString());
        ready.add("anchor", new Gson().toJsonTree(anchor));
        ready.addProperty("slot", slot);
        ready.addProperty("metaId", previewControllerId);
        ready.addProperty("scenario", preview.scenario);
        ready.addProperty("expectedPreviewCells", preview.expectedCells);
        ready.addProperty("previewOnly", true);
        write(output.resolve("server-0.json"), ready);
        staged = true;
        return true;
    }

    private void observePreview(JsonObject client) throws Exception {
        long window = client.get("windowNanos")
            .getAsLong();
        long first = client.get("firstModelNanos")
            .getAsLong();
        long complete = client.get("completeNanos")
            .getAsLong();
        require(
            run.equals(
                client.get("runId")
                    .getAsString())
                && actorId.toString()
                    .equals(
                        client.get("actor")
                            .getAsString())
                && preview.scenario.equals(
                    client.get("scenario")
                        .getAsString())
                && client.get("previewCells")
                    .getAsInt() == preview.expectedCells
                && 0 < window
                && window <= first
                && first <= complete,
            "Cold preview receipt does not identify the complete target and all three frames");
        require(
            preview != HologramDedicatedPreviewSpec.CENTER || (client.get("main")
                .getAsInt() == HologramDedicatedPreviewSpec.CENTER_MAIN
                && client.get("sectorCount")
                    .getAsInt() == HologramDedicatedPreviewSpec.CENTER_SECTORS),
            "Cold preview center configuration differs");
        require(
            HologramConstructionJobs.find(actor) == null && HologramConstructionJournal.publications == publications
                && fixture.recoveryState()
                    .getBoolean("clear"),
            "Cold preview produced native construction or recovery work");
        var anchor = fixture.anchor();
        require(
            world.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity base
                && base.getMetaTileID() == previewControllerId
                && base.getMetaTileEntity() instanceof MTEMultiBlockBase machine
                && !machine.mMachine,
            "Cold preview changed its native unformed controller");
        require(restorePreview(), "Cold preview fixture did not restore");
        var measured = new JsonObject();
        measured.addProperty("scenario", preview.scenario);
        measured.addProperty("previewOnly", true);
        measured.addProperty("restored", true);
        measured.addProperty("nativeTcp", true);
        measured.addProperty("constructionJobs", 0);
        measured.addProperty("constructionPublications", 0);
        measured.add("client", client);
        samples.add(measured);
        fixture = null;
        finishReport();
    }

    private boolean restorePreview() throws Exception {
        if (!fixture.isClosed()) {
            var restoration = fixture.restore();
            if (restoration.getBoolean("cleanupPending") || (!restoration.getBoolean("inventoryAndSlotRestored")
                && !restoration.getBoolean("originalStateUnchanged"))) return false;
        }
        if (previewAnchorOwned) {
            var anchor = fixture.anchor();
            if (!world.isAirBlock(anchor[0], anchor[1], anchor[2])) {
                if (!(world.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity base)
                    || base.getMetaTileID() != previewControllerId
                    || !world.setBlockToAir(anchor[0], anchor[1], anchor[2])) return false;
            }
            previewAnchorOwned = false;
        }
        return true;
    }

    private boolean stage() throws Exception {
        int mask = SOURCES[arm];
        var sources = settings(mask);
        if (fixture == null) {
            fixture = new HologramFourMachineWorldFixture(
                world,
                actor,
                actorId,
                output.resolve("actor-" + arm + ".snbt"));
            fixture.prepare(sources.me);
            fixture.stageController(HologramFourMachineSpec.EBF, ExtendedFacing.NORTH_NORMAL_NONE);
        }
        if (sources.me && !fixture.bankReady()) return false;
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
        // AE needs natural grid ticks. The previous arm may still have a vanilla slot sync in flight.
        int slot = fixture.toolSlot();
        actor.inventory.currentItem = slot;
        actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(slot));
        ItemStack tool = actor.inventory.getStackInSlot(slot);
        HologramMaterials.write(tool, sources);
        HologramService.initializeHeldProjectorIdentity(actor, world, slot, tool);
        require(
            tool.getTagCompound()
                .hasKey(HologramSessionKeys.TOOL_ID, 8),
            "Native held tool identity unavailable");
        if (sources.main) fixture.supply(stock, false);
        if (sources.containers && sources.me) {
            supplyBackpack(Arrays.asList(withAmount(stock.get(0), 8), withAmount(stock.get(1), 8)));
            fixture.supply(Arrays.asList(withAmount(stock.get(0), 8), withAmount(stock.get(1), 8), stock.get(2)), true);
        } else if (sources.containers) supplyBackpack(stock);
        else if (sources.me) fixture.supply(stock, true);
        for (int source : new int[] { 1, 2, 4 }) {
            if ((mask & source) == 0) continue;
            var single = context(source);
            for (ItemStack item : stock) {
                int expected = mask == 6 ? item.stackSize / 2 + (source == 4 ? item.stackSize % 2 : 0) : item.stackSize;
                require(
                    single.countLong(item, Long.MAX_VALUE) == expected,
                    "Native source did not receive its exact finite stock");
            }
        }
        fixture.watch(positions.toArray(new int[0][]), SOURCE_NAMES[arm]);
        publications = HologramConstructionJournal.publications;
        publishNanos = HologramConstructionJournal.publishNanos;
        var ready = new JsonObject();
        ready.addProperty("runId", run);
        ready.addProperty("actor", actorId.toString());
        ready.add("anchor", new Gson().toJsonTree(anchor));
        ready.addProperty("slot", fixture.toolSlot());
        ready.addProperty("sources", mask);
        ready.addProperty("cancelAfterOne", arm == SAMPLE_COUNT);
        write(output.resolve("server-" + arm + ".json"), ready);
        staged = true;
        return true;
    }

    private void supplyBackpack(List<ItemStack> items) throws Exception {
        Item backpack = GameRegistry.findItem("Backpack", "backpack");
        require(backpack != null, "Registered native Backpack item unavailable");
        var bag = new ItemStack(backpack, 1, 200);
        Class.forName("de.eydamos.backpack.saves.BackpackSave")
            .getConstructor(ItemStack.class)
            .newInstance(bag);
        for (ItemStack item : items) require(
            HologramBackpackMaterials.insert(bag, actor, item.copy()) == 0,
            "Finite stock must fit native Backpack");
        fixture.supply(java.util.Collections.singletonList(bag), false);
    }

    private static ItemStack withAmount(ItemStack sample, int amount) {
        var copy = sample.copy();
        copy.stackSize = amount;
        return copy;
    }

    private static HologramMaterials.Settings settings(int mask) {
        var settings = new HologramMaterials.Settings();
        settings.main = (mask & 1) != 0;
        settings.containers = (mask & 2) != 0;
        settings.me = (mask & 4) != 0;
        return settings;
    }

    private HologramMaterials.Context context(int mask) {
        return new HologramMaterials.Context(actor, settings(mask), fixture.toolSlot());
    }

    private void observe(JsonObject client) throws Exception {
        boolean cancel = arm == SAMPLE_COUNT;
        int expectedPlaced = cancel ? 1 : 33;
        require(
            run.equals(
                client.get("runId")
                    .getAsString())
                && client.get("placed")
                    .getAsInt() == expectedPlaced
                && client.get("begins")
                    .getAsInt() == 1
                && client.get("sources")
                    .getAsInt() == SOURCES[arm],
            "Actual TCP terminal result differs");
        var measured = new JsonObject();
        measured.addProperty("sources", SOURCE_NAMES[arm]);
        measured.addProperty("publications", HologramConstructionJournal.publications - publications);
        measured.addProperty("publishNanos", HologramConstructionJournal.publishNanos - publishNanos);
        if (cancel) require(
            cancellationIssued && placementEvents == 2,
            "Exact placement-boundary cancellation was not applied");
        else {
            for (int source : new int[] { 1, 2, 4 }) {
                if ((SOURCES[arm] & source) == 0) continue;
                var single = context(source);
                for (ItemStack item : stock)
                    require(single.countLong(item, Long.MAX_VALUE) == 0, "Native source was not actually debited");
            }
        }
        var writes = fixture.worldWrites();
        require(
            writes.getBoolean("complete") && (cancel || writes.getTagList("writes", 10)
                .tagCount() == expectedPlaced),
            "Unexpected passive world writes, got " + writes);
        int[] used = new int[3];
        for (int[] p : positions) {
            if (world.isAirBlock(p[0], p[1], p[2]) && cancel) continue;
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
            used[muffler ? 2 : casing ? 0 : 1]++;
        }
        int written = Arrays.stream(used)
            .sum();
        require(written == expectedPlaced, "Final world does not match the paid placement count");
        if (cancel) {
            var allCarried = context(7);
            for (int i = 0; i < stock.size(); i++) {
                var sample = stock.get(i);
                require(
                    allCarried.countLong(sample, Long.MAX_VALUE) == sample.stackSize - used[i],
                    "Cancellation did not return the exact unused material kind and count");
            }
            measured.addProperty("unusedReturned", 33 - written);
        }
        measured.addProperty("writes", written);
        measured.addProperty("deducted", written);
        measured.add("client", client);
        var restoration = fixture.restore();
        require(
            !restoration.getBoolean("cleanupPending") && restoration.getBoolean("inventoryAndSlotRestored"),
            "Original actor did not restore");
        for (int[] p : positions) if (!world.isAirBlock(p[0], p[1], p[2]))
            require(world.setBlockToAir(p[0], p[1], p[2]), "Could not retire owned fixture body");
        var anchor = fixture.anchor();
        require(world.setBlockToAir(anchor[0], anchor[1], anchor[2]), "Could not retire owned controller");
        measured.addProperty("restored", true);
        samples.add(measured);
        fixture = null;
        if (++arm == sampleCount()) finishReport();
        else staged = false;
    }

    private void finishReport() throws Exception {
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("actor", actorId.toString());
        result.addProperty("passed", true);
        result.addProperty("restored", true);
        result.add("samples", samples);
        result.add("artifact", artifact());
        write(output.resolve("server-result.json"), result);
        finished = true;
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
