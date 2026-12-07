// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.IOException;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.register.ProjectorRegistry;

/** Reloads the paid controller from its real persisted data, then observes the next player clicks. */
final class HologramDedicatedColdCenterAudit {

    private final WorldServer world;
    private final HologramDedicatedPaidTarget target;
    private final int[] anchor;
    private final String action;
    private final String run;
    private final long started = System.nanoTime();
    private final JsonObject ready = new JsonObject();
    private final com.google.gson.JsonArray replies = new com.google.gson.JsonArray();
    private final com.google.gson.JsonArray probeStarts = new com.google.gson.JsonArray();
    private long readyAfterReload;
    private int jobs;
    private boolean freshUnformed;

    HologramDedicatedColdCenterAudit(WorldServer world, EntityPlayerMP actor, HologramFourMachineWorldFixture fixture,
        HologramDedicatedPaidTarget target, HologramFormedStructure.Proof formed, String run, String action)
        throws Exception {
        this.world = world;
        this.target = target;
        this.anchor = fixture.anchor();
        this.run = run;
        this.action = action;
        require(
            formed != null && formed.configurationExact() && formed.portCount() == 4,
            "Missing original native formation");
        freshUnformed = "cold-unformed".equals(action);
        if (freshUnformed) {
            target.clear();
            target.stageController(fixture);
        } else {
            TileEntity original = world.getTileEntity(anchor[0], anchor[1], anchor[2]);
            require(
                original == target.machine()
                    .getBaseMetaTileEntity(),
                "Owned original tile changed");
            NBTTagCompound saved = new NBTTagCompound();
            original.writeToNBT(saved);
            original.onChunkUnload();
            world.removeTileEntity(anchor[0], anchor[1], anchor[2]);
            TileEntity restored = TileEntity.createAndLoadEntity(saved);
            require(
                restored != null && restored != original && restored.getClass() == original.getClass(),
                "Native controller could not be reloaded");
            world.setTileEntity(anchor[0], anchor[1], anchor[2], restored);
            world.markBlockForUpdate(anchor[0], anchor[1], anchor[2]);
            require(
                restored == target.machine()
                    .getBaseMetaTileEntity(),
                "Reloaded controller identity or facing differs");
        }
        ItemStack projector = new ItemStack(ProjectorRegistry.projector);
        actor.inventory.setInventorySlotContents(fixture.toolSlot(), projector);
        HologramService.initializeHeldProjectorIdentity(actor, world, fixture.toolSlot(), projector);
        actor.inventoryContainer.detectAndSendChanges();
        String toolId = projector.getTagCompound()
            .getString(HologramSessionKeys.TOOL_ID);
        require(!toolId.isEmpty(), "Missing fresh tool identity");
        ready.addProperty("freshToolId", toolId);
        ready.addProperty("runId", run);
        ready.addProperty(
            "actor",
            actor.getUniqueID()
                .toString());
        ready.addProperty("action", action);
        ready.add("anchor", new Gson().toJsonTree(anchor));
        ready.addProperty("metaId", target.metaId());
        ready.addProperty("slot", fixture.toolSlot());
        ready.addProperty("sourceMain", freshUnformed ? 1 : formed.main());
        ready.addProperty(
            "sourceSectors",
            freshUnformed ? 0
                : formed.channels()
                    .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL));
        ready.addProperty("formationRevision", freshUnformed ? 0 : formed.revision());
        ready.addProperty("expectedCells", freshUnformed ? 46_947 : HologramDedicatedPreviewSpec.CENTER.expectedCells);
        ready.addProperty("freshUnformedController", freshUnformed);
        ready.addProperty("reloadedNativeTile", !freshUnformed);
        sampleNative();
    }

    JsonObject ready() {
        return ready;
    }

    void observationStarted() {
        if (probeStarts.size() >= 64) return;
        var state = new JsonObject();
        try {
            var machine = target.machine();
            state.addProperty("formed", machine.mMachine);
            state.addProperty("structureChanged", machine.mStructureChanged);
            state.addProperty("sinceReloadNanos", System.nanoTime() - started);
            var recovery = Class.forName("com.miaokatze.gtsr.common.machine.recovery.GtsrStructureRecovery");
            var type = gregtech.api.metatileentity.implementations.MTEMultiBlockBase.class;
            state.addProperty(
                "recovering",
                (Boolean) recovery.getMethod("isRecovering", type)
                    .invoke(null, machine));
            state.addProperty(
                "unknown",
                (Boolean) recovery.getMethod("isUnknownStructurePause", type)
                    .invoke(null, machine));
            var proof = HologramFormedStructure.current(machine);
            state.addProperty("nativeRevision", proof.revision());
            state.addProperty("nativeMain", proof.main());
            state.addProperty(
                "nativeSectors",
                proof.channels()
                    .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL));
        } catch (Exception unavailable) {
            state.addProperty("nativeUnavailable", unavailable.toString());
        }
        probeStarts.add(state);
    }

    void replySubmitted(HologramStockNativeWire.Reply reply) {
        if (reply.phase() == HologramStockNativeWire.Phase.ACCEPTED) jobs++;
        if (reply.observation() == null || replies.size() >= 64) return;
        var sample = new JsonObject();
        sample.addProperty(
            "stage",
            reply.observation()
                .stage()
                .name());
        sample.addProperty("tick", world.getTotalWorldTime());
        sample.addProperty("sinceReloadNanos", System.nanoTime() - started);
        sample.addProperty(
            "request",
            reply.key()
                .request()
                .toString());
        replies.add(sample);
    }

    private void sampleNative() throws IOException {
        if (freshUnformed || readyAfterReload > 0) return;
        var machine = target.machine();
        if (!machine.mMachine) return;
        try {
            var proof = HologramFormedStructure.current(machine);
            if (proof.configurationExact() && proof.portCount() == 4
                && proof.main() == ready.get("sourceMain")
                    .getAsInt()
                && proof.channels()
                    .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL)
                    == ready.get("sourceSectors")
                        .getAsInt())
                readyAfterReload = System.nanoTime() - started;
        } catch (IOException recovering) {
            if (!"NATIVE_SITE_FORMATION_UNAVAILABLE".equals(recovering.getMessage())) throw recovering;
        }
    }

    void requirePendingHealthy() throws IOException {
        require(jobs == 0, "A read-only cold opening accepted a job");
        require(System.nanoTime() - started < 540_000_000_000L, "Timed out waiting for cold opening records");
        sampleNative();
    }

    JsonObject diagnostics() {
        var result = new JsonObject();
        result.add("setup", ready);
        result.add("starts", probeStarts);
        result.add("observations", replies);
        result.addProperty("readyAfterReloadNanos", readyAfterReload);
        result.addProperty("acceptedJobs", jobs);
        return result;
    }

    JsonObject verify(JsonObject client) throws Exception {
        requirePendingHealthy();
        require(
            run.equals(
                client.get("runId")
                    .getAsString())
                && ready.get("actor")
                    .equals(client.get("actor"))
                && action.equals(
                    client.get("action")
                        .getAsString())
                && ready.get("anchor")
                    .equals(client.get("anchor"))
                && client.get("passed")
                    .getAsBoolean(),
            "Cold client receipt does not belong to the prepared controller");
        require(freshUnformed ? !target.machine().mMachine : readyAfterReload > 0, "Native state did not settle");
        require(
            freshUnformed ? replies.size() == 0 && probeStarts.size() == 0
                : replies.size() >= 1 && probeStarts.size() >= 1,
            freshUnformed ? "Cold unformed opening unexpectedly triggered a server observation"
                : "No server observation was returned for the actual cold opening");
        var result = diagnostics();
        result.add("client", client);
        return result;
    }
}
