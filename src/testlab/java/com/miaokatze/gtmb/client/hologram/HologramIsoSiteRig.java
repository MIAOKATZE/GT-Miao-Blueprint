// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import com.github.bsideup.jabel.Desugar;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramService;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;

import gregtech.api.enums.ItemList;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.blocks.ItemMachines;

/** Owns only initially empty blocks in the disposable gallery's isolated server world and empty loan slots. */
final class HologramIsoSiteRig {

    static final int X = 169, Y = 16, Z = 184, BX = X + 1, BZ = Z + 4;
    private static final int FLOOR_Z = Z + 1;
    // A's fixed top slot, not a coordinate or model inferred from the tested UI.
    static final HatchIntent INTENDED_HATCH = new HatchIntent(X, Y + 3, Z, 12737, ForgeDirection.DOWN.ordinal());
    final UUID actor;
    private WorldServer world;
    private EntityPlayerMP player;
    private TileEntity controller, controllerB;
    private JsonObject baselinePair;
    private ItemStack held;
    private double px, py, pz;
    private float yaw, pitch;
    private boolean floor, moved, restricted;
    private int requestedCoil;
    private final Map<Integer, ItemStack> loans = new LinkedHashMap<>();
    private final List<Target> targets = new ArrayList<>();

    @Desugar
    record Target(int x, int y, int z, Block block, int meta, int facing, ItemStack item) {}

    @Desugar
    record HatchIntent(int x, int y, int z, int id, int facing) {

        boolean matches(int actualX, int actualY, int actualZ, int actualId, int actualFacing) {
            return actualX == x && actualY == y && actualZ == z && actualId == id && actualFacing == facing;
        }

        JsonObject evidence() {
            var row = new JsonObject();
            row.addProperty("x", x);
            row.addProperty("y", y);
            row.addProperty("z", z);
            row.addProperty("model", id);
            row.addProperty("front", facing);
            return row;
        }
    }

    HologramIsoSiteRig(UUID actor) {
        this.actor = actor;
    }

    private void owns() {
        ownsActor();
        require(player.capabilities.allowEdit, "The original survival actor cannot modify this fixture");
    }

    private void ownsActor() {
        var server = MinecraftServer.getServer();
        require(
            "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && server != null
                && server.isServerRunning()
                && server.isSinglePlayer()
                && world == server.worldServerForDimension(0)
                && LabWorldPolicy.owns(world)
                && server.getConfigurationManager().playerEntityList.size() == 1
                && server.getConfigurationManager().playerEntityList.contains(player)
                && player.worldObj == world
                && actor.toString()
                    .equals(System.getProperty("miaotest.host.actorUuid"))
                && actor.equals(player.getUniqueID())
                && player.getCommandSenderName()
                    .equals(server.getServerOwner())
                && !player.isDead
                && !player.capabilities.isCreativeMode
                && held != null
                && held == player.getHeldItem()
                && held.getItem() == ProjectorRegistry.projector,
            "Physical site not owned by the original isolated Testlab actor");
    }

    JsonObject stage() {
        try {
            return stageOwned();
        } catch (RuntimeException | Error failed) {
            if (controller != null || controllerB != null || floor || moved) try {
                restore();
            } catch (RuntimeException | Error cleanup) {
                failed.addSuppressed(cleanup);
            }
            throw failed;
        }
    }

