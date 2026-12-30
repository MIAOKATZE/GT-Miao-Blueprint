// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.common.items.hologram;

import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.item.ItemConstructableTrigger;
import com.miaokatze.gtmb.common.util.BlueprintNativeTooltip;
import com.miaokatze.gtmb.hologram.HologramDemolition;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramService;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.register.CreativeTabManager;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** 猫猫蓝图全息投影仪；扫描与会话状态统一由服务端管理。 */
public class ItemNekoHologramProjector extends ItemConstructableTrigger {

    private static final String ID = "neko_hologram_projector";

    public ItemNekoHologramProjector() {
        setUnlocalizedName(ID);
        setTextureName(GTMiaoBlueprint.MODID + ":" + ID);
        setMaxStackSize(1);
        setCreativeTab(CreativeTabManager.CREATIVE_TAB);
    }

    public static boolean isProjector(ItemStack stack) {
        return stack != null && stack.getItem() instanceof ItemNekoHologramProjector;
    }

    @Override
    public boolean hasEffect(ItemStack stack, int pass) {
        return GTMiaoBlueprint.proxy != null && GTMiaoBlueprint.proxy.hologramTaskBusy();
    }

    @Override
    public boolean onBlockStartBreak(ItemStack stack, int x, int y, int z, EntityPlayer player) {
        if (HologramDemolition.isNativeToolBreak(player, stack, x, y, z)) return false;
        return GTMiaoBlueprint.proxy != null && GTMiaoBlueprint.proxy.hologramTaskBusy()
            || stack.hasTagCompound() && stack.getTagCompound()
                .getBoolean("gtitHologramAreaSelecting");
    }

    @Override
    public Set<String> getToolClasses(ItemStack stack) {
        Set<String> scoped = HologramDemolition.toolClasses(stack);
        return scoped.isEmpty() ? super.getToolClasses(stack) : scoped;
    }

    @Override
    public int getHarvestLevel(ItemStack stack, String toolClass) {
        int scoped = HologramDemolition.toolHarvestLevel(stack, toolClass);
        return scoped < 0 ? super.getHarvestLevel(stack, toolClass) : scoped;
    }

    @Override
    public boolean canHarvestBlock(Block block, ItemStack stack) {
        return super.canHarvestBlock(block, stack) || HologramDemolition.nativeToolCanHarvest(stack, block);
    }

    @Override
    public void onUpdate(ItemStack stack, World world, Entity entity, int slot, boolean selected) {
        super.onUpdate(stack, world, entity, slot, selected);
        if (world.isRemote || !(entity instanceof EntityPlayer player)) return;
        NBTTagCompound tag = stack.getTagCompound();
        if (selected && player instanceof EntityPlayerMP mp
            && (tag == null || !tag.hasKey("gtitHologramToolId")
                || tag.hasKey("gtitHologramToolId", 8) && tag.getString("gtitHologramToolId")
                    .isEmpty())) {
            HologramService.initializeHeldProjectorIdentity(mp, world, slot, stack);
            tag = stack.getTagCompound();
        }
        if (tag != null && tag.getBoolean("gtitHologramAreaSelecting")
            && !HologramService.isAreaSelecting(player, stack)) {
            tag.removeTag("gtitHologramAreaSelecting");
            player.inventory.markDirty();
        }
    }

    @Override
    public boolean onItemUseFirst(ItemStack stack, EntityPlayer player, World world, int x, int y, int z, int side,
        float hitX, float hitY, float hitZ) {
        // 使用独立请求携带客户端修饰键，消费原交互，避免控制器 GUI 与空气补发双触发。
        if (world.isRemote) HologramNetwork.clientUse(x, y, z, side, false);
        return true;
    }

    @Override
    public ItemStack onItemRightClick(ItemStack stack, World world, EntityPlayer player) {
        if (world.isRemote) HologramNetwork.clientUse(0, 0, 0, 255, true);
        return stack;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, EntityPlayer player, List<String> tooltip, boolean showAdvanced) {
        BlueprintNativeTooltip.projector(stack, tooltip);
    }
}
