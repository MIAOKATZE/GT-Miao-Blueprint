package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

import gregtech.common.blocks.ItemMachines;

/** The approved south-facing dev10 transformed into native construction rows at the existing paid-worker boundary. */
final class HologramDev10Fixture implements AutoCloseable {

    private static final int COUNT = 4612;

    @com.github.bsideup.jabel.Desugar
    private record Part(int x, int y, int z, int variant) {}

    @com.github.bsideup.jabel.Desugar
    private record NativeBlock(Block block, int meta, NBTTagCompound tile) {}

    private final HologramFourMachineWorldFixture owner;
    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final JsonArray checks = new JsonArray();
    private final List<Long> jobTicks = new ArrayList<>();
    private final List<Long> visualTicks = new ArrayList<>();
    private final JsonObject replacementMaterials = new JsonObject();
    private JsonObject beforeStock;
    private final List<Part> parts = new ArrayList<>();
    private final List<ItemStack> palette = new ArrayList<>();
    private final List<ItemStack> oldPalette = new ArrayList<>();
    private final List<HologramNativeConstruction.Prepared> prepared = new ArrayList<>();
    private final List<NativeBlock> model = new ArrayList<>();
    private final int x, y, z;
    private final long originalTime;
    private final String daylight;
    private HologramSession session;
    private HologramConstructionJobs.Job job;
    private int step, unchanged;
    private long started, finished, writeStart, writeEnd, startNanos, settledNanos;
    private RemovalWindow removalWindow;

    /** Opt-in diagnostic: read only this server thread's frames, never the fixture or the mutable world. */
    private static final class RemovalWindow {

        private final Thread server = Thread.currentThread();
        private final java.util.Map<String, Integer> samples = new java.util.TreeMap<>();
        private final Thread sampler = new Thread(this::sample, "GTMB dev10 demolition witness");
        private volatile boolean finished;

        RemovalWindow() {
            sampler.setDaemon(true);
            sampler.start();
        }

        private void sample() {
            for (int n = 0; n < 3000 && !finished; n++) {
                try {
                    Thread.sleep(2);
                } catch (InterruptedException stop) {
                    return;
                }
                String stage = "outsideWorker", leaf = "";
                for (var frame : server.getStackTrace()) {
                    String type = frame.getClassName();
                    if (!type.startsWith("com.miaokatze.gtmb.hologram.")) continue;
                    String call = frame.getMethodName();
                    if (leaf.isEmpty()) leaf = type.substring(type.lastIndexOf('.') + 1) + "." + call;
                    if (type.endsWith(".HologramConstructionJobs$Job")) {
                        if (call.equals("recoverImmediately") || call.equals("remove") || call.equals("step")) {
                            if (stage.equals("outsideWorker")) stage = call;
                        }
                    }
                }
                samples.merge(stage + "/" + leaf, 1, Integer::sum);
            }
        }

        void stop() {
            finished = true;
            sampler.interrupt();
        }

        JsonObject totals() throws InterruptedException {
            stop();
            sampler.join(2000);
            require(!sampler.isAlive(), "Demolition sample window did not close");
            JsonObject result = new JsonObject();
            samples.forEach(result::addProperty);
            return result;
        }
    }

    private boolean initialized, floor, ownedFootprint, closed, oldStaged;

    HologramDev10Fixture(WorldServer world, EntityPlayerMP actor, Path output) throws Exception {
        this.world = world;
        this.actor = actor;
        owner = new HologramFourMachineWorldFixture(
            world,
            actor,
            actor.getUniqueID(),
            output.resolve("actor-dev10.snbt"));
        int[] base = owner.anchor();
        x = base[0] - 17;
        z = base[2] - 66;
        y = world.getChunkFromBlockCoords(x + 16, z + 16)
            .getHeightValue((x + 16) & 15, (z + 16) & 15) - 4;
        originalTime = world.getWorldTime();
        daylight = world.getGameRules()
            .getGameRuleStringValue("doDaylightCycle");
    }

