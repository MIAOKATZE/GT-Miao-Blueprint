// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.BlockEvent;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramNativeBlueprintStorage;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Attempt;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Phase;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintMigration;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPng;
import com.miaokatze.gtmb.util.ServerTaskScheduler;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/** Terminal ISO stage: discard the cathedral preview, never submit it. The host tears down this private save. */
final class HologramIsoRepeatProbe implements AutoCloseable {

    private enum Step {
        START,
        SITE,
        FIXTURE,
        OPEN,
        REVIEW,
        CANCEL_QUOTE,
        SAME_TARGET,
        CONFIRM,
        RETURN,
        COMPLETE,
        HIDDEN,
        REARM,
        VISIBLE,
        RESTORE,
        END
    }

    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramDock dock = HologramDock.INSTANCE;
    private final MinecraftServer server;
    private final UUID actor;
    private final HologramIsoPointer pointer;
    private final JsonObject log = new JsonObject();
    private final PlaceWitness witness = new PlaceWitness();
    private final boolean oldFocus;
    private Step step = Step.START;
    private long started = System.nanoTime(), epoch;
    private boolean pressed, controlled, registered, closed, restored;
    private volatile boolean confirmed;
    private int frames;
    private CompletableFuture<Site> selection;
    private CompletableFuture<Boolean> check;
    private Site site;
    private HologramState fixture;
    private HologramLocalPlacement.Submission frozen;
    private HologramLibraryMaterialReviewScreen review;
    private CameraFrame quotePose;
    private boolean cancelledQuote;
    private volatile Attempt observed;
    private volatile String observeError;

    HologramIsoRepeatProbe(JsonObject receipt) throws ReflectiveOperationException {
        require(
            "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && HologramIsoProjectionProbe.rendering()
                && mc.isIntegratedServerRunning()
                && mc.thePlayer != null,
            "ISO repeat requires the managed private integrated profile");
        actor = mc.thePlayer.getUniqueID();
        server = mc.getIntegratedServer();
        require(
            actor.toString()
                .equals(System.getProperty("miaotest.host.actorUuid")) && server != null
                && mc.thePlayer.getCommandSenderName()
                    .equals(server.getServerOwner()),
            "Not the private host actor");
        oldFocus = mc.inGameHasFocus;
        receipt.add("isoRepeat", log);
        pointer = new HologramIsoPointer(log);
    }

