package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture.fixtureAnchor;
import static com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture.recoveryState;
import static com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture.sentinelPositions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraftforge.common.util.ForgeDirection;

import com.google.common.hash.Hashing;
import com.google.gson.JsonParser;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.ItemList;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.threads.RunnableMachineUpdate;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;

/** Resumes cleanup of the preview-only center fixture on the reopened owned integrated server. */
public final class HologramCenterFirstFrameRecovery {

    public static final int CONTROLLER_Y = 128;
    public static final String CONTROLLER_CLASS = "com.miaokatze.gtsr.common.machine.orecenter.MTEMineralIntegrationCenter";

    private HologramCenterFirstFrameRecovery() {}

    public static Map<String, Object> restore(Object serverWorld, Object serverActor, String run, String actorId,
        String ownedSave, String checkpointName, String expectedSha) throws Exception {
        return restore(serverWorld, serverActor, run, actorId, ownedSave, checkpointName, expectedSha, null, null);
    }

    public static Map<String, Object> restore(Object serverWorld, Object serverActor, String run, String actorId,
        String ownedSave, String checkpointName, String expectedSha, String centerCheckpointName,
        String centerCheckpointSha) throws Exception {
        return restore(
            serverWorld,
            serverActor,
            run,
            actorId,
            ownedSave,
            checkpointName,
            expectedSha,
            centerCheckpointName,
            centerCheckpointSha,
            false,
            null,
            null);
    }

    public static Map<String, Object> restoreUnformedEbfPreview(Object serverWorld, Object serverActor, String run,
        String actorId, String ownedSave, String checkpointName, String expectedSha) throws Exception {
        require(
            Boolean.getBoolean("gtmb.testlab.ebfPreviewRecovery")
                && "ebf-demolition-preview".equals(System.getProperty("miaotest.host.profile")),
            "Explicit owned unformed preview recovery required");
        return restore(
            serverWorld,
            serverActor,
            run,
            actorId,
            ownedSave,
            checkpointName,
            expectedSha,
            null,
            null,
            true,
            null,
            null);
    }

    public static Map<String, Object> restoreInterruptedEbf(Object serverWorld, Object serverActor, String run,
        String actorId, String ownedSave, String checkpointName, String expectedSha, String disconnectWitnessName,
        String disconnectWitnessSha) throws Exception {
        require(
            Boolean.getBoolean("gtmb.testlab.ebfDisconnectRecovery")
                && "ebf-demolition-disconnect".equals(System.getProperty("miaotest.host.profile"))
                && disconnectWitnessName != null
                && disconnectWitnessSha != null,
            "Explicit interrupted owned EBF recovery required");
        return restore(
            serverWorld,
            serverActor,
            run,
            actorId,
            ownedSave,
            checkpointName,
            expectedSha,
            null,
            null,
            false,
            disconnectWitnessName,
            disconnectWitnessSha);
    }