    private JsonObject stageOwned() {
        var server = MinecraftServer.getServer();
        world = server.worldServerForDimension(0);
        require(server.getConfigurationManager().playerEntityList.size() == 1, "Expected one Testlab actor");
        player = (EntityPlayerMP) server.getConfigurationManager().playerEntityList.get(0);
        held = player.getHeldItem();
        owns();
        // The fixture may stage before the projector's first inventory tick. Snapshot its assigned ID too.
        HologramService.initializeHeldProjectorIdentity(player, world, player.inventory.currentItem, held);
        require(
            held.hasTagCompound() && !held.getTagCompound()
                .getString("gtitHologramToolId")
                .isEmpty(),
            "Expected a registered projector before measuring inventory");
        requireEmpty(X, Z);
        requireEmpty(BX, BZ);
        require(controllerCount() == 0, "Test must begin without any carried EBF");
        px = player.posX;
        py = player.posY;
        pz = player.posZ;
        yaw = player.rotationYaw;
        pitch = player.rotationPitch;
        require(world.setBlock(X + 3, Y - 1, FLOOR_Z, Blocks.stone, 0, 3), "Cannot place isolated foothold");
        floor = true;
        player.playerNetServerHandler.setPlayerLocation(X + 3.5, Y, FLOOR_Z + .5, 90, 6);
        moved = true;
        placeController(X, Z, ForgeDirection.EAST);
        placeController(BX, BZ, ForgeDirection.NORTH);
        baselinePair = pair();
        var result = snapshot();
        result.add("pair", baselinePair);
        return result;
    }

    private void requireEmpty(int atX, int atZ) {
        for (int x = atX - 3; x <= atX + 3; x++)
            for (int y = Y - 1; y <= Y + 4; y++) for (int z = atZ - 3; z <= atZ + 3; z++)
                require(world.blockExists(x, y, z) && world.isAirBlock(x, y, z), "Physical fixture not empty");
    }

    private void placeController(int x, int z, ForgeDirection front) {
        var item = ItemList.Machine_Multi_BlastFurnace.get(1);
        require(
            ((ItemMachines) item.getItem())
                .placeBlockAt(item, player, world, x, Y, z, front.ordinal(), .5F, .5F, .5F, 0),
            "Native real EBF fixture placement refused");
        var installed = world.getTileEntity(x, Y, z);
        if (x == X) controller = installed;
        else controllerB = installed;
        require(installed instanceof BaseMetaTileEntity, "Missing real EBF tile");
        var gt = (BaseMetaTileEntity) installed;
        require(
            gt.getMetaTileID() == 1000 && gt.getMetaTileID() == item.getItemDamage()
                && gt.getMetaTileEntity() instanceof IAlignment,
            "Wrong EBF identity");
        gt.setOwnerName(player.getCommandSenderName());
        gt.setOwnerUuid(player.getUniqueID());
        gt.setFrontFacing(front);
        ((IAlignment) gt.getMetaTileEntity()).setExtendedFacing(ExtendedFacing.of(front));
        gt.disableWorking();
        world.markBlockForUpdate(x, Y, z);
    }

    private JsonObject pair() {
        owns();
        var result = new JsonObject();
        result.add("A", siteWorld(controller, X, Z));
        result.add("B", siteWorld(controllerB, BX, BZ));
        var inventory = new JsonArray();
        inventoryRows(inventory, player.inventory.mainInventory, "main");
        inventoryRows(inventory, player.inventory.armorInventory, "armor");
        result.add("inventory", inventory);
        result.addProperty("selectedSlot", player.inventory.currentItem);
        return result;
    }

    private static void inventoryRows(JsonArray rows, ItemStack[] stacks, String area) {
        for (int i = 0; i < stacks.length; i++) {
            var row = new JsonObject();
            row.addProperty("area", area);
            row.addProperty("slot", i);
            var stack = stacks[i];
            if (stack != null) {
                row.addProperty("registry", String.valueOf(Item.itemRegistry.getNameForObject(stack.getItem())));
                row.addProperty(
                    "stack",
                    stack.writeToNBT(new NBTTagCompound())
                        .toString());
            }
            rows.add(row);
        }
    }

