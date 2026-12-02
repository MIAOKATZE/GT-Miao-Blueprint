// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;

import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Holds the formed fixture after payment while the remote client proves the explicit preview. */
final class HologramDedicatedFormedCenterAudit {

    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final HologramDedicatedPaidTarget paidTarget;
    private final MTEEnhancedMultiBlockBase<?> controller;
    private final HologramFormedStructure.Proof proof;
    private final LongOpenHashSet positions;
    private final NBTTagCompound ledger;
    private final JsonObject ready = new JsonObject();
    private final long started;
    private int worldWrites, acceptedJobs;

    HologramDedicatedFormedCenterAudit(WorldServer world, EntityPlayerMP actor, HologramFourMachineWorldFixture fixture,
        HologramDedicatedPaidTarget paidTarget, HologramFormedStructure.Proof proof, String run) throws Exception {
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        this.paidTarget = paidTarget;
        this.proof = proof;
        controller = paidTarget.machine();
        require(
            proof != null && proof.configurationExact() && proof.main() == 6 && proof.portCount() == 4,
            "Server must arm the exact native six-sector formation with real stock ports");
        positions = paidTarget.formedPreviewPositions();
        ledger = ledger();
        ready.addProperty("runId", run);
        ready.addProperty(
            "actor",
            actor.getUniqueID()
                .toString());
        ready.add("anchor", new Gson().toJsonTree(fixture.anchor()));
        ready.addProperty("slot", fixture.toolSlot());
        ready.addProperty("metaId", paidTarget.metaId());
        ready.addProperty("sourceMain", proof.main());
        ready.addProperty(
            "sourceSectors",
            proof.channels()
                .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL));
        ready.addProperty("formationRevision", proof.revision());
        ready.add("knownPorts", paidTarget.formedPreviewBoundPorts());
        started = System.nanoTime();
    }

    JsonObject ready() {
        return ready;
    }

    void worldWrite(World observed, int x, int y, int z) {
        if (observed == world && positions.contains(CoordinatePacker.pack(x, y, z))) worldWrites++;
    }

    void secondJobAccepted() {
        acceptedJobs++;
    }

    void requirePendingHealthy() {
        require(worldWrites == 0 && acceptedJobs == 0, "Preview is not read-only: " + diagnostics());
        require(System.nanoTime() - started < 240_000_000_000L, "Timed out waiting for the formed preview receipt");
    }

    JsonObject diagnostics() {
        var result = new JsonObject();
        result.addProperty("formationRevision", proof.revision());
        result.addProperty("worldWrites", worldWrites);
        result.addProperty("watchedCells", positions.size());
        result.addProperty("acceptedJobs", acceptedJobs);
        return result;
    }

    JsonObject verify(JsonObject client) throws Exception {
        requirePendingHealthy();
        require(
            client.get("runId")
                .equals(ready.get("runId"))
                && client.get("actor")
                    .equals(ready.get("actor"))
                && client.get("anchor")
                    .equals(ready.get("anchor"))
                && client.get("formationRevision")
                    .getAsLong() == proof.revision()
                && client.get("sourceSectors")
                    .getAsInt() == 6
                && client.get("previewSectors")
                    .getAsInt() == 5
                && client.get("nativeRightClick")
                    .getAsBoolean()
                && client.get("nativeFormedProbe")
                    .getAsBoolean()
                && client.get("previewRequestBeforeInput")
                    .getAsInt() == 0
                && client.get("previewRequests")
                    .getAsInt() == 1
                && client.get("businessBegins")
                    .getAsInt() == 0
                && client.get("previewDrawn")
                    .getAsBoolean()
                && !client.get("serverGeometrySnapshot")
                    .getAsBoolean()
                && !client.get("confirmAvailable")
                    .getAsBoolean()
                && client.get("renderedDifferenceCells")
                    .getAsInt() == 26_659
                && client.get("defaultSixVisibleCells")
                    .getAsInt() == HologramDedicatedPreviewSpec.CENTER.expectedCells
                && client.getAsJsonArray("filterFrames")
                    .size() == 4
                && client.getAsJsonArray("knownPorts")
                    .size() == proof.portCount()
                && client.get("unknownActualPorts")
                    .getAsInt() == 0
                && client.get("screenDismissed")
                    .getAsBoolean(),
            "Missing original preview and dismissal evidence");
        require(
            paidTarget.machine() == controller && proof.sameFormation(HologramFormedStructure.current(controller)),
            "The native center/controller formation changed during preview");
        require(
            ready.get("knownPorts")
                .equals(paidTarget.formedPreviewBoundPorts()),
            "The controller's actual bound native ports changed during preview");
        paidTarget.verifyFormedPreviewBody();
        require(ledger.equals(ledger()), "The preview changed actor inventory, loose items, or finite AE stock");
        require(
            HologramFourMachineWorldFixture.recoveryState(world, actor)
                .getBoolean("clear"),
            "The preview left native recovery work");
        var result = diagnostics();
        result.add("anchor", ready.get("anchor"));
        result.addProperty("portCount", proof.portCount());
        result.add("knownPorts", ready.get("knownPorts"));
        result.addProperty("sameFormation", true);
        result.addProperty("actorAndStockUnchanged", true);
        result.addProperty("recoveryClear", true);
        result.add("client", client);
        return result;
    }

    private NBTTagCompound ledger() throws Exception {
        var resources = fixture.resources();
        var ledger = new NBTTagCompound();
        ledger.setTag("inventory", actor.inventory.writeToNBT(new net.minecraft.nbt.NBTTagList()));
        ledger.setTag("looseItems", resources.getTagList("looseItems", 10));
        ledger.setTag(
            "stock",
            resources.getCompoundTag("ae")
                .getTagList("items", 10));
        ledger.setInteger("selectedSlot", actor.inventory.currentItem);
        return ledger;
    }
}
