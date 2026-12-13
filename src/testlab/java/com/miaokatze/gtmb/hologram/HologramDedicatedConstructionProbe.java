// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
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
import com.miaokatze.gtmb.testlab.GtmbIntegratedCenterScenario;
import com.miaokatze.gtmb.testlab.world.FormedCenterWorldWriteTap;
import com.miaokatze.gtmb.testlab.world.WorldLightCost;
import com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;

/** Dedicated native previews and finite non-OP builds in an owned world. */
public final class HologramDedicatedConstructionProbe {

    public static final String PROFILE = "gtmb.testlab.dedicatedConstruction";
    public static final String PAID_CONSTRUCTION = "gtmb.testlab.paidConstruction";
    public static final String CARRIED = "carried-controller-ebf";
    public static final String CARRIED_QUICK = "carried-controller-quick";
    public static final String CARRIED_CENTER = "carried-controller-center";

    public static boolean carried() {
        String scenario = System.getProperty("gtmb.testlab.dedicatedScenario");
        return CARRIED.equals(scenario) || CARRIED_CENTER.equals(scenario) || CARRIED_QUICK.equals(scenario);
    }

    public static boolean quickPlacement() {
        return CARRIED_QUICK.equals(System.getProperty("gtmb.testlab.dedicatedScenario"));
    }

    public static String formedAction() {
        return GtmbIntegratedCenterScenario.formedAction();
    }

    public static boolean formedDemolition() {
        return GtmbIntegratedCenterScenario.isDemolition(formedAction());
    }

    public static final int SAMPLE_COUNT = 4;
    private static final int AE_SOURCE = 4;
    private static final String CANCELLATION = "gtmb.testlab.dedicatedCancellation";
    private static final int[] SOURCES = { 1, 2, 4, 6, 6 };
    private static final String[] SOURCE_NAMES = { "main-only", "backpack-only", "ae-only", "backpack-and-ae",
        "backpack-and-ae-cancelled-after-first" };
    private static HologramDedicatedConstructionProbe live;
    private final HologramDedicatedAssemblyProbe assembly;
    private final Path output;
    private final boolean integrated;
    private final String run;
    private final UUID actorId;
    private final HologramDedicatedPreviewSpec preview;
    private final HologramDedicatedPreviewSpec paid;
    private final String topologyAction = formedTopologyAction();
    private final boolean observeWorldWrites = formedDemolition() || !topologyAction.isEmpty();
    private final long[] paidTickSpans;
    private final long[] postCompleteTickSpans;
    private final HologramDedicatedPerformance.HeapWindow paidHeap, postCompleteHeap;
    private final JsonArray samples = new JsonArray();
    private HologramFourMachineWorldFixture fixture;
    private volatile WorldServer world;
    private EntityPlayerMP actor;
    private List<ItemStack> stock;
    private List<int[]> positions;
    private List<int[]> repeatPositions;
    private int[] quickSupport;
    private HologramQuickVoucherEvidence quickVoucher;
    private List<int[]> shortageScope;
    private int arm;
    private int placementEvents;
    private long publications, publishNanos;
    private boolean staged, finished, cancellationIssued;
    private boolean finishPending, paidCompletionPending;
    private final JsonObject carriedReceipt = new JsonObject();
    private HologramNativeTargetPlan carriedReference;
    private long carriedSecurityStarted;
    private int previewControllerId = -1;
    private boolean previewAnchorOwned;
    private HologramDedicatedPaidTarget paidTarget;
    private HologramConstructionJobs.Job paidJob;
    private long paidGeneration;
    private JsonObject paidLight;
    private UUID paidRequest;
    private JsonObject paidSample;
    private HologramDedicatedColdCenterAudit coldAudit;
    private HologramDedicatedTopologyScenario topology;
    private HologramDedicatedCenterDemolitionAudit demolitionAudit;
    private int paidWriteHookCalls;
    private String paidEventFailure;
    private long paidAccepted, paidComplete, paidFirstPlace, paidLastPlace, paidFirstPlaceTick, paidLastPlaceTick;
    private long serverTickStart, paidFormationStart;
    private int paidTickSamples, postCompleteTickSamples;
    private long postCompleteClosedAt;