    JsonObject stage() throws Exception {
        owner.preparePaidConstruction();
        try (var stream = HologramDev10Fixture.class.getResourceAsStream("/gtmb-testlab/dev10-south.json.gz");
            var input = new InputStreamReader(new GZIPInputStream(stream), StandardCharsets.UTF_8)) {
            var design = new JsonParser().parse(input)
                .getAsJsonObject();
            require(
                design.get("sourceSHA256")
                    .getAsString()
                    .equals("ab86db6afd5499fb0f31dba1301023e60efe6663ab5b069c30ed4711ecd3a631"),
                "Unexpected dev10 source");
            for (var item : design.getAsJsonArray("palette")) {
                var row = item.getAsJsonObject();
                String name = row.get("registry")
                    .getAsString();
                Block block = Block.getBlockFromName(name);
                require(block != null && block != Blocks.air, "Missing native dev10 block " + name);
                int damage = row.get("meta")
                    .getAsInt();
                var stack = new ItemStack(block, 1, damage);
                int meta = damage, facing = -1;
                NBTTagCompound appearance = null;
                if (stack.getItem() instanceof ItemMachines) {
                    var prototype = ItemMachines.getMetaTileEntity(stack);
                    require(prototype != null, "Missing GTSR or GT machine " + damage);
                    meta = prototype.getTileEntityBaseType();
                    facing = 3;
                    if (prototype instanceof gregtech.api.metatileentity.implementations.MTEHatch) {
                        appearance = new NBTTagCompound();
                        appearance.setInteger(
                            "texturePage",
                            ((gregtech.common.blocks.BlockCasings8) Block.getBlockFromName("gregtech:gt.blockcasings8"))
                                .getTextureIndex(6) >> 7);
                        appearance.setInteger(
                            "textureIndex",
                            ((gregtech.common.blocks.BlockCasings8) Block.getBlockFromName("gregtech:gt.blockcasings8"))
                                .getTextureIndex(6) & 127);
                    }
                }
                palette.add(stack);
                oldPalette.add(previousMaterial(name, damage, stack));
                prepared.add(
                    HologramNativeConstruction.projection(
                        new HologramNativeTargetPlan.Cell(
                            0,
                            0,
                            0,
                            block,
                            meta,
                            stack,
                            facing,
                            null,
                            appearance,
                            null,
                            null,
                            false)));
            }
            var coords = new HashSet<List<Integer>>();
            for (var row : design.getAsJsonArray("cells")) {
                var c = row.getAsJsonArray();
                var p = new Part(
                    x + c.get(0)
                        .getAsInt(),
                    y + c.get(1)
                        .getAsInt(),
                    z + c.get(2)
                        .getAsInt(),
                    c.get(3)
                        .getAsInt());
                require(
                    world.isAirBlock(p.x, p.y, p.z) && coords.add(java.util.Arrays.asList(p.x, p.y, p.z)),
                    "Occupied or repeated dev10 cell " + p);
                parts.add(p);
                if (palette.get(p.variant)
                    .getItem() instanceof ItemMachines) unchanged++;
            }
            require(parts.size() == COUNT && unchanged == 4, "Incorrect dev10 cell or machine count");
            ownedFootprint = true;
        }
        world.getGameRules()
            .setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(6000);
        int camX = x + 34, camY = y + 26, camZ = z + 42;
        owner.standAt(camX, camY - 2, camZ);
        require(world.isAirBlock(camX, camY - 2, camZ), "Camera snow support occupied");
        floor = world.setBlock(camX, camY - 2, camZ, Blocks.snow_layer, 3, 3);
        require(floor, "Camera support failed");
        float yaw = (float) Math.toDegrees(Math.atan2(17, -25));
        float pitch = (float) Math.toDegrees(Math.atan2(12, Math.hypot(17, 25)));
        actor.playerNetServerHandler.setPlayerLocation(camX, camY - 1.625, camZ, yaw, pitch);
        var settings = HologramMaterials.read(actor.getHeldItem());
        settings.main = false;
        settings.containers = false;
        settings.me = true;
        settings.recoveryDestination = 1;
        HologramMaterials.write(actor.getHeldItem(), settings);
        session = new HologramSession(actor, x, y, z, false, 3);
        session.virtual = true;
        session.virtualPlacement = true;
        session.virtualLocked = true;
        session.virtualPreset = new HologramPresets.Preset();
        var ready = new JsonObject();
        ready.addProperty("x", camX);
        ready.addProperty("z", camZ);
        ready.addProperty("floorX", camX);
        ready.addProperty("floorY", camY - 3);
        ready.addProperty("floorZ", camZ);
        ready.addProperty("originX", x);
        ready.addProperty("originY", y);
        ready.addProperty("originZ", z);
        ready.add("daylightGround", groundWitness());
        return ready;
    }

    int chunkX() {
        return (x + 16) >> 4;
    }

    int chunkZ() {
        return (z + 16) >> 4;
    }

    void serverTick(long span) {
        if (job != null) (job.terminal ? visualTicks : jobTicks).add(span);
    }

