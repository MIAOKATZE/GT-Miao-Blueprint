// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import gregtech.api.GregTechAPI;
import gregtech.common.blocks.ItemMachines;

/** Checks device operations against registered factories, material identities and the supported GT state fields. */
final class HologramExecutionEligibility {

    private static final Set<String> GT_FIELDS = new HashSet<>(
        Arrays.asList(
            "id",
            "mID",
            "nbtVersion",
            "mFacing",
            "mColor",
            "mConnections",
            "mStrongRedstone",
            "mInputDisabled",
            "mOutputDisabled",
            "mWorks",
            "mTexture",
            "texture",
            "texturePage",
            "textureIndex",
            "mStoredEnergy",
            "mStoredSteam",
            "gt.covers",
            "Inventory",
            HologramNativeConfiguration.TAG,
            HologramNetworkBindings.GROUP,
            HologramNetworkBindings.ROLE,
            HologramNetworkBindings.HINT));
    private static final Set<String> GT_CAPTURE_FIELDS = new HashSet<>(
        Arrays.asList(
            "x",
            "y",
            "z",
            "mOwnerName",
            "mOwnerUuid",
            "mOwnerUUID",
            "mOwnerNameChanged",
            "mWasShutdown",
            "shutDownReason",
            "shutDownReasonID",
            "mActive",
            "mRedstone",
            "mLightValue"));

    private HologramExecutionEligibility() {}

    static void validate(Block block, int metadata, ItemStack sample, int facing, boolean controller,
        NBTTagCompound tile, NBTTagCompound item) throws IOException {
        validate(block, metadata, sample, facing, controller, tile, item, false, false);
    }

    static void validateSaved(Block block, int metadata, ItemStack sample, int facing, boolean controller,
        NBTTagCompound tile, NBTTagCompound item, boolean cleared) throws IOException {
        validateSaved(block, metadata, sample, facing, controller, tile, item, cleared, null);
    }

    static void validateSaved(Block block, int metadata, ItemStack sample, int facing, boolean controller,
        NBTTagCompound tile, NBTTagCompound item, boolean cleared, HologramGtNativeItemState.Baseline nativeState)
        throws IOException {
        validate(block, metadata, sample, facing, controller, tile, item, true, cleared, nativeState);
    }

    private static void validate(Block block, int metadata, ItemStack sample, int facing, boolean controller,
        NBTTagCompound tile, NBTTagCompound item, boolean saved, boolean cleared) throws IOException {
        validate(block, metadata, sample, facing, controller, tile, item, saved, cleared, null);
    }

    private static void validate(Block block, int metadata, ItemStack sample, int facing, boolean controller,
        NBTTagCompound tile, NBTTagCompound item, boolean saved, boolean cleared,
        HologramGtNativeItemState.Baseline nativeState) throws IOException {
        if (block == null || block == Blocks.air || metadata < 0 || sample == null)
            throw new IOException("服务器无法识别施工方块或耗材");
        if (saved && tile != null
            && (tile.hasKey(HologramNetworkBindings.ORIGINAL) || tile.hasKey(HologramNetworkBindings.MODE))) {
            // Saved private sources may preserve an original binding, but never authorize it here. The
            // logical server still verifies the current save, owner/registry, and live binding prior to writes.
            String mode = tile.getString(HologramNetworkBindings.MODE);
            if (!tile.hasKey(HologramNetworkBindings.GROUP) || tile.hasKey(HologramRecovery.TAG)
                || tile.hasKey(HologramFullPreservation.TAG)
                || tile.hasKey(HologramNetworkBindings.CAPTURE_ANCHOR)
                || !("preserve".equals(mode) && tile.hasKey(HologramNetworkBindings.ORIGINAL)
                    || "rebind".equals(mode) && !tile.hasKey(HologramNetworkBindings.ORIGINAL)))
                throw new IOException("已保存原生设备的量子来源记录无效");
            if ("preserve".equals(mode)) HologramNetworkBindings.validateOriginal(tile);
        } else forbidSourceAuthority(tile);
        forbidSourceAuthority(item);
        validateNetwork(block, sample, tile, saved && cleared);
        if (item != null && item.hasKey(HologramNetworkBindings.GROUP)) throw new IOException("量子绑定只允许用于设备状态");
        tile = HologramBlueprintNbt.tileStateForPlacement(block, metadata, tile);
        if (sample.getItem() instanceof ItemMachines) {
            if (block != GregTechAPI.sBlockMachines || ItemMachines.getMetaTileEntity(sample) == null
                || HologramBlockTransforms.isPipe(sample) && (controller || facing != -1)
                || !HologramCellPolicy.virtualFrontAllowed(sample, facing)) throw new IOException("GT 设备或施工朝向无效");
            if (nativeState == null && (tile != null || item != null))
                nativeState = HologramGtNativeItemState.baseline(sample);
            gtState(tile, sample, true, false, nativeState);
            gtState(item, sample, false, false, nativeState);
            if (tile != null && tile.hasKey("mFacing") && tile.getInteger("mFacing") != facing)
                throw new IOException("GT 设备配置与施工朝向不一致");
            return;
        }
        if (block == GregTechAPI.sBlockMachines || facing != -1 || controller) throw new IOException("施工设备或朝向无效");
        if (HologramNativePlacement.supported(block, tile)
            && (tile != null || HologramAeBlueprint.supports(block, tile))) {
            HologramCoordinatePolicies.validatePaymentPayload(tile);
            ItemStack exact = sample.copy();
            NBTTagCompound payment = HologramBlueprintNbt.nativePayload(item);
            HologramLittleTilesMaterialAliases.applyItem(block, payment);
            exact.setTagCompound(payment);
            if (!HologramNativePlacement.matchesSample(block, metadata, tile, exact))
                throw new IOException("原生设备配置与实际付款材料不符");
            return;
        }
        if (saved && (block == Blocks.chest || block == Blocks.trapped_chest) && tile != null && !tile.hasNoTags()) {
            requireSavedChest(block, metadata, sample, HologramBlueprintNbt.nativePayload(tile));
            // Only eligibility is projected here. The saved target still pays for the original inventory,
            // places the native ItemBlock, verifies retained state and honors the normal Forge veto.
            tile = null;
        }
        if (!(sample.getItem() instanceof ItemBlock) || tile != null && !tile.hasNoTags()
            || item != null && !item.hasNoTags()) throw new IOException("该设备没有已适配的施工状态，请调整保留项或手动放置");
        Block paidBlock = Block.getBlockFromItem(sample.getItem());
        if (!HologramBlockIdentity.sameForPlacement(paidBlock, 0, block, 0)
            && !(paidBlock == Blocks.redstone_torch && block == Blocks.unlit_redstone_torch))
            throw new IOException("施工方块与实际付款物品不一致");
        int itemMetadata = sample.getItem()
            .getMetadata(sample.getItemDamage());
        if (itemMetadata < 0) throw new IOException("实际付款材料的方块状态无效");
        HologramPresets.validateMaterialVariant(block, metadata, sample);
    }

