// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.blocks.BlockFrameBox;

/** Server-owned region selection and resumable read-only world import. */
final class HologramArea extends HologramAreaSelection {

    boolean selecting, imported, importing;
    int x, y, z, minX, minY, minZ, maxX, maxY, maxZ;
    HologramPresets.Preset blueprint;
    final Map<String, Structure> structures = new LinkedHashMap<>();
    final Map<String, java.util.LinkedHashSet<String>> members = new java.util.HashMap<>();
    final java.util.Set<String> edited = new java.util.HashSet<>();
    String importPhase = "blocks";
    HologramAreaPreparation preparation;
    HologramSession staging;
    Map<String, HologramSession> declarationSessions = new java.util.HashMap<>();
    HologramBlueprintProjection.Population population;
    HologramResourcePlanner.PlanTask planTask;
    private HologramLiteralAreaWriter writer;
    private HologramAreaBlockCursor blockCursor;
    String active = "";

    public boolean contains(int xx, int yy, int zz) {
        if (regions.isEmpty()) return xx >= minX && xx <= maxX && yy >= minY && yy <= maxY && zz >= minZ && zz <= maxZ;
        boolean selected = false;
        for (Region region : regions) if (region.contains(xx, yy, zz)) selected = !"subtract".equals(region.mode);
        return selected;
    }

    static final class Structure {

        final String id;
        final int x, y, z;
        final MTEEnhancedMultiBlockBase<?> machine;
        boolean enabled = true;
        HologramCapture capture;

