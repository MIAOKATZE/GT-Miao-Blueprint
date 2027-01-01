// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructableProvider;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.api.StructureSources;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.blocks.ItemMachines;

/** Item identity and native controller declaration. No probe receives the player's world. */
@Desugar
public record HologramCarriedController(Block block, int metadata, int metaTileId, String sourceClass) {

    public static HologramLocalControllerCapture openLocal(ItemStack sample, ItemStack tool, NBTTagCompound settings,
        ExtendedFacing facing) throws IOException {
        HologramCarriedController descriptor = new Resolver().resolve(sample);
        if (descriptor == null) throw new IOException("请重新选择控制器。");
        return settings == null ? descriptor.open(sample, tool, facing) : descriptor.open(sample, settings, facing);
    }

    public static boolean supportsLocal(ItemStack sample) {
        return new Resolver().resolve(sample) != null;
    }

    /** A catalogue icon describes a machine type. Never import item payloads, seals or quantities from the viewer. */
    public static ItemStack template(ItemStack sample) {
        if (sample == null || !(sample.getItem() instanceof ItemBlock)) return null;
        try {
            int damage = sample.getItemDamage();
            if (damage < 0 || damage == net.minecraftforge.oredict.OreDictionary.WILDCARD_VALUE) return null;
            ItemStack identity = new ItemStack(sample.getItem(), 1, damage);
            return supportsLocal(identity) ? identity : null;
        } catch (RuntimeException | LinkageError unsupported) {
            return null;
        }
    }

    /**
     * StructureLib indexes external declarations by tile class, without a reverse item registration.
     * Only adapters that require an exact input use this incremental server-registry index.
     */
    static final class Registered {

        private static Registered shared;
        private final long revision = StructureSources.revision();
        private final int externalTypes = com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer.MULTIBLOCK_MAP
            .size();
        private final java.util.List<ItemStack> samples = new java.util.ArrayList<>();
        private final Resolver resolver = new Resolver();
        private java.util.Iterator<?> blocks;
        private Block block;
        private int metaTile, metadata;
        private boolean finished;

        static Registered get() {
            if (shared == null || shared.revision != StructureSources.revision()
                || shared.externalTypes
                    != com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer.MULTIBLOCK_MAP
                        .size())
                shared = new Registered();
            return shared;
        }

        static void reset() {
            shared = null;
        }

        ItemStack get(int index) {
            if (index == samples.size() && !finished) advance();
            return index < samples.size() ? samples.get(index) : null;
        }

        boolean exhausted(int index) {
            return finished && index == samples.size();
        }

        private void advance() {
            ItemStack sample = null;
            if (metaTile < GregTechAPI.METATILEENTITIES.length) {
                int id = metaTile++;
                if (GregTechAPI.METATILEENTITIES[id] != null) sample = new ItemStack(GregTechAPI.sBlockMachines, 1, id);
            } else {
                if (blocks == null) blocks = Block.blockRegistry.iterator();
                if (block == null && !blocks.hasNext()) {
                    finished = true;
                    return;
                }
                if (block == null) {
                    block = (Block) blocks.next();
                    metadata = 0;
                }
                if (block != GregTechAPI.sBlockMachines && HologramFrameSupport.hasEffectiveTileEntity(block, metadata)
                    && net.minecraft.item.Item.getItemFromBlock(block) != null)
                    sample = new ItemStack(block, 1, metadata);
                if (++metadata == 16) block = null;
            }
            if (resolver.resolve(sample) != null) samples.add(sample);
        }
    }

    /** Ordinary third-party tiles have no item-payload restoration contract. Vanilla display data is cosmetic. */
    static boolean cosmetic(ItemStack sample) {
        if (!sample.hasTagCompound()) return true;
        var tag = sample.getTagCompound();
        if (tag.hasNoTags()) return true;
        if (tag.func_150296_c()
            .size() != 1 || !tag.hasKey("display", 10)) return false;
        var display = tag.getCompoundTag("display");
        for (Object key : display.func_150296_c()) {
            if ("Name".equals(key) && display.hasKey("Name", 8)) continue;
            if ("Lore".equals(key) && display.hasKey("Lore", 9)
                && display.getTagList("Lore", 8)
                    .tagCount() == ((net.minecraft.nbt.NBTTagList) display.getTag("Lore")).tagCount())
                continue;
            if ("color".equals(key) && display.hasKey("color", 3)) continue;
            return false;
        }
        return true;
    }

