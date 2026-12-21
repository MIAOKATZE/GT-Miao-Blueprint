// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.file.Path;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.MovingObjectPosition;

import com.google.gson.JsonObject;

/**
 * Only fixture setup/teardown may install a declaration or place/aim a temporary controller.
 * Business interactions must use HologramFieldInput. Server methods run on the integrated server.
 */
final class HologramFieldFixtures {

    private final UUID actor;
    private final HologramIsoProjectionProbe large;
    private final HologramIsoSiteRig rig;
    private final JsonObject evidence;
    private boolean largeLive, rigLive;
    private HologramState largeState;

    HologramFieldFixtures(UUID actor, JsonObject evidence) {
        this.actor = actor;
        this.evidence = evidence;
        large = new HologramIsoProjectionProbe(evidence);
        rig = new HologramIsoSiteRig(actor);
    }

    private void caseOnly() {
        String mode = System.getProperty("gtmb.testlab.field5d", "");
        require(
            ("capture".equals(mode) || "timing".equals(mode))
                && "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && actor.toString()
                    .equals(System.getProperty("miaotest.host.actorUuid")),
            "Not the registered 5D run and actor");
    }

    void installLarge(Path output, int x, int y, int z) {
        caseOnly();
        var c = Minecraft.getMinecraft();
        var local = HologramLocalPlacement.INSTANCE;
        require(
            !largeLive && c.isIntegratedServerRunning()
                && HologramClient.projectorWorld()
                && actor.equals(c.thePlayer.getUniqueID())
                && !local.active()
                && !HologramIsometricCamera.INSTANCE.active(),
            "Do not replace an existing projection");
        largeLive = true; // outer cleanup also covers a partially installed fixture
        large.installShowcase(output, x, y, z);
        largeState = local.display();
        require(
            largeState != null && local.locked()
                && largeState.cells.size() == evidence.get("showcaseCells")
                    .getAsInt(),
            "Missing real cathedral declaration");
    }

    HologramState largeState() {
        return largeState;
    }

    void closeLarge() throws Exception {
        if (!largeLive) return;
        caseOnly();
        var actual = HologramLocalPlacement.INSTANCE.display();
        require(
            largeState == null || actual == null || actual == largeState,
            "Refusing to clear a different projection");
        large.close();
        largeLive = false;
    }

    /** Run before the first field key on this fixture. The camera is never adjusted during input tests. */
    JsonObject stageServer() {
        caseOnly();
        require(!rigLive, "EBF already staged");
        var initial = rig.stage(); // existing actor/empty-volume guards, exact real GT machine, two different facings
        rigLive = true;
        JsonObject pair = initial.getAsJsonObject("pair");
        var player = ownedPlayer();
        JsonObject counts = withSlotCounts(pair, player);
        double dx = HologramIsoSiteRig.X + .5 - player.posX, dz = HologramIsoSiteRig.Z + .5 - player.posZ;
        double dy = HologramIsoSiteRig.Y + .5 - (player.boundingBox.minY + player.getEyeHeight());
        player.playerNetServerHandler.setPlayerLocation(
            player.posX,
            player.posY,
            player.posZ,
            (float) Math.toDegrees(Math.atan2(-dx, dz)),
            (float) Math.toDegrees(Math.atan2(-dy, Math.hypot(dx, dz))));
        return counts;
    }

    private EntityPlayerMP ownedPlayer() {
        var server = MinecraftServer.getServer();
        require(
            server != null && server.isSinglePlayer() && server.getConfigurationManager().playerEntityList.size() == 1,
            "Missing isolated server player");
        var player = (EntityPlayerMP) server.getConfigurationManager().playerEntityList.get(0);
        require(actor.equals(player.getUniqueID()), "Refusing inventory or camera readback for another actor");
        return player;
    }

    private static JsonObject withSlotCounts(JsonObject snapshot, EntityPlayerMP player) {
        // Keep the shared ISO rig's baseline object and schema unchanged. Sizes come from the live
        // server arrays, independently of how many serialized rows the rig happened to emit.
        var result = new JsonObject();
        for (var row : snapshot.entrySet()) result.add(row.getKey(), row.getValue());
        var slots = new JsonObject();
        slots.addProperty("main", player.inventory.mainInventory.length);
        slots.addProperty("armor", player.inventory.armorInventory.length);
        result.add("slotCounts", slots);
        return result;
    }

    /** Real client ray after vanilla has received the server position/look packet. Never assign objectMouseOver. */
    boolean seesRealController() {
        var hit = Minecraft.getMinecraft().objectMouseOver;
        return hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
            && hit.blockX == HologramIsoSiteRig.X
            && hit.blockY == HologramIsoSiteRig.Y
            && hit.blockZ == HologramIsoSiteRig.Z;
    }

    JsonObject verifyUnpaidServer() {
        caseOnly();
        require(rigLive, "No physical fixture");
        return withSlotCounts(rig.verifyBothUnpaid(), ownedPlayer());
    }

    /** Call at a server safe point BEFORE the outer host returns the projector/removes its save. */
    JsonObject restoreServer() {
        if (!rigLive) return null;
        caseOnly();
        var restored = rig.restore();
        rigLive = false;
        return restored;
    }
}
