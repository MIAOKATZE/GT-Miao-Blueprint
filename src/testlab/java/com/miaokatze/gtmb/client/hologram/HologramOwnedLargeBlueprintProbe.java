// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import javax.imageio.ImageIO;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.world.BlockEvent;

import com.github.bsideup.jabel.Desugar;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalAction;
import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramNativeBlueprintStorage;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Attempt;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintCli;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintMigration;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintSpatialView;
import com.miaokatze.gtmb.hologram.TestLabCommonOps.BorrowedSlots;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/** Uses the real saved-native catalog, normal lock/material confirmation and real integrated server. */
final class HologramOwnedLargeBlueprintProbe {

    static final String FLAG = "gtmb.testlab.ownedLargeBlueprint";
    static final boolean ENABLED = Boolean.getBoolean(FLAG);
    private static final String TOOL_KEY = "gtitHologramToolId";
    private static final int SYNTHETIC_MAX = 2_823_168, SAMPLE_LIMIT = 64;
    private final Path save;
    private final UUID actorId, toolId = UUID.randomUUID();
    private final String id = "local_" + UUID.randomUUID();
    private final int prefix;
    private final boolean finite, retainedNbt;
    private final HologramFourMachinePerformanceProbe performance;
    private final long started = System.nanoTime();
    private final Map<String, Object> evidence = new LinkedHashMap<>();

    private WorldServer owned;
    private EntityPlayerMP actor;
    private ItemStack projector;
    private NBTTagList startingInventory;
    private BorrowedSlots borrowedSlots;
    private int startingSlot, toolSlot;
    private double startingX, startingY, startingZ;
    private float startingYaw, startingPitch;
    private int ax, ay, az;
    private volatile Catalog catalog;
    private volatile int worldStage;
    private volatile boolean ready, cleared, witnessedFirst, witnessedTerminal, restored;
    private volatile HologramNativeLocalConstruction.Result terminal;
    private volatile int worldMatches;
    private volatile long firstWorldNanos;
    private CompletableFuture<Catalog> file;
    private Object originalStore, temporaryStore;
    private volatile Attempt attempt;
    private int clientStage;
    private boolean cancellationSent;
    private volatile boolean postObserved;
    private long confirming;
    private volatile boolean vetoEnabled, vetoVerified;
    private volatile boolean cleanupRequested;
    private volatile boolean preparingFile;
    private volatile boolean clientOwnerRetired;
    private volatile Throwable observationFailure;
    private volatile int vetoHits;
    private int stoneEvents, chestEvents;
    private Object retainedSession;
    private boolean observerRegistered;
    private boolean retrying, actorBorrowed, targetAirProven;
    private final List<int[]> temporaryBlocks = new ArrayList<>();
    private int standZ;
    private static final String CHEST_NAME = "GTMB retained private blueprint fixture";
    private static final String TREASURE_NAME = "GTMB retained blueprint payment receipt";

    @Desugar
    private record Witness(int x, int y, int z, String block, int metadata) {}

    @Desugar
    private record Catalog(NativeBlueprintPairStore.Receipt receipt, int elements, int expected,
        NativeBlueprintDefinition.Frame frame, List<Witness> witnesses, String inputSha, String inputKind) {}

    HologramOwnedLargeBlueprintProbe(Path save, UUID actorId) {
        this(save, actorId, false);
    }

    /** Selected by the owned modern profile, independently of preserved legacy launch properties. */
    static HologramOwnedLargeBlueprintProbe retainedNbt(Path save, UUID actorId) {
        return new HologramOwnedLargeBlueprintProbe(save, actorId, true);
    }

    private HologramOwnedLargeBlueprintProbe(Path save, UUID actorId, boolean retainedNbt) {
        this.save = save;
        this.actorId = actorId;
        this.retainedNbt = retainedNbt;
        prefix = retainedNbt ? 0 : Integer.getInteger(FLAG + "Prefix", 0);
        finite = retainedNbt || Boolean.getBoolean(FLAG + "Finite");
        require(prefix >= 0 && prefix <= SYNTHETIC_MAX, "Invalid prefix");
        require(
            retainedNbt || !finite
                || System.getProperty(FLAG + "File", "")
                    .isEmpty(),
            "Finite fixture uses generated exact inputs only");
        require(!finite || prefix == 0 || prefix == 128, "Finite cancellation uses the explicit 128-cell threshold");
        performance = !retainedNbt && (finite || Boolean.getBoolean(FLAG + "Performance"))
            ? new HologramFourMachinePerformanceProbe(evidence, true)
            : null;
    }

    void server(WorldServer world) throws Exception {
        require(
            world.getSaveHandler()
                .getWorldDirectory()
                .toPath()
                .toRealPath()
                .equals(save.toRealPath()),
            "Native blueprint probe escaped exact isolated save");
        if (owned == null) {
            if (world.playerEntities.isEmpty()) return;
            require(
                world.playerEntities.size() == 1 && world.playerEntities.get(0) instanceof EntityPlayerMP real
                    && !(real instanceof FakePlayer)
                    && actorId.equals(real.getUniqueID()),
                "Probe has no owned actor");
            if (((EntityPlayerMP) world.playerEntities.get(0)).ticksExisted < 60) return;
            actor = (EntityPlayerMP) world.playerEntities.get(0);
            require(
                actor.worldObj == world && actor.dimension == 0
                    && actor.theItemInWorldManager.getGameType() == GameType.SURVIVAL,
                "Expected fresh survival actor");
            owned = world;
        }
        require(
            owned == world && actor.worldObj == world
                && world.playerEntities.size() == 1
                && world.playerEntities.get(0) == actor,
            "Owned actor changed");
        if (retainedNbt && cleanupRequested) {
            cleanupRetainedServer();
            return;
        }
        if (catalog == null) return;
        if (!ready) {
            stageWorld(catalog);
            ready = true;
            return;
        }
        if (worldStage == 1 && !cleared) {
            require(
                world.getBlock(ax, ay - 1, az) == Blocks.glass && world.setBlockToAir(ax, ay - 1, az),
                "Owned temporary lock support did not clear");
            for (var w : catalog.witnesses) require(
                air(w) || retainedNbt && vetoVerified && w.block.equals("minecraft:stone") && matches(w),
                "Pre-confirmation sample already occupied " + w);
            if (retainedNbt && !vetoVerified) {
                evidence.put("stoneChecks", checks(Blocks.stone, ax, ay, az));
                evidence.put("chestChecks", checks(Blocks.chest, chestX(), chestY(), chestZ()));
            }
            cleared = true;
        } else if (worldStage >= 2 && !witnessedTerminal) {
            if (retainedNbt && !vetoVerified) observeActiveSession();
            int matches = 0;
            for (var w : catalog.witnesses) if (matches(w)) matches++;
            if (matches > 0 && !witnessedFirst) {
                firstWorldNanos = System.nanoTime();
                witnessedFirst = true;
            }
            if (terminal == null) return;
            if (performance != null && !postObserved) return;
            if (retainedNbt && !retainedRecoveryClear()) return;
            worldMatches = matches;
            if (retainedNbt && !vetoVerified) {
                verifyVetoRefund();
                vetoEnabled = false;
                require(
                    owned.isAirBlock(ax, ay - 1, az) && owned.setBlock(ax, ay - 1, az, Blocks.glass),
                    "Retained retry support is not empty owned space");
                temporaryBlocks.add(new int[] { ax, ay - 1, az });
                witnessedTerminal = true;
                vetoVerified = true;
                return;
            }
            witnessedTerminal = true;
            restoreFixtureActor();
            if (retainedNbt) restoreSmallWorld();
            restored = true;
        }
    }

