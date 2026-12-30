// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;

/** One selected physical cell in, one literal blueprint cell out. Selection never calls a machine definition. */
final class HologramLiteralAreaWriter {

    private final Set<String> paletteKeys = new HashSet<>();
    private long expandedNbt;

    void append(HologramPresets.Preset draft, Block block, int meta, TileEntity tile, int x, int y, int z)
        throws IOException {
        append(draft, block, meta, tile, x, y, z, null);
    }

    void append(HologramPresets.Preset draft, Block block, int meta, TileEntity tile, int x, int y, int z,
        EntityPlayer player) throws IOException {
        append(
            draft,
            block,
            meta,
            tile,
            x,
            y,
            z,
            player,
            tile == null ? null : tile.getWorldObj(),
            tile == null ? 0 : tile.xCoord,
            tile == null ? 0 : tile.yCoord,
            tile == null ? 0 : tile.zCoord);
    }

    void append(HologramPresets.Preset draft, Block block, int meta, TileEntity tile, int x, int y, int z,
        EntityPlayer player, net.minecraft.world.World sourceWorld, int sourceX, int sourceY, int sourceZ)
        throws IOException {
        boolean packed = draft.cells instanceof HologramLiteralCaptureRows;
        if (packed) HologramBlueprintLimits.requireLocal((long) draft.cells.size() + 1);
        else HologramBlueprintLimits.require((long) draft.cells.size() + 1);
        NBTTagCompound data = tile == null ? null : HologramNativeCapture.capture(tile);
        HologramNativeConfiguration.capture(tile, player, data);
        ItemStack item = HologramArea.serverSample(block, meta, tile, data, sourceWorld, sourceX, sourceY, sourceZ);
        HologramPresets.Cell cell = item == null ? new HologramPresets.Cell()
            : HologramPresets.cell(item, x, y, z, -1, false);
        cell.x = x;
        cell.y = y;
        cell.z = z;
        cell.block = Block.blockRegistry.getNameForObject(block);
        cell.metadata = meta;
        if (tile instanceof IGregTechTileEntity gt) cell.facing = HologramBlockIdentity.front(gt);
        if (item != null && item.hasTagCompound()) {
            HologramBlueprintNbt.Encoded encoded = HologramBlueprintNbt
                .encodeCapturedWithSize(block, item.getTagCompound());
            cell.itemNbt = encoded.value;
            expandedNbt += encoded.expandedBytes;
        }
        if (data != null) {
            HologramBlueprintNbt.Encoded encoded = HologramAeBlueprint.supports(block, data)
                ? HologramBlueprintNbt.encodeCanonicalWithSize(block, data)
                : HologramBlueprintNbt.encodeCapturedWithSize(block, data);
            cell.tileNbt = encoded.value;
            expandedNbt += encoded.expandedBytes;
        }
        if (expandedNbt > 64L * 1024 * 1024) throw new IOException("区域设备 NBT 超过 64MiB 上限，请拆分选区");
        // Ordinary blueprints preserve this actual device and its NBT. Machine declarations
        // and tool-channel substitutions belong exclusively to standalone controller mode.
        if (packed) ((HologramLiteralCaptureRows) draft.cells).append(cell, block, tile != null);
        else draft.cells.add(cell);
        if (item != null && paletteKeys.add(cell.item + ":" + cell.damage))
            draft.palette.add(HologramPresets.cell(item, 0, 0, 0, -1, false));
    }
}