    private JsonObject siteWorld(TileEntity anchor, int atX, int atZ) {
        require(
            anchor instanceof BaseMetaTileEntity && world.getTileEntity(atX, Y, atZ) == anchor,
            "Original physical anchor replaced");
        var result = new JsonObject();
        result.addProperty("x", atX);
        result.addProperty("y", Y);
        result.addProperty("z", atZ);
        var gt = (BaseMetaTileEntity) anchor;
        result.addProperty("controllerId", gt.getMetaTileID());
        result.addProperty(
            "extendedFacing",
            ((IAlignment) gt.getMetaTileEntity()).getExtendedFacing()
                .ordinal());
        var solids = new JsonArray();
        // Compare disjoint volumes: A's east-facing footprint ends before B's north-facing build volume.
        int firstZ = atZ == Z ? Z - 3 : BZ;
        for (int x = atX - 3; x <= atX + 3; x++)
            for (int y = Y; y <= Y + 4; y++) for (int z = firstZ; z <= atZ + 3; z++) if (!world.isAirBlock(x, y, z)) {
                var row = new JsonObject();
                row.addProperty("x", x);
                row.addProperty("y", y);
                row.addProperty("z", z);
                row.addProperty("block", String.valueOf(Block.blockRegistry.getNameForObject(world.getBlock(x, y, z))));
                row.addProperty("meta", world.getBlockMetadata(x, y, z));
                solids.add(row);
            }
        result.add("solids", solids);
        return result;
    }

    JsonObject verifyBothUnpaid() {
        var actual = pair();
        require(
            targets.isEmpty() && loans.isEmpty() && actual.equals(baselinePair),
            "Unpaid preview changed a controller, its world footprint or an inventory slot");
        return actual;
    }

    JsonObject restrictToAdventure() {
        owns();
        var state = snapshot();
        require(
            !restricted && targets.isEmpty()
                && state.get("solids")
                    .getAsInt() == 1
                && player.theItemInWorldManager.getGameType() == net.minecraft.world.WorldSettings.GameType.SURVIVAL,
            "Restrict only the original bare fixture and originally survival player");
        restricted = true;
        player.setGameType(net.minecraft.world.WorldSettings.GameType.ADVENTURE);
        require(!player.capabilities.allowEdit, "The native adventure player is not read-only");
        state.addProperty("serverAllowEdit", player.capabilities.allowEdit);
        return state;
    }

    JsonObject returnToOriginalSurvival() {
        ownsActor();
        var game = player.theItemInWorldManager.getGameType();
        require(
            restricted && (game == net.minecraft.world.WorldSettings.GameType.ADVENTURE
                || game == net.minecraft.world.WorldSettings.GameType.SURVIVAL),
            "Do not change a different game mode");
        if (game == net.minecraft.world.WorldSettings.GameType.ADVENTURE)
            player.setGameType(net.minecraft.world.WorldSettings.GameType.SURVIVAL);
        owns();
        restricted = false;
        return snapshot();
    }

    JsonObject turnFixture(ForgeDirection next) {
        owns();
        require(
            (next == ForgeDirection.NORTH || next == ForgeDirection.EAST) && targets.isEmpty()
                && snapshot().get("solids")
                    .getAsInt() == 1,
            "Orientation check only on this bare, owned EBF");
        var gt = (BaseMetaTileEntity) controller;
        gt.setFrontFacing(next);
        ((IAlignment) gt.getMetaTileEntity()).setExtendedFacing(ExtendedFacing.of(next));
        gt.issueTextureUpdate();
        world.markBlockForUpdate(X, Y, Z);
        return snapshot();
    }

    int controllerCount() {
        var ref = ItemList.Machine_Multi_BlastFurnace.get(1);
        int total = 0;
        for (var stack : player.inventory.mainInventory)
            if (stack != null && stack.isItemEqual(ref)) total += stack.stackSize;
        return total;
    }

