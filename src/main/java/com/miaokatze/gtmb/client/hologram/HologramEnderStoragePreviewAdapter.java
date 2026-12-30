// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.IIcon;
import net.minecraft.world.IBlockAccess;

import com.miaokatze.gtmb.hologram.HologramEnderStoragePlacement;

import cpw.mods.fml.client.registry.ISimpleBlockRenderingHandler;

/**
 * Zero-hard-dependency client preview adapter for CodeChicken EnderStorage ({@code BlockEnderStorage}).
 * Never imports {@code codechicken.enderstorage.*} and never instantiates a detached {@code TileFrequencyOwner}
 * (whose {@code storage} field is null off-world and causes native TESRs to NPE). Instead isolates the block
 * and renders a safe static proxy mesh with 3-wool frequency bands, orientation, and lock indicator.
 */
public final class HologramEnderStoragePreviewAdapter implements HologramNativeRenderRegistry.Adapter {

    public static final HologramEnderStoragePreviewAdapter INSTANCE = new HologramEnderStoragePreviewAdapter();
    public static final String PUBLIC_OWNER = "global";

    private static final int META_CHEST = 0;
    private static final int META_TANK = 1;
    private static final int MAX_FREQ = 4095;
    private static final int MAX_ROT = 3;

    /** Standard 16 Minecraft wool/dye RGB colors (white=0 .. black=15). */
    private static final int[] DYE_RGB = { 0xF9FFFE, 0xF9801D, 0xC74EBD, 0x3AB3DA, 0xFED83D, 0x80C71F, 0xF38BAA,
        0x474F52, 0x9D9D97, 0x169C9C, 0x8932B8, 0x3C44AA, 0x835432, 0x5E7C16, 0xB02E26, 0x1D1D21 };

    private static final ThreadLocal<PreviewSpec> ACTIVE_SPEC = new ThreadLocal<>();

    private static final ISimpleBlockRenderingHandler PROXY_RENDERER = new ISimpleBlockRenderingHandler() {

        @Override
        public void renderInventoryBlock(Block block, int metadata, int modelId, RenderBlocks renderer) {}

        @Override
        public boolean renderWorldBlock(IBlockAccess world, int x, int y, int z, Block block, int modelId,
            RenderBlocks renderer) {
            PreviewSpec spec = ACTIVE_SPEC.get();
            if (spec == null) {
                int meta = world == null ? META_CHEST : world.getBlockMetadata(x, y, z);
                spec = PreviewSpec.fromPayload(meta, null, null);
            }
            return renderProxy(renderer, block, x, y, z, spec);
        }

        @Override
        public boolean shouldRender3DInInventory(int modelId) {
            return false;
        }

        @Override
        public int getRenderId() {
            return -1;
        }
    };

    private HologramEnderStoragePreviewAdapter() {}

    public static boolean isEnderStorageBlock(Block block) {
        return HologramEnderStoragePlacement.isEnderStorageBlock(block);
    }

    public static boolean isEnderStorageTag(NBTTagCompound tag) {
        return HologramEnderStoragePlacement.isEnderStorageTag(tag);
    }

    public static int dyeRgb(int woolColorIndex) {
        return DYE_RGB[woolColorIndex & 0xF];
    }

    static PreviewSpec bind(PreviewSpec spec) {
        PreviewSpec previous = ACTIVE_SPEC.get();
        ACTIVE_SPEC.set(spec);
        return previous;
    }

    static void restore(PreviewSpec previous) {
        if (previous == null) ACTIVE_SPEC.remove();
        else ACTIVE_SPEC.set(previous);
    }

    static PreviewSpec fromCell(HologramState.Cell cell, boolean actual) {
        int meta = actual ? cell.meta : cell.wantMeta;
        NBTTagCompound tileTag = cell.hasDisplayTag(actual, "nativeTile", 10) ? cell.display(actual)
            .getCompoundTag("nativeTile") : null;
        ItemStack stack = actual ? cell.actualStack : cell.targetStack;
        return PreviewSpec.fromPayload(meta, tileTag, stack);
    }

    static PreviewSpec fromRawCell(HologramCutRawPreviewWorld.Cell cell) {
        if (cell == null) return PreviewSpec.fromPayload(META_CHEST, null, null);
        NBTTagCompound tileTag = cell.raw != null && cell.raw.hasKey("tile", 10) ? cell.raw.getCompoundTag("tile")
            : null;
        return PreviewSpec.fromPayload(cell.meta, tileTag, null);
    }