    public static final class Resolver {

        private final Map<Block, Map<Integer, HologramCarriedController>> blocks = new java.util.IdentityHashMap<>();
        private HologramResourceWorld probe;

        public HologramCarriedController resolve(ItemStack sample) {
            if (sample == null || !(sample.getItem() instanceof ItemBlock item)) return null;
            if (item instanceof ItemMachines) {
                int id = sample.getItemDamage();
                if (id < 0 || id >= GregTechAPI.METATILEENTITIES.length) return null;
                var prototype = GregTechAPI.METATILEENTITIES[id];
                if (!(prototype instanceof IConstructable || prototype instanceof IConstructableProvider
                    || prototype instanceof MTEEnhancedMultiBlockBase
                        && StructureSources.hasSource(prototype.getClass())))
                    return null;
                return new HologramCarriedController(
                    GregTechAPI.sBlockMachines,
                    prototype.getTileEntityBaseType(),
                    id,
                    prototype.getClass()
                        .getName());
            }
            Block block = Block.getBlockFromItem(item);
            int metadata = item.getMetadata(sample.getItemDamage());
            if (block == null || block == Blocks.air
                || !HologramFrameSupport.hasEffectiveTileEntity(block, metadata)
                || !cosmetic(sample) && !HologramRecovery.hasSeal(sample)
                    && !HologramNativePlacement.supported(block, null))
                return null;
            var cache = blocks.computeIfAbsent(block, ignored -> new HashMap<>());
            if (cache.containsKey(metadata)) return cache.get(metadata);
            HologramCarriedController descriptor = null;
            try {
                if (probe == null) probe = HologramResourceWorld.declarations(Blocks.air, 0);
                var tile = block.createTileEntity(probe, metadata);
                if (tile != null && !(tile instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity)
                    && HologramStructureDiscovery.supportsLocal(tile))
                    descriptor = new HologramCarriedController(
                        block,
                        metadata,
                        -1,
                        tile.getClass()
                            .getName());
            } catch (RuntimeException | LinkageError unavailable) {
                // A block whose detached controller cannot be instantiated cannot supply an independent target.
            }
            cache.put(metadata, descriptor);
            return descriptor;
        }
    }

    public HologramLocalControllerCapture open(ItemStack sample, ItemStack tool, ExtendedFacing facing)
        throws IOException {
        return open(sample, HologramLocalControllerCapture.toolSettings(tool), facing);
    }

    public HologramLocalControllerCapture open(ItemStack sample, NBTTagCompound settings, ExtendedFacing facing)
        throws IOException {
        NBTTagCompound state = sample.getTagCompound();
        if (HologramRecovery.hasSeal(sample)) {
            var seal = state.getCompoundTag(HologramRecovery.TAG);
            if (!HologramRecovery.matchesEnvelope(
                seal,
                Block.blockRegistry.getNameForObject(block),
                net.minecraft.item.Item.itemRegistry.getNameForObject(sample.getItem()),
                sample.getItemDamage())) throw new IOException("Invalid sealed controller identity");
            state = seal.getCompoundTag("tile");
        }
        if (state != null && state.hasKey("mID") && (!state.hasKey("mID", 99) || state.getInteger("mID") != metaTileId))
            throw new IOException("Controller item and tile identities differ");
        if (metaTileId < 0 && cosmetic(sample)) state = null;
        int placedMetadata = HologramCutTransformMetadata.horizontalController(block) ? facing.getDirection()
            .ordinal() : metadata;
        return HologramLocalControllerCapture
            .detached(block, placedMetadata, metaTileId, sourceClass, facing, state, settings, sample);
    }
}