    boolean client(Minecraft mc, Map<String, Object> out) throws Exception {
        if (observationFailure != null)
            throw new IllegalStateException("Retained attempt observation failed", observationFailure);
        require(System.nanoTime() - started < 435_000_000_000L, "Large native timeout at stage " + clientStage);
        require(
            mc.thePlayer.getUniqueID()
                .equals(actorId) && mc.isIntegratedServerRunning(),
            "Not the owned client");
        if (file == null) {
            Path isolated = save.resolve("gtmb-owned-blueprint-catalog");
            Files.createDirectory(isolated);
            temporaryStore = new HologramClientLibrary(isolated);
            var actorName = mc.thePlayer.getCommandSenderName();
            preparingFile = true;
            file = CompletableFuture.supplyAsync(() -> {
                try {
                    return prepare(((HologramClientLibrary) temporaryStore).directory(), actorName);
                } catch (Exception failure) {
                    throw new java.util.concurrent.CompletionException(failure);
                } finally {
                    preparingFile = false;
                }
            });
            return false;
        }
        if (catalog == null) {
            if (!file.isDone()) return false;
            try {
                catalog = file.get();
            } catch (ExecutionException failure) {
                Throwable cause = failure.getCause();
                var stages = new ArrayList<String>();
                for (int i = 0; i < 4 && cause != null; i++) {
                    var stack = cause.getStackTrace();
                    stages.add(
                        cause.getClass()
                            .getName() + (stack.length == 0 ? "" : " at " + stack[0]));
                    if (cause.getCause() == cause) break;
                    cause = cause.getCause();
                }
                evidence.put("stagingFailure", stages);
                out.put(retainedNbt ? "retainedBlueprint" : "largeBlueprint", evidence);
                throw new IllegalStateException(
                    "Native test file could not be staged: " + String.join(" <- ", stages),
                    failure.getCause());
            }
            evidence.put("input", catalog.inputKind);
            evidence.put("sourceSha256", catalog.inputSha);
            evidence.put("publishedNativeSha256", catalog.receipt.physicalHash);
            evidence.put("nativeFileElements", catalog.elements);
            evidence.put("expectedConstructionTargets", catalog.expected);
            out.put(retainedNbt ? "retainedBlueprint" : "largeBlueprint", evidence);
        }
        if (!ready) return false;
        var placement = HologramLocalPlacement.INSTANCE;
        switch (clientStage) {
            case 0 -> {
                ItemStack held = mc.thePlayer.getHeldItem();
                if (!ours(held)) return false;
                var library = HologramLibraryClient.INSTANCE;
                if (originalStore == null) originalStore = library.privateStore();
                field(HologramLibraryClient.class, "store").set(library, temporaryStore);
                require(
                    library.previewLocal(id, true, catalog.receipt),
                    "Saved native catalog placement click refused");
                clientStage++;
            }
            case 1 -> {
                if (!placement.active() || mc.theWorld.getBlock(ax, ay - 1, az) != Blocks.glass) return false;
                require(placement.display().nativeViewport != null, "Saved source degraded to legacy display");
                var hit = mc.objectMouseOver;
                try {
                    mc.objectMouseOver = new MovingObjectPosition(
                        ax,
                        ay - 1,
                        az,
                        1,
                        Vec3.createVectorHelper(ax + .5, ay, az + .5));
                    placement.use(false);
                } finally {
                    mc.objectMouseOver = hit;
                }
                require(
                    placement.locked() && Arrays.equals(placement.anchor(), new int[] { ax, ay, az }),
                    "Normal ghost lock failed or used a different anchor");
                placement.use(false);
                require(mc.currentScreen instanceof HologramLibraryMaterialReviewScreen, "No normal material review");
                worldStage = 1;
                clientStage++;
            }
            case 2 -> {
                require(mc.currentScreen instanceof HologramLibraryMaterialReviewScreen, "Normal review retired early");
                var review = (HologramLibraryMaterialReviewScreen) mc.currentScreen;
                if (!cleared || !review.localSubmitAvailable()) return false;
                if (retainedNbt && (review.localFrame() == null || !review.localFrame()
                    .ready())) return false;
                confirming = System.nanoTime();
                worldStage = 2;
                if (performance != null) performance.submitted(
                    finite ? "finite-native-blueprint" : "large-native-blueprint",
                    "fixed",
                    2,
                    "BLUEPRINT_BUILD",
                    false);
                review.localAction(LocalAction.SUBMIT);
                evidence.put("ordinaryMaterialConfirm", 1);
                clientStage++;
            }
            case 3 -> {
                if (attempt == null) attempt = attempt();
                if (attempt == null) return false;
                var result = attempt.result();
                // Submission is asynchronous. PREPARING is not an admission or permission to close a GUI.
                if (result.phase == HologramNativeLocalConstruction.Phase.PREPARING) return false;
                if (!evidence.containsKey("manuallyClosedDuringConstruction")) {
                    int admissionPolls = ((Number) evidence.getOrDefault("admissionClientPolls", 0)).intValue() + 1;
                    evidence.put("admissionClientPolls", admissionPolls);
                    // Let the production client observer consume the admitted sequence in its normal tick order.
                    if (admissionPolls < 2) return false;
                    boolean automaticallyClosed = mc.currentScreen == null;
                    evidence.put("automaticallyClosedDuringConstruction", automaticallyClosed);
                    if (Boolean.getBoolean("gtmb.testlab.nativeConstructionContracts")) require(
                        automaticallyClosed,
                        "Candidate construction must close the confirmation UI after admission");
                    require(
                        automaticallyClosed || mc.currentScreen instanceof HologramLibraryMaterialReviewScreen,
                        "Construction changed to an unrelated UI");
                    if (result.phase == HologramNativeLocalConstruction.Phase.EXECUTING) require(
                        placement.worldDisplay(System.nanoTime()) != null,
                        "Active construction did not retain its world projection");
                    if (!automaticallyClosed) mc.displayGuiScreen(null);
                    evidence.put("manuallyClosedDuringConstruction", !automaticallyClosed);
                }
                if (prefix > 0 && !cancellationSent
                    && result.placed >= prefix
                    && result.phase == HologramNativeLocalConstruction.Phase.EXECUTING) {
                    var ticket = HologramBackgroundTasks.ownedPlacementTicket(attempt.id);
                    require(
                        ticket != null && HologramBackgroundTasks.cancelOwnedPlacement(ticket),
                        "Normal owned-HUD cancel refused");
                    cancellationSent = true;
                }
                if (result.phase == HologramNativeLocalConstruction.Phase.PREPARING
                    || result.phase == HologramNativeLocalConstruction.Phase.EXECUTING) return false;
                evidence.put("receiptPhase", result.phase.name());
                evidence.put("receiptDetail", result.detail);
                evidence.put("receiptPlaced", result.placed);
                evidence.put("receiptSatisfied", result.satisfied);
                evidence.put("receiptTotal", result.total);
                terminal = result;
                clientStage++;
            }
            case 4 -> {
                if (retainedNbt && !retrying) {
                    if (!vetoVerified || !witnessedTerminal) return false;
                    require(
                        terminal.phase == HologramNativeLocalConstruction.Phase.FAILED,
                        "Protected retained-NBT placement did not report a failed/partial terminal");
                    require(
                        placement.worldDisplay(System.nanoTime()) == null,
                        "Refused retained placement kept an active world projection");
                    evidence.put("permissionRefusalProjectionRetired", true);
                    evidence.put("permissionRefusalPhase", terminal.phase.name());
                    terminal = null;
                    attempt = null;
                    witnessedTerminal = false;
                    cleared = false;
                    worldStage = 0;
                    clientStage = 0;
                    retrying = true;
                    evidence.remove("manuallyClosedDuringConstruction");
                    evidence.remove("admissionClientPolls");
                    return false;
                }
                if (performance != null && !postObserved) {
                    if (!performance.completed(attempt.id.toString())) return false;
                    postObserved = true;
                }
                if (!witnessedTerminal || !restored) return false;
                require(
                    placement.worldDisplay(System.nanoTime()) == null,
                    "World projection survived the terminal placement receipt");
                evidence.put("projectionClearedAtTerminal", true);
                evidence.put("worldMatches", worldMatches);
                evidence.put("worldSamples", catalog.witnesses.size());
                evidence.put("firstObservedWriteNanos", witnessedFirst ? firstWorldNanos - confirming : null);
                evidence.put("verifyCreativeNoDebit", !finite);
                require(
                    terminal.total == catalog.expected && terminal.satisfied == (retainedNbt ? 1 : 0) && witnessedFirst,
                    "No real world write or incorrect exact construction receipt: " + terminal.detail);
                if (prefix == 0) require(
                    terminal.phase == HologramNativeLocalConstruction.Phase.COMPLETE
                        && terminal.placed == (retainedNbt ? 1 : catalog.expected)
                        && worldMatches == catalog.witnesses.size(),
                    "Actual full construction or matching world sample failed: " + terminal.detail);
                else require(
                    terminal.phase == HologramNativeLocalConstruction.Phase.CANCELLED && cancellationSent
                        && terminal.placed >= prefix
                        && terminal.placed < catalog.expected
                        && worldMatches > 0,
                    "Bounded prefix/cancel did not prove committed world writes and clean stop: " + terminal.detail);
                evidence.put("passed", true);
                return true;
            }
            default -> throw new IllegalStateException("Invalid native test stage");
        }
        evidence.put("stage", clientStage);
        return false;
    }

