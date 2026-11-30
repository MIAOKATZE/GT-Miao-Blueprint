// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChunkCoordinates;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.mojang.authlib.GameProfile;

import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.util.MultiblockTooltipBuilder;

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
            requiresBuild();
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
        server.tick(Long.MAX_VALUE);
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

    private static void requiresBuild() throws IOException {
        var build = HologramStockNativeWire.Operation.BUILD;
        HologramStockNativeEntry.requireBuild(build);
        SimpleAssert.that(
            HologramNativeProjectionJob.allows(build, HologramStockNativeWire.Stage.CONTROLLER_ONLY)
                && HologramNativeProjectionJob.allows(build, HologramStockNativeWire.Stage.UNFORMED)
                && !HologramNativeProjectionJob.allows(build, HologramStockNativeWire.Stage.FORMED),
            "a formed controller is viewable but cannot start a BUILD job");
        for (var paused : new HologramStockNativeWire.Operation[] { HologramStockNativeWire.Operation.REPLACE,
            HologramStockNativeWire.Operation.DEMOLISH }) {
            SimpleAssert.that(
                !HologramNativeProjectionJob.allows(paused, HologramStockNativeWire.Stage.FORMED),
                "a formed controller cannot supply authorization for " + paused);
            try {
                HologramStockNativeEntry.requireBuild(paused);
                throw new AssertionError("native stock accepted a paused operation " + paused);
            } catch (IOException rejected) {
                SimpleAssert.eq("整机替换和整机拆除暂不可用。", rejected.getMessage(), "shared denial reason");
            }
        }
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
    public static final class AccessMachine extends MTEEnhancedMultiBlockBase<AccessMachine> {

        boolean allow;
        int accessReads;
        int formationReads;

        private AccessMachine() {
            super("gtmb_native_access_fixture");
        }

        public NBTTagCompound visitFormedStructure(BiConsumer<String, ChunkCoordinates> memberVisitor) {
            if (memberVisitor != null) throw new AssertionError("stock observation must never ask for members");
            formationReads++;
            var metadata = new NBTTagCompound();
            metadata.setInteger("main", 2);
            metadata.setLong("revision", 1);
            var channels = new NBTTagCompound();
            channels.setInteger("ore_center_sectors", 6);
            metadata.setTag("channels", channels);
            return metadata;
        }

        @Override
        public boolean isAccessAllowed(EntityPlayer player) {
            accessReads++;
            return allow;
        }

        @Override
        public IStructureDefinition<AccessMachine> getStructureDefinition() {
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
