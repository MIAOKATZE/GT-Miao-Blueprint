// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChunkCoordinates;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;
import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.mojang.authlib.GameProfile;

import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.util.MultiblockTooltipBuilder;
import gregtech.common.tileentities.machines.multi.MTEAbstractMultiFurnace;

/** Native permission revocation and private ownership remain effective even for a capable creative actor. */
final class HologramNativeControllerAccessRegression {

    private HologramNativeControllerAccessRegression() {}

    static void run() {
        try {
            Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            var unsafe = (sun.misc.Unsafe) field.get(null);
            UUID actor = UUID.randomUUID();
            var player = (EntityPlayerMP) unsafe.allocateInstance(EntityPlayerMP.class);
            for (Field identity : Entity.class.getDeclaredFields()) if (identity.getType() == UUID.class) {
                identity.setAccessible(true);
                identity.set(player, actor);
            }
            for (Field profile : EntityPlayer.class.getDeclaredFields()) if (profile.getType() == GameProfile.class) {
                profile.setAccessible(true);
                profile.set(player, new GameProfile(actor, "NativeAccessActor"));
            }
            player.capabilities = new PlayerCapabilities();
            player.capabilities.allowEdit = true;
            var tile = (PrivateController) unsafe.allocateInstance(PrivateController.class);
            var machine = (AccessMachine) unsafe.allocateInstance(AccessMachine.class);
            machine.allow = true;
            machine.setBaseMetaTileEntity(tile);
            tile.locked = true;
            tile.setOwnerUuid(UUID.randomUUID());
            tile.setOwnerName("AnotherOwner");
            SimpleAssert.that(
                !HologramNativeProjectionJob.controllerAccessAllowed(player, tile, machine),
                "a non-owner cannot observe or operate a private controller");
            player.capabilities.isCreativeMode = true;
            SimpleAssert.that(
                !HologramNativeProjectionJob.controllerAccessAllowed(player, tile, machine),
                "creative capability cannot substitute for native private ownership");
            tile.setOwnerUuid(actor);
            SimpleAssert.that(
                HologramNativeProjectionJob.controllerAccessAllowed(player, tile, machine),
                "the matching owner UUID is accepted through the native controller access API");
            machine.allow = false;
            SimpleAssert.that(
                !HologramNativeProjectionJob.controllerAccessAllowed(player, tile, machine),
                "native isAccessAllowed denial overrides matching private ownership");
            machine.allow = true;
            tile.setOwnerUuid(UUID.randomUUID());
            tile.setOwnerName("NativeAccessActor");
            SimpleAssert.that(
                HologramNativeProjectionJob.controllerAccessAllowed(player, tile, machine),
                "the existing GT legacy owner-name fallback is preserved");
            tile.setOwnerName("AnotherOwner");
            tile.locked = false;
            SimpleAssert.that(
                HologramNativeProjectionJob.controllerAccessAllowed(player, tile, machine),
                "a native public controller does not impose private ownership");
            machine.allow = false;
            SimpleAssert.that(
                !HologramNativeProjectionJob.controllerAccessAllowed(player, tile, machine),
                "revoking native access also stops a previously accessible public controller");
            SimpleAssert.that(machine.accessReads >= 7, "every attempt consults the actual native access callback");
            pendingObservationOwnership(unsafe);
            progressCadence();
            cachedFormationOnly(machine);
            authoritativeObservation(tile);
            formedPieceTracking();
            centerPreviewBoundary(machine);
            centerCompactSnapshot();
            centerDifferenceFilters();
            stockOperationScope(machine);
        } catch (ReflectiveOperationException | IOException failure) {
            throw new AssertionError("native controller business access fixture", failure);
        }
    }