    @Override
    public boolean supports(Block block) {
        return isEnderStorageBlock(block);
    }

    @Override
    public boolean requiresTile(Block block, int metadata) {
        // Detached TileFrequencyOwner has storage == null; never instantiate or dispatch its TESR.
        return false;
    }

    @Override
    public ISimpleBlockRenderingHandler renderer(Block block, ISimpleBlockRenderingHandler registered) {
        return PROXY_RENDERER;
    }

    @Override
    public boolean allowsEmptyGeometry(Block block, int metadata, IBlockAccess access, int x, int y, int z) {
        return false;
    }

    /**
     * Renders a static proxy mesh (obsidian body, 3 frequency wool bands, oriented latch/dial for public vs private
     * lock) into {@code renderer} without touching {@code BlockEnderStorage}'s native TESR or {@code storage}.
     */
    static boolean renderProxy(RenderBlocks renderer, Block block, int x, int y, int z, PreviewSpec spec) {
        if (renderer == null || block == null) return false;
        PreviewSpec safe = spec == null ? PreviewSpec.fromPayload(META_CHEST, null, null) : spec;
        IIcon bodyIcon = safeIcon(Blocks.obsidian, 0);
        IIcon lockIcon = safeIcon(safe.locked ? Blocks.diamond_block : Blocks.gold_block, 0);
        try {
            if (safe.meta == META_TANK) {
                // Tank obsidian base + top rim + central body.
                renderBox(renderer, block, x, y, z, bodyIcon, 2 / 16.0, 0.0, 2 / 16.0, 14 / 16.0, 3 / 16.0, 14 / 16.0);
                renderBox(
                    renderer,
                    block,
                    x,
                    y,
                    z,
                    safeIcon(Blocks.stained_glass, 15),
                    3 / 16.0,
                    3 / 16.0,
                    3 / 16.0,
                    13 / 16.0,
                    12 / 16.0,
                    13 / 16.0);
                renderBox(
                    renderer,
                    block,
                    x,
                    y,
                    z,
                    bodyIcon,
                    2 / 16.0,
                    12 / 16.0,
                    2 / 16.0,
                    14 / 16.0,
                    15 / 16.0,
                    14 / 16.0);
                renderRotatedBox(
                    renderer,
                    block,
                    x,
                    y,
                    z,
                    lockIcon,
                    safe.rot,
                    6 / 16.0,
                    6 / 16.0,
                    13 / 16.0,
                    10 / 16.0,
                    10 / 16.0,
                    15 / 16.0);
                renderFrequencyBands(renderer, block, x, y, z, safe, 15 / 16.0, 16 / 16.0);
            } else {
                // Chest obsidian body + front latch.
                renderBox(renderer, block, x, y, z, bodyIcon, 1 / 16.0, 0.0, 1 / 16.0, 15 / 16.0, 14 / 16.0, 15 / 16.0);
                renderRotatedBox(
                    renderer,
                    block,
                    x,
                    y,
                    z,
                    lockIcon,
                    safe.rot,
                    7 / 16.0,
                    7 / 16.0,
                    15 / 16.0,
                    9 / 16.0,
                    11 / 16.0,
                    16 / 16.0);
                renderFrequencyBands(renderer, block, x, y, z, safe, 14 / 16.0, 15 / 16.0);
            }
            return true;
        } finally {
            renderer.clearOverrideBlockTexture();
            renderer.setRenderBounds(0, 0, 0, 1, 1, 1);
        }
    }

    private static void renderFrequencyBands(RenderBlocks renderer, Block block, int x, int y, int z, PreviewSpec spec,
        double minY, double maxY) {
        int[] colors = { spec.colorLeft, spec.colorMiddle, spec.colorRight };
        for (int i = 0; i < 3; i++) {
            double minX = (3 + i * 4) / 16.0;
            double maxX = (5 + i * 4) / 16.0;
            renderRotatedBox(
                renderer,
                block,
                x,
                y,
                z,
                safeIcon(Blocks.wool, colors[i]),
                spec.rot,
                minX,
                minY,
                6 / 16.0,
                maxX,
                maxY,
                10 / 16.0);
        }
    }

