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
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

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

/** Two finite non-OP EBF builds. Only fixture seeding/restoration touches the server world directly. */
public final class HologramDedicatedConstructionProbe {

    public static final String PROFILE = "gtmb.testlab.dedicatedConstruction";
    private static HologramDedicatedConstructionProbe live;
    private final Path output;
    private final String run;
    private final UUID actorId;
    private final JsonArray samples = new JsonArray();
    private HologramFourMachineWorldFixture fixture;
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

    private void stage() throws Exception {
        fixture = new HologramFourMachineWorldFixture(world, actor, actorId, output.resolve("actor-" + arm + ".snbt"));
        fixture.prepare(false);
        fixture.stageController(HologramFourMachineSpec.EBF, ExtendedFacing.NORTH_NORMAL_NONE);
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
        sources.containers = arm != 0;
        sources.me = false;
        ItemStack tool = actor.getHeldItem();
        HologramMaterials.write(tool, sources);
        HologramService.initializeHeldProjectorIdentity(actor, world, fixture.toolSlot(), tool);
        require(
            tool.getTagCompound()
                .hasKey(HologramSessionKeys.TOOL_ID, 8),
            "Native held tool identity unavailable");
        if (arm == 0) fixture.supply(stock, false);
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
        fixture.watch(positions.toArray(new int[0][]), sources.main ? "main-only" : "backpack-only");
        publications = HologramConstructionJournal.publications;
        publishNanos = HologramConstructionJournal.publishNanos;
        var ready = new JsonObject();
        ready.addProperty("runId", run);
        ready.addProperty("actor", actorId.toString());
        ready.add("anchor", new Gson().toJsonTree(anchor));
        ready.addProperty("slot", fixture.toolSlot());
        ready.addProperty("sources", sources.main ? 1 : 2);
        write(output.resolve("server-" + arm + ".json"), ready);
        staged = true;
    }

    private HologramMaterials.Context context() {
        return new HologramMaterials.Context(actor, sources, fixture.toolSlot());
    }

    private void observe(JsonObject client) throws Exception {
        require(
            run.equals(
                client.get("runId")
                    .getAsString())
                && client.get("placed")
                    .getAsInt() == 33
                && client.get("begins")
                    .getAsInt() == 1,
            "Actual TCP terminal result differs");
        var measured = new JsonObject();
        measured.addProperty("sources", sources.main ? "main-only" : "backpack-only");
        measured.addProperty("publications", HologramConstructionJournal.publications - publications);
        measured.addProperty("publishNanos", HologramConstructionJournal.publishNanos - publishNanos);
        for (ItemStack item : stock)
            require(context().countLong(item, Long.MAX_VALUE) == 0, "Exclusive source was not actually debited");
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
        if (++arm == 2) {
            var result = new JsonObject();
            result.addProperty("runId", run);
            result.addProperty("actor", actorId.toString());
            result.addProperty("passed", true);
            result.addProperty("restored", true);
            result.add("samples", samples);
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