    private static Map<String, Object> restore(Object serverWorld, Object serverActor, String run, String actorId,
        String ownedSave, String checkpointName, String expectedSha, String centerCheckpointName,
        String centerCheckpointSha, boolean ebfPreview, String disconnectWitnessName, String disconnectWitnessSha)
        throws Exception {
        require(
            Boolean.getBoolean("gtmb.testlab.firstFrameRecovery") && !Boolean.getBoolean("gtmb.testlab.firstFrameAB"),
            "Explicit first-frame recovery profile required");
        WorldServer world = (WorldServer) serverWorld;
        EntityPlayerMP actor = (EntityPlayerMP) serverActor;
        UUID expectedActor = UUID.fromString(actorId);
        require(
            world.provider.dimensionId == 0 && actor.worldObj == world
                && world.playerEntities.size() == 1
                && world.playerEntities.get(0) == actor
                && expectedActor.equals(actor.getUniqueID())
                && !actor.canCommandSenderUseCommand(2, "miaotest"),
            "Wrong sole non-OP actor or recovery world");
        Path save = world.getSaveHandler()
            .getWorldDirectory()
            .toPath()
            .toRealPath();
        require(
            save.equals(
                Paths.get(ownedSave)
                    .toRealPath())
                && save.getFileName()
                    .toString()
                    .equals("MiaoHost-" + run)
                && UUID.fromString(run)
                    .toString()
                    .equals(run)
                && Boolean.TRUE.equals(
                    Class.forName("com.miaokatze.miaokatzecore.testlab.LabWorldPolicy")
                        .getMethod("owns", World.class)
                        .invoke(null, world)),
            "Wrong owned recovery save");
        Path checkpoint = Paths.get(checkpointName);
        require(Files.isRegularFile(checkpoint, LinkOption.NOFOLLOW_LINKS), "Actor checkpoint is missing");
        checkpoint = checkpoint.toRealPath();
        require(
            checkpoint.getFileName()
                .toString()
                .equals("four-machine-actor-recovery.snbt")
                && checkpoint.getParent()
                    .getFileName()
                    .toString()
                    .equals(run),
            "Wrong original fixture checkpoint scope");
        byte[] bytes = Files.readAllBytes(checkpoint);
        String sha = Hashing.sha256()
            .hashBytes(bytes)
            .toString();
        require(sha.equals(expectedSha), "Original fixture checkpoint identity changed");
        Object parsed = JsonToNBT.func_150315_a(new String(bytes, StandardCharsets.UTF_8));
        require(parsed instanceof NBTTagCompound, "Expected native fixture checkpoint compound");
        NBTTagCompound original = (NBTTagCompound) parsed;
        require(
            actorId.equals(original.getString("actor")) && original.hasKey("ownedSave", 8)
                && save.equals(
                    Paths.get(original.getString("ownedSave"))
                        .toRealPath())
                && original.hasKey("inventory", 9)
                && original.hasKey("selectedSlot", 3)
                && original.hasKey("anchor", 11)
                && original.hasKey("x", 6)
                && original.hasKey("y", 6)
                && original.hasKey("z", 6)
                && original.hasKey("yaw", 5)
                && original.hasKey("pitch", 5),
            "Incomplete or unrelated fixture checkpoint");

        double x = original.getDouble("x"), y = original.getDouble("y"), z = original.getDouble("z");
        float yaw = original.getFloat("yaw"), pitch = original.getFloat("pitch");
        int slot = original.getInteger("selectedSlot");
        int[] anchor = original.getIntArray("anchor");
        require(
            Arrays.equals(anchor, fixtureAnchor(x, z)) && slot >= 0
                && slot < 9
                && Double.isFinite(x)
                && Double.isFinite(y)
                && Double.isFinite(z)
                && Float.isFinite(yaw)
                && Float.isFinite(pitch)
                && y >= 0
                && y < 256,
            "Invalid original pose, slot or fixture anchor");
        NBTTagCompound before = recoveryState(world, actor);
        require(
            before.getBoolean("clear"),
            "Native journal, delivery or work must settle before fixture restoration: " + before);

        NBTTagList inventory = original.getTagList("inventory", 10);
        require(
            inventory.tagCount() > 0 || ((NBTTagList) original.getTag("inventory")).tagCount() == 0,
            "Actor checkpoint inventory has the wrong NBT element type");
        boolean neighbor = centerCheckpointName != null, interrupted = disconnectWitnessName != null;
        boolean ebfFixture = ebfPreview || interrupted;
        if (neighbor || ebfFixture) require(
            actor.theItemInWorldManager.getGameType() == GameType.SURVIVAL && !actor.capabilities.isCreativeMode,
            "Unexpected active stage in pre-preview recovery");
        require(
            actorInventoryCanRestore(actor, inventory, neighbor, ebfPreview),
            "Unowned actor inventory changed since the fixture checkpoint");
        int[] controller = { anchor[0] + (neighbor ? 256 : 0), ebfFixture ? anchor[1] : CONTROLLER_Y, anchor[2] };
        int[][] sentinels = sentinelPositions(anchor);
        if (neighbor) loadExactChunk(world, controller[0] >> 4, controller[2] >> 4);
        requireLoaded(world, controller);
        boolean controllerPresent = !air(world, controller);
        if (controllerPresent && !ebfFixture) {
            Object tile = world.getTileEntity(controller[0], controller[1], controller[2]);
            require(
                world.getBlock(controller[0], controller[1], controller[2]) == GregTechAPI.sBlockMachines
                    && tile instanceof BaseMetaTileEntity base
                    && base.getMetaTileEntity() != null
                    && CONTROLLER_CLASS.equals(
                        base.getMetaTileEntity()
                            .getClass()
                            .getName())
                    && expectedActor.equals(base.getOwnerUuid())
                    && actor.getCommandSenderName()
                        .equals(base.getOwnerName()),
                "Unexpected block or ownership at the center fixture coordinate");
        }
        boolean[] sentinelPresent = new boolean[sentinels.length];
        int presentCount = 0;
        for (int i = 0; i < sentinels.length; i++) {
            int[] p = sentinels[i];
            if (neighbor) loadExactChunk(world, p[0] >> 4, p[2] >> 4);
            requireLoaded(world, p);
            sentinelPresent[i] = !air(world, p);
            if (sentinelPresent[i]) {
                require(
                    world.getBlock(p[0], p[1], p[2]) == Blocks.gold_block
                        && world.getBlockMetadata(p[0], p[1], p[2]) == 0
                        && world.getTileEntity(p[0], p[1], p[2]) == null,
                    "Unexpected block at the gold sentinel coordinate");
                presentCount++;
            }
        }

        int neighborRemoved = 0, platformRemoved = 0;
        var remaining = interrupted
            ? interruptedEbfMembers(
                world,
                actor,
                controller,
                run,
                Paths.get(disconnectWitnessName),
                disconnectWitnessSha)
            : java.util.Collections.<int[]>emptyList();
        if (ebfFixture) platformRemoved = restoreEbfFixture(world, actor, controller, remaining);
        else if (neighbor) neighborRemoved = restoreNeighbor(
            world,
            actor,
            save,
            run,
            Paths.get(centerCheckpointName),
            centerCheckpointSha,
            controller);
        else if (controllerPresent) remove(world, controller);
        for (int i = 0; i < sentinels.length; i++) if (sentinelPresent[i]) remove(world, sentinels[i]);
        actor.setGameType(GameType.SURVIVAL);
        actor.capabilities.isFlying = false;
        actor.sendPlayerAbilities();
        actor.inventory.readFromNBT((NBTTagList) inventory.copy());
        actor.inventory.currentItem = slot;
        actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(slot));
        actor.playerNetServerHandler.setPlayerLocation(x, y, z, yaw, pitch);
        actor.inventoryContainer.detectAndSendChanges();
        require(
            inventory.equals(actor.inventory.writeToNBT(new NBTTagList())) && actor.inventory.currentItem == slot
                && actor.posX == x
                && actor.posY == y
                && actor.posZ == z
                && actor.rotationYaw == yaw
                && actor.rotationPitch == pitch
                && !actor.capabilities.isCreativeMode
                && !actor.capabilities.isFlying
                && actor.theItemInWorldManager.getGameType() == GameType.SURVIVAL
                && !actor.canCommandSenderUseCommand(2, "miaotest"),
            "Actor restoration did not pass native readback");
        NBTTagCompound after = recoveryState(world, actor);
        require(after.getBoolean("clear"), "Native recovery/work became pending during restoration: " + after);