    String advance(CameraFrame frame) throws Exception {
        require(
            !closed && mc.getIntegratedServer() == server
                && mc.thePlayer != null
                && actor.equals(mc.thePlayer.getUniqueID())
                && camera.active()
                && !camera.transitioning(),
            "Lost the original ISO lease or host at " + step);
        if (step == Step.END) return "repeatDone";
        long ms = (System.nanoTime() - started) / 1_000_000;
        require(
            ms < 15000,
            "ISO repeat timed out at " + step + (review == null ? "" : ": " + review.localSubmitBlocker()));
        require(observeError == null, "Native placement observation: " + observeError);
        if (frame != null) {
            require(HologramIsometricCamera.OWNER.equals(frame.ownerId()), "Unexpected camera owner");
            if (step != Step.START) require(frame.ownerEpoch() == epoch, "ISO was closed and reacquired");
        }
        switch (step) {
            case START -> {
                if (frame == null || !frame.pickReady()) return null;
                epoch = frame.ownerEpoch();
                require(
                    mc.currentScreen == null && !HologramAdjust.INSTANCE.active()
                        && local.locked()
                        && !local.submitting()
                        && Arrays.equals(local.anchor(), new int[] { 169, 13, 184 })
                        && local.queue()
                            .others()
                            .isEmpty()
                        && local.display().nativeViewport != null,
                    "Expected the single locked cathedral after ADJUST");
                selection = onServer(this::selectSite);
                return next(Step.SITE, null);
            }
            case SITE -> {
                if (!selection.isDone()) return null;
                site = selection.get();
                controlled = !site.reason.isEmpty();
                if (!controlled && !clientEmpty()) {
                    controlled = true;
                    site.reason = "Client does not independently see the server's safe empty cell";
                }
                if (!controlled) check = onServer(site::lendStone);
                return next(Step.FIXTURE, null);
            }
            case FIXTURE -> {
                if (!controlled) {
                    if (!check.isDone()) return null;
                    if (!check.get()) {
                        controlled = true;
                        site.reason = "Cannot isolate one main-inventory stone without spending other stock";
                    } else if (!site.clientStocked()) return null;
                }
                log.addProperty("mode", controlled ? "native-review-controlled-receipt" : "real-integrated-one-stone");
                if (controlled) log.addProperty("fallbackReason", site.reason);
                log.addProperty("realSubmitSent", false);
                log.addProperty("serverCommitWitnessed", false);
                log.addProperty("target", Arrays.toString(site.at));
                installOneCell();
                mc.inGameHasFocus = true;
                local.lock(site.at);
                frozen = local.freeze(HologramLocalPlacement.reviewOptions());
                require(
                    frozen != null && frozen.current()
                        && frozen.display() == fixture
                        && Arrays.equals(local.anchor(), site.at)
                        && local.canCopy(),
                    "Fixture not locked as a repeatable native source");
                if (!controlled) {
                    MinecraftForge.EVENT_BUS.register(witness);
                    registered = true;
                }
                return next(Step.OPEN, null);
            }
            case OPEN -> {
                if (quotePose == null) quotePose = frame;
                if (!click(frame, Action.PRIMARY)) return null;
                return next(Step.REVIEW, null);
            }
            case REVIEW -> {
                if (!(mc.currentScreen instanceof HologramLibraryMaterialReviewScreen modal)) return null;
                review = modal;
                require(
                    camera.pickFrame() == null && frozen.current(),
                    "Review lost its target or leaked world picking");
                var model = review.localFrame();
                if (model == null || !model.ready() || !review.localSubmitAvailable()) return null;
                int rows = model.rows()
                    .getTagList("rows", 10)
                    .tagCount();
                require(rows == 1, "Expected exactly the one-cell material review, got " + rows);
                log.addProperty("nativeReviewRows", rows);
                HologramMuiProbeInput.isoReviewOnly(modal, quotePose);
                log.addProperty("materialOnlyWorld", true);
                if (!cancelledQuote) return next(Step.CANCEL_QUOTE, "repeat-review");
                if (!controlled) check = onServer(() -> site.owned() && site.safe() && site.stocked());
                return next(Step.CONFIRM, "repeat-modal-reopened");
            }
            case CANCEL_QUOTE -> {
                HologramMuiProbeInput.materialControl(review, 54);
                return next(Step.SAME_TARGET, null);
            }
            case SAME_TARGET -> {
                if (frame == null || mc.currentScreen != null) return null;
                require(
                    frozen.current() && HologramMuiProbeInput.sameIsoGeometry(quotePose, frame) && !local.submitting(),
                    "Cancel changed the saved blueprint lock or camera");
                log.addProperty("cancelKeptLockedTargetAndCamera", true);
                cancelledQuote = true;
                return next(Step.OPEN, "repeat-modal-cancelled");
            }
            case CONFIRM -> {
                require(
                    mc.currentScreen == review && frozen.current()
                        && review.localSubmitAvailable()
                        && review.localFrame()
                            .ready(),
                    "Reviewed native intent changed");
                if (controlled) {
                    HologramMuiProbeInput.materialControl(review, 54);
                    return next(Step.RETURN, null);
                }
                if (!check.isDone()) return null;
                require(
                    check.get() && clientEmpty() && !local.submitting(),
                    "Safe site changed; refusing construction");
                confirmed = true;
                log.addProperty("realSubmitSent", true);
                HologramMuiProbeInput.materialControl(review, 55);
                HologramMuiProbeInput.materialControl(review, 55);
                // Two real control clicks, one frozen owner and one observed server commit.
                log.addProperty("twoConfirmationClicks", true);
                return next(Step.COMPLETE, null);
            }
            case RETURN -> {
                if (mc.currentScreen != null) return null;
                require(frozen.current() && review != null && !local.submitting(), "Stale controlled receipt");
                local.finish(frozen, true, true); // Explicitly a client-only interaction regression, not a server
                                                  // result.
                return next(Step.HIDDEN, null);
            }
            case COMPLETE -> {
                if (observed != null) {
                    var r = observed.result();
                    require(r.phase != Phase.CANCELLED && r.phase != Phase.FAILED, "Native build refused: " + r.detail);
                    if (r.phase != Phase.COMPLETE) return null;
                    require(r.placed == 1 && r.satisfied == 0 && r.total == 1, "No exact one-cell native commit");
                    log.addProperty("placed", r.placed);
                    log.addProperty("alreadySatisfied", r.satisfied);
                    log.addProperty("total", r.total);
                } else return null;
                if (mc.currentScreen != null || local.submitting() || !local.canRepeat() || !clientStone()) return null;
                check = onServer(() -> site.owned() && site.stone() && site.debited());
                return next(Step.HIDDEN, null);
            }
            case HIDDEN -> {
                if (!controlled && !check.isDone()) return null;
                if (!controlled) {
                    require(check.get(), "Server did not confirm one stone placed and one inventory stone debited");
                    if (mc.thePlayer.inventory.getStackInSlot(site.slot) != null) return null;
                    log.addProperty("survivalInventoryDebited", 1);
                    log.addProperty("serverCommitWitnessed", true);
                }
                if (frame == null || !frame.pickReady() || camera.pickFrame() == null || !dock.visible()) return null;
                require(
                    !local.active() && local.display() == null
                        && local.heldPreview(mc) == null
                        && local.worldDisplay(System.currentTimeMillis()) == null
                        && local.anchor() == null
                        && !local.locked()
                        && !local.submitting()
                        && local.completed() == 1
                        && local.canRepeat(),
                    "Projection was not parked exactly once");
                var drawn = MiaoVisonLiteRenderer.lastWorldRenderWitness();
                require(drawn == null || drawn.state != fixture, "Retired projection still rendered");
                if (!dock.face()
                    .enabled(Action.REPEAT) || ++frames < 3 || ms < 300) return null;
                log.addProperty("parkedInSameIso", true);
                return next(Step.REARM, "repeat-hidden");
            }
            case REARM -> {
                require(!local.active() && local.canRepeat(), "Projection reappeared without a repeat click");
                if (!click(frame, Action.REPEAT)) return null;
                return next(Step.VISIBLE, null);
            }
            case VISIBLE -> {
                if (frame == null || !frame.pickReady() || camera.pickFrame() == null) return null;
                // Leave the dock and give the rearmed, unlocked ghost a new cursor aim. Never lock or submit twice.
                pointer.gui(frame, frame.scaledWidth() * .48, frame.scaledHeight() * .48);
                require(
                    local.activeHeld() && local.display() == fixture
                        && !local.locked()
                        && !local.canRepeat()
                        && !local.submitting()
                        && local.completed() == 0
                        && mc.currentScreen == null
                        && local.freeze(HologramLocalPlacement.reviewOptions()) == null,
                    "Repeat reused the previous intent");
                var drawn = MiaoVisonLiteRenderer.lastWorldRenderWitness();
                if (drawn == null || drawn.state != fixture || drawn.lists == 0 || ++frames < 2) return null;
                log.addProperty("sameSourceRenderedUnlocked", true);
                if (!controlled) check = onServer(this::rollback);
                return next(Step.RESTORE, "repeat-visible");
            }
            case RESTORE -> {
                require(
                    local.display() == fixture && !local.locked() && !local.submitting() && !local.canRepeat(),
                    "Rearmed projection submitted or changed without user input");
                if (!controlled) {
                    if (!check.isDone()) return null;
                    require(check.get(), "Server rollback failed");
                    if (!clientEmpty()) return null;
                    restored = true;
                    log.addProperty("originalAirRestoredBothSides", true);
                }
                return next(Step.END, "repeatDone");
            }
            default -> throw new AssertionError(step);
        }
    }