    /** Rotates a local [0,1]^3 sub-box around Y according to EnderStorage rot (0=S, 1=W, 2=N, 3=E). */
    private static void renderRotatedBox(RenderBlocks renderer, Block block, int x, int y, int z, IIcon icon, int rot,
        double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double rx0, rz0, rx1, rz1;
        switch (rot & 3) {
            case 1: // 90 deg CW (West)
                rx0 = 1.0 - maxZ;
                rz0 = minX;
                rx1 = 1.0 - minZ;
                rz1 = maxX;
                break;
            case 2: // 180 deg (North)
                rx0 = 1.0 - maxX;
                rz0 = 1.0 - maxZ;
                rx1 = 1.0 - minX;
                rz1 = 1.0 - minZ;
                break;
            case 3: // 270 deg CW (East)
                rx0 = minZ;
                rz0 = 1.0 - maxX;
                rx1 = maxZ;
                rz1 = 1.0 - minX;
                break;
            default: // 0 deg (South)
                rx0 = minX;
                rz0 = minZ;
                rx1 = maxX;
                rz1 = maxZ;
                break;
        }
        renderBox(renderer, block, x, y, z, icon, rx0, minY, rz0, rx1, maxY, rz1);
    }

    private static void renderBox(RenderBlocks renderer, Block block, int x, int y, int z, IIcon icon, double minX,
        double minY, double minZ, double maxX, double maxY, double maxZ) {
        renderer.setOverrideBlockTexture(icon);
        renderer.setRenderBounds(minX, minY, minZ, maxX, maxY, maxZ);
        renderer.renderStandardBlock(block, x, y, z);
    }

    private static IIcon safeIcon(Block source, int meta) {
        IIcon icon = source == null ? null : source.getIcon(0, meta);
        if (icon != null) return icon;
        return Blocks.stone == null ? null : Blocks.stone.getIcon(0, 0);
    }

    /** Immutable, detached preview descriptor parsed purely from metadata and NBT contract. */
    public static final class PreviewSpec {

        public final int meta;
        public final int freq;
        public final int rot;
        public final String owner;
        public final boolean locked;
        public final int colorLeft;
        public final int colorMiddle;
        public final int colorRight;

        private PreviewSpec(int meta, int freq, int rot, String owner) {
            this.meta = meta;
            this.freq = freq;
            this.rot = rot;
            this.owner = owner;
            this.locked = !PUBLIC_OWNER.equals(owner);
            this.colorLeft = (freq >>> 8) & 0xF;
            this.colorMiddle = (freq >>> 4) & 0xF;
            this.colorRight = freq & 0xF;
        }

        public static PreviewSpec fromPayload(int metadata, NBTTagCompound tileTag, ItemStack fallbackStack) {
            int safeMeta = metadata == META_TANK ? META_TANK : META_CHEST;
            int freq = 0;
            if (tileTag != null && tileTag.hasKey("freq", 99)) {
                int rawFreq = tileTag.getInteger("freq");
                if (rawFreq >= 0 && rawFreq <= MAX_FREQ) freq = rawFreq;
            } else if (fallbackStack != null) {
                int dmg = fallbackStack.getItemDamage();
                if (dmg >= 0 && (dmg & ~0x1FFF) == 0) {
                    freq = dmg & 0xFFF;
                    int stackMeta = dmg >>> 12;
                    if (stackMeta == META_CHEST || stackMeta == META_TANK) safeMeta = stackMeta;
                }
            }

            int rot = 0;
            if (tileTag != null && tileTag.hasKey("rot", 99)) {
                int rawRot = tileTag.getInteger("rot");
                if (rawRot >= 0 && rawRot <= MAX_ROT) rot = rawRot;
            }

            String owner = PUBLIC_OWNER;
            if (tileTag != null && tileTag.hasKey("owner", 8)) {
                String candidate = tileTag.getString("owner");
                if (candidate != null && !candidate.trim()
                    .isEmpty()) owner = candidate;
            } else if (fallbackStack != null && fallbackStack.getTagCompound() != null
                && fallbackStack.getTagCompound()
                    .hasKey("owner", 8)) {
                        String candidate = fallbackStack.getTagCompound()
                            .getString("owner");
                        if (candidate != null && !candidate.trim()
                            .isEmpty()) owner = candidate;
                    }

            return new PreviewSpec(safeMeta, freq, rot, owner);
        }
    }
}
