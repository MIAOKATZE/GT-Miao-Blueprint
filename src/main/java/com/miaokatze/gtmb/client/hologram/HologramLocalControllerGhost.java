// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramControllerFormation;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;

/**
 * A closed local controller editor may lend its immutable target to the world renderer; it is never a server
 * session, a placement request or a new copy of the geometry. All calls run on the client thread.
 */
final class HologramLocalControllerGhost {

    static final long IDLE_VISIBILITY_NANOS = HologramHeldProjectionLifetime.AWAY_NANOS;
    private static Lease current;

    private HologramLocalControllerGhost() {}

    static final class Lease {

        final HologramState target;
        final Object world, connection, player, tile, unlinkedStack;
        final int dimension, slot;
        final String tool, serverSession;
        final long formationRevision;
        UUID activeRequest;
        private final HologramHeldProjectionLifetime lifetime = new HologramHeldProjectionLifetime();

        Lease(HologramState target, Object world, Object connection, Object player, Object tile, int dimension,
            int slot, String tool, Object stack, String serverSession, long formationRevision, UUID activeRequest) {
            this.target = target;
            this.world = world;
            this.connection = connection;
            this.player = player;
            this.tile = tile;
            this.dimension = dimension;
            this.slot = slot;
            this.tool = tool;
            this.unlinkedStack = tool.isEmpty() ? stack : null;
            this.serverSession = serverSession;
            this.formationRevision = formationRevision;
            this.activeRequest = activeRequest;
        }

        boolean current(Object world, Object connection, Object player, Object tile, int dimension, long now) {
            return this.world == world && this.connection == connection
                && this.player == player
                && this.tile == tile
                && this.dimension == dimension
                && HologramControllerFormation.revision(tile) == formationRevision
                && lifetime.visible(now);
        }

        /** Switching back before the deadline renews visibility; an expired lease can never be renewed. */
        boolean observeHeld(boolean projector, int heldSlot, String heldId, Object stack, long now) {
            boolean held = projector && heldSlot == slot
                && (tool.isEmpty() ? stack == unlinkedStack : tool.equals(heldId));
            return lifetime.observe(held, now);
        }

        boolean ownedBy(UUID request) {
            return request != null && request.equals(activeRequest);
        }

        boolean superseded(boolean blueprint, boolean cut, HologramState server, String workspaceSession) {
            return blueprint || cut
                || server != null && (server.data.getBoolean("virtualPlacement") || server.data.getInteger("job") == 1
                    || server.data.getInteger("job") == 2
                    || server.data.getBoolean("target") && !server.session.equals(serverSession))
                || activeRequest == null && workspaceSession != null && !target.session.equals(workspaceSession);
        }

        boolean show(boolean enabled, boolean worldVisible, long now) {
            return enabled && worldVisible && lifetime.visible(now);
        }
    }

    static boolean eligible(HologramState target) {
        if (target == null || target.cells.isEmpty()
            || !target.data.getBoolean("localStandardController")
            || !target.data.getBoolean("target")
            || target.data.getBoolean("virtual")
            || !HologramInputContext.allowsWorldModel(target)
            || target.data.getBoolean("localStructureUnavailable")
            || target.data.getString("generation")
                .isEmpty())
            return false;
        return true;
    }

    static void retain(Minecraft mc, TileEntity controller, String toolId, HologramState target, long formationRevision,
        UUID request) {
        if (request == null && current != null && current.activeRequest != null) return;
        if (!eligible(target) || mc == null
            || mc.theWorld == null
            || mc.getNetHandler() == null
            || mc.thePlayer == null
            || controller == null
            || controller.isInvalid()
            || HologramControllerFormation.revision(controller) != formationRevision
            || !sameOrientation(target, controller)
            || mc.theWorld != controller.getWorldObj()
            || target.data.getInteger("dimension") != mc.thePlayer.dimension
            || target.data.getInteger("x") != controller.xCoord
            || target.data.getInteger("y") != controller.yCoord
            || target.data.getInteger("z") != controller.zCoord) {
            clear();
            return;
        }
        if (current != null && !HologramWorldMesh.sameGeometry(current.target, target)) clear();
        HologramState server = HologramClient.state;
        current = new Lease(
            target,
            mc.theWorld,
            mc.getNetHandler(),
            mc.thePlayer,
            controller,
            mc.thePlayer.dimension,
            mc.thePlayer.inventory.currentItem,
            toolId == null ? "" : toolId,
            mc.thePlayer.getHeldItem(),
            server == null ? "" : server.session,
            formationRevision,
            request);
    }