    private static void progressCadence() throws ReflectiveOperationException {
        var type = Class.forName("com.miaokatze.gtmb.hologram.HologramStockNativeServer$Owned");
        var create = type.getDeclaredConstructor(
            HologramWorkspace.ActionEndpoint.class,
            HologramStockNativeWire.Key.class,
            HologramStockNativeEntry.class);
        create.setAccessible(true);
        Object owner = create.newInstance(null, null, null);
        var progress = type.getDeclaredMethod("updateProgress", long.class, int.class, String.class);
        progress.setAccessible(true);
        long tick = HologramWorkBudget.serverTickSerial();
        SimpleAssert.eq(false, progress.invoke(owner, tick + 4, 1, ""), "pending progress waits for its window");
        SimpleAssert.eq(true, progress.invoke(owner, tick + 5, 2, ""), "one latest count is sent after five ticks");
        SimpleAssert.eq(false, progress.invoke(owner, tick + 10, 2, ""), "unchanged progress stays quiet");
        SimpleAssert.eq(true, progress.invoke(owner, tick + 10, 3, ""), "a changed count uses the open window");
        SimpleAssert.eq(false, progress.invoke(owner, tick + 11, 4, ""), "the next packet does not burst");
    }

    /** Exercise the existing inbox's ownership boundaries without constructing or checking a live world. */
    @SuppressWarnings("unchecked")
    private static void pendingObservationOwnership(sun.misc.Unsafe unsafe) throws ReflectiveOperationException {
        var server = new HologramStockNativeServer(
            (endpoint, reply) -> {
                throw new AssertionError("an invalid endpoint must not receive an observation reply");
            });
        var gateField = HologramStockNativeServer.class.getDeclaredField("requests");
        gateField.setAccessible(true);
        var gate = (HologramRequestGate) gateField.get(server);
        var inboxField = HologramStockNativeServer.class.getDeclaredField("inbox");
        inboxField.setAccessible(true);
        var inbox = (java.util.ArrayDeque<Object>) inboxField.get(server);
        var waitingType = Class.forName("com.miaokatze.gtmb.hologram.HologramStockNativeServer$Waiting");
        var create = waitingType.getDeclaredConstructor(
            HologramWorkspace.ActionEndpoint.class,
            HologramStockNativeWire.Request.class,
            HologramRequestGate.Lease.class,
            HologramNativeProjectionJob.TargetOffer.class);
        create.setAccessible(true);
        var ownedObservation = waitingType.getDeclaredField("observation");
        ownedObservation.setAccessible(true);
        var endpoint = (HologramWorkspace.ActionEndpoint) unsafe
            .allocateInstance(HologramWorkspace.ActionEndpoint.class);
        var actor = HologramWorkspace.ActionEndpoint.class.getDeclaredField("actor");
        actor.setAccessible(true);
        actor.set(endpoint, UUID.randomUUID());
        for (boolean reset : new boolean[] { false, true }) {
            var lease = gate.acquire(new Object());
            var waiting = create.newInstance(endpoint, null, lease, null);
            var pending = (HologramNativeProjectionJob.Observation) unsafe
                .allocateInstance(HologramNativeProjectionJob.Observation.class);
            ownedObservation.set(waiting, pending);
            inbox.addLast(waiting);
            SimpleAssert.eq(1, gate.size(), "a sliced observation retains its ingress capacity until it terminates");
            if (reset) server.reset();
            else server.tick(Long.MAX_VALUE);
            SimpleAssert.that(
                inbox.isEmpty() && gate.size() == 0 && !lease.active(),
                "disconnect and reset both release pending observation ingress ownership");
            try {
                pending.advance(Long.MAX_VALUE);
                throw new AssertionError("retired observation resumed");
            } catch (java.io.IOException expected) {}
            pending.close();
            lease.close();
            SimpleAssert.eq(0, gate.size(), "repeated terminal cleanup does not release another request's capacity");
        }
        var delayed = (HologramNativeProjectionJob.Observation) unsafe
            .allocateInstance(HologramNativeProjectionJob.Observation.class);
        var deadline = delayed.getClass()
            .getDeclaredField("nextCheck");
        deadline.setAccessible(true);
        long now = HologramWorkBudget.serverTickSerial();
        deadline.setLong(delayed, now + 10);
        SimpleAssert.that(!delayed.readyAt(now + 9) && delayed.readyAt(now + 10), "native retry uses server ticks");
        var sleepingLease = gate.acquire(new Object());
        var sleeping = create.newInstance(endpoint, null, sleepingLease, null);
        ownedObservation.set(sleeping, delayed);
        inbox.add(sleeping);
        var otherLease = gate.acquire(new Object());
        inbox.add(create.newInstance(endpoint, null, otherLease, null));
        server.tick(Long.MAX_VALUE);
        SimpleAssert.that(
            inbox.size() == 1 && inbox.peek() == sleeping && sleepingLease.active() && !otherLease.active(),
            "one waiting controller leaves unrelated requests runnable");
        server.release(endpoint);
        SimpleAssert
            .that(inbox.isEmpty() && !sleepingLease.active(), "disconnect retires a sleeping request immediately");
        server.reset();
    }