    private static void requireSavedChest(Block block, int metadata, ItemStack sample, NBTTagCompound tag)
        throws IOException {
        if (metadata < 2 || metadata > 5
            || sample.getItem() != net.minecraft.item.Item.getItemFromBlock(block)
            || sample.getItemDamage() != 0
            || sample.hasTagCompound()
            || tag == null
            || !tag.hasKey("Items", 9)) throw new IOException("保存的箱子方向、方块或库存无效");
        for (Object field : tag.func_150296_c()) {
            if (!"id".equals(field) && !"x".equals(field)
                && !"y".equals(field)
                && !"z".equals(field)
                && !"Items".equals(field)
                && !"CustomName".equals(field)) throw new IOException("箱子包含未适配的状态");
        }
        var tile = HologramNativePlacement
            .createDetached(block, metadata, tag, HologramResourceWorld.create(block, metadata));
        if (tile.getClass() != net.minecraft.tileentity.TileEntityChest.class) throw new IOException("箱子原生类型不匹配");
        var chest = (net.minecraft.tileentity.TileEntityChest) tile;
        for (int slot = 0; slot < chest.getSizeInventory(); slot++) {
            ItemStack stack = chest.getStackInSlot(slot);
            if (stack != null && (stack.stackSize <= 0 || stack.stackSize > chest.getInventoryStackLimit()
                || stack.stackSize > stack.getMaxStackSize())) throw new IOException("箱子中的物品数量无效");
        }
        var reencoded = new NBTTagCompound();
        chest.writeToNBT(reencoded);
        for (String axis : new String[] { "x", "y", "z" }) if (!tag.hasKey(axis)) reencoded.removeTag(axis);
        if (!reencoded.equals(tag)) throw new IOException("无法完整还原箱子内容");
    }

    static NBTTagCompound payload(String encoded) throws IOException {
        NBTTagCompound data = HologramBlueprintNbt.decodeData(encoded);
        return data == null ? null : HologramBlueprintNbt.restorePortableObservation(data);
    }

    static NBTTagCompound gtState(NBTTagCompound tag, ItemStack sample, boolean tile, boolean project)
        throws IOException {
        return gtState(tag, sample, tile, project, null);
    }

