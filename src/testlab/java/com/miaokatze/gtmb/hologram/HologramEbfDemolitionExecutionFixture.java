// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import gregtech.api.covers.CoverRegistry;
import gregtech.api.enums.ItemList;
import gregtech.api.enums.Materials;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.api.metatileentity.implementations.MTEHatchEnergy;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEHatchOutputBus;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;

/** Rebuilds the same owned native furnace and keeps an independent drop and permanent-neighbor ledger. */
public final class HologramEbfDemolitionExecutionFixture {

    private WorldServer world;
    private EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final HologramColdEbfFixture body;
    private final boolean disconnect;
    private HologramEbfSharedCoilFixture pair;
    private HologramV010WorldSmoke.BreakVeto veto;
    private EntityItem sentinel;
    private int[][] observed;
    private HologramEbfDemolitionBackpack backpack;
    private Set<UUID> groundBefore;
    private BaseMetaTileEntity runningEnergy;
    private int remainingRecipeSupply;

    public HologramEbfDemolitionExecutionFixture(WorldServer world, EntityPlayerMP actor,
        HologramFourMachineWorldFixture fixture) {
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        disconnect = "ebf-demolition-disconnect".equals(System.getProperty("miaotest.host.profile"));
        body = new HologramColdEbfFixture(world);
    }

    public void stage(boolean creative, int destination, boolean unavailable, boolean overflow) throws Exception {
        stage(creative, destination, unavailable, overflow, false);
    }

    public void stage(boolean creative, int destination, boolean unavailable, boolean overflow, boolean running)
        throws Exception {
        reset();
        fixture.resetDemolitionInventory(!disconnect && (destination != 1 || !unavailable));
        body.stage(fixture, actor, running);
        addHatchPayload(body.positions(), true);
        if (destination == 2 && !unavailable) {
            backpack = new HologramEbfDemolitionBackpack(overflow);
            require(actor.inventory.getStackInSlot(33) == null, "Owned Backpack slot is in use");
            actor.inventory.setInventorySlotContents(33, backpack.stack());
        }
        if (overflow && destination == 1) fixture.fillDemolitionAe();
        if (overflow) {
            boolean leftSpace = destination != 0;
            for (int i = 0; i < actor.inventory.mainInventory.length; i++)
                if (actor.inventory.getStackInSlot(i) == null) {
                    if (leftSpace) actor.inventory.setInventorySlotContents(i, new ItemStack(Items.stick, 64));
                    leftSpace = true;
                }
        }
        actor.inventoryContainer.detectAndSendChanges();
        if (creative) actor.setGameType(GameType.CREATIVE);
    }

    public boolean armWhenFormed() {
        if (!fixture.controller()
            .getBoolean("naturalFormed")) return false;
        if (disconnect) {
            observed = body.positions();
            fixture.watchWithSentinels(observed, "EBF_DEMOLITION_DISCONNECT");
            return true;
        }
        if (pair == null) {
            pair = new HologramEbfSharedCoilFixture(world, actor, fixture);
            pair.stageOppositeNeighbor(body.positions());
            addHatchPayload(pair.memberPositions(true), false);
            return false;
        }
        if (!pair.bothFormed()) return false;
        var union = new java.util.LinkedHashMap<String, int[]>();
        for (int[] p : body.positions()) union.put(Arrays.toString(p), p);
        for (int[] p : pair.memberPositions(true)) union.put(Arrays.toString(p), p);
        observed = union.values()
            .toArray(new int[0][]);
        int[] anchor = fixture.anchor();
        sentinel = new EntityItem(
            world,
            anchor[0] + 1.5,
            anchor[1] + 2.5,
            anchor[2] + 1.5,
            new ItemStack(Items.emerald, 5));
        sentinel.delayBeforeCanPickup = 30000;
        require(world.spawnEntityInWorld(sentinel), "Could not add pre-existing nearby drop sentinel");
        groundBefore = new LinkedHashSet<>();
        for (EntityItem item : groundEntities()) groundBefore.add(item.getUniqueID());
        fixture.watchWithSentinels(observed, "EBF_DEMOLITION_EXECUTION");
        return true;
    }

    private void addHatchPayload(int[][] members, boolean source) {
        var types = new LinkedHashSet<Class<?>>();
        var common = new LinkedHashSet<String>();
        if (!source) for (int[] p : body.positions()) common.add(Arrays.toString(p));
        boolean seeded = false;
        for (int[] p : members) if (world.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity base
            && base.getMetaTileEntity() instanceof MTEHatch hatch) {
                types.add(hatch.getClass());
                boolean cargoBus = source ? hatch instanceof MTEHatchInputBus : hatch instanceof MTEHatchOutputBus;
                if (seeded || !cargoBus || common.contains(Arrays.toString(p))) continue;
                ItemStack cargo = new ItemStack(Items.diamond, source ? 7 : 11);
                cargo.setStackDisplayName(source ? "Source hatch native NBT" : "Neighbor hatch native NBT");
                base.setInventorySlotContents(0, cargo);
                if (source) {
                    ItemStack cover = ItemList.Cover_Controller.get(1);
                    require(CoverRegistry.isCover(cover), "Missing registered native GT cover");
                    var side = ForgeDirection.UP;
                    base.attachCover(CoverRegistry.buildCover(cover, side, base));
                    require(
                        base.getCoverAtSide(side)
                            .isValid(),
                        "Real hatch cover was not attached");
                }
                base.markDirty();
                seeded = true;
            }
        require(types.size() == 7 && seeded, "Expected seven native hatch classes and an exclusive cargo bus");
    }