    boolean advance() throws Exception {
        long now = world.getTotalWorldTime();
        if (!initialized) {
            if (!owner.bankReady()) return false;
            int[] counts = new int[palette.size()];
            for (var part : parts) counts[part.variant] += palette.get(part.variant)
                .getItem() instanceof ItemMachines ? 1 : 2;
            var stock = new ArrayList<ItemStack>();
            for (int i = 0; i < counts.length; i++) {
                var stack = palette.get(i)
                    .copy();
                stack.stackSize = counts[i];
                stock.add(stack);
            }
            owner.supply(stock, true);
            // bankReady puts the linked wireless terminal in the real actor's inventory.
            // Resolve the paid sources after that terminal exists.
            session.materialContext = new HologramMaterials.Context(actor, session.materialSettings, session.slot);
            for (int i = 0; i < palette.size(); i++) {
                long readable = session.materialContext.countLong(palette.get(i), counts[i] + 1L);
                require(
                    readable == counts[i],
                    "Dev10 paid context cannot read " + palette
                        .get(i) + ": expected " + counts[i] + ", found " + readable);
            }
            initialized = true;
            finished = now;
        }
        if (job != null) {
            if (!job.terminal || HologramAssemblyEffects.active(job.request)) return false;
            require(
                job.end == HologramConstructionJobs.End.COMPLETE && job.blocked == 0,
                "Native dev10 job " + step
                    + " failed after "
                    + job.completed
                    + " writes: "
                    + job.reason
                    + " "
                    + session.status);
            int expected = step == 2 ? COUNT - unchanged : COUNT;
            require(
                job.completed == expected && job.satisfied == COUNT - expected,
                "Dev10 native change counts differ");
            for (var p : parts) {
                if (step == 1) require(world.isAirBlock(p.x, p.y, p.z), "Demolition left a dev10 cell");
                else require(
                    HologramNativeConstruction.matches(session, prepared.get(p.variant), p.x, p.y, p.z),
                    "Incorrect native dev10 material or facing at " + p);
                if (step == 0) model.add(snapshot(p));
            }
            var proof = new JsonObject();
            proof.addProperty(
                "operation",
                job.source.operation()
                    .name());
            proof.addProperty("job", job.request.toString());
            proof.addProperty("changed", job.completed);
            proof.addProperty("unchanged", job.satisfied);
            if (step == 2) proof.add("oldToNewMaterials", replacementMaterials);
            proof.addProperty("beginTick", started);
            proof.addProperty("settledTick", writeEnd);
            proof.addProperty("firstWriteTick", writeStart);
            proof.addProperty("workerElapsedNanos", settledNanos - startNanos);
            if (removalWindow != null) {
                proof.add("demolitionThreadSamples", removalWindow.totals());
                removalWindow = null;
            }
            if (job.prepaid != null) {
                require(job.prepaid.settled(), "Paid dev10 settlement pending");
                proof.addProperty("wholeOrderDebits", job.prepaid.debitCount());
            }
            if (job.executionCpuNanos > 0) proof.addProperty("nativeExecutionNanos", job.executionCpuNanos);
            proof.add("bankBefore", beforeStock);
            proof.add("bankAfter", bankStock());
            proof.addProperty(
                "resourcesAfter",
                owner.resources()
                    .toString());
            if (!jobTicks.isEmpty()) proof.add(
                "businessMspt",
                HologramDedicatedConstructionProbe.serverMspt(
                    jobTicks.stream()
                        .mapToLong(Long::longValue)
                        .toArray(),
                    "live paid worker"));
            if (!visualTicks.isEmpty()) proof.add(
                "postCommitMspt",
                HologramDedicatedConstructionProbe.serverMspt(
                    visualTicks.stream()
                        .mapToLong(Long::longValue)
                        .toArray(),
                    "settlement through visual disposal"));
            proof.addProperty("visualSettledTick", now);
            proof.add("daylightGround", groundWitness());
            jobTicks.clear();
            visualTicks.clear();
            checks.add(proof);
            job = null;
            step++;
            finished = now;
            return false;
        }
        if (now - finished < 85) return false;
        if (step == 3) return true;
        if (step == 2 && !oldStaged) {
            stageOld();
            oldStaged = true;
            finished = now;
            return false;
        }
        beforeStock = bankStock();
        writeStart = 0;
        started = now;
        if (step == 1 && "timing".equals(System.getProperty("gtmb.testlab.motionTrace")))
            removalWindow = new RemovalWindow();
        startNanos = System.nanoTime();
        job = HologramConstructionJobs.start(
            UUID.randomUUID(),
            0,
            new NativeRows(step == 0 ? Operation.BUILD : step == 1 ? Operation.DEMOLISH : Operation.REPLACE));
        return false;
    }

