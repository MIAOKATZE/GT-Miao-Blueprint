// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.util.ForgeDirection;

/** A detached client world: tile callbacks can read the snapshot, but cannot change its cells. */
final class HologramRenderWorld extends HologramDetachedClientWorld {

    private IBlockAccess access;
    private MetadataOverride metadataOverride;

    HologramRenderWorld(HologramBlockAccess access) {
        this((IBlockAccess) access);
    }

    HologramRenderWorld(IBlockAccess access) {
        super("GTMB render snapshot");
        this.access = access;
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        return access == null ? net.minecraft.init.Blocks.air : access.getBlock(x, y, z);
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        if (metadataOverride != null && metadataOverride.matches(x, y, z) && metadataOverride.metadata != null)
            return metadataOverride.metadata;
        return access == null ? 0 : access.getBlockMetadata(x, y, z);
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        return access == null ? null : access.getTileEntity(x, y, z);
    }

    @Override
    public BiomeGenBase getBiomeGenForCoords(int x, int z) {
        return access instanceof HologramBlockAccess view ? view.getBiomeGenForCoords(x, z) : BiomeGenBase.plains;
    }

    @Override
    public int getLightBrightnessForSkyBlocks(int x, int y, int z, int minimum) {
        return access instanceof HologramBlockAccess view ? view.getLightBrightnessForSkyBlocks(x, y, z, minimum)
            : 0xf000f0;
    }

    @Override
    public float getLightBrightness(int x, int y, int z) {
        return access instanceof HologramBlockAccess view ? view.brightness(x, y, z) : 1;
    }

    @Override
    public int getBlockLightOpacity(int x, int y, int z) {
        if (x < -30000000 || z < -30000000 || x >= 30000000 || z >= 30000000 || y < 0 || y >= 256) return 0;
        return getBlock(x, y, z).getLightOpacity(this, x, y, z);
    }

    @Override
    public boolean isSideSolid(int x, int y, int z, ForgeDirection side, boolean fallback) {
        if (x < -30000000 || z < -30000000 || x >= 30000000 || z >= 30000000) return fallback;
        return getBlock(x, y, z).isSideSolid(this, x, y, z, side);
    }

    @Override
    public boolean blockExists(int x, int y, int z) {
        return access != null
            && (access instanceof HologramBlockAccess ? ((HologramBlockAccess) access).contains(x, y, z)
                : !access.isAirBlock(x, y, z));
    }

    @Override
    public boolean setBlockMetadataWithNotify(int x, int y, int z, int meta, int flags) {
        if (flags == 4 && metadataOverride != null && metadataOverride.matches(x, y, z)) {
            metadataOverride.metadata = meta;
            return true;
        }
        return false;
    }

    /** A reviewed renderer can impersonate material metadata only at its own detached tile position. */
    MetadataOverride metadataOverride(TileEntity tile) {
        if (tile == null || tile.getWorldObj() != this
            || metadataOverride != null
            || getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord) != tile)
            throw new IllegalArgumentException("Metadata override requires one matching detached tile");
        metadataOverride = new MetadataOverride(tile.xCoord, tile.yCoord, tile.zCoord);
        return metadataOverride;
    }

    final class MetadataOverride implements HologramNativeRenderRegistry.RenderScope {

        final int x, y, z;
        Integer metadata;

        MetadataOverride(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        boolean matches(int x, int y, int z) {
            return this.x == x && this.y == y && this.z == z;
        }

        @Override
        public IBlockAccess access() {
            return HologramRenderWorld.this;
        }

        @Override
        public void close() {
            metadata = null;
            if (metadataOverride == this) metadataOverride = null;
        }
    }
}
