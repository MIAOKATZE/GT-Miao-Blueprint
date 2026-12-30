// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.ForgeDirection;

import gregtech.api.util.GTUtility;

/** Material accounting for GT's actual cover payload; never walks machine inventories or changes cover settings. */
final class HologramBlueprintCovers {

    private HologramBlueprintCovers() {}

    static List<ItemStack> costs(String tileNbt, boolean retainCovers) throws IOException {
        return retainCovers ? materials(tileNbt) : Collections.emptyList();
    }

    /** One detached item per installed side, including the NBT carried by facade cover items. */
    static List<ItemStack> materials(String tileNbt) throws IOException {
        return materials(HologramBlueprintNbt.decode(tileNbt));
    }

    static List<ItemStack> materials(NBTTagCompound tile) throws IOException {
        List<ItemStack> costs = new ArrayList<>();
        for (ItemStack cover : materials(tile, HologramBlueprintCovers::resolveRegisteredCover))
            costs.addAll(HologramGtswnPlacementMaterials.coverCosts(tile, cover));
        return costs;
    }

    interface CoverResolver {

        ItemStack resolve(NBTTagCompound row, int side, int id) throws IOException;
    }

    /** Payload parsing is separate from GT registration so malformed data can be tested without a running mod. */
    static List<ItemStack> materials(NBTTagCompound tile, CoverResolver resolver) throws IOException {
        if (tile == null) return Collections.emptyList();
        for (String legacy : new String[] { "mCoverList", "mCoverIDs", "mCoverSides", "covers", "cover" }) {
            if (tile.hasKey(legacy)) throw new IOException("蓝图覆盖板格式不受支持：" + legacy);
        }
        if (!tile.hasKey("gt.covers")) return Collections.emptyList();
        if (!tile.hasKey("gt.covers", 9)) throw new IOException("蓝图覆盖板必须是列表");
        NBTTagList rows = (NBTTagList) tile.getTag("gt.covers");
        if (rows.tagCount() > 6) throw new IOException("蓝图覆盖板数量超过六个面");
        if (rows.tagCount() > 0 && rows.func_150303_d() != 10) throw new IOException("蓝图覆盖板列表项必须是NBT对象");
        List<ItemStack> materials = new ArrayList<>();
        int sides = 0;
        for (int index = 0; index < rows.tagCount(); index++) {
            NBTTagCompound row = rows.getCompoundTagAt(index);
            if (!row.hasKey("s", 1)) throw new IOException("蓝图覆盖板缺少有效面：" + index);
            int side = row.getByte("s");
            if (side < 0 || side >= 6 || (sides & (1 << side)) != 0) throw new IOException("蓝图覆盖板面无效或重复：" + side);
            sides |= 1 << side;
            if (!row.hasKey("id", 3) || row.getInteger("id") == 0) throw new IOException("蓝图覆盖板缺少有效ID：面 " + side);
            ItemStack material = resolver.resolve((NBTTagCompound) row.copy(), side, row.getInteger("id"));
            if (material == null || material.getItem() == null || material.stackSize <= 0)
                throw new IOException("蓝图覆盖板材料无法解析：面 " + side);
            ItemStack detached = material.copy();
            detached.stackSize = 1;
            materials.add(detached);
        }
        return materials;
    }

    private static final class CoverReflection {

        static final Method IS_COVER;
        static final Method BUILD_COVER_FROM_NBT;
        static final Method COVER_IS_VALID;
        static final Method COVER_AS_ITEM_STACK;
        static final Throwable FAILURE;

        static {
            Method isCover = null;
            Method buildCoverFromNbt = null;
            Method isValid = null;
            Method asItemStack = null;
            Throwable failure = null;
            try {
                // All supported 2.9 beta/RC baselines use these methods. Reflection avoids linking their Cover classes.
                Class<?> registry = Class.forName("gregtech.api.covers.CoverRegistry");
                Class<?> coverable = Class.forName("gregtech.api.interfaces.tileentity.ICoverable");
                Class<?> coverType = Class.forName("gregtech.common.covers.Cover");
                isCover = registry.getMethod("isCover", ItemStack.class);
                buildCoverFromNbt = registry
                    .getMethod("buildCoverFromNbt", NBTTagCompound.class, ForgeDirection.class, coverable);
                isValid = coverType.getMethod("isValid");
                asItemStack = coverType.getMethod("asItemStack");
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
                failure = ex;
            }
            IS_COVER = isCover;
            BUILD_COVER_FROM_NBT = buildCoverFromNbt;
            COVER_IS_VALID = isValid;
            COVER_AS_ITEM_STACK = asItemStack;
            FAILURE = failure;
        }

        private CoverReflection() {}
    }

    private static ItemStack resolveRegisteredCover(NBTTagCompound row, int side, int id) throws IOException {
        ItemStack identity = GTUtility.intToStack(id);
        if (identity == null || identity.getItem() == null) throw new IOException("蓝图覆盖板ID不存在：" + id);
        if (CoverReflection.FAILURE != null) throw new IOException("当前GT无法解析蓝图覆盖板：" + id, CoverReflection.FAILURE);
        try {
            if (!Boolean.TRUE.equals(CoverReflection.IS_COVER.invoke(null, identity)))
                throw new IOException("蓝图覆盖板尚未注册：" + id);
            Object cover = CoverReflection.BUILD_COVER_FROM_NBT
                .invoke(null, row, ForgeDirection.getOrientation(side), null);
            if (cover == null || !Boolean.TRUE.equals(CoverReflection.COVER_IS_VALID.invoke(cover)))
                throw new IOException("蓝图覆盖板NBT无效：" + id);
            ItemStack material = (ItemStack) CoverReflection.COVER_AS_ITEM_STACK.invoke(cover);
            if (material == null || material.getItem() == null
                || material.stackSize <= 0
                || GTUtility.stackToInt(material) != id
                || !Boolean.TRUE.equals(CoverReflection.IS_COVER.invoke(null, material)))
                throw new IOException("蓝图覆盖板材料与ID不匹配：" + id);
            return material;
        } catch (InvocationTargetException failure) {
            throw new IOException("蓝图覆盖板解析失败：" + id, failure.getCause());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            throw new IOException("当前GT无法解析蓝图覆盖板：" + id, failure);
        }
    }
}