    private JsonObject groundWitness() {
        var result = new JsonObject();
        result.addProperty("tick", world.getTotalWorldTime());
        result.addProperty("dayTime", world.getWorldTime());
        result.addProperty("rain", world.getRainStrength(1));
        result.addProperty("sun", world.getCelestialAngle(1));
        var columns = new JsonArray();
        columns.add(groundColumn("camera-landmark", x - 3, y + 3, z + 13, -1));
        // Original terrain outside all edits provides a native grass and sky reference.
        columns.add(groundColumn("bare-grass", x - 1, y + 3, z + 20, -1));
        for (var p : parts) if (palette.get(p.variant)
            .getItem() instanceof ItemMachines) {
                columns.add(groundColumn("retained-machine", p.x, y + 3, p.z, p.y));
            }
        result.add("columns", columns);
        return result;
    }

    private JsonObject groundColumn(String name, int gx, int gy, int gz, int deviceY) {
        var r = new JsonObject();
        r.addProperty("kind", name);
        r.addProperty("x", gx);
        r.addProperty("y", gy);
        r.addProperty("z", gz);
        r.addProperty(
            "ground",
            identity(new NativeBlock(world.getBlock(gx, gy, gz), world.getBlockMetadata(gx, gy, gz), null)));
        r.addProperty(
            "above",
            identity(new NativeBlock(world.getBlock(gx, gy + 1, gz), world.getBlockMetadata(gx, gy + 1, gz), null)));
        r.addProperty("skyLightAbove", world.getSavedLightValue(net.minecraft.world.EnumSkyBlock.Sky, gx, gy + 1, gz));
        r.addProperty(
            "blockLightAbove",
            world.getSavedLightValue(net.minecraft.world.EnumSkyBlock.Block, gx, gy + 1, gz));
        r.addProperty("seesSkyAbove", world.canBlockSeeTheSky(gx, gy + 1, gz));
        if (deviceY >= 0) {
            r.addProperty("retainedY", deviceY);
            var te = world.getTileEntity(gx, deviceY, gz);
            var data = new NBTTagCompound();
            if (te != null) te.writeToNBT(data);
            r.addProperty(
                "retained",
                identity(
                    new NativeBlock(
                        world.getBlock(gx, deviceY, gz),
                        world.getBlockMetadata(gx, deviceY, gz),
                        te == null ? null : data)));
        }
        return r;
    }

    private static ItemStack previousMaterial(String registry, int meta, ItemStack original) {
        if (original.getItem() instanceof ItemMachines) return original;
        String id = "gregtech:gt.blockcasings4";
        int damage;
        switch (registry) {
            case "chisel:technical4":
                damage = 1; // Stainless plates in the broad structural shell.
                break;
            case "chisel:factoryblock":
                if (meta == 13 || meta == 4) {
                    id = "chisel:technical";
                    damage = meta == 13 ? 7 : 13; // Vents and mesh in their original sections.
                } else damage = 2;
                break;
            case "bartworks:BW_TieredGlass":
                id = registry;
                damage = 2;
                break;
            case "gregtech:bw.frames":
                id = "gregtech:gt.blockframes";
                damage = 70;
                break;
            case "gregtech:gt.blockframes":
                id = "gregtech:bw.frames";
                damage = 88;
                break;
            case "gregtech:gt.blockcasings":
                damage = meta == 15 ? 7 : 2;
                break;
            case "gregtech:gt.blockcasings4":
                if (meta == 7) {
                    id = "gregtech:gt.blockcasings";
                    damage = 15; // Alternate native winding on the coil.
                } else damage = 0;
                break;
            case "gregtech:gt.blockcasings8":
                damage = 2; // Titanium panels replace the rhodium-palladium housing.
                break;
            default:
                throw new IllegalArgumentException("No previous native surface for " + registry + "@" + meta);
        }
        var old = Block.getBlockFromName(id);
        require(
            old != null && old != Blocks.air && !(registry.equals(id) && damage == meta),
            "Invalid old dev10 surface " + id);
        return new ItemStack(old, 1, damage);
    }

    private JsonObject bankStock() {
        var stock = new JsonObject();
        var balances = new ArrayList<>(palette);
        balances.addAll(oldPalette);
        for (var stack : balances) {
            String key = net.minecraft.item.Item.itemRegistry.getNameForObject(stack.getItem()) + "@"
                + stack.getItemDamage();
            if (!stock.has(key)) stock.addProperty(key, session.materialContext.countLong(stack, 2L * COUNT + 1));
        }
        return stock;
    }

    private final class NativeRows extends HologramConstructionJobs.FiniteRows {

        private int cursor, reviewed;
        private final Operation op;