        Map<String, Object> report = new LinkedHashMap<>();
        report.put(
            interrupted ? "ebfDemolitionDisconnectRecoveryPassed"
                : ebfPreview ? "ebfDemolitionPreviewRecoveryPassed" : "centerFirstFrameRecoveryPassed",
            true);
        report.put("runId", run);
        report.put("ownedSave", save.toString());
        report.put("actor", actorId);
        report.put("checkpointSha256", sha);
        if (neighbor) {
            report.put("centerCheckpointSha256", centerCheckpointSha);
            report.put("ownedCenterCellsRemoved", neighborRemoved);
        }
        report.put(
            "serverThread",
            Thread.currentThread()
                .getName());
        report.put("controller", controller);
        report.put("sentinels", sentinels);
        report.put("ownedControllerRemoved", controllerPresent);
        report.put("ownedSentinelsRemoved", presentCount);
        if (ebfFixture) report.put("ownedPlatformCellsRemoved", platformRemoved);
        if (interrupted) {
            report.put("disconnectWitnessSha256", disconnectWitnessSha);
            report.put("originalCommittedRemovals", 7);
            report.put("ownedBodyCellsRemoved", remaining.size());
        }
        report.put("actorSlot", slot);
        report.put("actorPosition", new double[] { x, y, z });
        report.put("actorGameType", "SURVIVAL");
        report.put("fixtureRestored", true);
        report.put("actorRestored", true);
        report.put("restored", true);
        report.put("cleanupPending", false);
        report.put("recoveryClear", after.getBoolean("clear"));
        report.put("journalPending", after.getBoolean("journalPending"));
        report.put("deliveryPending", after.getBoolean("deliveryPending"));
        report.put("knownRecovery", after.getBoolean("knownRecovery"));
        report.put("nativeGuardBefore", before.toString());
        report.put("nativeGuardAfter", after.toString());
        return report;
    }

    private static boolean actorInventoryCanRestore(EntityPlayerMP actor, NBTTagList original, boolean neighbor,
        boolean ebfPreview) {
        NBTTagList observed = actor.inventory.writeToNBT(new NBTTagList());
        if (original.equals(observed)) return true;
        boolean[] originalHotbar = new boolean[9];
        for (int i = 0; i < original.tagCount(); i++) {
            int slot = original.getCompoundTagAt(i)
                .getByte("Slot") & 255;
            if (slot < 9) originalHotbar[slot] = true;
        }
        int toolSlot = 0;
        while (toolSlot < 9 && originalHotbar[toolSlot]) toolSlot++;
        if (ebfPreview) {
            var expected = new java.util.ArrayList<ItemStack>();
            for (String tier : new String[] { "LV", "MV" })
                for (String role : new String[] { "Energy", "Input", "Output", "Input_Bus", "Output_Bus", "Muffler" })
                    expected.add(
                        ItemList.valueOf("Hatch_" + role + "_" + tier)
                            .get(8));
            expected.add(ItemList.Hatch_Maintenance.get(8));
            if (observed.tagCount() != original.tagCount() + 3 + expected.size()) return false;
            for (int i = 0; i < observed.tagCount(); i++) {
                var row = observed.getCompoundTagAt(i);
                var item = ItemStack.loadItemStackFromNBT(row);
                boolean originalSlot = false;
                for (int p = 0; p < original.tagCount(); p++)
                    originalSlot |= row.getByte("Slot") == original.getCompoundTagAt(p)
                        .getByte("Slot");
                if (originalSlot) continue;
                for (int p = 0; p < expected.size(); p++) if (ItemStack.areItemStacksEqual(item, expected.get(p))) {
                    observed.removeTag(i--);
                    expected.remove(p);
                    break;
                }
            }
            if (!expected.isEmpty()) return false;
        }
        if ((neighbor || ebfPreview) && observed.tagCount() == original.tagCount() + 3) {
            int nextSlot = toolSlot + 1;
            while (nextSlot < 9 && originalHotbar[nextSlot]) nextSlot++;
            int trophySlot = nextSlot + 1;
            while (trophySlot < 9 && originalHotbar[trophySlot]) trophySlot++;
            if (trophySlot >= 9) return false;
            var seed = HologramFourMachineSpec.EBF.registeredController();
            if (!ItemStack.areItemStacksEqual(seed, actor.inventory.getStackInSlot(nextSlot))) return false;
            var trophy = actor.inventory.getStackInSlot(trophySlot);
            if (trophy == null || trophy.stackSize != 1
                || trophy.getItemDamage() != 0
                || !trophy.hasTagCompound()
                || !"amazingtrophies:trophy".equals(Item.itemRegistry.getNameForObject(trophy.getItem()))) return false;
            var tag = trophy.getTagCompound();
            if (!"electric_blast_furnace".equals(tag.getString("trophyID")) || !actor.getUniqueID()
                .toString()
                .equals(tag.getString("uuid"))
                || !actor.getCommandSenderName()
                    .equals(tag.getString("name"))
                || tag.getLong("time") <= 0) return false;
            removeInventoryRow(observed, trophySlot);
            removeInventoryRow(observed, nextSlot);
        }
        if (toolSlot == 9 || observed.tagCount() != original.tagCount() + 1) return false;
        for (int i = 0; i < observed.tagCount(); i++) {
            NBTTagCompound entry = observed.getCompoundTagAt(i);
            if ((entry.getByte("Slot") & 255) != toolSlot) continue;
            ItemStack item = ItemStack.loadItemStackFromNBT(entry);
            if (item == null || item.getItem() != ProjectorRegistry.projector || item.stackSize != 1) return false;
            observed.removeTag(i);
            return original.equals(observed);
        }
        return false;
    }

    private static List<int[]> interruptedEbfMembers(WorldServer world, EntityPlayerMP actor, int[] anchor, String run,
        Path path, String sha) throws Exception {
        require(
            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) <= 1024 * 1024,
            "Missing or oversized native disconnect witness");
        path = path.toRealPath();
        require(
            path.getFileName()
                .toString()
                .equals("gtmb-four-machine-runtime.json")
                && path.getParent()
                    .getFileName()
                    .toString()
                    .equals(run),
            "Wrong native disconnect witness scope");
        byte[] bytes = Files.readAllBytes(path);
        require(
            Hashing.sha256()
                .hashBytes(bytes)
                .toString()
                .equals(sha),
            "Native disconnect witness changed");
        var report = new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8))
            .getAsJsonObject();
        var proof = report.getAsJsonObject("ebfDemolitionDisconnect");
        require(
            run.equals(
                report.get("runId")
                    .getAsString())
                && report.get("cleanupPending")
                    .getAsBoolean()
                && !report.get("passed")
                    .getAsBoolean()
                && report.get("ebfDemolitionDisconnectPassed")
                    .getAsBoolean()
                && proof.get("removedBeforeDisconnect")
                    .getAsInt() == 7
                && proof.get("serverObservedLogout")
                    .getAsBoolean()
                && proof.get("newConnectionSameActor")
                    .getAsBoolean()
                && proof.get("recoveryClearAfterReconnect")
                    .getAsBoolean()
                && proof.get("noAdditionalWritesOrDelivery")
                    .getAsBoolean(),
            "Native disconnect witness is incomplete");
        var saved = (NBTTagCompound) JsonToNBT.func_150315_a(
            proof.get("postLoginSample")
                .getAsString());
        var recovery = saved.getCompoundTag("recovery");
        var resources = saved.getCompoundTag("resources");
        require(
            recovery.getBoolean("clear") && actor.getUniqueID()
                .toString()
                .equals(recovery.getString("actor"))
                && world.getSaveHandler()
                    .getWorldDirectory()
                    .toPath()
                    .toRealPath()
                    .equals(
                        Paths.get(recovery.getString("ownedSave"))
                            .toRealPath())
                && saved.getCompoundTag("trace")
                    .getTagList("writes", 10)
                    .tagCount() == 0
                && !resources.hasKey("ae")
                && resources.getTagList("looseItems", 10)
                    .tagCount() == 0
                && HologramFourMachineWorldAudit.looseItems(world, anchor[0], anchor[1], anchor[2])
                    .isEmpty(),
            "Native disconnect witness does not match this clear single-furnace world");
        var cells = saved.getTagList("cells", 10);
        require(cells.tagCount() == 34, "Expected all 34 owned EBF positions in the witness");
        var seen = new java.util.HashSet<String>();
        var remaining = new java.util.ArrayList<int[]>();
        boolean controller = false;
        for (int i = 0; i < cells.tagCount(); i++) {
            var expected = cells.getCompoundTagAt(i);
            // The 1.7 SNBT parser preserves the delimiters of a quoted empty string.
            if ("\"\"".equals(expected.getString("tileClass"))) expected.setString("tileClass", "");
            int[] p = expected.getIntArray("position");
            require(
                p.length == 3 && Math.abs(p[0] - anchor[0]) <= 1
                    && p[1] >= anchor[1]
                    && p[1] <= anchor[1] + 3
                    && p[2] >= anchor[2]
                    && p[2] <= anchor[2] + 2
                    && !(p[0] == anchor[0] && p[2] == anchor[2] + 1 && p[1] > anchor[1] && p[1] < anchor[1] + 3)
                    && seen.add(Arrays.toString(p)),
                "Unowned or duplicate EBF recovery coordinate");
            requireLoaded(world, p);
            var actual = HologramFourMachineWorldAudit.cell(world, p[0], p[1], p[2]);
            for (String key : new String[] { "block", "metadata", "tileClass", "metaTileId", "metaTileClass", "front",
                "nativeInventory" })
                require(
                    java.util.Objects.equals(expected.getTag(key), actual.getTag(key)),
                    "Saved EBF member changed at " + Arrays.toString(p) + " field " + key);
            if ("minecraft:air".equals(expected.getString("block"))) continue;
            if (world.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity base) require(
                actor.getUniqueID()
                    .equals(base.getOwnerUuid())
                    && actor.getCommandSenderName()
                        .equals(base.getOwnerName()),
                "A remaining EBF component is not owned by the fixture actor");
            if (Arrays.equals(p, anchor)) controller = true;
            else remaining.add(p);
        }
        require(controller && remaining.size() == 26, "Native state differs from exactly seven committed removals");
        return remaining;
    }

    private static int restoreEbfFixture(WorldServer world, EntityPlayerMP actor, int[] controller,
        List<int[]> remaining) {
        int x = controller[0], y = controller[1], z = controller[2];
        var platform = new java.util.ArrayList<int[]>();
        var knownMembers = new java.util.HashSet<String>();
        for (int[] p : remaining) knownMembers.add(Arrays.toString(p));
        for (int dx = -1; dx <= 3; dx++) for (int dy = 0; dy < 4; dy++) for (int dz = 0; dz < 3; dz++) {
            if (dx == 0 && dy == 0 && dz == 0) continue;
            int[] pos = { x + dx, y + dy, z + dz };
            requireLoaded(world, pos);
            require(knownMembers.contains(Arrays.toString(pos)) || air(world, pos), "Unexpected EBF body or neighbor");
        }
        if (!air(world, controller)) {
            var tile = world.getTileEntity(x, y, z);
            require(
                world.getBlock(x, y, z) == GregTechAPI.sBlockMachines && tile instanceof BaseMetaTileEntity base
                    && base.getMetaTileID() == HologramFourMachineSpec.EBF.registeredController()
                        .getItemDamage()
                    && actor.getUniqueID()
                        .equals(base.getOwnerUuid())
                    && actor.getCommandSenderName()
                        .equals(base.getOwnerName())
                    && base.getMetaTileEntity() instanceof MTEElectricBlastFurnace ebf
                    && ebf.getExtendedFacing() == ExtendedFacing.NORTH_NORMAL_NONE
                    && !ebf.mMachine
                    && !base.isActive(),
                "Unexpected controller identity at the unformed EBF recovery site");
            var base = (BaseMetaTileEntity) tile;
            for (int slot = 0; slot < base.getSizeInventory(); slot++)
                require(base.getStackInSlot(slot) == null, "Unformed EBF contains physical stock");
            for (var side : ForgeDirection.VALID_DIRECTIONS)
                require(!base.hasCoverAtSide(side), "Unformed EBF contains a cover");
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -5; dz <= -3; dz++) {
            int[] pos = { x + dx, y - 1, z + dz };
            requireLoaded(world, pos);
            if (air(world, pos)) continue;
            require(
                world.getBlock(pos[0], pos[1], pos[2]) == Blocks.stone
                    && world.getBlockMetadata(pos[0], pos[1], pos[2]) == 0
                    && world.getTileEntity(pos[0], pos[1], pos[2]) == null,
                "Unexpected EBF platform block");
            platform.add(pos);
        }
        for (int[] p : remaining) {
            if (world.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity base)
                for (int slot = 0; slot < base.getSizeInventory(); slot++)
                    if (base.getStackInSlot(slot) != null && base.isValidSlot(slot))
                        base.setInventorySlotContents(slot, null);
            remove(world, p);
        }
        if (!air(world, controller)) remove(world, controller);
        for (int[] pos : platform) remove(world, pos);
        if (!remaining.isEmpty()) require(
            HologramFourMachineWorldAudit.looseItems(world, x, y, z)
                .isEmpty(),
            "Owned EBF fixture cleanup emitted unexpected loose items");
        return platform.size();
    }

    private static void removeInventoryRow(NBTTagList items, int slot) {
        for (int i = 0; i < items.tagCount(); i++) if ((items.getCompoundTagAt(i)
            .getByte("Slot") & 255) == slot) {
                items.removeTag(i);
                return;
            }
    }

    /**
     * Recover only the pre-preview fixture. The ledger establishes the air preflight; the native definition
     * establishes the exact block at every occupied body coordinate. A changed or unproved block aborts the pass.
     */
    private static int restoreNeighbor(WorldServer world, EntityPlayerMP actor, Path save, String run, Path path,
        String expectedSha, int[] controller) throws Exception {
        require(
            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) <= 8L * 1024 * 1024,
            "Missing or oversized center checkpoint");
        path = path.toRealPath();
        require(
            path.getFileName()
                .toString()
                .equals("center-neighbor-owned-recovery.txt")
                && path.getParent()
                    .getFileName()
                    .toString()
                    .equals(run),
            "Wrong center checkpoint scope");
        byte[] bytes = Files.readAllBytes(path);
        require(
            Hashing.sha256()
                .hashBytes(bytes)
                .toString()
                .equals(expectedSha),
            "Center checkpoint identity changed");
        List<String> lines = Arrays.asList(new String(bytes, StandardCharsets.UTF_8).split("\\r?\\n"));
        require(
            lines.size() > 7 && lines.size() <= HologramBlueprintLimits.MAX_CELLS + 7
                && lines.get(0)
                    .equals("GTMB owned center native preparation v1")
                && lines.get(1)
                    .startsWith("world=")
                && save.equals(
                    Paths.get(
                        lines.get(1)
                            .substring(6))
                        .toRealPath())
                && lines.get(2)
                    .equals("actor=" + actor.getUniqueID())
                && lines.get(3)
                    .startsWith("originalPose=")
                && lines.get(4)
                    .startsWith("originalMotion=")
                && lines.get(5)
                    .startsWith("nativeChunks=")
                && lines.get(6)
                    .equals("Every following coordinate was preflight air/noTE; only these may be removed."),
            "Center checkpoint format, world or actor differs");
        LongLinkedOpenHashSet owned = new LongLinkedOpenHashSet(lines.size() - 7);
        LongLinkedOpenHashSet chunks = new LongLinkedOpenHashSet();
        int x = controller[0], y = controller[1], z = controller[2];
        long anchor = CoordinatePacker.pack(x, y, z);
        for (int i = 7; i < lines.size(); i++) {
            String[] coords = lines.get(i)
                .split(",", -1);
            require(coords.length == 3, "Invalid center checkpoint position");
            int bx = Integer.parseInt(coords[0]), by = Integer.parseInt(coords[1]), bz = Integer.parseInt(coords[2]);
            require(
                Math.abs((long) bx - x) <= 256 && by > 0
                    && by < 255
                    && Math.abs((long) bz - z) <= 256
                    && owned.add(CoordinatePacker.pack(bx, by, bz)),
                "Out of scope or duplicate center coordinate");
            chunks.add(((long) (bx >> 4) << 32) | ((bz >> 4) & 0xffffffffL));
        }
        require(
            owned.contains(anchor) && chunks.size() <= 256
                && lines.get(5)
                    .startsWith("nativeChunks=" + chunks.size() + " "),
            "Center checkpoint lacks its anchor or exact chunk scope");
        var itemClass = Class.forName("com.miaokatze.gtsr.common.api.enums.GTSRItemList");
        var centerItem = (ItemStack) itemClass.getMethod("get", int.class)
            .invoke(
                itemClass.getField("OreIntegrationCenter")
                    .get(null),
                1);
        require(
            centerItem != null && centerItem.getItem() instanceof gregtech.common.blocks.ItemMachines,
            "Exact registered center item unavailable");
        var detached = HologramNativeTargetPlan
            .freshController(centerItem.getItemDamage(), ExtendedFacing.DEFAULT, new NBTTagCompound());
        var machine = detached.getMetaTileEntity();
        require(
            CONTROLLER_CLASS.equals(
                machine.getClass()
                    .getName()),
            "Unexpected controller class for recovery");
        detached.xCoord = x;
        detached.yCoord = y;
        detached.zCoord = z;
        var declarations = HologramResourceWorld.declarations(GregTechAPI.sBlockMachines, 0);
        declarations.tile = detached;
        detached.setWorldObj(declarations);
        var preview = HologramNativePreviewWorld.open(detached);
        preview.rangeOnly(true);
        detached.setWorldObj(preview);
        var channels = new NBTTagCompound();
        channels.setInteger("ore_center_sectors", 5);
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
        RunnableMachineUpdate.setCurrentThreadEnabled(false);
        try {
            ((IConstructable) machine).construct(HologramNativeTargetPlan.canonicalTrigger(1, channels), false);
            Long2ObjectOpenHashMap<HologramNativePreviewWorld.Placement> body = new Long2ObjectOpenHashMap<>();
            var positions = preview.placements();
            while (positions.hasNext()) {
                var entry = positions.next();
                long key = CoordinatePacker.pack(entry.x(), entry.y(), entry.z());
                if (key == anchor || entry.block() == Blocks.air) continue;
                require(
                    owned.contains(key) && entry.tile() == null && body.put(key, entry) == null,
                    "Native center body no longer agrees with the air preflight");
            }
            require(body.size() == 136_392, "Wrong native five-sector center body size");
            int standingZ = standingZ(x, y, z, body, owned);
            for (long chunkPosition : chunks) loadExactChunk(world, (int) (chunkPosition >> 32), (int) chunkPosition);
            LongLinkedOpenHashSet remove = new LongLinkedOpenHashSet();
            for (long key : owned) {
                int bx = CoordinatePacker.unpackX(key), by = CoordinatePacker.unpackY(key),
                    bz = CoordinatePacker.unpackZ(key);
                Block block = world.getBlock(bx, by, bz);
                var tile = world.getTileEntity(bx, by, bz);
                if (block == Blocks.air && tile == null) continue;
                if (key == anchor) {
                    require(
                        block == GregTechAPI.sBlockMachines && tile instanceof BaseMetaTileEntity base
                            && base.getMetaTileID() == centerItem.getItemDamage()
                            && actor.getUniqueID()
                                .equals(base.getOwnerUuid())
                            && actor.getCommandSenderName()
                                .equals(base.getOwnerName())
                            && base.getMetaTileEntity() instanceof IAlignment alignment
                            && alignment.getExtendedFacing() == ExtendedFacing.DEFAULT,
                        "Unexpected native center anchor before recovery");
                    var controllerTile = (BaseMetaTileEntity) tile;
                    for (int slot = 0; slot < controllerTile.getSizeInventory(); slot++) require(
                        controllerTile.getStackInSlot(slot) == null,
                        "Native center fixture contains real items");
                    continue;
                }
                var expected = body.get(key);
                boolean platform = by == y - 1 && Math.abs(bx - x) <= 1 && Math.abs(bz - standingZ) <= 1;
                require(
                    tile == null && (platform && block == Blocks.stone && world.getBlockMetadata(bx, by, bz) == 0
                        || expected != null && expected.block() == block
                            && world.getBlockMetadata(bx, by, bz) == expected.meta()),
                    "Unexpected fixture block at " + bx + "," + by + "," + bz);
                remove.add(key);
            }
            require(
                recoveryState(world, actor).getBoolean("clear"),
                "Native work became pending before center cleanup");
            if (!air(world, controller)) {
                ((BaseMetaTileEntity) world.getTileEntity(x, y, z)).disableWorking();
                remove(world, controller);
                remove.add(anchor);
            }
            for (long key : remove) if (key != anchor) remove(
                world,
                new int[] { CoordinatePacker.unpackX(key), CoordinatePacker.unpackY(key),
                    CoordinatePacker.unpackZ(key) });
            for (long key : owned) require(
                air(
                    world,
                    new int[] { CoordinatePacker.unpackX(key), CoordinatePacker.unpackY(key),
                        CoordinatePacker.unpackZ(key) }),
                "Owned center fixture still contains a block");
            return remove.size();
        } finally {
            detached.setWorldObj(declarations);
            RunnableMachineUpdate.setCurrentThreadEnabled(updates);
        }
    }

    private static int standingZ(int x, int y, int z, Long2ObjectOpenHashMap<?> body, LongLinkedOpenHashSet owned) {
        for (int distance : new int[] { 4, 8, 16, 24, 32, 48 }) {
            int candidate = z - distance;
            boolean free = true;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++)
                free &= !body.containsKey(CoordinatePacker.pack(x + dx, y + dy, candidate + dz));
            if (!free) continue;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 2; dy++) require(
                owned.contains(CoordinatePacker.pack(x + dx, y + dy, candidate + dz)),
                "No proved center platform");
            return candidate;
        }
        throw new IllegalStateException("No defined center platform");
    }

    private static void requireLoaded(WorldServer world, int[] p) {
        require(
            world.theChunkProviderServer.chunkExists(p[0] >> 4, p[2] >> 4)
                && !(world.getChunkFromBlockCoords(p[0], p[2]) instanceof EmptyChunk),
            "Owned fixture chunk was not loaded: " + Arrays.toString(p));
    }

    private static void loadExactChunk(WorldServer world, int cx, int cz) {
        Chunk chunk = world.theChunkProviderServer.loadChunk(cx, cz);
        require(
            chunk != null && !(chunk instanceof EmptyChunk)
                && chunk.isChunkLoaded
                && chunk.xPosition == cx
                && chunk.zPosition == cz
                && world.theChunkProviderServer.chunkExists(cx, cz),
            "The exact fixture chunk could not be reopened");
    }

    private static boolean air(WorldServer world, int[] p) {
        Block block = world.getBlock(p[0], p[1], p[2]);
        return block == Blocks.air && world.getTileEntity(p[0], p[1], p[2]) == null;
    }

    private static void remove(WorldServer world, int[] p) {
        require(
            world.setBlockToAir(p[0], p[1], p[2]) && air(world, p),
            "Fixture coordinate did not restore to air: " + Arrays.toString(p));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