    private static void cachedFormationOnly(AccessMachine machine) throws IOException {
        var state = HologramFormedStructure.current(machine);
        SimpleAssert.eq(2, state.main(), "cached metadata supplies the tier");
        SimpleAssert.eq(
            6,
            state.channels()
                .getInteger("ore_center_sectors"),
            "cached metadata supplies the channels");
        SimpleAssert.eq(1, machine.formationReads, "one null-visitor call is enough to read formation metadata");
    }

    private static void authoritativeObservation(BaseMetaTileEntity controller) throws IOException {
        var machine = new AccessMachine();
        machine.setBaseMetaTileEntity(controller);
        machine.mStartUpCheck = 20;
        SimpleAssert.eq(
            null,
            HologramFormedStructure.observe(controller, machine),
            "an unchecked restored controller cannot be treated as unformed");
        SimpleAssert.eq(0, machine.formationReads, "startup does not query a provider without a formed check");

        machine.mStartUpCheck = -1;
        machine.mStructureChanged = true;
        SimpleAssert.eq(
            null,
            HologramFormedStructure.observe(controller, machine),
            "a dirty provider may have a separate native review when the GT startup timer is over");
        var ordinary = new FixtureMachine<>();
        ordinary.mStartUpCheck = -1;
        ordinary.mStructureChanged = true;
        ordinary.mUpdate = 2;
        SimpleAssert.eq(
            null,
            HologramFormedStructure.observe(controller, ordinary),
            "a scheduled GT recheck leaves the formation pending");
        ordinary.mUpdate = -1;
        var dirty = HologramFormedStructure.observe(controller, ordinary);
        SimpleAssert.that(
            dirty.stage() == Stage.UNKNOWN && HologramFormedStructure.WAITING.equals(dirty.reason()),
            "a dirtied bit with no native check scheduled closes the observation with a clear reason");
        machine.mStructureChanged = false;
        var unformed = HologramFormedStructure.observe(controller, machine);
        SimpleAssert.eq(Stage.UNFORMED, unformed.stage(), "a confirmed unformed controller can open construction");
        SimpleAssert.that(
            unformed.settings()
                .hasNoTags(),
            "unformed status does not publish guessed geometry");

        machine.mMachine = true;
        machine.proofPending = true;
        SimpleAssert.eq(
            null,
            HologramFormedStructure.observe(controller, machine),
            "a formed controller may still be waiting for a native layout");
        machine.proofPending = false;
        int readsBefore = machine.formationReads;
        var exact = HologramFormedStructure.observe(controller, machine);
        SimpleAssert.eq(Stage.FORMED, exact.stage(), "an exact provider confirms formation");
        SimpleAssert.eq(readsBefore + 1, machine.formationReads, "exact provider only supplies cached settings");
        SimpleAssert.that(
            exact.settings()
                .getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS)
                && exact.settings()
                    .getLong(HologramStockNativeWire.FORMATION_REVISION) == 1
                && exact.settings()
                    .getBoolean(HologramStockNativeWire.FORMED_REPLACEMENT_SUPPORTED)
                && !exact.settings()
                    .hasKey(HologramStockNativeWire.FORMED_PIECES),
            "exact provider keeps its main and channels without collecting pieces");