        NativeRows(Operation op) {
            this.op = op;
        }

        public HologramSession session() {
            return session;
        }

        public Operation operation() {
            return op;
        }

        public boolean current() {
            return actor.worldObj == world && actor.getHeldItem() == session.boundTool;
        }

        public boolean prepare(long deadline) throws java.io.IOException {
            if (op == Operation.DEMOLISH) return true;
            while (reviewed < parts.size() && System.nanoTime() < deadline) {
                if (!current()) throw new java.io.IOException("Dev10 lost its native actor");
                var part = parts.get(reviewed++);
                consider(prepared.get(part.variant), part.x, part.y, part.z);
            }
            return reviewed == parts.size() && sealDemand(deadline);
        }

        public long total() {
            return parts.size();
        }

        public boolean exhausted() {
            return cursor == parts.size();
        }

        public int destination() {
            return 1;
        }

        public HologramConstructionJobs.Target next(long deadline) {
            if (exhausted()) return null;
            var p = parts.get(cursor++);
            return new HologramConstructionJobs.Target(
                p.x,
                p.y,
                p.z,
                prepared.get(p.variant),
                op == Operation.DEMOLISH,
                false);
        }

        public void committed(HologramConstructionJobs.Target target, boolean changed) {
            if (changed && writeStart == 0) writeStart = world.getTotalWorldTime();
        }

        public void finished(HologramConstructionJobs.Job job) {
            writeEnd = world.getTotalWorldTime();
            settledNanos = System.nanoTime();
            if (removalWindow != null) removalWindow.stop();
        }
    }

    private NativeBlock snapshot(Part p) {
        var tile = world.getTileEntity(p.x, p.y, p.z);
        var data = tile == null ? null : new NBTTagCompound();
        if (tile != null) tile.writeToNBT(data);
        return new NativeBlock(world.getBlock(p.x, p.y, p.z), world.getBlockMetadata(p.x, p.y, p.z), data);
    }

    private void install(Part p, NativeBlock n) {
        world.setBlock(p.x, p.y, p.z, n.block, n.meta, 3);
        if (n.tile != null) {
            var tile = world.getTileEntity(p.x, p.y, p.z);
            require(tile != null, "Replay tile not created at " + p);
            tile.readFromNBT((NBTTagCompound) n.tile.copy());
            tile.markDirty();
            world.markBlockForUpdate(p.x, p.y, p.z);
        }
    }

    private static String identity(NativeBlock state) {
        return Block.blockRegistry.getNameForObject(state.block) + "@"
            + state.meta
            + (state.tile == null ? "" : "/machine=" + state.tile.getShort("mID"));
    }

    private void stageOld() {
        for (int i = 0; i < parts.size(); i++) {
            var p = parts.get(i);
            if (palette.get(p.variant)
                .getItem() instanceof ItemMachines) install(p, model.get(i));
            else {
                var stack = oldPalette.get(p.variant);
                require(
                    world.setBlock(p.x, p.y, p.z, Block.getBlockFromItem(stack.getItem()), stack.getItemDamage(), 3),
                    "Could not stage different old casing");
            }
            var pair = identity(snapshot(p)) + " => " + identity(model.get(i));
            replacementMaterials.addProperty(
                pair,
                replacementMaterials.has(pair) ? replacementMaterials.get(pair)
                    .getAsInt() + 1 : 1);
        }
    }

    void replay(HologramAssemblyWire.Operation op) {
        for (int i = 0; i < parts.size(); i++) {
            var p = parts.get(i);
            if (op == HologramAssemblyWire.Operation.AREA_DEMOLISH) world.setBlockToAir(p.x, p.y, p.z);
            else install(p, model.get(i));
        }
    }

    int[] origin() {
        return new int[] { x, y, z };
    }

    JsonArray checks() {
        return checks;
    }

    public void close() throws Exception {
        if (closed) return;
        if (removalWindow != null) removalWindow.stop();
        if (job != null && !job.terminal) job.finish(HologramConstructionJobs.End.CANCELLED, "Dev10 Testlab cleanup");
        if (ownedFootprint) for (var p : parts) world.setBlockToAir(p.x, p.y, p.z);
        if (floor) world.setBlockToAir(x + 34, y + 24, z + 42);
        world.setWorldTime(originalTime);
        world.getGameRules()
            .setOrCreateGameRule("doDaylightCycle", daylight);
        var result = owner.restore();
        require(
            result.getBoolean("inventoryAndSlotRestored") && result.getBoolean("positionAndRotationRestored")
                && !result.getBoolean("cleanupPending"),
            "Dev10 fixture actor did not restore");
        closed = true;
    }
}