        Structure(int x, int y, int z, MTEEnhancedMultiBlockBase<?> machine) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.machine = machine;
            id = x + "," + y + "," + z;
        }
    }

    void begin(World world) throws IOException {
        cancelImportWork();
        int[] bounds = bounds();
        minX = bounds[0];
        minY = bounds[1];
        minZ = bounds[2];
        maxX = bounds[3];
        maxY = bounds[4];
        maxZ = bounds[5];
        if (minY < 0 || maxY >= world.getHeight()) throw new IOException("区域高度无效");
        if (minX < -30000000 || maxX >= 30000000 || minZ < -30000000 || maxZ >= 30000000)
            throw new IOException("区域超出世界坐标边界");
        blockCursor = new HologramAreaBlockCursor(resolvedRegions());
        x = minX;
        y = minY;
        z = minZ;
        blueprint = new HologramPresets.Preset();
        blueprint.cells = new HologramLiteralCaptureRows(true);
        blueprint.schema = 2;
        blueprint.name = "施工区域";
        blueprint.controllerType = "area";
        structures.clear();
        members.clear();
        edited.clear();
        importPhase = "blocks";
        declarationSessions = new java.util.HashMap<>();
        writer = new HologramLiteralAreaWriter();
        importing = true;
        imported = false;
    }

    /** No world mutation or material extraction occurs during import. */
    boolean tick(EntityPlayerMP player) throws IOException {
        if (imported) return true;
        World world = player.worldObj;
        long deadline = HologramWorkBudget.deadline(HologramWorkBudget.remainingNanos(HologramWorkBudget.SLICE_NANOS));
        for (int work = 0; !blockCursor.done() && work < 4096; work++) {
            if (work > 0 && System.nanoTime() >= deadline) break;
            if (!blockCursor.step((cx, sy, cz) -> emptySection(world, cx, sy, cz))) continue;
            x = blockCursor.x;
            y = blockCursor.y;
            z = blockCursor.z;
            if (contains(x, y, z)) {
                if (!world.blockExists(x, y, z)) throw new IOException("区域包含未加载区块，导入已停止");
                Block block = world.getBlock(x, y, z);
                if (block == Blocks.air) continue;
                int meta = world.getBlockMetadata(x, y, z);
                TileEntity tile = world.getTileEntity(x, y, z);
                writer.append(blueprint, block, meta, tile, x - minX, y - minY, z - minZ, player, world, x, y, z);
            }
        }
        if (!blockCursor.done()) return false;
        if (preparation == null) {
            writer = null;
            preparation = new HologramAreaPreparation();
        }
        if ("blocks".equals(importPhase)) importPhase = "networks";
        if ("networks".equals(importPhase)) {
            if (preparation.captureNetworks(blueprint, Integer.MAX_VALUE, deadline)) {
                importPhase = "canonicalize";
                preparation.start(blueprint);
            }
            return false;
        }
        if ("canonicalize".equals(importPhase)) {
            if (!preparation.start(blueprint) || !preparation.ready()) return false;
            blueprint = preparation.result();
            preparation = null;
            blockCursor = null;
            imported = true;
            if (blueprint.sourceItemFrames != null && !blueprint.sourceItemFrames.isEmpty()) {
                net.minecraft.util.IChatComponent report = new net.minecraft.util.ChatComponentTranslation(
                    "gtmb.area.source_frames",
                    blueprint.sourceItemFrames.size()
                        + (Boolean.TRUE.equals(blueprint.sourceItemFramesTruncated) ? "+" : ""));
                int shown = 0;
                for (HologramPresets.FrameNote frame : blueprint.sourceItemFrames) {
                    if (frame.item == null || !(Item.itemRegistry.getObject(frame.item) instanceof Item item)) continue;
                    report.appendText(shown == 0 ? " " : ", ");
                    report.appendSibling(new ItemStack(item, 1, frame.damage).func_151000_E());
                    if (++shown == 3) break;
                }
                player.addChatMessage(report);
            }
            // The workflow takes ownership of the literal snapshot and prepares its projection.
            importPhase = "captured";
            return true;
        }
        return false;
    }

    void cancelImportWork() {
        if (importing) {
            // Only the unpublished draft belongs to this import. A published editor owns its snapshot.
            blueprint = null;
            importing = imported = false;
        }
        if (preparation != null) preparation.cancel();
        preparation = null;
        writer = null;
        staging = null;
        if (!imported) declarationSessions.clear();
        population = null;
        planTask = null;
        blockCursor = null;
    }

    private boolean emptySection(World world, int chunkX, int sectionY, int chunkZ) throws IOException {
        if (!world.getChunkProvider()
            .chunkExists(chunkX, chunkZ)) throw new IOException("区域包含未加载区块，导入已停止");
        net.minecraft.world.chunk.Chunk chunk = world.getChunkFromChunkCoords(chunkX, chunkZ);
        return blockCursor.emptySection(chunk, sectionY, blueprint, minX, minY, minZ);
    }

    /** Current import phase; no source-world reads are needed for the progress display. */
    String importStage() {
        return importPhase;
    }

    long importDone() {
        if ("blocks".equals(importPhase)) {
            return blockCursor == null ? 0 : blockCursor.completed();
        }
        if ("networks".equals(importPhase)) return preparation == null ? 0 : preparation.networksDone();
        if ("canonicalize".equals(importPhase)) return preparation == null ? 0 : preparation.progress().done;
        if ("projection".equals(importPhase)) return population == null ? 0 : population.completed();
        if ("plan".equals(importPhase)) return planTask == null ? 0 : planTask.completed();
        return 0;
    }

    long importTotal() {
        if ("blocks".equals(importPhase)) return blockCursor == null ? 0 : blockCursor.total();
        if ("canonicalize".equals(importPhase)) return preparation == null ? 1 : preparation.progress().total;
        if ("projection".equals(importPhase)) return population == null ? 0 : population.total();
        if ("plan".equals(importPhase)) return planTask == null ? 0 : planTask.total();
        if ("networks".equals(importPhase) && blueprint != null
            && blueprint.cells instanceof HologramLiteralCaptureRows packed)
            return packed.sensitive()
                .size();
        return blueprint == null ? 0 : blueprint.cells.size();
    }

    String importUnit() {
        if ("projection".equals(importPhase) || "plan".equals(importPhase) || "canonicalize".equals(importPhase))
            return "entries";
        return "cells";
    }

    HologramAreaPreparation.Progress progressSnapshot() {
        if ("canonicalize".equals(importPhase) && preparation != null) return preparation.progress();
        return new HologramAreaPreparation.Progress(importDetail(), importDone(), importTotal());
    }

    String importDetail() {
        if ("canonicalize".equals(importPhase) && preparation != null) return preparation.progress().phase;
        if ("plan".equals(importPhase) && planTask != null) return planTask.phase();
        return "";
    }

    /** Progress belongs to the current phase, with no estimated weights between unrelated operations. */
    int importProgress() {
        HologramAreaPreparation.Progress current = progressSnapshot();
        return current.total <= 0 ? 0
            : (int) Math.max(0, Math.min(importing ? 99 : 100, 100D * current.done / current.total));
    }

    /** Inventory identity is read without client-only pick hooks or harvesting callbacks. */
    static ItemStack serverSample(Block block, int metadata, TileEntity tile) {
        boolean precapture = HologramAeBlueprint.supports(block) || (block != null && block.getClass()
            .getName()
            .equals("codechicken.multipart.BlockMultipart"))
            || HologramEnderStoragePlacement.isEnderStorageBlock(block);
        try {
            return serverSample(
                block,
                metadata,
                tile,
                !precapture || tile == null ? null : HologramNativeCapture.capture(tile));
        } catch (IOException unsupported) {
            return null;
        }
    }

    static ItemStack serverSample(Block block, int metadata, TileEntity tile, NBTTagCompound data) {
        return serverSample(
            block,
            metadata,
            tile,
            data,
            tile == null ? null : tile.getWorldObj(),
            tile == null ? 0 : tile.xCoord,
            tile == null ? 0 : tile.yCoord,
            tile == null ? 0 : tile.zCoord);
    }

    static ItemStack serverSample(Block block, int metadata, TileEntity tile, NBTTagCompound data,
        net.minecraft.world.World sourceWorld, int x, int y, int z) {
        if (tile instanceof IGregTechTileEntity gt) return HologramGtNativeItemState.sample(block, gt);
        if (block instanceof BlockFrameBox) return ((BlockFrameBox) block).getStackForm(1, metadata);
        if (data == null && tile != null && HologramEnderStoragePlacement.isEnderStorageBlock(block)) {
            try {
                data = HologramNativeCapture.capture(tile);
            } catch (IOException unsupported) {
                return null;
            }
        }
        if (HologramAeBlueprint.supports(block, data)) {
            try {
                return HologramAeBlueprint.sampleIdentity(block, metadata, data);
            } catch (IOException unsupported) {
                return null;
            }
        }
        if (HologramNativePlacement.supported(block, data)) {
            try {
                return data != null && HologramEnderStoragePlacement.isEnderStorageBlock(block)
                    ? HologramEnderStoragePlacement.sampleStack(block, metadata, data)
                    : HologramNativePlacement.sample(block, metadata, tile);
            } catch (IOException unsupported) {
                // Preserve its real block and complete tile NBT as an unsupported draft cell.
                return null;
            }
        }
        try {
            Integer actual = sourceWorld == null ? null : HologramMaterialDescriptor.actualDamage(sourceWorld, x, y, z);
            if (sourceWorld != null && actual == null) return null;
            return HologramBlockIdentity
                .materialStack(block, actual == null ? HologramPresets.materialDamage(block, metadata) : actual);
        } catch (IOException unsupported) {
            // Retain the world cell as unsupported instead of publishing a different payable item variant.
            return null;
        }
    }

    String member(int xx, int yy, int zz) {
        List<String> ids = memberships(xx, yy, zz);
        return ids.isEmpty() ? "" : ids.get(0);
    }

    void addMember(String position, String id) {
        // Controllers retain their own structure; shared declared walls may belong to several.
        if (structures.containsKey(position) && !position.equals(id)) return;
        members.computeIfAbsent(position, ignored -> new java.util.LinkedHashSet<>())
            .add(id);
    }

    List<String> memberships(int xx, int yy, int zz) {
        java.util.Set<String> ids = members.get(xx + "," + yy + "," + zz);
        return ids == null ? new ArrayList<>() : new ArrayList<>(ids);
    }

    NBTTagList labels() {
        NBTTagList list = new NBTTagList();
        for (Structure structure : structures.values()) {
            NBTTagCompound row = new NBTTagCompound();
            row.setString("id", structure.id);
            row.setInteger("x", structure.x);
            row.setInteger("y", structure.y);
            row.setInteger("z", structure.z);
            row.setString("name", structure.machine.getLocalName());
            row.setBoolean("enabled", structure.enabled);
            row.setBoolean("formed", structure.machine.mMachine);
            row.setBoolean("declared", structure.capture != null && !structure.capture.incomplete);
            list.appendTag(row);
        }
        return list;
    }

}