        machine.formationDefinition = StructureDefinition.<AccessMachine>builder()
            .addShape("ring", new String[][] { { "C" } })
            .addElement('C', StructureUtility.ofBlock(Blocks.stone, 0))
            .build();
        var inexact = HologramFormedStructure.observe(controller, machine);
        SimpleAssert.eq(Stage.FORMED, inexact.stage(), "an inexact but proved layout remains formed");
        var settings = inexact.settings();
        var pieces = settings.getTagList(HologramStockNativeWire.FORMED_PIECES, 10);
        SimpleAssert.that(
            settings.getBoolean(HologramStockNativeWire.FORMED_READ_ONLY)
                && settings.getBoolean(HologramStockNativeWire.FORMED_DEMOLITION_SUPPORTED)
                && !settings.getBoolean(HologramStockNativeWire.FORMED_REPLACEMENT_SUPPORTED)
                && !settings.getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS)
                && settings.getInteger("main") == 2
                && settings.getCompoundTag("channels")
                    .getInteger("casing") == 4
                && !settings.getCompoundTag("channels")
                    .hasKey("ore_center_sectors")
                && pieces.tagCount() == 2
                && pieces.getCompoundTagAt(0)
                    .getInteger("c") == 5
                && pieces.getCompoundTagAt(1)
                    .getInteger("c") == 10,
            "the observation keeps the actual piece order and anchors while the template remains read-only");

        machine.proofChangedDuringVisit = true;
        SimpleAssert.eq(
            null,
            HologramFormedStructure.observe(controller, machine),
            "a changed provider revision cannot publish a mixed formation");
        machine.proofChangedDuringVisit = false;
        machine.invalidProof = true;
        var unavailable = HologramFormedStructure.observe(controller, machine);
        SimpleAssert.that(
            unavailable.stage() == Stage.FORMED && HologramFormedStructure.UNAVAILABLE.equals(unavailable.reason())
                && !unavailable.settings()
                    .hasKey(HologramStockNativeWire.FORMED_PIECES),
            "an invalid native proof denies the view without falling back to a default target");
    }

    private static void formedPieceTracking() {
        var tracker = new HologramFormedStructure.Tracker();
        var facing = ExtendedFacing.NORTH_NORMAL_NONE;
        SimpleAssert.that(tracker.pieces(facing) == null && !tracker.checked(), "wait for the first native check");
        tracker.begin();
        tracker.checked("front", 2, 3, 0);
        tracker.checked("front", 2, 3, 0);
        tracker.checked("ring", 2, 3, 5);
        tracker.checked("ring", 2, 3, 10);
        SimpleAssert.eq(null, tracker.pieces(facing), "an unfinished check cannot arm a demolition");
        tracker.finish(true, facing);
        var formed = tracker.pieces(facing);
        long first = tracker.revision(facing);
        SimpleAssert.that(first > 0, "completed piece sets have a positive formation version");
        SimpleAssert.eq(3, formed.size(), "repeated piece names with distinct anchors keep distinct members");
        tracker.begin();
        for (var piece : formed) tracker.checked(piece.name(), piece.a(), piece.b(), piece.c());
        tracker.finish(true, facing);
        SimpleAssert.that(formed == tracker.pieces(facing), "ordinary rechecks keep an equivalent formation current");
        SimpleAssert.eq(first, tracker.revision(facing), "ordinary rechecks retain the formation version");
        SimpleAssert
            .eq(null, tracker.pieces(ExtendedFacing.SOUTH_NORMAL_NONE), "pieces are pinned to the checked facing");
        tracker.begin();
        for (var piece : formed) tracker.checked(piece.name(), piece.a(), piece.b(), piece.c());
        tracker.finish(true, ExtendedFacing.SOUTH_NORMAL_NONE);
        long rotated = tracker.revision(ExtendedFacing.SOUTH_NORMAL_NONE);
        SimpleAssert.that(
            rotated > first && tracker.revision(facing) == 0,
            "changing only the native facing publishes a new version and retires the old orientation");
        tracker.begin();
        tracker.checked("front", 2, 3, 0);
        tracker.finish(false, facing);
        SimpleAssert.eq(null, tracker.pieces(facing), "failed native formation drops all admitted pieces");
        SimpleAssert.eq(0L, tracker.revision(facing), "an unproved structure has no published version");
        tracker.begin();
        for (var piece : formed) tracker.checked(piece.name(), piece.a(), piece.b(), piece.c());
        tracker.finish(true, facing);
        SimpleAssert.that(tracker.revision(facing) > rotated, "reformation invalidates old observations");
    }

    private static void centerPreviewBoundary(AccessMachine machine) throws IOException {
        var channels = new NBTTagCompound();
        channels.setInteger(HologramCenterRebuildPreview.SECTORS, 6);
        var exact = new HologramFormedStructure.Proof(4, channels, 71, 7, true, new NBTTagCompound(), 0);
        SimpleAssert.that(HologramCenterRebuildPreview.eligible(exact), "six proved sectors with a port count");
        SimpleAssert.eq(
            0L,
            HologramCenterRebuildPreview.sourceRevision(machine, exact),
            "a different machine class cannot advertise the preview");
        var gapped = new HologramFormedStructure.Proof(4, channels, 72, 7, false, new NBTTagCompound(), 0);
        SimpleAssert.that(!HologramCenterRebuildPreview.eligible(gapped), "unconfirmed native layout has no preview");
        var overLimit = new HologramFormedStructure.Proof(4, channels, 72, 65, true, new NBTTagCompound(), 0);
        SimpleAssert.that(!HologramCenterRebuildPreview.eligible(overLimit), "the native center limit is 64 ports");
        channels.setInteger(HologramCenterRebuildPreview.SECTORS, 5);
        var five = new HologramFormedStructure.Proof(4, channels, 73, 7, true, new NBTTagCompound(), 0);
        SimpleAssert.that(
            !HologramCenterRebuildPreview.eligible(five),
            "five proved sectors do not expose a six to five preview");

        var ports = new NBTTagCompound();
        ports.setInteger("centerRebuildSourcePortCount", 4);
        SimpleAssert
            .that(!HologramCenterRebuildPreview.validKnownPorts(ports), "the public-port list must be explicit");
        var listed = new net.minecraft.nbt.NBTTagList();
        ports.setTag(HologramCenterRebuildPreview.KNOWN_PORTS, listed);
        ports.setInteger("centerRebuildSourcePortCount", 65);
        SimpleAssert
            .that(!HologramCenterRebuildPreview.validKnownPorts(ports), "read-only wire refuses an excessive count");
        ports.setInteger("centerRebuildSourcePortCount", 4);
        SimpleAssert.that(
            HologramCenterRebuildPreview.validKnownPorts(ports),
            "a formed proof can retain an installed count even when public identities are unavailable");
        listed.appendTag(new NBTTagCompound());
        SimpleAssert.that(!HologramCenterRebuildPreview.validKnownPorts(ports), "invalid native port row is rejected");

        var options = new NBTTagCompound();
        options.setLong(HologramStockNativeWire.CENTER_REBUILD_SOURCE_REVISION, 71);
        var projection = new HologramStockNativeWire.Projection(
            1,
            HologramStockNativeWire.Operation.REPLACE,
            Collections.emptyMap(),
            Collections.emptyList(),
            0,
            18,
            options);
        var request = HologramStockNativeWire.Confirmation.projection(
            new HologramStockNativeWire.Key(UUID.randomUUID(), 1),
            0,
            UUID.randomUUID(),
            0,
            80,
            0,
            2,
            0,
            0,
            1,
            false,
            false,
            0,
            projection);
        var decoded = HologramStockNativeWire.readRequest(HologramStockNativeWire.prepare(request));
        SimpleAssert.that(
            decoded != null && decoded.command() == HologramStockNativeWire.Command.PREPARE,
            "a clicked comparison uses a read-only PREPARE round trip");
        SimpleAssert.that(
            !request.valid(HologramStockNativeWire.Command.PROBE)
                && !request.valid(HologramStockNativeWire.Command.BEGIN),
            "the selection cannot be replayed as PROBE or BEGIN");
    }

    static void centerCompactSnapshot() throws IOException {
        var proof = new NBTTagCompound();
        proof.setLong(HologramStockNativeWire.CENTER_REBUILD_SOURCE_REVISION, 71L);
        var metadata = HologramCenterRebuildPreview.snapshotMetadata(proof);
        var snapshot = new HologramNativeTargetSnapshot(18, -27, 80, 51);
        // The encoded descriptor uses registry names. This round trip does not need a game registry.
        snapshot.append(
            new HologramControllerTarget.Cell(
                -24,
                82,
                42,
                3,
                2,
                -9,
                "",
                "minecraft:stone",
                0,
                0,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                false,
                false,
                "center_remove",
                "block",
                "block",
                "block",
                "",
                -1,
                -1,
                null,
                null,
                -1,
                true,
                HologramControllerTarget.TargetKind.MATERIAL));
        var packed = snapshot
            .finish(metadata, new HologramNativeMaterialDelta.Summary(Collections.emptyList(), 0, 0, 0, 0, 0, 0));
        HologramSnapshotPalette.validate(packed);
        var bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(packed, bytes);
        var raw = CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        var restored = HologramSnapshotPalette.admit(raw, 1 << 20, 1L << 20);
        var row = HologramSnapshotPalette.compactSource(restored)
            .row(0);
        SimpleAssert.that(
            restored.getBoolean("centerRebuildPreview") && !restored.getBoolean("nativeTargetReady")
                && !restored.getBoolean("nativeExecutionSupported")
                && restored.getLong(HologramStockNativeWire.CENTER_REBUILD_SOURCE_REVISION) == 71L,
            "compact geometry remains a read-only preview after the actual compressed NBT round trip");
        SimpleAssert.that(
            restored.hasKey("x", 3) && restored.hasKey("y", 3)
                && restored.hasKey("z", 3)
                && row.getInteger("x") == -24
                && row.getInteger("y") == 82
                && row.getInteger("z") == 42
                && row.getString("wantId")
                    .equals("minecraft:stone")
                && row.getString("status")
                    .equals("center_remove")
                && row.getBoolean("localObservationMissing"),
            "compact header restores the row at a nonzero signed world anchor");
        raw.setString("y", "80");
        try {
            HologramSnapshotPalette.admit(raw, 1 << 20, 1L << 20);
            throw new AssertionError("compact admission must reject a mistyped anchor axis");
        } catch (IOException expected) {
            SimpleAssert.eq("snapshot compact anchor type", expected.getMessage(), "typed compact anchor");
        }
    }

    static void centerDifferenceFilters() throws IOException {
        var header = new NBTTagCompound();
        header.setInteger("x", -27);
        header.setInteger("y", 80);
        header.setInteger("z", 51);
        var statuses = new String[] { "center_remove", "center_add", "center_change" };
        var groups = new int[] { 25154, 1003, 502 };
        var builder = new HologramSnapshotPalette.CompactBuilder(header, 26660);
        int coordinate = 1;
        for (int group = 0; group < groups.length; group++) {
            var row = new NBTTagCompound();
            row.setString("status", statuses[group]);
            // Deliberately use an unknown-port descriptor in one group. That marker cannot consume its change type.
            if (group == 0) row.setBoolean("localObservationMissing", true);
            int descriptor = builder.addDescriptor(row);
            for (int i = 0; i < groups[group]; i++, coordinate++)
                builder.add(coordinate & 255, coordinate >> 8, 0, descriptor);
        }
        var anchor = new NBTTagCompound();
        anchor.setBoolean("anchor", true);
        anchor.setString("status", "center_keep");
        builder.add(0, 0, 0, builder.addDescriptor(anchor));
        var packed = builder.finish();
        HologramSnapshotPalette.validate(packed);
        var source = HologramSnapshotPalette.compactSource(packed);
        var sequence = new int[] { 0, 1, 2, 3, 0 };
        var expected = new int[] { 26660, 25155, 1004, 503, 26660 };
        for (int step = 0; step < sequence.length; step++) {
            int visible = 0;
            for (int i = 0; i < source.size(); i++) {
                var row = source.descriptor(i);
                if (HologramCenterRebuildPreview
                    .showsDifference(sequence[step], row.getBoolean("anchor"), row.getString("status"))) visible++;
            }
            SimpleAssert.eq(expected[step], visible, "compact center render filter " + sequence[step]);
        }
        SimpleAssert.that(
            source.descriptor(0)
                .getBoolean("localObservationMissing")
                && source.descriptor(0)
                    .getString("status")
                    .equals("center_remove"),
            "unknown port marker is independent of the removed template class");
    }

    private static void stockOperationScope(AccessMachine machine) throws IOException {
        var build = HologramStockNativeWire.Operation.BUILD;
        var replace = HologramStockNativeWire.Operation.REPLACE;
        var demolish = HologramStockNativeWire.Operation.DEMOLISH;
        SimpleAssert.that(
            HologramStockNativeEntry.acceptedOperation(build) && HologramStockNativeEntry.acceptedOperation(replace)
                && HologramStockNativeEntry.acceptedOperation(demolish),
            "stock intake recognizes building, replacement and whole-machine demolition");
        SimpleAssert.that(
            HologramNativeProjectionJob.allows(build, HologramStockNativeWire.Stage.CONTROLLER_ONLY)
                && HologramNativeProjectionJob.allows(build, HologramStockNativeWire.Stage.UNFORMED)
                && !HologramNativeProjectionJob.allows(build, HologramStockNativeWire.Stage.FORMED),
            "a formed controller is viewable but cannot start a BUILD job");
        machine.setCoilLevel(HeatingCoilLevel.MV);
        machine.mMachine = false;
        SimpleAssert
            .eq(0, HologramFormedStructure.coilSetting(machine), "an unformed machine supplies no coil setting");
        machine.mMachine = true;
        SimpleAssert.that(
            HologramFormedStructure.coilSetting(machine) == 2 && HologramNativeProjectionJob.allows(replace, machine)
                && HologramNativeProjectionJob.allows(demolish, machine),
            "stock intake reads the shared furnace tier and offers both actions without visiting members");
        var channel = gregtech.common.misc.GTStructureChannels.HEATING_COIL.get();
        var request = new HologramStockNativeWire.Key(UUID.randomUUID(), 1);
        coilOptionMatchesProjectionAndCharge(request, channel, replace);
        SimpleAssert.that(!HologramCoilTiers.valid(64), "only real native coil tiers can prepare replacement");
    }

    private static void coilOptionMatchesProjectionAndCharge(HologramStockNativeWire.Key request, String channel,
        HologramStockNativeWire.Operation replace) throws IOException {
        var definition = com.gtnewhorizon.structurelib.structure.StructureDefinition.<Object>builder()
            .addShape("main", new String[][] { { "A" } })
            .addElement(
                'A',
                com.gtnewhorizon.structurelib.structure.StructureUtility.withChannel(
                    channel,
                    com.gtnewhorizon.structurelib.structure.StructureUtility
                        .ofBlock(net.minecraft.init.Blocks.stone, 0)))
            .build();
        var options = HologramCapabilities.describeNative(new Object(), null, null, definition)
            .toNBT()
            .getCompoundTagAt(1)
            .getTagList("options", 10);
        SimpleAssert.eq(
            HologramCoilTiers.count() + 1,
            options.tagCount(),
            "Any native heating element offers inheritance and every registered coil tier");
        int mvSignal = options.getCompoundTagAt(2)
            .getInteger("value");
        var projection = new HologramStockNativeWire.Projection(
            1,
            replace,
            Collections.singletonMap(channel, mvSignal),
            Collections.emptyList(),
            0,
            1);
        var confirmation = HologramStockNativeWire.Confirmation
            .projection(request, 0, UUID.randomUUID(), 0, 0, 0, 2, 0, 0, 1, false, false, 0, projection);
        var prepared = HologramStockNativeWire.readRequest(HologramStockNativeWire.prepare(confirmation));
        var candidate = HologramCoilTiers.level(
            prepared.confirmation()
                .projection()
                .channels()
                .get(channel));
        SimpleAssert.eq(HeatingCoilLevel.MV, candidate, "The native MV button selects the projected native coil tier");
        int metadata = HologramCoilTiers.metadata(candidate);
        SimpleAssert.eq(
            HeatingCoilLevel.MV,
            gregtech.common.blocks.BlockCasings5.getCoilHeatFromDamage(metadata),
            "The server uses the exact native metadata belonging to that tier");
        // The offline registry has no real GT coil block. Use registered metadata-bearing items to exercise the real
        // projection and payment ledger, after proving the native setting and metadata independently above.
        var carrier = Blocks.wool;
        var old = HologramBlockIdentity.materialStack(carrier, HologramCoilTiers.metadata(HeatingCoilLevel.LV));
        var next = HologramBlockIdentity.materialStack(carrier, metadata);
        var row = new HologramNativeTargetPlan.Cell(
            1,
            0,
            0,
            carrier,
            metadata,
            next,
            -1,
            null,
            null,
            null,
            null,
            false);
        var delta = new HologramNativeMaterialDelta.Builder();
        delta.change(false, carrier, old, -1, HologramBlockIdentity.key(carrier, metadata), carrier, next, -1, 16);
        for (int count = 0; count < 16; count++) delta.addExecutionMaterial(false, row.executionMaterial());
        var recorded = delta.seal();
        var quote = recorded.forOperation(replace);
        SimpleAssert.that(
            quote.exchanges() == 16 && quote.rows()
                .stream()
                .anyMatch(
                    material -> material.sample()
                        .isItemEqual(next) && material.required() == 16
                        && material.recovered() == 0)
                && quote.rows()
                    .stream()
                    .anyMatch(
                        material -> material.sample()
                            .isItemEqual(old) && material.required() == 0
                            && material.recovered() == 16),
            "The material review consumes sixteen of the projected tier and returns sixteen of the installed tier");
        var payment = recorded.maximumPayment(16);
        SimpleAssert.that(
            payment != null && payment.size() == 1
                && payment.get(0)
                    .isItemEqual(next)
                && payment.get(0).stackSize == 16,
            "Payment uses the exact metadata and count of the projected coil row");
    }

    private static final class PrivateController extends BaseMetaTileEntity {

        boolean locked;

        @Override
        public boolean privateAccess() {
            return locked;
        }
    }

    // Access contracts do not require a real machine shape. Loading EBF here would initialize its static
    // definition before the offline casing registry is prepared and poison later EBF fixtures in this JVM.
    public static final class AccessMachine extends FixtureMachine<AccessMachine> {

        boolean allow;
        int accessReads;
        int formationReads;
        boolean proofPending, proofChangedDuringVisit, invalidProof;
        IStructureDefinition<AccessMachine> formationDefinition;

        public NBTTagCompound visitFormedStructure(BiConsumer<String, ChunkCoordinates> memberVisitor) {
            formationReads++;
            if (proofPending) return null;
            if (memberVisitor != null) {
                if (formationDefinition == null) throw new AssertionError("exact observations must not visit pieces");
                memberVisitor.accept("ring", new ChunkCoordinates(2, 3, 5));
                memberVisitor.accept("ring", new ChunkCoordinates(2, 3, 10));
            }
            var metadata = new NBTTagCompound();
            metadata.setInteger("main", 2);
            metadata.setLong("revision", invalidProof ? 0 : memberVisitor != null && proofChangedDuringVisit ? 2 : 1);
            var channels = new NBTTagCompound();
            if (formationDefinition == null) channels.setInteger("ore_center_sectors", 6);
            else channels.setInteger("casing", 4);
            metadata.setTag("channels", channels);
            if (formationDefinition != null) metadata.setBoolean("configurationExact", false);
            return metadata;
        }

        @Override
        public boolean isAccessAllowed(EntityPlayer player) {
            accessReads++;
            return allow;
        }

        @Override
        public IStructureDefinition<AccessMachine> getStructureDefinition() {
            return formationDefinition == null ? super.getStructureDefinition() : formationDefinition;
        }
    }

    private static class FixtureMachine<T extends FixtureMachine<T>> extends MTEAbstractMultiFurnace<T> {

        FixtureMachine() {
            super("gtmb_native_access_fixture");
        }

        @Override
        public IStructureDefinition<T> getStructureDefinition() {
            throw new AssertionError("access validation must not inspect a structure definition");
        }

        @Override
        public void construct(ItemStack trigger, boolean hints) {
            throw new AssertionError("access validation must not construct a structure");
        }

        @Override
        protected MultiblockTooltipBuilder createTooltip() {
            throw new AssertionError("access validation must not create a tooltip");
        }

        @Override
        public IMetaTileEntity newMetaEntity(IGregTechTileEntity tile) {
            throw new AssertionError("access validation must not create a replacement controller");
        }

        @Override
        public ITexture[] getTexture(IGregTechTileEntity tile, ForgeDirection side, ForgeDirection front, int color,
            boolean active, boolean redstone) {
            throw new AssertionError("access validation must not resolve controller textures");
        }
    }
}