    public NBTTagCompound snapshot() throws Exception {
        var result = new NBTTagCompound();
        var cells = fixture.cells(observed);
        for (int i = 0; i < cells.tagCount(); i++) cells.getCompoundTagAt(i)
            .removeTag("worldTick");
        result.setTag("cells", cells);
        result.setTag("resources", fixture.resources());
        result.setTag("backpack", backpack == null ? new NBTTagList() : backpack.items());
        result.setTag("trace", fixture.worldWrites());
        result.setTag("recovery", fixture.recoveryState());
        result.setBoolean(
            "formed",
            fixture.controller()
                .getBoolean("naturalFormed"));
        result.setBoolean(
            "active",
            fixture.controller()
                .getBoolean("active"));
        result.setBoolean("looseSentinelPresent", sentinel != null && !sentinel.isDead);
        result.setInteger("deniedBreaks", deniedBreaks());
        return result;
    }

    public int[][] preparedMembers() {
        int[][] ordered = HologramEbfDemolitionPreviewAudit.membersAt(fixture.anchor());
        var placed = new LinkedHashSet<String>();
        for (int[] p : body.positions()) placed.add(Arrays.toString(p));
        require(ordered.length == placed.size(), "Server did not freeze the expected furnace member count");
        for (int[] p : ordered)
            require(placed.remove(Arrays.toString(p)), "Server prepared a duplicate or foreign furnace member");
        return ordered;
    }

    public NBTTagCompound oracle(int[][] ordered, int count, boolean sneaking) throws Exception {
        return fixture.expectedDrops(Arrays.copyOf(ordered, count), sneaking);
    }

    public void sneaking(boolean sneaking) {
        actor.setSneaking(sneaking);
    }

    public void obstruct(int[] position, boolean replace) {
        if (replace) {
            require(
                world.setBlock(position[0], position[1], position[2], Blocks.cobblestone, 0, 3),
                "Could not replace the next owned member");
        } else {
            veto = new HologramV010WorldSmoke.BreakVeto(position[0], position[1], position[2]);
            MinecraftForge.EVENT_BUS.register(veto);
        }
    }

    public int deniedBreaks() {
        return veto == null ? 0 : veto.events;
    }

    public boolean readyForClient() throws Exception {
        return disconnect || fixture.bankReady();
    }

    public void reopenAfterDisconnect(WorldServer reopened, EntityPlayerMP player) throws Exception {
        require(
            disconnect && pair == null && sentinel == null && backpack == null,
            "Only the single-furnace disconnect fixture can change worlds");
        fixture.reopenForDemolitionDisconnect(reopened, player);
        world = reopened;
        actor = player;
        body.reopenOwned(reopened);
        fixture.watchWithSentinels(observed, "EBF_DEMOLITION_RECONNECT");
    }

    public boolean prepareLiveRecipe() {
        int[] at = fixture.anchor();
        var origin = (BaseMetaTileEntity) world.getTileEntity(at[0], at[1], at[2]);
        var furnace = (MTEElectricBlastFurnace) origin.getMetaTileEntity();
        if (runningEnergy == null) {
            for (int[] p : body.positions())
                if (world.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity base) {
                    var tile = base.getMetaTileEntity();
                    if (tile instanceof MTEHatchEnergy) runningEnergy = base;
                    if (tile instanceof MTEHatchInputBus) {
                        base.setInventorySlotContents(1, Materials.RoastedIron.getDust(2));
                        base.setInventorySlotContents(2, Materials.Carbon.getDust(1));
                        base.markDirty();
                    }
                }
            require(runningEnergy != null, "Running furnace has no actual MV energy hatch");
            remainingRecipeSupply = 20_000;
            keepRecipePowered();
            furnace.fixAllIssues();
            origin.enableWorking();
        }
        return furnace.getMaxProgresstime() > 0 && origin.isActive();
    }

    public void keepRecipePowered() {
        var tile = runningEnergy;
        if (tile == null || tile.isInvalid() || remainingRecipeSupply <= 0) return;
        int amount = (int) Math.min(remainingRecipeSupply, tile.getEUCapacity() - tile.getStoredEU());
        if (amount > 0 && tile.setStoredEU(tile.getStoredEU() + amount)) remainingRecipeSupply -= amount;
    }

    public void reset() {
        if (veto != null) {
            MinecraftForge.EVENT_BUS.unregister(veto);
            veto = null;
        }
        if (pair != null) {
            pair.restoreNeighbor();
            pair = null;
        }
        body.close();
        if (disconnect && observed != null) for (int[] p : observed) require(
            world.isAirBlock(p[0], p[1], p[2]) && world.getTileEntity(p[0], p[1], p[2]) == null,
            "An owned EBF member or tile survived fixture restoration");
        if (groundBefore != null) {
            for (var item : groundEntities()) if (!groundBefore.contains(item.getUniqueID())) item.setDead();
            groundBefore = null;
        }
        if (sentinel != null) {
            sentinel.setDead();
            sentinel = null;
        }
        if (actor.capabilities.isCreativeMode) actor.setGameType(GameType.SURVIVAL);
        actor.setSneaking(false);
        backpack = null;
        runningEnergy = null;
        remainingRecipeSupply = 0;
    }

    @SuppressWarnings("unchecked")
    private java.util.List<EntityItem> groundEntities() {
        int[] p = fixture.anchor();
        return world.getEntitiesWithinAABB(
            EntityItem.class,
            AxisAlignedBB.getBoundingBox(p[0] - 18, 0, p[2] - 18, p[0] + 19, world.getActualHeight(), p[2] + 19));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