    private boolean click(CameraFrame frame, Action action) throws Exception {
        if (!pressed) {
            if (frame == null || !frame.pickReady()
                || camera.pickFrame() == null
                || !dock.visible()
                || !dock.face()
                    .enabled(action))
                return false;
            pointer.dockPoint(frame, action);
            pointer.event(0, true, 0);
            require(WorldCameraHooks.pointerCaptured(), "Dock did not capture " + action);
            pressed = true;
            return false;
        }
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured(), "Stuck dock press for " + action);
        return true;
    }

    private String next(Step to, String shot) {
        step = to;
        started = System.nanoTime();
        pressed = false;
        frames = 0;
        return shot;
    }

    private static <T> CompletableFuture<T> onServer(Callable<T> action) {
        var result = new CompletableFuture<T>();
        ServerTaskScheduler.scheduleServerTask(() -> {
            try {
                result.complete(action.call());
            } catch (Exception ex) {
                result.completeExceptionally(ex);
            }
        });
        return result;
    }

    private Site selectSite() throws Exception {
        int dimension = 0; // Never create/load a dimension or a chunk for the probe.
        var world = server.worldServerForDimension(dimension);
        require(LabWorldPolicy.owns(world), "Not the disposable ISO world");
        for (Object value : server.getConfigurationManager().playerEntityList) {
            if (!(value instanceof EntityPlayerMP player) || !actor.equals(player.getUniqueID())
                || player.worldObj != world) continue;
            var pick = new Site(world, player);
            require(pick.owned(), "Expected the sole local host on the disposable save");
            int px = (int) Math.floor(player.posX), py = (int) Math.floor(player.posY),
                pz = (int) Math.floor(player.posZ);
            for (int h = 1; h <= 4; h++) {
                pick.at = new int[] { px + 3, py + h, pz };
                if (pick.safe()) return pick;
            }
            pick.reason = "No isolated empty site suitable for a one-stone survival build";
            return pick;
        }
        throw new IllegalStateException("Private host actor not found");
    }

    private final class Site {

        final WorldServer world;
        final EntityPlayerMP player;
        final Path save;
        int[] at;
        String reason = "";
        int slot = -1;
        ItemStack loan;

        Site(WorldServer world, EntityPlayerMP player) throws Exception {
            this.world = world;
            this.player = player;
            save = world.getSaveHandler()
                .getWorldDirectory()
                .toPath()
                .toRealPath();
            String run = System.getProperty("miaotest.host.runId", "");
            require(
                UUID.fromString(run)
                    .toString()
                    .equals(run)
                    && save.equals(
                        Paths.get(System.getProperty("miaotest.host.worldPath"))
                            .toRealPath())
                    && save.getFileName()
                        .toString()
                        .equals("MiaoHost-" + run),
                "Not the exact temporary host save");
            try (var input = Files
                .newBufferedReader(save.resolve(".miaotest-host-owner.json"), StandardCharsets.UTF_8)) {
                var marker = new JsonParser().parse(input)
                    .getAsJsonObject();
                require(
                    run.equals(
                        marker.get("runId")
                            .getAsString())
                        && save.getParent()
                            .equals(
                                Paths.get(
                                    marker.get("parent")
                                        .getAsString())
                                    .toRealPath()),
                    "Temporary save ownership marker mismatch");
            }
        }

        boolean owned() {
            return server.isServerRunning() && server.worldServerForDimension(0) == world
                && LabWorldPolicy.owns(world)
                && "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && player.worldObj == world
                && !player.isDead
                && player.getUniqueID()
                    .equals(actor)
                && player.getCommandSenderName()
                    .equals(server.getServerOwner())
                && server.getConfigurationManager().playerEntityList.size() == 1
                && server.getConfigurationManager().playerEntityList.contains(player);
        }

        boolean safe() {
            int x = at[0], y = at[1], z = at[2];
            // Exclude both the original and translated cathedral footprint, including a generous buffer.
            if (player.capabilities.isCreativeMode || !player.capabilities.allowEdit
                || y < 4
                || y > 248
                || x >= 135 && x <= 238 && z >= 146 && z <= 281
                || player.getDistanceSq(x + .5, y + .5, z + .5) > 64) return false;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                int bx = x + dx, by = y + dy, bz = z + dz;
                if (!world.blockExists(bx, by, bz) || world.getBlock(bx, by, bz) != Blocks.air
                    || world.getBlockMetadata(bx, by, bz) != 0
                    || world.getTileEntity(bx, by, bz) != null) return false;
            }
            return true;
        }

        // Supply, don't waive payment. Borrow just an empty non-hotbar slot and never change material settings.
        boolean lendStone() {
            if (!owned() || !safe()) return false;
            var settings = HologramMaterials.read(player.getHeldItem());
            if (!settings.main || settings.priority != 0) return false;
            ItemStack one = new ItemStack(Blocks.stone, 1, 0);
            for (ItemStack s : player.inventory.mainInventory) if (s != null && one.isItemEqual(s)) return false;
            for (int i = 9; i < player.inventory.mainInventory.length; i++) {
                if (player.inventory.getStackInSlot(i) != null) continue;
                slot = i;
                loan = one;
                player.inventory.setInventorySlotContents(i, loan);
                syncInventory();
                return true;
            }
            return false;
        }

        private void syncInventory() {
            player.inventory.markDirty();
            player.inventoryContainer.detectAndSendChanges();
        }

        boolean stocked() {
            return slot >= 0 && player.inventory.getStackInSlot(slot) == loan && loan.stackSize == 1;
        }

        boolean clientStocked() {
            ItemStack s = slot < 0 ? null : mc.thePlayer.inventory.getStackInSlot(slot);
            return s != null && s.stackSize == 1 && loan.isItemEqual(s) && ItemStack.areItemStackTagsEqual(loan, s);
        }

        boolean debited() {
            return slot >= 0 && player.inventory.getStackInSlot(slot) == null;
        }

        void releaseLoan() {
            if (slot < 0 || !owned() || debited()) return;
            require(stocked(), "Borrowed slot changed; refusing to erase a foreign stack");
            player.inventory.setInventorySlotContents(slot, null);
            syncInventory();
        }

        boolean stone() {
            return world.blockExists(at[0], at[1], at[2]) && world.getBlock(at[0], at[1], at[2]) == Blocks.stone
                && world.getBlockMetadata(at[0], at[1], at[2]) == 0
                && world.getTileEntity(at[0], at[1], at[2]) == null;
        }
    }

    private boolean clientEmpty() {
        int[] p = site.at;
        return mc.theWorld != null && mc.theWorld.blockExists(p[0], p[1], p[2])
            && mc.theWorld.getBlock(p[0], p[1], p[2]) == Blocks.air
            && mc.theWorld.getBlockMetadata(p[0], p[1], p[2]) == 0
            && mc.theWorld.getTileEntity(p[0], p[1], p[2]) == null;
    }

    private boolean clientStone() {
        int[] p = site.at;
        return mc.theWorld.getBlock(p[0], p[1], p[2]) == Blocks.stone
            && mc.theWorld.getBlockMetadata(p[0], p[1], p[2]) == 0;
    }

    private void installOneCell() throws Exception {
        String id = "local_" + UUID.randomUUID();
        var header = new JsonObject();
        header.addProperty("id", id);
        header.addProperty("name", "ISO repeat: one stone");
        header.addProperty("schema", 2);
        header.addProperty("controllerType", "area");
        header.addProperty("controllerId", -1);
        header.addProperty("controllerFacing", -1);
        header.addProperty("authorUuid", actor.toString());
        header.addProperty("authorName", mc.thePlayer.getCommandSenderName());
        header.addProperty("createdAt", 1L);
        var bytes = NativeBlueprintMigration
            .author(header, new JsonObject(), 1, new NativeBlueprintMigration.IndexedAuthoredCell() {

                public int coordinate(int n, int axis) {
                    return 0;
                }

                public int descriptor(int n) {
                    return 0;
                }

                public JsonObject at(int n) {
                    var cell = new JsonObject();
                    for (String key : new String[] { "x", "y", "z", "metadata", "damage" }) cell.addProperty(key, 0);
                    cell.addProperty("block", "minecraft:stone");
                    cell.addProperty("item", "minecraft:stone");
                    return cell;
                }
            }, () -> true).bytes;
        // No runtime catalog/store redirection. Only this run's newly allocated subdirectory is used.
        var catalog = new HologramClientLibrary(Files.createTempDirectory(site.save, "gtmb-iso-repeat-"));
        var directory = Files.createDirectories(catalog.directory());
        var staged = HologramNativeBlueprintStorage.prepareAuthoredSave(
            directory,
            id,
            bytes,
            HologramBlueprintArtifact.hash(bytes),
            NativeBlueprintPng.blankPreview(),
            () -> true);
        HologramNativeBlueprintStorage.activate(directory, staged, staged.revision, () -> true);
        var reader = new HologramLibraryClient();
        var source = reader.readSavedDisplaySource(id, catalog.savedDisplayPath(id), false, 0, 0);
        try (var definition = source.state.nativeViewport.geometry.definition()) {
            var point = definition.spatial()
                .atOrdinal(0);
            var origin = definition.frame();
            require(
                definition.spatial()
                    .size() == 1 && point.x == origin.anchorX
                    && point.y == origin.anchorY
                    && point.z == origin.anchorZ
                    && source.state.nativeViewport.placement != null
                    && "minecraft:stone".equals(source.state.nativeViewport.renderAt(point.x, point.y, point.z).wantId),
                "Refusing any source other than one stone at its own anchor");
            local.install(HologramLibraryClient.INSTANCE, source);
            fixture = local.display();
        }
    }

    // The normal native transaction may start and finish between render frames. Observe the real place event.
    public final class PlaceWitness {

        @SubscribeEvent
        public void placed(BlockEvent.PlaceEvent event) {
            if (!confirmed || site == null
                || site.world != event.world
                || site.player != event.player
                || event.x != site.at[0]
                || event.y != site.at[1]
                || event.z != site.at[2]) return;
            try {
                var own = exactAttempt();
                if (own != null) observed = own;
            } catch (ReflectiveOperationException ex) {
                observeError = ex.getClass()
                    .getSimpleName();
            }
        }
    }

    private static Object field(Class<?> owner, Object instance, String name) throws ReflectiveOperationException {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }

    private Attempt exactAttempt() throws ReflectiveOperationException {
        Object job = field(HologramClientNativePlacement.class, null, "active");
        if (job == null) return null;
        var intent = (HologramLocalPlacement.Submission) field(job.getClass(), job, "source");
        return intent.display() == fixture && frozen != null
            && intent.source() == frozen.source()
            && intent.lockGeneration() == frozen.lockGeneration() ? (Attempt) field(job.getClass(), job, "attempt")
                : null;
    }

    private boolean rollback() {
        require(site.owned() && observed != null && site.stone(), "Refusing to erase an unowned or changed cell");
        int[] p = site.at;
        return site.world.setBlockToAir(p[0], p[1], p[2]) && site.world.getBlock(p[0], p[1], p[2]) == Blocks.air;
    }

    @Override
    public void close() throws Exception {
        if (closed) return;
        closed = true;
        try {
            if (review != null && mc.currentScreen == review) mc.displayGuiScreen(null);
            var own = confirmed && !restored ? exactAttempt() : null;
            if (own != null) own.stop(); // Never cancel the global current task.
            if (fixture != null && local.display() == fixture) local.clear(); // Revoke only this probe's frozen intent.
            if (site != null && !restored) {
                onServer(() -> {
                    if (!site.owned()) return false;
                    try {
                        if (confirmed && site.stone()) {
                            require(
                                observed != null,
                                "Stone ownership unknown: leaving it for disposable-save teardown");
                            require(rollback(), "Aborted build could not restore the original air cell");
                        }
                        return true;
                    } finally {
                        site.releaseLoan();
                    }
                }).get(4, TimeUnit.SECONDS);
            }
        } finally {
            if (registered) MinecraftForge.EVENT_BUS.unregister(witness);
            try {
                pointer.close();
            } finally {
                mc.inGameHasFocus = oldFocus;
            }
        }
    }
}