    void clientCleanup(Minecraft mc) throws Exception {
        vetoEnabled = false;
        unregisterObserver();
        if (performance != null) performance.close();
        HologramLocalPlacement.INSTANCE.clear();
        if (temporaryStore != null && originalStore != null)
            field(HologramLibraryClient.class, "store").set(HologramLibraryClient.INSTANCE, originalStore);
        if (file != null && !file.isDone()) file.cancel(true);
        if (mc.theWorld != null) mc.displayGuiScreen(null);
    }

    /**
     * Failure cleanup uses normal attempt cancellation; the server must independently prove refunds before restoration.
     */
    void requestRetainedCleanup(Minecraft mc) throws Exception {
        require(retainedNbt, "Retained cleanup called for another scenario");
        cleanupRequested = true;
        vetoEnabled = false;
        unregisterObserver();
        if (attempt == null && worldStage >= 2) attempt = attempt();
        if (attempt != null) attempt.stop();
        clientCleanup(mc);
    }

    boolean retainedCleanupComplete() {
        if (retainedNbt && cleanupRequested && attempt != null && attempt.cancelled()) {
            try {
                // A cancelled prepare may retire on the native client's failure callback before submit ever
                // publishes an Attempt result. The real owner must be gone as well as every server guard clear.
                clientOwnerRetired = attempt() == null;
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot verify retained client owner retirement", failure);
            }
        }
        return retainedNbt && restored && !observerRegistered;
    }