    static NBTTagCompound gtState(NBTTagCompound tag, ItemStack sample, boolean tile, boolean project,
        HologramGtNativeItemState.Baseline nativeState) throws IOException {
        if (tag == null || tag.hasNoTags()) return null;
        boolean pipe = HologramBlockTransforms.isPipe(sample);
        if (tile || tag.hasKey("id") || tag.hasKey("mID")) HologramPresets
            .validateGtPayload(tag, sample.getItemDamage(), pipe ? "BaseMetaPipeEntity" : "BaseMetaTileEntity");
        if (tile && project) {
            tag = HologramGtMeShadow.project(tag);
            HologramNativeConfiguration.project(tag, sample);
        }
        if (tag.hasKey(HologramNativeConfiguration.TAG)) {
            if (!tile || pipe) throw new IOException("原生配置只能随 GT 机器状态放置");
            HologramNativeConfiguration.validate(tag, sample);
        }
        HologramNativeConfiguration.validateHatchTexture(tag, sample);
        if (nativeState == null) nativeState = HologramGtNativeItemState.baseline(sample);
        for (Object raw : new ArrayList<>(tag.func_150296_c())) {
            String key = (String) raw;
            if (project && (GT_CAPTURE_FIELDS.contains(key) || !GT_FIELDS.contains(key) && empty(tag.getTag(key)))) {
                tag.removeTag(key);
                continue;
            }
            // Native item placement may expand omitted defaults (notably ME baseCapacity).
            // Only the exact field actually produced by that independent placement grants credit.
            boolean intrinsic = nativeState.owns(tag, key);
            if (!GT_FIELDS.contains(key)) {
                boolean nativeResources = tile && (HologramGtMeShadow.retainedField(tag, key)
                    || key.equals("internalInventory") && HologramGtCraftingResources.supports(tag));
                if (!intrinsic && !nativeResources) throw new IOException("GT 设备配置尚未适配施工：" + key);
                if (nativeResources) HologramBlueprintResources.plan(tag);
                if (intrinsic && project) tag.removeTag(key);
                continue;
            }
            if (key.equals("mFacing")) {
                if (!smallNumber(tag, key, -1, 5)) throw new IOException("GT 机器朝向无效");
                if (pipe) {
                    if (!project) throw new IOException("管道不使用机器朝向");
                    tag.removeTag(key);
                }
            } else if (key.equals("gt.covers")) {
                if (!tile || !tag.hasKey(key, 9)) throw new IOException("覆盖板只能随设备状态放置");
            } else if (key.equals("Inventory")) {
                if (!tile || !tag.hasKey(key, 9)) throw new IOException("GT 库存只能随设备状态恢复");
                NBTTagList inventory = tag.getTagList(key, 10);
                if (inventory.tagCount() > 512 || inventory.tagCount() != ((NBTTagList) tag.getTag(key)).tagCount())
                    throw new IOException("GT 库存格式无效");
                // The existing resource codec owns exact stacks/quantities; configuration copying grants no credit.
                HologramBlueprintResources.plan(tag);
            } else if (key.equals("mConnections") || key.equals("mStrongRedstone")) {
                if (!smallNumber(tag, key, -128, 255)) throw new IOException("GT 连接状态无效");
            } else if (key.equals("mInputDisabled") || key.equals("mOutputDisabled") || key.equals("mWorks")) {
                if (!smallNumber(tag, key, 0, 1)) throw new IOException("GT 输入输出设置无效");
            } else if (key.equals("mStoredEnergy") || key.equals("mStoredSteam")) {
                if (!tile || !tag.hasKey(key, 4) || tag.getLong(key) < 0) throw new IOException("GT 设备缓存格式无效");
            } else if (key.equals("nbtVersion")) {
                if (!tag.hasKey(key, 3) || tag.getInteger(key) < 0) throw new IOException("GT 设备版本字段无效");
            } else if (key.equals("mTexture") || key.equals("texture") || key.equals("mColor")) {
                if (!smallNumber(tag, key, -128, 255)) throw new IOException("GT 颜色或外观设置无效");
            }
            // Existing identity, binding and asset schema checks above always run before deduplicating
            // state already owned and paid by the exact native material.
            if (intrinsic && project) tag.removeTag(key);
        }
        return tag;
    }

    private static boolean smallNumber(NBTTagCompound tag, String key, int min, int max) {
        return tag.hasKey(key, 99) && tag.getTag(key)
            .getId() <= 4 && tag.getLong(key) >= min && tag.getLong(key) <= max;
    }

    private static boolean empty(NBTBase tag) {
        if (tag instanceof NBTTagList list) return list.tagCount() == 0;
        if (tag instanceof NBTTagCompound compound) return compound.hasNoTags();
        return tag instanceof NBTBase.NBTPrimitive number && number.func_150286_g() == 0;
    }

    private static void forbidSourceAuthority(NBTTagCompound tag) throws IOException {
        if (tag == null) return;
        if (tag.hasKey(HologramRecovery.TAG) || tag.hasKey(HologramFullPreservation.TAG)
            || tag.hasKey(HologramNetworkBindings.ORIGINAL)
            || tag.hasKey(HologramNetworkBindings.CAPTURE_ANCHOR)
            || tag.hasKey(HologramNetworkBindings.MODE)) throw new IOException("施工指令不能携带原世界的绑定或设备恢复凭据");
    }

    private static void validateNetwork(Block block, ItemStack sample, NBTTagCompound tile, boolean cleared)
        throws IOException {
        boolean node = HologramNetworkBindings.node(block);
        if (tile == null || !tile.hasKey(HologramNetworkBindings.GROUP)) {
            if (node && !cleared) throw new IOException("量子节点缺少本地组，请先处理蓝图网络设置");
            return;
        }
        HologramNetworkBindings.group(tile);
        if (node != "node".equals(tile.getString(HologramNetworkBindings.ROLE))
            || !node && !(sample.getItem() instanceof ItemMachines) && !HologramAeBlueprint.supports(block, tile))
            throw new IOException("当前设备不支持提交的量子绑定用途");
    }
}