    /** The existing client tick tracks the held slot even when no world frame is rendered. */
    static void tickHeld(Minecraft mc) {
        Lease lease = current;
        if (lease == null) return;
        ItemStack held = mc == null || mc.thePlayer == null ? null : mc.thePlayer.getHeldItem();
        String id = held == null || !held.hasTagCompound() ? ""
            : held.getTagCompound()
                .getString("gtitHologramToolId");
        long now = System.nanoTime();
        if (mc == null || mc.thePlayer == null
            || mc.theWorld != lease.world
            || mc.thePlayer != lease.player
            || mc.getNetHandler() != lease.connection
            || mc.thePlayer.dimension != lease.dimension
            || !lease.observeHeld(
                ItemNekoHologramProjector.isProjector(held),
                mc.thePlayer.inventory.currentItem,
                id,
                held,
                now))
            clear();
    }

    static void observe(Minecraft mc, HologramState server) {
        Lease lease = current;
        if (lease == null) return;
        TileEntity tile = (TileEntity) lease.tile;
        if (mc == null || mc.thePlayer == null
            || mc.theWorld != lease.world
            || tile.isInvalid()
            || !sameOrientation(lease.target, tile)
            || !mc.theWorld.blockExists(tile.xCoord, tile.yCoord, tile.zCoord)
            || !lease.current(
                mc.theWorld,
                mc.getNetHandler(),
                mc.thePlayer,
                mc.theWorld.getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord),
                mc.thePlayer.dimension,
                System.nanoTime())
            || lease.superseded(
                HologramClient.blueprintInputBusy(),
                HologramCutClient.INSTANCE.active(),
                server,
                mc.currentScreen instanceof HologramScreen screen && !screen.ordinaryOpening()
                    ? screen.ui.session.state().session
                    : null))
            clear();
    }

    static HologramState retainedPreview(Minecraft mc) {
        tickHeld(mc);
        observe(mc, HologramClient.state);
        return current == null ? null : current.target;
    }

    static boolean render(Minecraft mc, boolean enabled, float partialTicks) {
        Lease lease = current;
        if (lease == null || mc.thePlayer == null) return false;
        boolean ownsScene = mc.currentScreen instanceof HologramScreen screen
            && screen.occludesWorldProjection(lease.target);
        if (!lease.show(enabled, !ownsScene, System.nanoTime())) return false;
        HologramRenderer.world(lease.target, partialTicks);
        return true;
    }

    private static boolean sameOrientation(HologramState target, TileEntity tile) {
        try {
            return target.data.hasKey("facing", 3) && target.data.getInteger("facing")
                == HologramLocalControllerCapture.liveOrientation(tile, target.data.getInteger("side"));
        } catch (RuntimeException | LinkageError invalid) {
            return false;
        }
    }

    static void finish(UUID request) {
        afterTerminal(current, request);
    }

    static Lease afterTerminal(Lease lease, UUID request) {
        if (lease != null && lease.ownedBy(request)) lease.activeRequest = null;
        return lease;
    }

    static void complete(UUID request) {
        if (current != null && current.ownedBy(request)) clear();
    }

    static boolean retained() {
        return current != null;
    }

    static boolean dismiss() {
        if (current == null) return false;
        clear();
        return true;
    }

    static void clear() {
        if (current == null) return;
        HologramRenderer.releaseWorldFor(current.target);
        current = null;
    }

    static void reopened(TileEntity controller) {
        if (current != null && current.tile == controller) clear();
    }
}