    Map<String, Object> retainedEvidence() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
    }

    private void stageWorld(Catalog data) {
        ax = (int) Math.floor(actor.posX);
        az = (int) Math.floor(actor.posZ);
        var f = data.frame;
        ay = Math.toIntExact(48L + f.anchorY - f.minY);
        long lowX = (long) ax + f.minX - f.anchorX, lowZ = (long) az + f.minZ - f.anchorZ;
        require(
            ay >= 42 && ay < 250 && f.sizeY <= 200 && f.sizeX <= 160 && f.sizeZ <= 160,
            "Archive footprint does not fit the owned compact test world");
        int cx0 = Math.toIntExact(Math.min(ax, lowX)) >> 4;
        int cz0 = Math.toIntExact(Math.min(az - 3L, lowZ)) >> 4;
        int cx1 = Math.toIntExact(Math.max(ax, lowX + f.sizeX - 1)) >> 4;
        int cz1 = Math.toIntExact(Math.max(az, lowZ + f.sizeZ - 1)) >> 4;
        for (int cx = cx0; cx <= cx1; cx++)
            for (int cz = cz0; cz <= cz1; cz++) owned.theChunkProviderServer.loadChunk(cx, cz);
        require(
            owned.isAirBlock(ax, ay - 1, az) && owned.setBlock(ax, ay - 1, az, Blocks.glass),
            "Cannot stage temporary support in empty test site");
        if (retainedNbt) {
            temporaryBlocks.add(new int[] { ax, ay - 1, az });
            for (Witness witness : data.witnesses) require(air(witness), "Retained target is not empty owned space");
            targetAirProven = true;
        }
        startingInventory = inventory();
        borrowedSlots = new BorrowedSlots(actor);
        startingSlot = actor.inventory.currentItem;
        startingX = actor.posX;
        startingY = actor.posY;
        startingZ = actor.posZ;
        startingYaw = actor.rotationYaw;
        startingPitch = actor.rotationPitch;
        if (finite) {
            var recovery = new NBTTagCompound();
            recovery.setTag("inventory", startingInventory.copy());
            recovery.setInteger("selectedSlot", startingSlot);
            recovery.setString("actorUuid", actorId.toString());
            recovery.setString("runId", System.getProperty("miaotest.host.runId", ""));
            recovery.setDouble("x", startingX);
            recovery.setDouble("y", startingY);
            recovery.setDouble("z", startingZ);
            recovery.setFloat("yaw", startingYaw);
            recovery.setFloat("pitch", startingPitch);
            try {
                Files.write(
                    save.resolve("gtmb-owned-blueprint-actor-recovery.snbt"),
                    recovery.toString()
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE_NEW);
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Cannot retain finite fixture actor recovery before mutation", failure);
            }
            for (int i = 0; i < actor.inventory.mainInventory.length; i++)
                actor.inventory.setInventorySlotContents(i, null);
            if (retainedNbt) actorBorrowed = true;
        }
        toolSlot = -1;
        for (int i = 0; i < 9; i++) if (actor.inventory.getStackInSlot(i) == null) {
            toolSlot = i;
            break;
        }
        require(toolSlot >= 0 && actor.inventory.getStackInSlot(toolSlot) == null, "No empty fixture hotbar slot");
        var tag = new NBTTagCompound();
        tag.setString(TOOL_KEY, toolId.toString());
        projector = new ItemStack(ProjectorRegistry.projector);
        projector.setTagCompound(tag);
        actor.inventory.setInventorySlotContents(toolSlot, projector);
        actor.inventory.currentItem = toolSlot;
        actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(toolSlot));
        if (finite) {
            require(
                !actor.canCommandSenderUseCommand(2, "miaotest") && !actor.capabilities.isCreativeMode,
                "Finite blueprint business actor must be non-OP survival");
            if (retainedNbt) {
                actor.inventory.setInventorySlotContents(1, new ItemStack(Blocks.stone));
                actor.inventory.setInventorySlotContents(2, new ItemStack(Blocks.chest));
                actor.inventory.setInventorySlotContents(3, treasure());
                vetoEnabled = true;
                MinecraftForge.EVENT_BUS.register(this);
                observerRegistered = true;
            } else {
                Block[] blocks = { Blocks.stonebrick, Blocks.quartz_block, Blocks.glowstone };
                int slot = 1;
                for (Block block : blocks) for (int stack = 0; stack < 8; stack++)
                    actor.inventory.setInventorySlotContents(slot++, new ItemStack(block, 64, 0));
            }
            standZ = Math.toIntExact(lowZ) - 3;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                require(
                    owned.isAirBlock(ax + dx, ay, standZ + dz)
                        && owned.setBlock(ax + dx, ay, standZ + dz, Blocks.glass),
                    "Finite actor stand is not empty owned space");
                if (retainedNbt) temporaryBlocks.add(new int[] { ax + dx, ay, standZ + dz });
            }
            actor.playerNetServerHandler.setPlayerLocation(ax + .5, ay + 1., standZ + .5, 0F, 0F);
            evidence.put("finiteMaterialsSupplied", retainedNbt ? 9 : 1536);
            evidence.put(
                "finiteMaterialKinds",
                retainedNbt ? "1 stone + 1 chest + 7 named diamonds; no replenishment"
                    : "512 stonebrick + 512 quartz_block + 512 glowstone; no replenishment");
        } else {
            actor.setGameType(GameType.CREATIVE);
            actor.capabilities.isFlying = true;
            actor.sendPlayerAbilities();
            actor.playerNetServerHandler.setPlayerLocation(ax + .5, ay + 1., az - 2.5, 0F, 0F);
        }
        actor.inventoryContainer.detectAndSendChanges();
    }

    private void restoreFixtureActor() {
        require(ours(actor.inventory.getStackInSlot(toolSlot)), "Fixture projector identity changed");
        if (finite) {
            verifyFiniteDebit();
            restoreBorrowedActor();
            return;
        }
        actor.inventory.setInventorySlotContents(toolSlot, null);
        actor.inventory.currentItem = startingSlot;
        actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(startingSlot));
        require(startingInventory.equals(inventory()), "Creative construction changed start inventory");
        actor.setGameType(GameType.SURVIVAL);
        actor.sendPlayerAbilities();
        actor.inventoryContainer.detectAndSendChanges();
    }

    private void verifyFiniteDebit() {
        boolean journal = recoveryFlag(
            "HologramConstructionJournal",
            "pending",
            net.minecraft.entity.player.EntityPlayer.class);
        boolean delivery = recoveryFlag("HologramMaterials$Context", "pendingWorldRecovery", EntityPlayerMP.class);
        boolean known = recoveryFlag("HologramConstructionAuthority", "hasKnownRecovery", EntityPlayerMP.class);
        boolean active = recoveryFlag("HologramNativeLocalConstruction", "active", EntityPlayerMP.class);
        boolean demolition = recoveryFlag("HologramDemolition", "active", EntityPlayerMP.class);
        evidence.put("finiteJournalPending", journal);
        evidence.put("finiteDeliveryPending", delivery);
        evidence.put("finiteKnownRecovery", known);
        evidence.put("finiteServerConstructionActive", active);
        evidence.put("finiteServerDemolitionActive", demolition);
        evidence.put("finiteRecoveryClear", !journal && !delivery && !known && !active && !demolition);
        require(
            !journal && !delivery && !known && !active && !demolition,
            "Finite construction still has native recovery or active business ownership; preserve actor and owned world");
        require(
            actor.theItemInWorldManager.getGameType() == GameType.SURVIVAL && !actor.capabilities.isCreativeMode
                && !actor.canCommandSenderUseCommand(2, "miaotest"),
            "Finite business identity or game mode changed");
        if (retainedNbt) {
            verifyRetainedConservation();
            require(
                vetoVerified && terminal != null
                    && terminal.phase == HologramNativeLocalConstruction.Phase.COMPLETE
                    && terminal.placed == 1
                    && terminal.satisfied == 1,
                "Retained retry did not place only its refused chest");
            require(
                owned.getTileEntity(chestX(), chestY(), chestZ()) instanceof TileEntityChest,
                "Saved native chest missing after real BUILD");
            NBTTagCompound actual = new NBTTagCompound();
            owned.getTileEntity(chestX(), chestY(), chestZ())
                .writeToNBT(actual);
            require(
                expectedChest(chestX(), chestY(), chestZ()).equals(actual),
                "Full native retained chest NBT differs");
            try {
                require(
                    catalog.receipt.physicalHash
                        .equals(HologramBlueprintArtifact.hash(Files.readAllBytes(catalog.receipt.source))),
                    "Placement modified the saved private blueprint source");
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Cannot verify retained source after placement", failure);
            }
            evidence.put("retainedNativeChestNbt", actual.toString());
            evidence.put("retainedFullNbtVerified", true);
            evidence.put("retainedSourceFileUnchanged", true);
            evidence.put("finiteExactDebitAndRefundVerified", true);
            return;
        }
        Block[] blocks = { Blocks.stonebrick, Blocks.quartz_block, Blocks.glowstone };
        int[] placed = new int[3], remaining = new int[3];
        for (int n = 0; n < 1536; n++) {
            int kind = n / 16 % 3, x = ax + n % 32 - 16 - catalog.frame.anchorX,
                y = ay + n / 1024 - catalog.frame.anchorY, z = az + n / 32 % 32 - 16 - catalog.frame.anchorZ;
            if (owned.isAirBlock(x, y, z)) continue;
            require(
                owned.getBlock(x, y, z) == blocks[kind] && owned.getBlockMetadata(x, y, z) == 0,
                "Finite blueprint full-world cell mismatch at " + n);
            placed[kind]++;
        }
        for (ItemStack stack : actor.inventory.mainInventory) {
            if (stack == null || ours(stack)) continue;
            boolean matched = false;
            for (int kind = 0; kind < blocks.length; kind++)
                if (stack.getItem() == new ItemStack(blocks[kind]).getItem() && stack.getItemDamage() == 0
                    && !stack.hasTagCompound()) {
                        remaining[kind] += stack.stackSize;
                        matched = true;
                        break;
                    }
            require(matched, "Unexpected item in finite payment inventory");
        }
        int total = 0;
        for (int kind = 0; kind < blocks.length; kind++) {
            require(placed[kind] + remaining[kind] == 512, "Finite exact per-material debit/refund mismatch " + kind);
            total += placed[kind];
        }
        require(
            terminal != null && total == terminal.placed,
            "Finite full-world count differs from production terminal");
        evidence.put("finiteWorldPlacedByKind", placed);
        evidence.put("finiteInventoryRemainingByKind", remaining);
        evidence.put("finiteFullWorldCellsScanned", 1536);
        evidence.put("finiteExactDebitAndRefundVerified", true);
    }

    private boolean recoveryFlag(String type, String name, Class<?> parameter) {
        try {
            var method = Class.forName("com.miaokatze.gtmb.hologram." + type)
                .getDeclaredMethod(name, parameter);
            method.setAccessible(true);
            return (Boolean) method.invoke(null, actor);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot verify native finite recovery guard " + type + "." + name, failure);
        }
    }

    private void restoreBorrowedActor() {
        borrowedSlots.restore();
        evidence.put("retainedMainSlots", actor.inventory.mainInventory.length);
        actor.inventory.currentItem = startingSlot;
        actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(startingSlot));
        actor.playerNetServerHandler.setPlayerLocation(startingX, startingY, startingZ, startingYaw, startingPitch);
        require(startingInventory.equals(inventory()), "Finite fixture inventory restoration differs");
        if (retainedNbt) require(
            actor.inventory.currentItem == startingSlot && actor.posX == startingX
                && actor.posY == startingY
                && actor.posZ == startingZ
                && actor.rotationYaw == startingYaw
                && actor.rotationPitch == startingPitch,
            "Retained fixture actor slot/position/pose did not restore exactly");
        evidence.put("finiteActorInventoryRestored", true);
        if (retainedNbt) evidence.put("actorRestored", true);
        actor.inventoryContainer.detectAndSendChanges();
        actorBorrowed = false;
    }

    private void cleanupRetainedServer() {
        if (restored) return;
        if (preparingFile) return;
        if (attempt != null) {
            var phase = attempt.result().phase;
            if (phase == HologramNativeLocalConstruction.Phase.EXECUTING
                || phase == HologramNativeLocalConstruction.Phase.PREPARING && !clientOwnerRetired) return;
        }
        if (!retainedRecoveryClear()) return;
        if (actorBorrowed) {
            verifyRetainedConservation();
            restoreBorrowedActor();
        } else {
            require(
                startingInventory == null || startingInventory.equals(inventory()),
                "Untouched retained actor inventory differs from its original snapshot");
            evidence.put("actorRestored", true);
            evidence.put("materialConserved", true);
        }
        restoreSmallWorld();
        evidence.put("retainedCleanupComplete", true);
        restored = true;
    }

    private boolean retainedRecoveryClear() {
        boolean clear = !recoveryFlag(
            "HologramConstructionJournal",
            "pending",
            net.minecraft.entity.player.EntityPlayer.class)
            && !recoveryFlag("HologramMaterials$Context", "pendingWorldRecovery", EntityPlayerMP.class)
            && !recoveryFlag("HologramConstructionAuthority", "hasKnownRecovery", EntityPlayerMP.class)
            && !recoveryFlag("HologramNativeLocalConstruction", "active", EntityPlayerMP.class)
            && !recoveryFlag("HologramDemolition", "active", EntityPlayerMP.class);
        evidence.put("retainedRecoveryClear", clear);
        evidence.put("recoveryClear", clear);
        return clear;
    }

    private Map<String, Boolean> checks(Block block, int x, int y, int z) {
        Map<String, Boolean> result = new LinkedHashMap<>();
        result.put("loaded", owned.blockExists(x, y, z));
        result.put("mine", owned.canMineBlock(actor, x, y, z));
        result.put("edit", actor.canPlayerEdit(x, y, z, 1, new ItemStack(block)));
        result.put("place", owned.canPlaceEntityOnSide(block, x, y, z, false, 1, actor, new ItemStack(block)));
        result.put("snapshotsIdle", !owned.captureBlockSnapshots && !owned.restoringBlockSnapshots);
        return result;
    }

    private void observeActiveSession() {
        if (retainedSession != null) return;
        try {
            var find = Class.forName("com.miaokatze.gtmb.hologram.HologramConstructionJobs")
                .getDeclaredMethod("find", EntityPlayerMP.class);
            find.setAccessible(true);
            Object job = find.invoke(null, actor);
            if (job != null) retainedSession = field(job.getClass(), "session").get(job);
        } catch (ReflectiveOperationException failure) {
            observationFailure = failure;
        }
    }

    private void verifyVetoRefund() {
        if (retainedSession != null) try {
            String status = (String) field(retainedSession.getClass(), "status").get(retainedSession);
            // Correlate known stock refusal messages without logging third-party exception contents.
            evidence.put("preRetryStatusHash", status == null ? 0 : status.hashCode());
            retainedSession = null;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to read retained result", failure);
        }
        evidence.put("preRetryStoneEvents", stoneEvents);
        evidence.put("preRetryChestEvents", chestEvents);
        evidence.put("preRetryVetoHits", vetoHits);
        evidence.put("preRetryPlaced", terminal.placed);
        evidence.put("preRetrySatisfied", terminal.satisfied);
        require(
            vetoHits > 0 && terminal.phase == HologramNativeLocalConstruction.Phase.FAILED
                && terminal.total == 2
                && terminal.placed == 1
                && terminal.satisfied == 0,
            "First retained BUILD must place only stone and refuse the fully restored chest; stone/chest/veto: "
                + stoneEvents + "/" + chestEvents + "/" + vetoHits);
        require(
            owned.isAirBlock(chestX(), chestY(), chestZ()) && owned.getTileEntity(chestX(), chestY(), chestZ()) == null,
            "Protection refusal did not restore empty target and remove restored chest NBT");
        verifyRetainedConservation();
        require(
            stock(Item.getItemFromBlock(Blocks.chest), null) == 1
                && stock(Items.diamond, treasure().getTagCompound()) == 7,
            "Protection refusal did not refund the chest and all seven exact named contents");
        evidence.put("permissionVetoEvents", vetoHits);
        evidence.put("permissionObservedRestoredPrivateNbt", true);
        evidence.put("permissionRefundExact", true);
    }

    @SubscribeEvent
    public void retainedPlace(BlockEvent.PlaceEvent event) {
        if (!retainedNbt || owned == null || catalog == null || event.world != owned || event.player != actor) return;
        if (vetoEnabled) observeActiveSession();
        if (event.x == ax && event.y == ay && event.z == az) stoneEvents++;
        if (event.x == chestX() && event.y == chestY() && event.z == chestZ()) chestEvents++;
        if (attempt == null) try {
            // Two cells can finish between client observations. During an actual native place event the
            // production owner is necessarily still executing, so retain its real Attempt here, without
            // manufacturing a terminal or slowing down the common job scheduler.
            attempt = attempt();
            if (attempt == null) observationFailure = new IllegalStateException("Native placement has no active owner");
        } catch (ReflectiveOperationException failure) {
            observationFailure = failure;
        }
        if (!vetoEnabled || event.x != chestX() || event.y != chestY() || event.z != chestZ()) return;
        if (!(owned.getTileEntity(event.x, event.y, event.z) instanceof TileEntityChest chest)) return;
        NBTTagCompound actual = new NBTTagCompound();
        chest.writeToNBT(actual);
        // Vanilla posts its first event before retained NBT restoration. Refuse only the native transaction's
        // final event, after the exact private inventory/configuration has actually been applied.
        if (!expectedChest(event.x, event.y, event.z).equals(actual)) return;
        vetoHits++;
        event.setCanceled(true);
    }

    private void unregisterObserver() {
        if (observerRegistered) {
            MinecraftForge.EVENT_BUS.unregister(this);
            observerRegistered = false;
        }
        if (retainedNbt) evidence.put("observerRemoved", true);
    }

    private void verifyRetainedConservation() {
        int stoneWorld = 0, chestWorld = 0;
        for (Witness witness : catalog.witnesses) {
            require(air(witness) || matches(witness), "Retained fixture target changed to an unrelated block/meta");
            if (!matches(witness)) continue;
            if (witness.block.equals("minecraft:stone")) stoneWorld++;
            else {
                require(witness.block.equals("minecraft:chest"), "Unexpected retained fixture material");
                NBTTagCompound actual = new NBTTagCompound();
                require(
                    owned.getTileEntity(ax + witness.x, ay + witness.y, az + witness.z) instanceof TileEntityChest,
                    "Retained chest lost its native tile");
                owned.getTileEntity(ax + witness.x, ay + witness.y, az + witness.z)
                    .writeToNBT(actual);
                require(
                    expectedChest(ax + witness.x, ay + witness.y, az + witness.z).equals(actual),
                    "Retained fixture chest does not match its full expected native NBT");
                chestWorld++;
            }
        }
        int stoneStock = stock(Item.getItemFromBlock(Blocks.stone), null);
        int chestStock = stock(Item.getItemFromBlock(Blocks.chest), null);
        int diamondStock = stock(Items.diamond, treasure().getTagCompound());
        require(
            stoneWorld + stoneStock == 1 && chestWorld + chestStock == 1 && chestWorld * 7 + diamondStock == 7,
            "Retained native BUILD lost or duplicated finite materials/private contents");
        for (ItemStack item : actor.inventory.mainInventory) {
            if (item == null || ours(item)) continue;
            require(
                item.getItemDamage() == 0
                    && (item.getItem() == Item.getItemFromBlock(Blocks.stone) && !item.hasTagCompound()
                        || item.getItem() == Item.getItemFromBlock(Blocks.chest) && !item.hasTagCompound()
                        || item.getItem() == Items.diamond
                            && java.util.Objects.equals(item.getTagCompound(), treasure().getTagCompound())),
                "Retained payment inventory contains an unrelated item or altered NBT");
        }
        evidence.put("retainedActualStoneDebit", stoneWorld);
        evidence.put("retainedActualChestDebit", chestWorld);
        evidence.put("retainedActualDiamondDebit", chestWorld * 7);
        evidence.put("retainedInventoryRemaining", new int[] { stoneStock, chestStock, diamondStock });
        require(
            owned.getEntitiesWithinAABB(
                net.minecraft.entity.item.EntityItem.class,
                net.minecraft.util.AxisAlignedBB
                    .getBoundingBox(chestX() - 3, chestY() - 1, chestZ() - 1, chestX() + 2, chestY() + 2, chestZ() + 2))
                .isEmpty(),
            "Retained placement/refund leaked unaccounted physical item entities");
        evidence.put("materialConserved", true);
    }

    private int stock(Item item, NBTTagCompound tag) {
        int count = 0;
        for (ItemStack stack : actor.inventory.mainInventory) if (stack != null && stack.getItem() == item
            && stack.getItemDamage() == 0
            && java.util.Objects.equals(stack.getTagCompound(), tag)) count += stack.stackSize;
        return count;
    }

    private Witness chest() {
        for (Witness witness : catalog.witnesses) if (witness.block.equals("minecraft:chest")) return witness;
        throw new IllegalStateException("Retained saved fixture has no chest coordinate");
    }

    private int chestX() {
        return ax + chest().x;
    }

    private int chestY() {
        return ay + chest().y;
    }

    private int chestZ() {
        return az + chest().z;
    }

    private void restoreSmallWorld() {
        if (targetAirProven) for (Witness witness : catalog.witnesses) {
            require(air(witness) || matches(witness), "Cannot clear an unrelated retained fixture target");
            if (!air(witness)) clearOwnedFixtureCell(ax + witness.x, ay + witness.y, az + witness.z);
        }
        for (int[] at : temporaryBlocks) {
            require(
                owned.isAirBlock(at[0], at[1], at[2]) || owned.getBlock(at[0], at[1], at[2]) == Blocks.glass,
                "Cannot clear an unrelated retained fixture support");
            if (!owned.isAirBlock(at[0], at[1], at[2])) require(
                owned.setBlockToAir(at[0], at[1], at[2]),
                "Cannot restore the original empty support coordinate");
        }
        temporaryBlocks.clear();
        unregisterObserver();
        evidence.put("retainedFixtureWorldRestored", true);
        evidence.put("worldRestored", true);
        evidence.put("retainedCleanupComplete", true);
    }

    private void clearOwnedFixtureCell(int x, int y, int z) {
        try {
            var clear = Class.forName("com.miaokatze.gtmb.testlab.TestLabFixtureWorld")
                .getDeclaredMethod("clear", WorldServer.class, int.class, int.class, int.class);
            clear.setAccessible(true);
            // Reuse the native lab's inventory-safe fixture discard; ordinary block-break cleanup would spill
            // the paid retained contents and turn recovery into a source of unaccounted physical diamonds.
            clear.invoke(null, owned, x, y, z);
            owned.getChunkFromBlockCoords(x, z)
                .generateSkylightMap();
            owned.markBlockForUpdate(x, y, z);
            require(
                owned.isAirBlock(x, y, z) && owned.getTileEntity(x, y, z) == null,
                "Cannot restore the owned retained target to its original air");
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Owned retained fixture discard failed", failure);
        }
    }

    private static ItemStack treasure() {
        ItemStack treasure = new ItemStack(Items.diamond, 7);
        treasure.setStackDisplayName(TREASURE_NAME);
        return treasure;
    }

    private static NBTTagCompound expectedChest(int x, int y, int z) {
        TileEntityChest chest = new TileEntityChest();
        chest.xCoord = x;
        chest.yCoord = y;
        chest.zCoord = z;
        chest.setInventorySlotContents(4, treasure());
        NBTTagCompound tag = new NBTTagCompound();
        chest.writeToNBT(tag);
        tag.setString("CustomName", CHEST_NAME);
        return tag;
    }

    private boolean ours(ItemStack item) {
        return item != null && item.getItem() == ProjectorRegistry.projector
            && item.hasTagCompound()
            && toolId.toString()
                .equals(
                    item.getTagCompound()
                        .getString(TOOL_KEY));
    }

    private NBTTagList inventory() {
        return (NBTTagList) actor.inventory.writeToNBT(new NBTTagList())
            .copy();
    }

    private boolean matches(Witness w) {
        return !air(w)
            && w.block.equals(Block.blockRegistry.getNameForObject(owned.getBlock(ax + w.x, ay + w.y, az + w.z)))
            && owned.getBlockMetadata(ax + w.x, ay + w.y, az + w.z) == w.metadata;
    }

    private boolean air(Witness w) {
        return owned.isAirBlock(ax + w.x, ay + w.y, az + w.z);
    }

    private Catalog prepare(Path directory, String author) throws Exception {
        String source = retainedNbt ? "" : System.getProperty(FLAG + "File", "");
        final byte[] bytes;
        final String sha;
        String kind;
        if (source.isEmpty()) {
            int cells = retainedNbt ? 2 : Integer.getInteger(FLAG + "Cells", finite ? 1536 : 32_768);
            require(
                retainedNbt ? cells == 2 : finite ? cells == 1536 : cells >= 4096 && cells <= SYNTHETIC_MAX,
                "Invalid synthetic cell count");
            bytes = retainedNbt ? retainedSynthetic(author) : synthetic(author, cells);
            sha = HologramBlueprintArtifact.hash(bytes);
            kind = retainedNbt
                ? "owned level-0 private native file: stone and chest with seven named real diamonds/CustomName"
                : "generated three-material native pressure fixture (not original Nxer/DOT)";
        } else {
            byte[] input = pinned(Paths.get(source), FLAG + "Sha256", 128 * 1024 * 1024);
            sha = HologramBlueprintArtifact.hash(input);
            byte[] converted = source.endsWith(".gtnb") ? input
                : NativeBlueprintCli.migratePair(
                    input,
                    pinned(
                        Paths.get(System.getProperty(FLAG + "LegacyPng")),
                        FLAG + "LegacyPngSha256",
                        4 * 1024 * 1024),
                    -1,
                    () -> true).bytes;
            Path raw = save.resolve("gtmb-owned-blueprint-import.gtnb");
            Path staged = save.resolve("gtmb-owned-blueprint-authored.gtnb");
            Files.write(raw, converted, java.nio.file.StandardOpenOption.CREATE_NEW);
            try (var definition = NativeBlueprintDefinition.open(raw)) {
                // The native edit writer truncates an existing destination and refuses symlinks.
                // Claim only this exact path in the owned fixture save, never an existing artifact.
                Files.createFile(staged);
                new com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintEdits(definition)
                    .author(id, "Owned archive construction fixture", author, actorId.toString(), 1L)
                    .write(staged);
            }
            bytes = Files.readAllBytes(staged);
            kind = "user-authorized SHA-pinned archive; only copy's editor/owner header rebound";
        }
        var prepared = HologramNativeBlueprintStorage
            .prepareAuthoredSave(directory, id, bytes, HologramBlueprintArtifact.hash(bytes), previewPng(), () -> true);
        var receipt = HologramNativeBlueprintStorage.activate(directory, prepared, prepared.revision, () -> true);
        try (var definition = NativeBlueprintDefinition.open(receipt.source)) {
            var space = definition.spatial();
            var frame = definition.frame();
            var locations = new ArrayList<Witness>();
            var descriptors = new HashSet<Long>();
            int expected = 0;
            for (var entry : space.counts()
                .entrySet()) {
                JsonObject row = witnessFields(definition, space, entry.getKey());
                if (included(row)) {
                    expected = Math.addExact(expected, entry.getValue());
                    descriptors.add(entry.getKey());
                }
            }
            require(
                (retainedNbt ? expected == 2 : finite ? expected == 1536 : expected >= 4096)
                    && (prefix == 0 || prefix < expected),
                "Fixture size/prefix not meaningful");
            int samples = prefix == 0 ? Math.min(space.size(), SAMPLE_LIMIT) : Math.min(space.size(), SAMPLE_LIMIT * 2);
            for (int i = 0; i < samples; i++) {
                // Dense early witnesses cover bounded prefix; distributed witnesses cover a full completion.
                int ordinal = prefix == 0 ? (int) ((long) i * (space.size() - 1) / (samples - 1)) : i;
                var point = space.atOrdinal(ordinal);
                if (!descriptors.contains(point.descriptor)) continue;
                JsonObject row = witnessFields(definition, space, point.descriptor);
                locations.add(
                    new Witness(
                        point.x - frame.anchorX,
                        point.y - frame.anchorY,
                        point.z - frame.anchorZ,
                        row.get("block")
                            .getAsString(),
                        row.has("metadata") ? row.get("metadata")
                            .getAsInt() : 0));
            }
            require(!locations.isEmpty(), "No independent block/metadata witnesses");
            if (!retainedNbt && (finite || Boolean.getBoolean(FLAG + "Performance"))) {
                StringBuilder canonical = new StringBuilder(
                    finite ? "gtmb-finite-native-1536-three-material-v1\n" : "gtmb-large-native-three-material-v1\n");
                canonical.append(frame.minX)
                    .append(',')
                    .append(frame.minY)
                    .append(',')
                    .append(frame.minZ)
                    .append(',')
                    .append(frame.anchorX)
                    .append(',')
                    .append(frame.anchorY)
                    .append(',')
                    .append(frame.anchorZ)
                    .append('\n');
                for (int ordinal = 0; ordinal < space.size(); ordinal++) {
                    var point = space.atOrdinal(ordinal);
                    JsonObject row = witnessFields(definition, space, point.descriptor);
                    canonical.append(point.x)
                        .append(',')
                        .append(point.y)
                        .append(',')
                        .append(point.z)
                        .append(':')
                        .append(
                            row.get("block")
                                .getAsString())
                        .append(':')
                        .append(
                            row.has("metadata") ? row.get("metadata")
                                .getAsInt() : 0)
                        .append('\n');
                }
                evidence.put(
                    finite ? "finiteFixtureSemanticSha256" : "largeFixtureSemanticSha256",
                    HologramBlueprintArtifact.hash(
                        canonical.toString()
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                evidence.put(
                    finite ? "finiteFixtureDigestScope" : "largeFixtureDigestScope",
                    "Actual saved definition frame and every spatial block/meta cell; random catalog identity header excluded; original file hashes retained");
            }
            return new Catalog(
                receipt,
                space.size(),
                expected,
                frame,
                Collections.unmodifiableList(locations),
                sha,
                kind);
        }
    }

    private static JsonObject witnessFields(NativeBlueprintDefinition definition, NativeBlueprintSpatialView space,
        long descriptor) throws Exception {
        var fields = definition.element(NativeBlueprintSpatialView.element(descriptor));
        var extra = definition
            .restoredFields(space.wrapper(descriptor), key -> !"/tileNbt".equals(key) && !"/itemNbt".equals(key));
        for (var entry : extra.entrySet()) fields.add(entry.getKey(), entry.getValue());
        return fields;
    }

    private static boolean included(JsonObject row) {
        return row.has("block") && !row.get("block")
            .isJsonNull()
            && !"minecraft:air".equals(
                row.get("block")
                    .getAsString())
            && (!row.has("excluded") || row.get("excluded")
                .isJsonNull()
                || !row.get("excluded")
                    .getAsBoolean());
    }

    private static byte[] pinned(Path path, String property, int max) throws Exception {
        String pin = System.getProperty(property, "");
        require(
            pin.matches("[0-9a-f]{64}") && Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                && Files.size(path) <= max,
            "Archive requires an explicit SHA-256 pin and bounded regular file");
        byte[] bytes = Files.readAllBytes(path);
        require(pin.equals(HologramBlueprintArtifact.hash(bytes)), "Archive SHA-256 disagrees with supplied pin");
        return bytes;
    }

    private byte[] synthetic(String author, int count) throws Exception {
        var header = new JsonObject();
        header.addProperty("id", id);
        header.addProperty("name", "Owned three-material large placement fixture");
        header.addProperty("schema", 2);
        header.addProperty("controllerType", "area");
        header.addProperty("controllerId", -1);
        header.addProperty("controllerFacing", -1);
        header.addProperty("authorName", author);
        header.addProperty("authorUuid", actorId.toString());
        header.addProperty("createdAt", 1L);
        int span = Math.max(32, (int) Math.ceil(Math.sqrt(count / 128.0)));
        String[] blocks = { "minecraft:stonebrick", "minecraft:quartz_block", "minecraft:glowstone" };
        return NativeBlueprintMigration
            .author(header, new JsonObject(), count, new NativeBlueprintMigration.IndexedAuthoredCell() {

                public int coordinate(int n, int axis) {
                    return axis == 0 ? n % span - span / 2 : axis == 1 ? n / (span * span) : n / span % span - span / 2;
                }

                public int descriptor(int n) {
                    return (n / 16) % blocks.length;
                }

                public JsonObject at(int n) {
                    var row = new JsonObject();
                    row.addProperty("x", coordinate(n, 0));
                    row.addProperty("y", coordinate(n, 1));
                    row.addProperty("z", coordinate(n, 2));
                    row.addProperty("block", blocks[descriptor(n)]);
                    row.addProperty("item", blocks[descriptor(n)]);
                    row.addProperty("metadata", 0);
                    row.addProperty("damage", 0);
                    return row;
                }
            },
                () -> !Thread.currentThread()
                    .isInterrupted()).bytes;
    }

    private byte[] retainedSynthetic(String author) throws Exception {
        JsonObject header = new JsonObject();
        header.addProperty("id", id);
        header.addProperty("name", "Owned finite retained private chest BUILD");
        header.addProperty("schema", 2);
        header.addProperty("controllerType", "area");
        header.addProperty("controllerId", -1);
        header.addProperty("controllerFacing", -1);
        header.addProperty("authorName", author);
        header.addProperty("authorUuid", actorId.toString());
        header.addProperty("createdAt", 1L);
        header.addProperty("retainNbt", true);
        header.addProperty("retainCovers", true);
        header.addProperty("deidentificationLevel", 0);
        header.addProperty("deidentificationChosen", true);
        var encoder = Class.forName("com.miaokatze.gtmb.hologram.HologramBlueprintNbt")
            .getDeclaredMethod("encodeCaptured", Block.class, NBTTagCompound.class);
        encoder.setAccessible(true);
        String tile = (String) encoder.invoke(null, Blocks.chest, expectedChest(2, 0, 0));
        return NativeBlueprintMigration
            .author(header, new JsonObject(), 2, new NativeBlueprintMigration.IndexedAuthoredCell() {

                public int coordinate(int n, int axis) {
                    return axis == 0 ? n * 2 : 0;
                }

                public int descriptor(int n) {
                    return n;
                }

                public JsonObject at(int n) {
                    JsonObject row = new JsonObject();
                    row.addProperty("x", coordinate(n, 0));
                    row.addProperty("y", 0);
                    row.addProperty("z", 0);
                    row.addProperty("block", n == 0 ? "minecraft:stone" : "minecraft:chest");
                    row.addProperty("item", n == 0 ? "minecraft:stone" : "minecraft:chest");
                    row.addProperty("metadata", n == 0 ? 0 : 2);
                    row.addProperty("damage", 0);
                    // Vanilla chests store direction in metadata. The separate facing field is for GT machines.
                    if (n == 1) row.addProperty("tileNbt", tile);
                    return row;
                }
            },
                () -> !Thread.currentThread()
                    .isInterrupted()).bytes;
    }

    private static byte[] previewPng() throws Exception {
        var png = new BufferedImage(640, 640, BufferedImage.TYPE_INT_ARGB);
        png.setRGB(0, 0, 0xffaaccdd);
        var out = new ByteArrayOutputStream();
        require(ImageIO.write(png, "png", out), "PNG encoder unavailable");
        return out.toByteArray();
    }

    private static Attempt attempt() throws ReflectiveOperationException {
        Object active = field(HologramClientNativePlacement.class, "active").get(null);
        return active == null ? null : (Attempt) field(active.getClass(), "attempt").get(active);
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        var f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

}