    private HologramDedicatedConstructionProbe(boolean integrated) throws Exception {
        this.integrated = integrated;
        output = directory();
        run = UUID.fromString(System.getProperty("miaotest.host.runId"))
            .toString();
        actorId = UUID.fromString(System.getProperty("miaotest.host.actorUuid"));
        preview = Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED) ? HologramDedicatedPreviewSpec.selected()
            : null;
        paid = integrated ? HologramDedicatedPreviewSpec.CENTER
            : Boolean.getBoolean(PAID_CONSTRUCTION) ? HologramDedicatedPreviewSpec.selected() : null;
        require(preview == null || paid == null, "Paid construction and cold preview cannot share a run");
        require(
            topologyAction.isEmpty() || !integrated && paid == HologramDedicatedPreviewSpec.CENTER,
            "Native topology requires the dedicated paid center-full scenario");
        require(
            formedAction().isEmpty() || paid == HologramDedicatedPreviewSpec.CENTER,
            "Formed preview or demolition must continue the paid center-full scenario");
        require(
            preview == null && paid == null || !Boolean.getBoolean(CANCELLATION),
            "Complete target fixtures cannot use the EBF cancellation arm");
        paidTickSpans = paid == null ? null : new long[8192];
        boolean performance = HologramDedicatedPerformance.enabled();
        paidHeap = performance ? new HologramDedicatedPerformance.HeapWindow() : null;
        postCompleteHeap = performance ? new HologramDedicatedPerformance.HeapWindow() : null;
        postCompleteTickSpans = performance ? new long[8192] : null;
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
        assembly = HologramDedicatedAssemblyProbe.enabled() ? new HologramDedicatedAssemblyProbe(output, run, actorId)
            : null;
    }

    public static void install() throws Exception {
        if (!Boolean.getBoolean(PROFILE)) return;
        require(
            MinecraftServer.getServer()
                .isDedicatedServer() && live == null,
            "Dedicated fixture required");
        register(false);
    }

    public static void installIntegrated() throws Exception {
        require(
            !GtmbIntegratedCenterScenario.action()
                .isEmpty()
                && !MinecraftServer.getServer()
                    .isDedicatedServer()
                && live == null,
            "Exact owned integrated fixture required");
        register(true);
    }

    private static void register(boolean integrated) throws Exception {
        live = new HologramDedicatedConstructionProbe(integrated);
        if (live.observeWorldWrites)
            FormedCenterWorldWriteTap.observe(HologramDedicatedConstructionProbe::formedCenterWrite);
        FMLCommonHandler.instance()
            .bus()
            .register(live);
        if (live.paid != null || Boolean.getBoolean(CANCELLATION)) MinecraftForge.EVENT_BUS.register(live);
    }

    public static void abortIntegrated(String reason) {
        var probe = live;
        if (probe != null && probe.integrated
            && !probe.finished
            && (probe.fixture == null || probe.fixture.recoveryState()
                .getBoolean("clear")))
            probe.fail(new IllegalStateException(reason));
    }

    public static void stop() {
        if (live == null) return;
        FMLCommonHandler.instance()
            .bus()
            .unregister(live);
        if (live.paid != null || Boolean.getBoolean(CANCELLATION)) MinecraftForge.EVENT_BUS.unregister(live);
        if (!live.finished) live.fail(new IllegalStateException("Owned server stopped before the fixture completed"));
        if (live.observeWorldWrites) FormedCenterWorldWriteTap.observe(null);
        live = null;
    }

    public static String formedTopologyAction() {
        String action = formedAction();
        return HologramDedicatedTopologyScenario.selected(action) ? action : "";
    }

    public static int sampleCount() {
        if (!GtmbIntegratedCenterScenario.action()
            .isEmpty() || Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED)
            || Boolean.getBoolean(PAID_CONSTRUCTION)
            || carried()
            || HologramDedicatedAssemblyProbe.area()) return 1;
        return Boolean.getBoolean(CANCELLATION) ? SAMPLE_COUNT + 1 : SAMPLE_COUNT;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void cancelSecondPlacement(BlockEvent.PlaceEvent event) {
        if (finished || !staged || event.world != world || event.player != actor) return;
        var job = HologramConstructionJobs.find(actor);
        if (paid != null) {
            if (job == null || !job.request.equals(paidRequest)) {
                paidEventFailure = "Forge placement outside the accepted paid request";
                return;
            }
            if (event.isCanceled() || !paidTarget.recordEvent(event.x, event.y, event.z)) {
                paidEventFailure = "Cancelled, duplicate or out-of-target native Forge placement";
                return;
            }
            paidLastPlace = System.nanoTime();
            paidLastPlaceTick = world.getTotalWorldTime();
            if (++placementEvents == 1) {
                paidJob = job;
                paidFirstPlace = paidLastPlace;
                paidFirstPlaceTick = paidLastPlaceTick;
            }
            return;
        }
        if (arm != SAMPLE_COUNT) return;
        if (job != null && ++placementEvents == 2)
            cancellationIssued = HologramConstructionJobs.cancel(actor, job.request);
    }

    public static void coldObservationStarted() {
        var probe = live;
        if (probe != null && probe.coldAudit != null) probe.coldAudit.observationStarted();
    }

    /** Called after the real native server reply is submitted to FML. */
    public static void paidReplySubmitted(HologramStockNativeWire.Reply reply) {
        var probe = live;
        if (probe == null || probe.paid == null || !probe.staged || probe.finished) return;
        var request = reply.key()
            .request();
        if (probe.coldAudit != null) probe.coldAudit.replySubmitted(reply);
        if (probe.demolitionAudit != null) probe.demolitionAudit.replySubmitted(reply);
        if (reply.phase() == HologramStockNativeWire.Phase.ACCEPTED && probe.paidRequest == null) {
            probe.paidRequest = request;
            probe.paidGeneration = reply.key()
                .sequence();
            probe.paidAccepted = System.nanoTime();
            if (Boolean.getBoolean("gtmb.testlab.lightStudy")) WorldLightCost.beginPaid(probe.world);
            if (probe.paidHeap != null) probe.paidHeap.start();
        } else if (request.equals(probe.paidRequest) && reply.phase() == HologramStockNativeWire.Phase.COMPLETE
            && probe.paidComplete == 0) {
                probe.paidComplete = System.nanoTime();
                if (Boolean.getBoolean("gtmb.testlab.lightStudy")) probe.paidLight = WorldLightCost.finish();
                if (probe.paidHeap != null) {
                    probe.paidHeap.finish();
                    probe.postCompleteHeap.start();
                }
            }
    }

    /** Dedicated mixin observes actual world writes in the owned continuation. */
    private static void formedCenterWrite(net.minecraft.world.World world, int x, int y, int z) {
        var probe = live;
        if (probe == null || world != probe.world) return;
        if (probe.topology != null) {
            probe.topology.worldWrite(world, x, y, z);
            return;
        }
        if (probe.demolitionAudit != null) probe.demolitionAudit.worldWrite(world, x, y, z);
        else if (probe.paidAccepted != 0 && probe.paidComplete == 0) probe.paidWriteHookCalls++;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void serverTickStart(TickEvent.ServerTickEvent event) {
        if (!finished && event.phase == TickEvent.Phase.START
            && ((paid != null && staged
                && (paidComplete == 0 || topology != null || paidHeap != null && postCompleteClosedAt == 0))
                || assembly != null && HologramDedicatedAssemblyProbe.dev10()))
            serverTickStart = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void tick(TickEvent.ServerTickEvent event) {
        if (finished || event.phase != TickEvent.Phase.END) return;
        try {
            collectServerTick();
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
                if (assembly != null) assembly.attach(world, actor);
            }
            if (finishPending) {
                finishReport();
                return;
            }
            if (assembly != null && HologramDedicatedAssemblyProbe.area()) {
                if (assembly.advanceArea()) finishReport();
                return;
            }
            if (carried()) {
                carriedTick();
                return;
            }
            if (!staged && !(paid != null ? stagePaid() : preview == null ? stage() : stagePreview())) return;
            if (paidSample != null) {
                confirmPaidFormation();
                return;
            }
            var result = output.resolve("client-" + arm + ".json");
            if (Files.isRegularFile(result)) {
                var client = read(result);
                if (paid != null) observePaid(client);
                else if (preview == null) observe(client);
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
        if (carried()) report.add("carriedController", carriedReceipt);
        boolean assemblyRestored = true;
        if (assembly != null) {
            try {
                assembly.close();
            } catch (Exception | LinkageError restoring) {
                assemblyRestored = false;
                failure.addSuppressed(restoring);
            }
            report.add("assembly", assembly.diagnostics());
        }
        if (carriedReference != null) {
            carriedReference.close();
            carriedReference = null;
        }
        if (coldAudit != null) report.add("coldOpen", coldAudit.diagnostics());
        boolean topologyRestored = true;
        if (topology != null) {
            report.add("formedTopology", topology.diagnostics());
            try {
                topology.close();
            } catch (Exception | LinkageError restoring) {
                topologyRestored = false;
                failure.addSuppressed(restoring);
            }
            topology = null;
        }
        boolean demolitionRestored = true;
        if (demolitionAudit != null) {
            report.add("formedCenterDemolition", demolitionAudit.diagnostics());
            try {
                demolitionAudit.close();
            } catch (RuntimeException | LinkageError closing) {
                demolitionRestored = false;
                failure.addSuppressed(closing);
            } finally {
                demolitionAudit = null;
            }
        }
        boolean restored = fixture == null || fixture.isClosed();
        if (!restored || previewAnchorOwned || paidTarget != null) try {
            if (preview != null) restored = restorePreview();
            else if (!restored) {
                var restoration = fixture.restore();
                restored = !restoration.getBoolean("cleanupPending")
                    && (restoration.getBoolean("inventoryAndSlotRestored")
                        || restoration.getBoolean("originalStateUnchanged"));
            }
            if (restored && paidTarget != null) paidTarget.clear();
            if (restored) clearQuickSupport();
            if (restored && carried() && staged) {
                clearCarriedCells(positions);
                clearCarriedCells(repeatPositions);
                clearCarriedCells(shortageScope);
            }
        } catch (Exception restoring) {
            restored = false;
            failure.addSuppressed(restoring);
        }
        report.addProperty("transport", integrated ? "integrated" : "dedicated-tcp");
        report.addProperty("restored", restored && demolitionRestored && topologyRestored && assemblyRestored);
        report.addProperty("error", failure.toString());
        try {
            write(output.resolve("server-result.json"), report);
        } catch (Exception publishing) {
            failure.addSuppressed(publishing);
        }
        GTMiaoBlueprint.LOG.error("Owned dedicated placement fixture failed", failure);
    }

    private void carriedTick() throws Exception {
        if (fixture == null) {
            require(!actor.playerNetServerHandler.netManager.isLocalChannel(), "Dedicated actor required");
            // The actor starts inside vanilla spawn fuzz. Keep the normal construction arm outside spawn protection.
            fixture = new HologramFourMachineWorldFixture(world, actor, actorId, output.resolve("actor-0.snbt"), 2);
            fixture.prepare(true);
            fixture.standAtController(fixture.anchor(), net.minecraftforge.common.util.ForgeDirection.NORTH);
            actor.playerNetServerHandler.setPlayerLocation(actor.posX, actor.posY, actor.posZ, 0, -5);
        }
        if (!staged && !fixture.bankReady()) return;
        int[] a = fixture.anchor();
        if (CARRIED_CENTER.equals(System.getProperty("gtmb.testlab.dedicatedScenario"))) {
            carriedCenter(a);
            return;
        }
        boolean quick = quickPlacement();
        ItemStack controller = quick ? HologramQuickVoucherEvidence.controller()
            : HologramFourMachineSpec.EBF.registeredController();
        if (!staged) {
            if (assembly != null && !assembly.watchNativeAt(a[0], a[2])) return;
            if (carriedReference == null) {
                var config = HologramLocalControllerCapture.toolSettings(actor.getHeldItem());
                config.setBoolean("presetActive", true);
                config.setInteger("hatchTier", 1);
                carriedReference = HologramNativeTargetPlan.begin(
                    controller.getItemDamage(),
                    ExtendedFacing.NORTH_NORMAL_NONE,
                    HologramNativeTargetPlan.canonicalTrigger(1, config.getCompoundTag("channels")),
                    config);
            }
            if (!carriedReference.advance(System.nanoTime() + 2_000_000L)) return;
            stock = new ArrayList<>();
            if (quick) quickVoucher = new HologramQuickVoucherEvidence();
            int hatchCells = 0;
            int bodies = 0;
            for (var cell : carriedReference.cells()) {
                var item = cell.material();
                if (cell.requiredAir() || item == null || item.isItemEqual(controller)) continue;
                bodies++;
                if (quick) quickVoucher.capture(cell);
                if (HologramCellPolicy.hatchTier(item) != Integer.MAX_VALUE) hatchCells++;
                var key = HologramValues.stackKey(item);
                var existing = stock.stream()
                    .filter(
                        candidate -> HologramValues.stackKey(candidate)
                            .equals(key))
                    .findFirst();
                if (existing.isPresent()) existing.get().stackSize++;
                else stock.add(withAmount(item, 1));
            }
            require(
                quick ? bodies == HologramQuickVoucherEvidence.SOLID_CELLS - 1 && hatchCells >= 3
                    : bodies == 33 && hatchCells >= 6,
                "Incomplete independent machine declaration " + bodies + "/" + hatchCells);
            if (quick) quickVoucher.declaration(carriedReceipt);
            carriedReference.close();
            carriedReference = null;
            positions = new ArrayList<>();
            int width = quick ? 5 : 3, height = quick ? 5 : 4;
            for (int y = 0; y < height; y++)
                for (int z = 0; z < width; z++) for (int x = -width / 2; x <= width / 2; x++) {
                    int[] p = { a[0] + x, a[1] + y, a[2] + z };
                    require(world.isAirBlock(p[0], p[1], p[2]), "Carried construction site was occupied");
                    if (x == -width / 2 || x == width / 2 || z == 0 || z == width - 1 || y == 0 || y == height - 1)
                        positions.add(p);
                }
            var held = actor.getHeldItem();
            HologramMaterials.write(held, settings(7));
            HologramService.initializeHeldProjectorIdentity(actor, world, fixture.toolSlot(), held);
            var inventory = new ArrayList<ItemStack>();
            var backpack = new ArrayList<ItemStack>();
            var network = new ArrayList<ItemStack>();
            inventory.add(controller);
            backpack.add(controller);
            network.add(controller);
            int source = 0;
            for (var item : stock) {
                if (item.stackSize > 2) {
                    inventory.add(withAmount(item, 1));
                    backpack.add(withAmount(item, 1));
                    network.add(withAmount(item, item.stackSize - 2));
                } else Arrays.asList(inventory, backpack, network)
                    .get(source++ % 3)
                    .add(item);
            }
            fixture.supply(inventory, false);
            // Keep the controller in the hotbar and one paid body material in the ordinary 27 inventory slots.
            ItemStack bodySample = inventory.get(1);
            int hotbar = -1, mainSlot = -1;
            for (int i = 0; i < 9; i++) {
                var candidate = actor.inventory.getStackInSlot(i);
                if (candidate != null && candidate.isItemEqual(bodySample)) hotbar = i;
            }
            for (int i = 9; i < 34 && mainSlot < 0; i++) if (actor.inventory.getStackInSlot(i) == null) mainSlot = i;
            require(hotbar >= 0 && mainSlot >= 9, "Native hotbar and main inventory fixture did not fit");
            actor.inventory.setInventorySlotContents(mainSlot, actor.inventory.getStackInSlot(hotbar));
            actor.inventory.setInventorySlotContents(hotbar, null);
            actor.inventoryContainer.detectAndSendChanges();
            carriedReceipt.addProperty("mainInventoryMaterialSlot", mainSlot);
            supplyBackpack(backpack);
            fixture.supply(network, true);
            carriedReceipt.addProperty("nativeReferenceHatches", hatchCells);
            for (var item : stock)
                require(context(7).countLong(item, 64) == item.stackSize, "Finite EBF body stock differs " + item);
            var counts = carriedCounts(controller);
            require(Arrays.equals(counts, new long[] { 1, 1, 1 }), "Expected one native controller in each source");
            carriedReceipt.add("controllerRefunds", new JsonArray());
            checkControllerRefund(0, controller);
            require(Arrays.equals(counts, carriedCounts(controller)), "Local action refund did not restore the hotbar");
            carriedReceipt.add("sharedLastController", sharedLastController(controller));
            carriedReceipt.add("controllersBefore", new Gson().toJsonTree(counts));
            carriedReceipt.add("stockBefore", carriedStock());
            fixture.watch(positions.toArray(new int[0][]), CARRIED);
            var ready = new JsonObject();
            ready.addProperty("runId", run);
            ready.addProperty("actor", actorId.toString());
            ready.add("anchor", new Gson().toJsonTree(a));
            ready.addProperty("machine", quick ? "large-molecular-assembler" : "ebf");
            ready.addProperty("footprintWidth", width);
            ready.addProperty("footprintHeight", height);
            if (quick) {
                long vouchers = HologramDecorationVoucher.available(actor);
                require(vouchers == 0, "First molecular assembler must start without a voucher");
                carriedReceipt.addProperty("vouchersBefore", vouchers);
            }
            ready.addProperty("quick", quickPlacement());
            if (quickPlacement()) {
                var p = new int[] { a[0], a[1] - 1, a[2] };
                require(world.isAirBlock(p[0], p[1], p[2]), "Quick aim support must be test-owned");
                require(world.setBlock(p[0], p[1], p[2], net.minecraft.init.Blocks.stone), "Quick aim support failed");
                quickSupport = p;
                fixture.standAt(a[0], a[1], a[2] - 3);
                float pitch = (float) Math.toDegrees(Math.atan2(actor.getEyeHeight(), 3.0));
                actor.playerNetServerHandler.setPlayerLocation(actor.posX, actor.posY, actor.posZ, 0, pitch);
                ready.add("aimSupport", new Gson().toJsonTree(p));
            }
            if (quickPlacement()) ready.add("thirdAnchor", new Gson().toJsonTree(new int[] { a[0] + 10, a[1], a[2] }));
            ready.addProperty("controllerDamage", controller.getItemDamage());
            ready.addProperty("expectedCells", positions.size());
            if (assembly == null) {
                repeatPositions = new ArrayList<>();
                for (int[] p : positions) {
                    var next = new int[] { p[0] + 5, p[1], p[2] };
                    require(world.isAirBlock(next[0], next[1], next[2]), "Second EBF site was occupied");
                    repeatPositions.add(next);
                }
                ready.add("secondAnchor", new Gson().toJsonTree(new int[] { a[0] + 5, a[1], a[2] }));
            }
            var originalSpawn = world.getSpawnPoint();
            ready.add(
                "vanillaSpawn",
                new Gson().toJsonTree(new int[] { originalSpawn.posX, originalSpawn.posY, originalSpawn.posZ }));
            ready.addProperty(
                "protectedRadius",
                world.func_73046_m()
                    .getSpawnProtectionSize());
            write(output.resolve("server-0.json"), ready);
            staged = true;
            return;
        }
        if (!quickPlacement() && !carriedReceipt.has("materialsBeforeConfirm") && world.isAirBlock(a[0], a[1], a[2])) {
            for (int[] p : positions) require(world.isAirBlock(p[0], p[1], p[2]), "Preview wrote a world block");
            for (var item : stock)
                require(context(7).countLong(item, 64) == item.stackSize, "Review debited the finite EBF stock");
            carriedReceipt.add("materialsBeforeConfirm", new Gson().toJsonTree(carriedCounts(controller)));
            require(
                carriedReceipt.get("stockBefore")
                    .equals(carriedStock()),
                "Preview moved stock between sources");
            var spawn = world.getSpawnPoint();
            var protection = new JsonObject();
            carriedReceipt.add("originProtection", protection);
            protection.addProperty("normalCanMine", world.canMineBlock(actor, a[0], a[1], a[2]));
            require(
                protection.get("normalCanMine")
                    .getAsBoolean(),
                "The normal EBF origin overlaps vanilla spawn protection");
            try {
                world.setSpawnLocation(a[0], a[1], a[2]);
                protection.addProperty("protectedCanMine", world.canMineBlock(actor, a[0], a[1], a[2]));
                protection.addProperty(
                    "protectedControllerReady",
                    HologramNativeLocalConstruction
                        .controllerOriginAllowed(actor, world, a[0], a[1], a[2], controller));
                require(
                    !protection.get("protectedCanMine")
                        .getAsBoolean()
                        && !protection.get("protectedControllerReady")
                            .getAsBoolean(),
                    "A non-operator passed the carried controller preflight at protected spawn");
            } finally {
                world.setSpawnLocation(spawn.posX, spawn.posY, spawn.posZ);
            }
            protection.addProperty("restoredCanMine", world.canMineBlock(actor, a[0], a[1], a[2]));
            protection.addProperty("stillAir", world.isAirBlock(a[0], a[1], a[2]));
            protection.add("controllersAfterRefusal", new Gson().toJsonTree(carriedCounts(controller)));
            protection.addProperty(
                "bodyStockUnchanged",
                carriedReceipt.get("stockBefore")
                    .equals(carriedStock()));
            require(
                protection.get("restoredCanMine")
                    .getAsBoolean(),
                "Origin remained protected after restoring spawn");
            require(
                protection.get("stillAir")
                    .getAsBoolean(),
                "Permission refusal wrote a controller");
            require(
                Arrays.equals(carriedCounts(controller), new long[] { 1, 1, 1 }) && protection.get("bodyStockUnchanged")
                    .getAsBoolean(),
                "Permission refusal moved stock");
            carriedReceipt.addProperty("permissionRefusedAtOrigin", true);
        }
        var tile = world.getTileEntity(a[0], a[1], a[2]);
        if (!(tile instanceof BaseMetaTileEntity base) || base.getMetaTileID() != controller.getItemDamage()) return;
        if (!(base.getMetaTileEntity() instanceof MTEMultiBlockBase machine)) return;
        int placed = 0;
        for (int[] p : positions) if (!world.isAirBlock(p[0], p[1], p[2])) placed++;
        if (placed != positions.size()) return;
        if (!carriedReceipt.has("controllersAfter")) {
            var remaining = context(7);
            for (var item : stock) require(remaining.countLong(item, 64) == 0, "EBF body stock was not consumed");
            var counts = carriedCounts(controller);
            require(counts[0] + counts[1] + counts[2] == 2, "Expected one paid controller");
            carriedReceipt.add("controllersAfter", new Gson().toJsonTree(counts));
            carriedReceipt.add("stockAfter", carriedStock());
            if (quick) {
                carriedReceipt.addProperty("vouchersAfter", HologramDecorationVoucher.available(actor));
                carriedReceipt.addProperty("physicalLamps", quickVoucher.verifyWorld(world, a[0], a[1], a[2]));
            }
            carriedReceipt.addProperty("bodyCells", placed - 1);
            carriedReceipt.addProperty(
                "facing",
                base.getFrontFacing()
                    .name());
        }
        carriedReceipt.addProperty("nativeFormed", machine.mMachine);
        carriedReceipt.addProperty("scenario", quickPlacement() ? CARRIED_QUICK : CARRIED);
        if (!machine.mMachine) {
            if (paidFormationStart == 0) paidFormationStart = world.getTotalWorldTime();
            require(
                world.getTotalWorldTime() - paidFormationStart < 400,
                "Paid EBF remained unformed " + carriedReceipt);
            return;
        }
        Path formed = output.resolve("server-1.json");
        if (!Files.isRegularFile(formed)) {
            var settled = new JsonObject();
            settled.addProperty("runId", run);
            settled.addProperty("nativeFormed", true);
            settled.addProperty("physicalBlocks", placed);
            write(formed, settled);
        }
        Path client = output.resolve("client-0.json");
        if (!Files.isRegularFile(client)) return;
        var clientReceipt = read(client);
        require(
            clientReceipt.get("visiblePhysicalBlocks")
                .getAsInt() == placed,
            "Client did not see all formed blocks");
        carriedReceipt.add("client", clientReceipt);
        if (assembly != null && !assembly.replayCarried()) return;
        if (carriedReceipt.has("ownerDiskAfterDeniedDebit")) {
            if (!observeRepeatedEbf(controller, a)) return;
            if (quickPlacement() && !observeShortage(controller, a)) return;
            finishCarried();
            return;
        }
        if (carriedSecurityStarted == 0) carriedSecurityStarted = world.getTotalWorldTime();
        require(world.getTotalWorldTime() - carriedSecurityStarted < 400, "Native security station did not activate");
        var permissions = fixture.protectDisk();
        if (permissions == null) return;
        var secondId = UUID.fromString(
            carriedReceipt.getAsJsonObject("sharedLastController")
                .get("second")
                .getAsString());
        var second = net.minecraftforge.common.util.FakePlayerFactory
            .get(world, new com.mojang.authlib.GameProfile(secondId, "GTMBSecond"));
        var originalTerminal = second.inventory.getStackInSlot(34);
        try {
            second.inventory.setInventorySlotContents(
                34,
                actor.inventory.getStackInSlot(34)
                    .copy());
            second.setPosition(actor.posX, actor.posY, actor.posZ);
            var revoked = new HologramMaterials.Context(second, settings(4), -1);
            var extract = appeng.api.config.SecurityPermissions.EXTRACT;
            require(
                permissions.hasPermission(actor, extract) && !permissions.hasPermission(second, extract)
                    && context(4).availableControllers(controller) == 1
                    && revoked.availableControllers(controller) == 0
                    && !revoked.takeOne(controller, false)
                    && context(4).availableControllers(controller) == 1,
                "Linked wireless terminal did not respect the changed native disk extraction permission");
            carriedReceipt.addProperty("linkedSecondAfterExtractRevoked", 0);
            carriedReceipt.addProperty("ownerDiskAfterDeniedDebit", 1);
        } finally {
            second.inventory.setInventorySlotContents(34, originalTerminal);
        }
        checkControllerRefund(1, controller);
        if (repeatPositions != null) {
            // Give the player one more exact bill only after measuring the first complete transaction.
            List<ItemStack> charged = stock;
            if (quick) {
                charged = new ArrayList<>();
                for (var item : stock) if (!quickVoucher.covered(item)) charged.add(item);
                fixture.supply(java.util.Collections.singletonList(HologramDecorationVoucher.stack()), false);
                long vouchers = HologramDecorationVoucher.available(actor);
                require(vouchers == 1, "Second molecular assembler needs exactly one registered voucher");
                carriedReceipt.addProperty("secondVouchersBefore", vouchers);
                carriedReceipt.add("secondControllersBefore", new Gson().toJsonTree(carriedCounts(controller)));
            }
            fixture.supply(charged, true);
            if (quick) carriedReceipt.add("secondStockBefore", carriedStock());
            fixture.watch(repeatPositions.toArray(new int[0][]), "second-carried-machine");
            var cameraSide = quickPlacement() ? net.minecraftforge.common.util.ForgeDirection.EAST
                : net.minecraftforge.common.util.ForgeDirection.NORTH;
            fixture.standAtController(new int[] { a[0] + 5, a[1], a[2] }, cameraSide);
            actor.playerNetServerHandler
                .setPlayerLocation(actor.posX, actor.posY, actor.posZ, quickPlacement() ? 90 : 0, -5);
            var ready = new JsonObject();
            ready.addProperty("runId", run);
            ready.add("stock", carriedStock());
            write(output.resolve("server-3.json"), ready);
            return;
        }
        finishCarried();
    }

    private boolean observeRepeatedEbf(ItemStack controller, int[] first) throws Exception {
        int x = first[0] + 5;
        var tile = world.getTileEntity(x, first[1], first[2]);
        if (!(tile instanceof BaseMetaTileEntity base) || base.getMetaTileID() != controller.getItemDamage()
            || !(base.getMetaTileEntity() instanceof MTEMultiBlockBase machine)
            || !machine.mMachine) return false;
        Path result = output.resolve("server-2.json");
        if (!Files.isRegularFile(result)) {
            for (int[] p : repeatPositions) require(!world.isAirBlock(p[0], p[1], p[2]), "Second EBF cell missing");
            var counts = carriedCounts(controller);
            require(
                Arrays.stream(counts)
                    .sum() == 1,
                "Second construction did not pay exactly one more controller");
            var remaining = context(7);
            for (var item : stock) require(remaining.countLong(item, 64) == 0, "Second EBF body was not paid in full");
            var second = new JsonObject();
            second.addProperty("runId", run);
            second.addProperty("nativeFormed", true);
            second.addProperty("physicalBlocks", repeatPositions.size());
            second.add("controllersAfter", new Gson().toJsonTree(counts));
            second.add("stockAfter", carriedStock());
            if (quickVoucher != null) {
                long vouchers = HologramDecorationVoucher.available(actor);
                require(vouchers == 0, "The second build did not spend its one voucher");
                second.addProperty("vouchersAfter", vouchers);
                second.addProperty("physicalLamps", quickVoucher.verifyWorld(world, x, first[1], first[2]));
            }
            carriedReceipt.add("second", second);
            write(result, second);
        }
        Path client = output.resolve("client-1.json");
        if (!Files.isRegularFile(client)) return false;
        var secondClient = read(client);
        require(
            secondClient.get("visiblePhysicalBlocks")
                .getAsInt() == repeatPositions.size(),
            "Second carried machine was not fully visible");
        carriedReceipt.add("secondClient", secondClient);
        return true;
    }

    private boolean observeShortage(ItemStack controller, int[] first) throws Exception {
        Path ready = output.resolve("server-4.json");
        if (!Files.isRegularFile(ready)) {
            int[] target = { first[0] + 10, first[1], first[2] };
            var scope = new ArrayList<int[]>(125);
            for (int y = 0; y < 5; y++) for (int z = 0; z < 5; z++) for (int x = -2; x <= 2; x++) {
                var p = new int[] { target[0] + x, target[1] + y, target[2] + z };
                require(world.isAirBlock(p[0], p[1], p[2]), "Shortage site was occupied");
                scope.add(p);
            }
            shortageScope = scope;
            fixture.watch(scope.toArray(new int[0][]), "quick-shortage");
            fixture.standAtController(target, net.minecraftforge.common.util.ForgeDirection.NORTH);
            actor.playerNetServerHandler.setPlayerLocation(actor.posX, actor.posY, actor.posZ, 0, -5);
            var shortage = new JsonObject();
            shortage.addProperty("runId", run);
            shortage.add("anchor", new Gson().toJsonTree(target));
            fixture.supply(java.util.Collections.singletonList(HologramDecorationVoucher.stack()), false);
            long vouchers = HologramDecorationVoucher.available(actor);
            require(vouchers == 1, "Shortage must have a valid unused voucher");
            var sentinel = new ItemStack(GregTechAPI.sBlockCasings4, 1, 0);
            require(
                stock.stream()
                    .anyMatch(item -> item.isItemEqual(sentinel) && item.stackSize > 1)
                    && !quickVoucher.covered(sentinel),
                "Missing industrial tungstensteel casing declaration");
            fixture.supply(java.util.Collections.singletonList(sentinel), true);
            require(context(7).countLong(sentinel, 64) == 1, "Third bill needs one real, insufficient casing");
            shortage.addProperty("sentinelItem", HologramQuickVoucherEvidence.key(sentinel));
            shortage.addProperty("watchedCells", scope.size());
            shortage.addProperty("vouchersBefore", vouchers);
            shortage.add("stockBefore", carriedStock());
            shortage.add("controllersBefore", new Gson().toJsonTree(carriedCounts(controller)));
            write(ready, shortage);
            return false;
        }
        var finished = output.resolve("client-2.json");
        if (!Files.isRegularFile(finished)) return false;
        var result = read(finished);
        require(
            run.equals(
                result.get("runId")
                    .getAsString()),
            "Quick shortage receipt belongs to another run");
        var after = new Gson().toJsonTree(carriedCounts(controller));
        var shortage = read(ready);
        require(after.equals(shortage.get("controllersBefore")), "Shortage consumed the final controller");
        var afterStock = carriedStock();
        long afterVouchers = HologramDecorationVoucher.available(actor);
        require(
            shortage.get("stockBefore")
                .equals(afterStock)
                && afterVouchers == shortage.get("vouchersBefore")
                    .getAsLong(),
            "Failed industrial bill changed materials or voucher");
        shortage.addProperty("vouchersAfter", afterVouchers);
        shortage.add("stockAfter", afterStock);
        carriedReceipt.add("shortage", shortage);
        quickVoucher.finish(carriedReceipt);
        var writes = fixture.worldWrites();
        require(
            writes.getBoolean("complete") && writes.getTagList("writes", 10)
                .tagCount() == 0,
            "Shortage changed the world");
        carriedReceipt.add("shortageClient", result);
        carriedReceipt.addProperty("shortageWrites", 0);
        carriedReceipt.add("controllersAfterShortage", after);
        return true;
    }

    private void carriedCenter(int[] anchor) throws Exception {
        if (!staged) {
            var id = HologramDedicatedPreviewSpec.CENTER.controllerId();
            var controller = new ItemStack(GregTechAPI.sBlockMachines, 1, id);
            var held = actor.getHeldItem();
            HologramMaterials.write(held, settings(7));
            HologramService.initializeHeldProjectorIdentity(actor, world, fixture.toolSlot(), held);
            fixture.supply(java.util.Collections.singletonList(controller), false);
            supplyBackpack(java.util.Collections.singletonList(controller));
            fixture.supply(java.util.Collections.singletonList(controller), true);
            require(Arrays.equals(carriedCounts(controller), new long[] { 1, 1, 1 }), "Center sources differ");
            var digits = new JsonArray();
            for (var sample : Arrays.asList(HologramFourMachineSpec.EBF, HologramFourMachineSpec.EXTRUDER)) {
                var item = sample.registeredController();
                int count = sample == HologramFourMachineSpec.EBF ? 1 : 12;
                fixture.supply(java.util.Collections.singletonList(withAmount(item, count)), true);
                var digit = new JsonObject();
                digit.addProperty("damage", item.getItemDamage());
                digit.addProperty("count", count);
                digits.add(digit);
            }
            positions = java.util.Collections.singletonList(anchor);
            fixture.watch(new int[][] { anchor }, CARRIED_CENTER);
            var ready = new JsonObject();
            ready.addProperty("runId", run);
            ready.addProperty("actor", actorId.toString());
            ready.addProperty("machine", "center");
            ready.addProperty("controllerDamage", id);
            ready.addProperty("expectedCells", 46_947);
            ready.add("counterSamples", digits);
            ready.add("anchor", new Gson().toJsonTree(anchor));
            carriedReceipt.add("fixture", ready);
            write(output.resolve("server-0.json"), ready);
            staged = true;
            return;
        }
        Path client = output.resolve("client-0.json");
        if (!Files.isRegularFile(client)) return;
        var report = read(client);
        require(
            run.equals(
                report.get("runId")
                    .getAsString()),
            "Center timing belongs to a different run");
        var fixtureInfo = carriedReceipt.getAsJsonObject("fixture");
        var controller = new ItemStack(
            GregTechAPI.sBlockMachines,
            1,
            fixtureInfo.get("controllerDamage")
                .getAsInt());
        require(Arrays.equals(carriedCounts(controller), new long[] { 1, 1, 1 }), "Preview consumed a controller");
        var writes = fixture.worldWrites();
        require(
            writes.getBoolean("complete") && writes.getTagList("writes", 10)
                .tagCount() == 0 && world.isAirBlock(anchor[0], anchor[1], anchor[2]),
            "Preview wrote the center controller");
        carriedReceipt.addProperty("scenario", CARRIED_CENTER);
        carriedReceipt.addProperty("anchorWrites", 0);
        carriedReceipt.add("controllersAfter", new Gson().toJsonTree(carriedCounts(controller)));
        carriedReceipt.add("client", report);
        finishCarried();
    }

    private void finishCarried() throws Exception {
        require(
            !fixture.restore()
                .getBoolean("cleanupPending"),
            "Carried actor recovery remained pending");
        clearCarriedCells(positions);
        clearCarriedCells(repeatPositions);
        clearCarriedCells(shortageScope);
        clearQuickSupport();
        carriedReceipt.addProperty("restored", true);
        samples.add(carriedReceipt);
        finishReport();
    }

    private void clearQuickSupport() {
        if (quickSupport == null) return;
        int x = quickSupport[0], y = quickSupport[1], z = quickSupport[2];
        require(
            world.getBlock(x, y, z) == net.minecraft.init.Blocks.stone && world.setBlockToAir(x, y, z),
            "Owned quick aim support changed before cleanup");
        quickSupport = null;
    }

    private void clearCarriedCells(List<int[]> cells) {
        if (cells == null) return;
        for (int[] p : cells) {
            if (!world.isAirBlock(p[0], p[1], p[2]))
                require(world.setBlockToAir(p[0], p[1], p[2]), "Failed to clear owned construction cell");
        }
    }

    private long[] carriedCounts(ItemStack controller) {
        return new long[] { context(1).countLong(controller, 64), context(2).countLong(controller, 64),
            context(4).countLong(controller, 64) };
    }

    /** Measure the actual rollback destination; generic container extractors may deliver the refund to the player. */
    private void checkControllerRefund(int lane, ItemStack controller) {
        long[] before = carriedCounts(controller);
        long[] debited = before.clone();
        debited[lane]--;
        var payment = context(1 << lane).begin()
            .trackLocalInventory();
        try {
            require(
                payment.takeOne(controller, false) && Arrays.equals(debited, carriedCounts(controller)),
                "Controller did not leave the selected native source " + lane);
        } finally {
            payment.rollbackAction();
        }
        long[] restored = carriedCounts(controller);
        require(
            Arrays.stream(restored)
                .sum()
                == Arrays.stream(before)
                    .sum(),
            "Native action refund lost or duplicated stock");
        var result = new JsonObject();
        result.addProperty("source", lane == 0 ? "inventory" : "backpack");
        result.add("before", new Gson().toJsonTree(before));
        result.add("debited", new Gson().toJsonTree(debited));
        result.add("restored", new Gson().toJsonTree(restored));
        carriedReceipt.getAsJsonArray("controllerRefunds")
            .add(result);
    }

    private JsonArray carriedStock() {
        var rows = new JsonArray();
        var inventory = context(1);
        var backpack = context(2);
        var network = context(4);
        for (var item : stock) {
            var row = new JsonObject();
            row.addProperty(
                "material",
                item.writeToNBT(new net.minecraft.nbt.NBTTagCompound())
                    .toString());
            row.addProperty(
                "item",
                GameRegistry.findUniqueIdentifierFor(item.getItem())
                    .toString());
            row.addProperty("damage", item.getItemDamage());
            if (quickVoucher != null) {
                row.addProperty("demand", item.stackSize);
                row.addProperty("covered", quickVoucher.covered(item));
                row.addProperty("hatch", HologramCellPolicy.hatchTier(item) != Integer.MAX_VALUE);
            }
            row.addProperty("name", item.getDisplayName());
            row.addProperty("inventory", inventory.countLong(item, 64));
            row.addProperty("backpack", backpack.countLong(item, 64));
            row.addProperty("ae", network.countLong(item, 64));
            rows.add(row);
        }
        return rows;
    }

    /** Two independent authorized players quote the last controller in the same physical AE drive. */
    private JsonObject sharedLastController(ItemStack controller) {
        var secondId = UUID.nameUUIDFromBytes((run + ":second").getBytes(StandardCharsets.UTF_8));
        var second = net.minecraftforge.common.util.FakePlayerFactory
            .get(world, new com.mojang.authlib.GameProfile(secondId, "GTMBSecond"));
        var saved = second.inventory.writeToNBT(new net.minecraft.nbt.NBTTagList());
        var result = new JsonObject();
        result.addProperty("second", secondId.toString());
        var debit = context(4).begin();
        try {
            second.setPosition(actor.posX, actor.posY, actor.posZ);
            var withoutTerminal = new HologramMaterials.Context(second, settings(4), -1);
            require(
                withoutTerminal.availableControllers(controller) == 0,
                "Unlinked second player quoted the test grid");
            second.inventory.setInventorySlotContents(
                34,
                actor.inventory.getStackInSlot(34)
                    .copy());
            var competing = new HologramMaterials.Context(second, settings(4), -1);
            require(
                competing.availableControllers(controller) == 1 && debit.takeOne(controller, true),
                "Both authorized actors must see the original single controller");
            require(debit.takeOne(controller, false), "First actor could not debit the real disk");
            require(!competing.takeOne(controller, false), "Second actor debited the already-paid controller");
            result.addProperty("withoutTerminal", 0);
            result.addProperty("firstDebit", 1);
            result.addProperty("competingDebit", 0);
        } finally {
            try {
                debit.rollbackExternal();
            } finally {
                second.inventory.readFromNBT(saved);
            }
        }
        require(context(4).availableControllers(controller) == 1, "Refund did not return the sole controller to AE");
        result.addProperty("restoredToDisk", 1);
        return result;
    }

    private boolean stagePaid() throws Exception {
        if (fixture == null) {
            require(
                actor.playerNetServerHandler.netManager.isLocalChannel() == integrated,
                "Paid fixture actor does not use its declared connection topology");
            fixture = new HologramFourMachineWorldFixture(world, actor, actorId, output.resolve("actor-0.snbt"));
            fixture.preparePaidConstruction();
            paidTarget = new HologramDedicatedPaidTarget(world, paid, fixture.anchor());
            paidTarget.stageController(fixture);
        }
        if (!fixture.bankReady()) return false;
        stock = paidTarget.stageBody();
        int slot = fixture.toolSlot();
        actor.inventory.currentItem = slot;
        actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(slot));
        ItemStack tool = actor.inventory.getStackInSlot(slot);
        HologramMaterials.write(tool, settings(AE_SOURCE));
        HologramService.initializeHeldProjectorIdentity(actor, world, slot, tool);
        require(
            tool.getTagCompound()
                .hasKey(HologramSessionKeys.TOOL_ID, 8),
            "Paid fixture held tool has no identity");
        fixture.supply(stock, true);
        var nativeStock = context(AE_SOURCE);
        for (var item : stock)
            require(nativeStock.countLong(item, Long.MAX_VALUE) == item.stackSize, "Exact finite AE supply differs");
        publications = HologramConstructionJournal.publications;
        publishNanos = HologramConstructionJournal.publishNanos;
        var ready = new JsonObject();
        ready.addProperty("runId", run);
        ready.addProperty("actor", actorId.toString());
        ready.add("anchor", new Gson().toJsonTree(fixture.anchor()));
        ready.addProperty("slot", slot);
        ready.addProperty("sources", AE_SOURCE);
        ready.addProperty("cancelAfterOne", false);
        ready.addProperty("paidConstruction", true);
        ready.add("visibleSections", new Gson().toJsonTree(paidTarget.visibleSections()));
        ready.addProperty("scenario", paid.scenario);
        ready.addProperty("metaId", paidTarget.metaId());
        ready.addProperty("expectedPlaced", paid.expectedCells - 1);
        ready.addProperty(
            "main",
            paid == HologramDedicatedPreviewSpec.CENTER ? HologramDedicatedPreviewSpec.CENTER_MAIN : 1);
        ready.addProperty(
            "sectorCount",
            paid == HologramDedicatedPreviewSpec.CENTER ? HologramDedicatedPreviewSpec.CENTER_SECTORS : 0);
        write(output.resolve("server-0.json"), ready);
        staged = true;
        return true;
    }

    private void collectServerTick() {
        long start = serverTickStart;
        serverTickStart = 0;
        if (start == 0) return;
        long end = System.nanoTime();
        if (assembly != null && HologramDedicatedAssemblyProbe.dev10()) assembly.serverTick(end - start);
        if (topology != null) topology.serverTick(start, end);
        else if (paidAccepted != 0 && (paidComplete == 0 || start < paidComplete)) {
            require(paidTickSamples < paidTickSpans.length, "Paid server tick sample bound exceeded");
            paidTickSpans[paidTickSamples++] = end - start;
            if (paidHeap != null && paidComplete == 0) paidHeap.sample();
        } else if (postCompleteHeap != null && paidComplete != 0 && postCompleteClosedAt == 0) {
            if (end - paidComplete >= HologramDedicatedPerformance.WORLD_WINDOW_NANOS) {
                postCompleteHeap.finish();
                postCompleteClosedAt = end;
            } else {
                require(
                    postCompleteTickSamples < postCompleteTickSpans.length,
                    "Post-complete tick sample bound exceeded");
                postCompleteTickSpans[postCompleteTickSamples++] = end - start;
                postCompleteHeap.sample();
            }
        }
    }

    static JsonObject serverMspt(long[] sorted, String scope) {
        require(sorted.length > 0, "Native server tick span has no samples");
        Arrays.sort(sorted);
        int slow = 0;
        for (long span : sorted) if (span > 50_000_000L) slow++;
        var metrics = new JsonObject();
        metrics.addProperty("scope", scope);
        metrics.addProperty("samples", sorted.length);
        metrics.addProperty("p50Nanos", sorted[(sorted.length - 1) / 2]);
        metrics.addProperty("p95Nanos", sorted[(sorted.length * 95 + 99) / 100 - 1]);
        metrics.addProperty("maxNanos", sorted[sorted.length - 1]);
        metrics.addProperty("over50ms", slow);
        return metrics;
    }

    private void observePaid(JsonObject client) throws Exception {
        int expected = paid.expectedCells - 1;
        require(
            run.equals(
                client.get("runId")
                    .getAsString())
                && paidRequest != null
                && paidRequest.toString()
                    .equals(
                        client.get("request")
                            .getAsString())
                && client.get("begins")
                    .getAsInt() == 1
                && client.get("sources")
                    .getAsInt() == AE_SOURCE
                && client.get("placed")
                    .getAsInt() == expected
                && "material-control".equals(
                    client.get("entry")
                        .getAsString()),
            "Native paid material confirmation differs");
        require(paidEventFailure == null, paidEventFailure);
        require(
            paidJob != null && paidJob.end == HologramConstructionJobs.End.COMPLETE
                && paidJob.completed == expected
                && paidJob.blocked == 0
                && paidJob.satisfied == 0
                && placementEvents == expected
                && paidJob.startedAt <= paidAccepted
                && paidAccepted <= paidFirstPlace
                && paidFirstPlace <= paidLastPlace
                && paidLastPlace < paidComplete,
            "Native paid job, placement events or server reply interval differs");
        int writes = paidTarget.verifyWrites();
        long deducted = 0;
        var nativeStock = context(AE_SOURCE);
        var paidBill = new JsonArray();
        for (var item : stock) {
            require(nativeStock.countLong(item, Long.MAX_VALUE) == 0, "Exact finite AE material was not debited");
            deducted += item.stackSize;
            if (paidHeap != null) {
                var entry = new JsonObject();
                entry.addProperty(
                    "item",
                    GameRegistry.findUniqueIdentifierFor(item.getItem())
                        .toString());
                entry.addProperty("damage", item.getItemDamage());
                entry.addProperty("count", item.stackSize);
                if (item.hasTagCompound()) entry.addProperty(
                    "nbt",
                    item.getTagCompound()
                        .toString());
                paidBill.add(entry);
            }
        }
        require(writes == expected && deducted == expected, "Paid world writes and finite AE debit differ");
        require(
            HologramFourMachineWorldFixture.recoveryState(world, actor)
                .getBoolean("clear"),
            "Paid construction left an active job or recovery obligation");
        var measured = new JsonObject();
        measured.addProperty("request", paidRequest.toString());
        if (paidJob.animation != null) {
            measured.addProperty("actor", actorId.toString());
            measured.addProperty("assemblyJob", paidJob.animation.id.toString());
            measured.addProperty("assemblyGeneration", paidGeneration);
            measured.addProperty("assemblyDimension", paidJob.animation.dimension);
        }
        if (paidLight != null) measured.add("lighting", paidLight);
        measured.addProperty("scenario", paid.scenario);
        measured.addProperty("sources", "ae-only");
        measured.addProperty("targetCells", expected);
        measured.addProperty("writes", writes);
        measured.addProperty("deducted", deducted);
        measured.addProperty("forgePlaceEvents", placementEvents);
        measured.addProperty("serverBeginToAcceptedNanos", paidAccepted - paidJob.startedAt);
        measured.addProperty("serverBeginToFirstPlaceNanos", paidFirstPlace - paidJob.startedAt);
        measured.addProperty("firstToLastNanos", paidLastPlace - paidFirstPlace);
        measured.addProperty("firstToLastTicks", paidLastPlaceTick - paidFirstPlaceTick);
        measured.addProperty("serverLastPlaceToCompleteSubmitNanos", paidComplete - paidLastPlace);
        measured.addProperty("serverBeginToCompleteSubmitNanos", paidComplete - paidJob.startedAt);
        if (paidJob.firstWriteNanos > 0) {
            measured.addProperty("serverBeginToFirstCommitNanos", paidJob.firstWriteNanos - paidJob.startedAt);
            measured.addProperty("firstToLastCommitNanos", paidJob.lastWriteNanos - paidJob.firstWriteNanos);
            measured.addProperty("serverLastCommitToCompleteSubmitNanos", paidComplete - paidJob.lastWriteNanos);
        }
        measured.add(
            "mspt",
            serverMspt(
                Arrays.copyOf(paidTickSpans, paidTickSamples),
                "FML ServerTick HIGHEST START to LOWEST END, paid ACCEPTED through COMPLETE submitted"));
        if (paidHeap != null) {
            require(postCompleteClosedAt != 0, "Client finished before the native server observation window");
            var performance = new JsonObject();
            performance.addProperty("seed", world.getSeed());
            performance.add("anchor", new Gson().toJsonTree(fixture.anchor()));
            performance.addProperty("controller", paidTarget.metaId());
            performance.add("finiteAeDebits", paidBill);
            performance.add("acceptedToCompleteHeap", paidHeap.receipt());
            performance.add("postCompleteHeap", postCompleteHeap.receipt());
            performance.addProperty("postCompleteDurationNanos", postCompleteClosedAt - paidComplete);
            performance.add(
                "postCompleteMspt",
                serverMspt(
                    Arrays.copyOf(postCompleteTickSpans, postCompleteTickSamples),
                    "Full FML server ticks inside the fixed post-COMPLETE window"));
            measured.add("performance", performance);
        }
        measured.addProperty("publications", HologramConstructionJournal.publications - publications);
        measured.addProperty("publishNanos", HologramConstructionJournal.publishNanos - publishNanos);
        measured.add("client", client);
        require(!paidTarget.machine().mMachine, "Unfitted paid body unexpectedly formed before native ports");
        paidTarget.installFormationPorts(actor);
        measured.addProperty("formationPorts", paidTarget.formationPorts());
        paidFormationStart = System.nanoTime();
        paidSample = measured;
    }

    private void confirmPaidFormation() throws Exception {
        if (paidCompletionPending) {
            completePaidFixture();
            return;
        }
        if (topology != null) {
            if (topology.advance(assembly)) {
                paidSample.add("formedTopologyEdits", topology.evidence());
                if (topology.earlyTowerCap() != null) paidSample.add("earlyTowerCap", topology.earlyTowerCap());
                if (assembly != null && "shape-tower".equals(topologyAction)) assembly.rememberTower(
                    fixture,
                    topology.evidence()
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonObject("execution"));
                topology.close();
                topology = null;
                paidSample.addProperty("topologyFootprintRestored", true);
                completePaidFixture();
            }
            return;
        }
        if (demolitionAudit != null) {
            demolitionAudit.requirePendingHealthy();
            var client = output.resolve("client-1.json");
            if (Files.isRegularFile(client)) {
                if (!paidSample.has("formedCenterDemolition"))
                    paidSample.add("formedCenterDemolition", demolitionAudit.verify(read(client)));
                if (assembly != null && (!assembly.settledPaid(paidRequest) || !assembly.replayFormed())) return;
                demolitionAudit.close();
                demolitionAudit = null;
                completePaidFixture();
            }
            return;
        }
        if (coldAudit != null) {
            coldAudit.requirePendingHealthy();
            var receipt = output.resolve("client-1.json");
            if (Files.isRegularFile(receipt)) {
                paidSample.add("coldOpen", coldAudit.verify(read(receipt)));
                coldAudit = null;
                completePaidFixture();
            }
            return;
        }
        long elapsed = System.nanoTime() - paidFormationStart;
        require(elapsed < 240_000_000_000L, "Paid body did not naturally form with the native ports");
        var machine = paidTarget.machine();
        if (!machine.mMachine) return;
        if (assembly != null && !assembly.settledPaid(paidRequest)) return;
        int sectors = 0;
        HologramFormedStructure.Proof proof = null;
        if (paid == HologramDedicatedPreviewSpec.CENTER) {
            try {
                proof = HologramFormedStructure.current(machine);
            } catch (IOException unavailable) {
                if ("NATIVE_SITE_FORMATION_UNAVAILABLE".equals(unavailable.getMessage())) return;
                throw unavailable;
            }
            if (!proof.configurationExact()) return;
            sectors = proof.channels()
                .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL);
            require(
                proof.main() == HologramDedicatedPreviewSpec.CENTER_MAIN
                    && sectors == HologramDedicatedPreviewSpec.CENTER_SECTORS,
                "Native formed center is not 6/6");
            paidSample.addProperty("nativeCachedMain", proof.main());
            paidSample.addProperty("nativeCacheRevision", proof.revision());
        }
        paidSample.addProperty("nativeFormed", true);
        paidSample.addProperty("nativeSectors", sectors);
        paidSample.addProperty("formationAfterPortsNanos", elapsed);
        if ((formedDemolition() || !topologyAction.isEmpty()) && assembly != null) {
            var anchor = fixture.anchor();
            if (!assembly.watchNativeAt(anchor[0], anchor[2])) return;
        }
        if (!topologyAction.isEmpty()) {
            require(!integrated && paidWriteHookCalls > 0, "The dedicated topology witness did not see the paid body");
            topology = new HologramDedicatedTopologyScenario(
                world,
                actor,
                fixture,
                paidTarget,
                output,
                run,
                topologyAction);
            return;
        }
        if (formedDemolition()) {
            require(paidWriteHookCalls > 0, "The server World hook did not witness the prior paid body");
            paidSample.addProperty("paidWriteHookCalls", paidWriteHookCalls);
            demolitionAudit = new HologramDedicatedCenterDemolitionAudit(
                world,
                actor,
                fixture,
                paidTarget,
                proof,
                run,
                formedAction());
            write(output.resolve("server-1.json"), demolitionAudit.ready());
        } else if (formedAction().startsWith("cold")) {
            coldAudit = new HologramDedicatedColdCenterAudit(
                world,
                actor,
                fixture,
                paidTarget,
                proof,
                run,
                formedAction());
            write(output.resolve("server-1.json"), coldAudit.ready());
        } else completePaidFixture();
    }

    /** Never restore the paid body underneath the opt-in final camera. No change to formal runs or deadlines. */
    private boolean landingDrained() throws Exception {
        if (!HologramDedicatedAssemblyProbe.expected() || System.getProperty("gtmb.testlab.motionTrace") == null)
            return true;
        Path path = output.resolve("client-88.json");
        if (!Files.isRegularFile(path)) return false;
        var witness = read(path);
        var frame = witness.getAsJsonObject("frame");
        require(
            run.equals(
                witness.get("runId")
                    .getAsString())
                && paidRequest.toString()
                    .equals(
                        witness.get("request")
                            .getAsString())
                && paidSample.get("assemblyJob")
                    .equals(witness.get("job"))
                && frame.get("nativeQuiet")
                    .getAsInt() == 3
                && frame.get("fallbacks")
                    .getAsInt() == 0
                && frame.get("waiting")
                    .getAsInt() == 0,
            "No exact paid native drain witness");
        paidSample.add("nativeDrain", witness);
        return true;
    }

    private void completePaidFixture() throws Exception {
        if (assembly != null && (!assembly.settledPaid(paidRequest) || !assembly.replayFormed() || !landingDrained())) {
            paidCompletionPending = true;
            return;
        }
        var restored = fixture.restore();
        require(
            !restored.getBoolean("cleanupPending") && restored.getBoolean("inventoryAndSlotRestored")
                && restored.getBoolean("positionAndRotationRestored")
                && restored.getBoolean("temporaryAeNetworkRemoved"),
            "Paid fixture did not restore actor and AE bank");
        paidTarget.clear();
        if (integrated || !topologyAction.isEmpty()) {
            paidSample.addProperty(
                "recoveryClear",
                restored.getCompoundTag("recoveryGuard")
                    .getBoolean("clear"));
            paidSample.addProperty("inventoryAndSlotRestored", restored.getBoolean("inventoryAndSlotRestored"));
            paidSample.addProperty("positionAndRotationRestored", restored.getBoolean("positionAndRotationRestored"));
            paidSample.addProperty("temporaryAeNetworkRemoved", restored.getBoolean("temporaryAeNetworkRemoved"));
        }
        if (paidSample.has("formedCenterDemolition")) paidSample.getAsJsonObject("formedCenterDemolition")
            .addProperty("restored", true);
        paidSample.addProperty("restored", true);
        samples.add(paidSample);
        finishReport();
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
        if (assembly != null && !assembly.receiptReady()) {
            finishPending = true;
            return;
        }
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("actor", actorId.toString());
        result.addProperty("passed", true);
        result.addProperty("restored", true);
        result.addProperty("transport", integrated ? "integrated" : "dedicated-tcp");
        result.add("samples", samples);
        if (assembly != null) {
            assembly.close();
            result.add("assembly", assembly.diagnostics());
        }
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