    JsonObject snapshot() {
        owns();
        require(controller != null && world.getTileEntity(X, Y, Z) == controller, "Controller replaced");
        var gt = (BaseMetaTileEntity) controller;
        var result = new JsonObject();
        result.addProperty("controllerId", gt.getMetaTileID());
        result.addProperty("controllerInventory", controllerCount());
        result.addProperty(
            "extendedFacing",
            ((IAlignment) gt.getMetaTileEntity()).getExtendedFacing()
                .ordinal());
        int solids = 0;
        for (int x = X - 3; x <= X + 3; x++) for (int y = Y; y <= Y + 4; y++)
            for (int z = Z - 3; z <= Z + 3; z++) if (!world.isAirBlock(x, y, z)) solids++;
        result.addProperty("solids", solids);
        int loaned = 0;
        for (var slot : loans.keySet()) {
            var s = player.inventory.getStackInSlot(slot);
            if (s != null) loaned += s.stackSize;
        }
        result.addProperty("loanRemaining", loaned);
        return result;
    }

    JsonObject stock(List<Target> plan, int coilSignal) {
        owns();
        require(
            snapshot().get("solids")
                .getAsInt() == 1 && loans.isEmpty(),
            "Preview wrote to the physical world");
        var bill = new ArrayList<ItemStack>();
        for (var c : plan) {
            require(
                Math.abs(c.x - X) <= 3 && c.y >= Y
                    && c.y <= Y + 4
                    && Math.abs(c.z - Z) <= 3
                    && (c.x != X || c.y != Y || c.z != Z)
                    && world.isAirBlock(c.x, c.y, c.z),
                "Invalid physical target");
            var sample = c.item.copy();
            require(!sample.isItemEqual(ItemList.Machine_Multi_BlastFurnace.get(1)), "Planned a second controller");
            var found = bill.stream()
                .filter(s -> s.isItemEqual(sample) && ItemStack.areItemStackTagsEqual(s, sample))
                .findFirst()
                .orElse(null);
            if (found == null) {
                sample.stackSize = 1;
                bill.add(sample);
            } else found.stackSize++;
        }
        require(plan.size() == 33, "Expected precisely 33 non-controller EBF blocks");
        var slots = new ArrayList<Integer>();
        for (int i = 0; i < player.inventory.mainInventory.length; i++)
            if (player.inventory.getStackInSlot(i) == null) slots.add(i);
        require(slots.size() >= bill.size(), "Not enough genuinely empty Testlab loan slots");
        // Refuse to borrow from other stacks matching this bill.
        for (var prior : player.inventory.mainInventory) if (prior != null)
            for (var sample : bill) require(!prior.isItemEqual(sample), "Pre-existing matching stock; not touching it");
        require(coilSignal >= 1, "No explicit coil group signal");
        requestedCoil = coilSignal;
        targets.addAll(plan);
        for (int i = 0; i < bill.size(); i++) {
            int slot = slots.get(i);
            var stack = bill.get(i);
            loans.put(slot, stack.copy());
            player.inventory.setInventorySlotContents(slot, stack.copy());
        }
        player.inventory.markDirty();
        player.inventoryContainer.detectAndSendChanges();
        return snapshot();
    }

