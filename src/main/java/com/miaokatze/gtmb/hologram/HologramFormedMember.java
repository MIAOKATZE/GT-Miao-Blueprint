// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.structure.ISpecialItemBlock;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Original member and its loaded chunk, captured without loading a chunk or creating a tile. */
@Desugar
record HologramFormedMember(int x, int y, int z, Chunk chunk, Block block, int metadata, TileEntity tile,
    IMetaTileEntity metaTile, int metaId, int facing, boolean controller) {

    static HologramFormedMember read(WorldServer world, LongHashMap index, int x, int y, int z, boolean controller)
        throws IOException {
        if (!HologramWorldFlow.worldPosition(x, y, z, world.getHeight())) throw changed();
        var chunk = HologramCutWorld.loadedNativeChunk(world, index, x >> 4, z >> 4);
        if (chunk == null) throw unloaded();
        int localX = x & 15, localZ = z & 15;
        var block = chunk.getBlock(localX, y, localZ);
        int metadata = chunk.getBlockMetadata(localX, y, localZ);
        var tile = (TileEntity) chunk.chunkTileEntityMap.get(new ChunkPosition(localX, y, localZ));
        if (tile != null && !liveTile(tile, world, x, y, z)) throw changed();
        IMetaTileEntity metaTile = null;
        int metaId = -1, facing = -1;
        if (tile instanceof BaseMetaTileEntity base) {
            metaTile = base.getMetaTileEntity();
            if (block != GregTechAPI.sBlockMachines || metaTile == null || metaTile.getBaseMetaTileEntity() != base)
                throw changed();
            metaId = base.getMetaTileID();
            facing = HologramBlockIdentity.front(base);
        } else if (block == GregTechAPI.sBlockMachines) throw changed();
        return new HologramFormedMember(x, y, z, chunk, block, metadata, tile, metaTile, metaId, facing, controller);
    }

    private static boolean liveTile(TileEntity tile, World world, int x, int y, int z) {
        return !tile.isInvalid() && tile.getWorldObj() == world
            && tile.xCoord == x
            && tile.yCoord == y
            && tile.zCoord == z;
    }

    boolean chunkCurrent(WorldServer world, LongHashMap index) {
        var provider = world.theChunkProviderServer;
        return provider != null && provider.worldObj == world
            && provider.loadedChunkHashMap == index
            && HologramCutWorld.loadedNativeChunk(world, index, x >> 4, z >> 4) == chunk;
    }

    boolean originalInChunk() {
        return block == chunk.getBlock(x & 15, y, z & 15) && metadata == chunk.getBlockMetadata(x & 15, y, z & 15)
            && tile == chunk.chunkTileEntityMap.get(new ChunkPosition(x & 15, y, z & 15))
            && (tile == null || liveTile(tile, chunk.worldObj, x, y, z))
            && (metaTile == null || tile instanceof BaseMetaTileEntity base && base.getMetaTileEntity() == metaTile
                && base.getMetaTileID() == metaId
                && metaTile.getBaseMetaTileEntity() == base
                && HologramBlockIdentity.front(base) == facing);
    }

    boolean emptyInChunk() {
        return chunk.getBlock(x & 15, y, z & 15) == Blocks.air
            && chunk.chunkTileEntityMap.get(new ChunkPosition(x & 15, y, z & 15)) == null;
    }

    ItemStack material() {
        ItemStack stack = HologramBlockIdentity.materialStack(block, metaTile == null ? metadata : metaId);
        if (metaTile == null && stack != null && stack.getItem() instanceof ISpecialItemBlock special)
            stack.setItemDamage(special.getItemMetaFromBlockMeta(block, metadata));
        return stack;
    }

    void requireAccess(EntityPlayerMP player) throws IOException {
        if (!accessAllowed(player)) throw new IOException("机器里有锁定部件，请让部件主人解锁。");
    }

    boolean accessAllowed(EntityPlayerMP player) {
        return accessAllowed(tile, player);
    }

    static boolean accessAllowed(TileEntity tile, EntityPlayerMP player) {
        return !(tile instanceof BaseMetaTileEntity base) || !base.privateAccess()
            || player.getUniqueID()
                .equals(base.getOwnerUuid())
            || player.getCommandSenderName()
                .equals(base.getOwnerName());
    }

    static BaseMetaTileEntity loadedController(World world, int x, int y, int z) throws IOException {
        if (!(world instanceof WorldServer server)) throw unloaded();
        var origin = read(server, loadedIndex(server), x, y, z, true);
        return origin.tile instanceof BaseMetaTileEntity base ? base : null;
    }

    static LongHashMap loadedIndex(WorldServer server) throws IOException {
        if (server.theChunkProviderServer == null || server.theChunkProviderServer.worldObj != server) throw unloaded();
        var index = server.theChunkProviderServer.loadedChunkHashMap;
        try {
            HologramCutWorld.Edit.requireLiveIndex(index);
        } catch (IOException unavailable) {
            throw unloaded();
        }
        return index;
    }

    static IOException changed() {
        return new IOException("机器部件已变化，请重新预览。");
    }

    static IOException unloaded() {
        return new IOException("有部件所在区块未加载，请走近机器后重试。");
    }
}