    JsonObject verifyPaid() {
        var s = snapshot();
        require(
            s.get("solids")
                .getAsInt() == 34
                && s.get("loanRemaining")
                    .getAsInt() == 0
                && s.get("controllerInventory")
                    .getAsInt() == 0,
            "Physical build, survival payment or anchor identity differ");
        int realCoils = 0;
        for (var c : targets) {
            require(world.getBlock(c.x, c.y, c.z) == c.block, "Site disagrees with projected block");
            if (world.getBlock(c.x, c.y, c.z) instanceof gregtech.api.interfaces.IHeatingCoil coil) {
                var level = coil.getCoilHeat(world.getBlockMetadata(c.x, c.y, c.z));
                require(
                    level != null && level.getTier() + 1 == requestedCoil,
                    "A real EBF coil disagrees with the selected signal");
                realCoils++;
            }
            if (c.item.getItem() instanceof ItemMachines) {
                require(
                    world.getTileEntity(c.x, c.y, c.z) instanceof BaseMetaTileEntity gt
                        && gt.getMetaTileID() == c.item.getItemDamage()
                        && (c.facing < 0 || com.miaokatze.gtmb.hologram.HologramBlockIdentity.front(gt) == c.facing),
                    "Placed hatch differs from the exact model or orientation at its projected world position");
            } else require(world.getBlockMetadata(c.x, c.y, c.z) == c.meta, "Casing/coil metadata differs");
        }
        require(realCoils == 16, "The two physical EBF rings must contain sixteen coils");
        var intent = INTENDED_HATCH;
        var installed = world.getTileEntity(intent.x(), intent.y(), intent.z());
        require(installed instanceof BaseMetaTileEntity, "No actual GT hatch at the fixed physical coordinate");
        var hatch = (BaseMetaTileEntity) installed;
        var actual = new HatchIntent(
            hatch.xCoord,
            hatch.yCoord,
            hatch.zCoord,
            hatch.getMetaTileID(),
            com.miaokatze.gtmb.hologram.HologramBlockIdentity.front(hatch));
        require(
            intent.matches(actual.x(), actual.y(), actual.z(), actual.id(), actual.facing()),
            "Server physical hatch does not match the independent mouse/world intent");
        s.add("actualHatch", actual.evidence());
        var untouchedB = siteWorld(controllerB, BX, BZ);
        require(untouchedB.equals(baselinePair.get("B")), "Paying A must not touch B");
        s.add("B", untouchedB);
        s.addProperty("actualCoilCount", realCoils);
        s.addProperty("actualCoilSignal", requestedCoil);
        return s;
    }

    JsonObject restore() {
        if (restricted) returnToOriginalSurvival();
        owns();
        for (var c : targets) if (!world.isAirBlock(c.x, c.y, c.z)) {
            require(world.getBlock(c.x, c.y, c.z) == c.block, "Do not clear an unexpected block");
            world.setBlockToAir(c.x, c.y, c.z);
        }
        if (controller != null) {
            require(world.getTileEntity(X, Y, Z) == controller, "Do not clear another controller");
            world.setBlockToAir(X, Y, Z);
            controller = null;
        }
        if (controllerB != null) {
            require(world.getTileEntity(BX, Y, BZ) == controllerB, "Do not clear another controller at B");
            world.setBlockToAir(BX, Y, BZ);
            controllerB = null;
        }
        for (var e : loans.entrySet()) {
            var remaining = player.inventory.getStackInSlot(e.getKey());
            require(
                remaining == null
                    || remaining.isItemEqual(e.getValue()) && remaining.stackSize <= e.getValue().stackSize,
                "Do not clear an unrelated item");
            player.inventory.setInventorySlotContents(e.getKey(), null);
        }
        player.inventory.markDirty();
        player.inventoryContainer.detectAndSendChanges();
        if (moved) {
            player.playerNetServerHandler.setPlayerLocation(px, py, pz, yaw, pitch);
            moved = false;
        }
        if (floor) {
            require(world.getBlock(X + 3, Y - 1, FLOOR_Z) == Blocks.stone, "Foothold changed");
            world.setBlockToAir(X + 3, Y - 1, FLOOR_Z);
            floor = false;
        }
        requireEmpty(X, Z);
        requireEmpty(BX, BZ);
        var verified = new JsonObject();
        verified.addProperty("remainingFootprintBlocks", 0);
        verified.addProperty("anchorAir", world.isAirBlock(X, Y, Z));
        verified.addProperty("anchorBAir", world.isAirBlock(BX, Y, BZ));
        verified.addProperty(
            "originalSurvival",
            !restricted
                && player.theItemInWorldManager.getGameType() == net.minecraft.world.WorldSettings.GameType.SURVIVAL);
        verified.addProperty(
            "loanSlotsEmpty",
            loans.keySet()
                .stream()
                .allMatch(i -> player.inventory.getStackInSlot(i) == null));
        return verified;
    }
}
