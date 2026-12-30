// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Arrays;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.alignment.enumerable.Flip;
import com.gtnewhorizon.structurelib.alignment.enumerable.Rotation;
import com.miaokatze.gtmb.api.CutTransforms;

/** Exact documented spatial fields. No inventory/owner traversal, prefix guessing or cache stripping. */
final class HologramCutTransformDirections {

    static final CutTransforms.Transform Y90 = new CutTransforms.Transform(1, 0, 0, 0);
    static final CutTransforms.Transform X90 = new CutTransforms.Transform(0, 1, 0, 0);

    private HologramCutTransformDirections() {}

    static CutTransforms.Transform step(boolean vertical) {
        return vertical ? X90 : Y90;
    }

    static boolean apply(CutTransforms.State state, CutTransforms.Transform pose) {
        NBTTagCompound tag = state.tile;
        if (tag != null) {
            String id = tag.getString("id");
            if ("BaseMetaTileEntity".equals(id) || "BaseMetaPipeEntity".equals(id) || type(state, "gregtech.")) {
                gt(tag, pose);
                return true;
            }
            if ("savedMultipart".equals(id) || type(state, "codechicken.multipart.")) {
                multipart(tag, pose);
                return true;
            }
            if (type(state, "appeng.")) {
                ae(tag, pose);
                return true;
            }
        }
        return HologramCutTransformMetadata.applyResult(state, pose) >= 0;
    }

    private static boolean type(CutTransforms.State state, String prefix) {
        for (Class<?> c = state.block == null ? null : state.block.getClass(); c != null; c = c.getSuperclass())
            if (c.getName()
                .startsWith(prefix)) return true;
        return false;
    }

    static void gt(NBTTagCompound tag, CutTransforms.Transform pose) {
        if (tag == null) return;
        if (tag.hasKey("mFacing")) {
            int front = tag.getShort("mFacing");
            if (front >= 0 && front < 6 && (tag.hasKey("eRotation") || tag.hasKey("eFlip"))) {
                ExtendedFacing matched = extendedFacing(
                    ExtendedFacing.of(
                        ForgeDirection.getOrientation(front),
                        Rotation.byIndex(tag.getByte("eRotation")),
                        Flip.byIndex(tag.getByte("eFlip"))),
                    pose);
                if (matched != null) {
                    tag.setByte(
                        "eRotation",
                        (byte) matched.getRotation()
                            .getIndex());
                    tag.setByte(
                        "eFlip",
                        (byte) matched.getFlip()
                            .getIndex());
                }
            }
            tag.setShort("mFacing", (short) pose.direction(front));
        }
        for (String key : new String[] { "mConnections", "mStrongRedstone" })
            if (tag.hasKey(key)) tag.setByte(key, (byte) mask(tag.getByte(key) & 255, pose));
        bytes(tag, "mRedstoneSided", pose);
        NBTTagList covers = tag.getTagList("gt.covers", 10);
        for (int i = 0; i < covers.tagCount(); i++) {
            NBTTagCompound cover = covers.getCompoundTagAt(i);
            if (cover.hasKey("s")) cover.setByte("s", (byte) pose.direction(cover.getByte("s")));
        }
        if (tag.hasKey("mID")) {
            int id = tag.getInteger("mID");
            Object nativeType = id >= 0 && id < gregtech.api.GregTechAPI.METATILEENTITIES.length
                ? gregtech.api.GregTechAPI.METATILEENTITIES[id]
                : null;
            if (nativeType instanceof gregtech.api.metatileentity.implementations.MTEFluidPipe) {
                for (String key : new String[] { "mLastReceivedFrom", "mDisableInput" })
                    if (tag.hasKey(key)) tag.setByte(key, (byte) mask(tag.getByte(key) & 255, pose));
            } else if (nativeType instanceof gregtech.api.metatileentity.implementations.MTEItemPipe
                && tag.hasKey("mLastReceivedFrom"))
                tag.setByte("mLastReceivedFrom", (byte) pose.direction(tag.getByte("mLastReceivedFrom")));
        }
    }

    static void ae(NBTTagCompound tag, CutTransforms.Transform pose) {
        try {
            ae(tag, pose, false);
        } catch (IOException ignored) { /* Non-strict CUT path preserves unrecognized native values. */ }
    }

    static void ae(NBTTagCompound tag, CutTransforms.Transform pose, boolean strict) throws IOException {
        if (tag == null) return;
        for (String key : new String[] { "orientation_forward", "orientation_up" }) if (tag.hasKey(key, 8)) {
            try {
                int side = ForgeDirection.valueOf(tag.getString(key))
                    .ordinal();
                tag.setString(
                    key,
                    ForgeDirection.getOrientation(pose.direction(side))
                        .name());
            } catch (IllegalArgumentException invalid) {
                if (strict) throw new IOException("Invalid AE2 orientation: " + tag.getString(key), invalid);
            }
        }
        for (int side = 0; side < 6; side++) {
            NBTTagCompound extra = tag.getCompoundTag("extra:" + side);
            if (extra.hasKey("spin")) extra.setByte("spin", (byte) spin(side, extra.getByte("spin"), pose));
        }
        for (String prefix : new String[] { "def:", "extra:", "facade:" }) sideKeys(tag, prefix, false, pose);
        // Central cable def:6/extra:6 (including its native grid identity) is deliberately untouched.
        if (tag.hasKey("gtmb.aeCableVisual", 10)) {
            NBTTagCompound visual = tag.getCompoundTag("gtmb.aeCableVisual");
            visual.setInteger("connections", mask(visual.getInteger("connections"), pose));
            int channels = visual.getInteger("channels"), next = channels & 0xff000000;
            for (int side = 0; side < 6; side++) next |= ((channels >>> (side * 4)) & 15) << (pose.direction(side) * 4);
            visual.setInteger("channels", next);
        }
    }

    static int spin(int side, int spin, CutTransforms.Transform pose) {
        int[] localUp = { 2, 3, 1, 1, 1, 1 }, codes = { 0, 1, 3, 2 };
        if (spin < 0 || spin > 3) return spin;
        int up = localUp[side], count = 0;
        for (int i = 0; i < 4; i++) if (codes[i] == spin) count = i;
        for (int i = 0; i < count; i++) up = around(up, side);
        int wanted = pose.direction(up), next = pose.direction(side);
        up = localUp[next];
        for (int i = 0; i < 4; i++) {
            if (up == wanted) return codes[i];
            up = around(up, next);
        }
        return spin;
    }

    static int around(int direction, int axis) {
        ForgeDirection d = ForgeDirection.getOrientation(direction), a = ForgeDirection.getOrientation(axis);
        for (ForgeDirection n : ForgeDirection.VALID_DIRECTIONS)
            if (n.offsetX == a.offsetY * d.offsetZ - a.offsetZ * d.offsetY
                && n.offsetY == a.offsetZ * d.offsetX - a.offsetX * d.offsetZ
                && n.offsetZ == a.offsetX * d.offsetY - a.offsetY * d.offsetX) return n.ordinal();
        return direction;
    }

    static void sideKeys(NBTTagCompound tag, String prefix, boolean names, CutTransforms.Transform pose) {
        NBTBase[] values = new NBTBase[6];
        for (int i = 0; i < 6; i++) {
            String key = prefix + (names ? ForgeDirection.getOrientation(i)
                .name() : i);
            values[i] = tag.getTag(key);
            tag.removeTag(key);
        }
        for (int i = 0; i < 6; i++) if (values[i] != null) {
            int next = pose.direction(i);
            tag.setTag(
                prefix + (names ? ForgeDirection.getOrientation(next)
                    .name() : next),
                values[i]);
        }
    }

    static void bytes(NBTTagCompound tag, String key, CutTransforms.Transform pose) {
        if (!tag.hasKey(key, 7) || tag.getByteArray(key).length != 6) return;
        byte[] source = tag.getByteArray(key), target = source.clone();
        for (int i = 0; i < 6; i++) target[pose.direction(i)] = source[i];
        tag.setByteArray(key, target);
    }

    static int mask(int source, CutTransforms.Transform pose) {
        int target = source & ~63;
        for (int i = 0; i < 6; i++) if ((source & (1 << i)) != 0) target |= 1 << pose.direction(i);
        return target;
    }

    static ExtendedFacing extendedFacing(ExtendedFacing original, CutTransforms.Transform pose) {
        int dir = pose.direction(
            original.getDirection()
                .ordinal()),
            left = pose.direction(
                original.getRelativeLeftInWorld()
                    .ordinal()),
            down = pose.direction(
                original.getRelativeDownInWorld()
                    .ordinal());
        ExtendedFacing matched = null;
        for (ExtendedFacing c : ExtendedFacing.values()) {
            if (c.getDirection()
                .ordinal() != dir
                || c.getRelativeLeftInWorld()
                    .ordinal() != left
                || c.getRelativeDownInWorld()
                    .ordinal() != down)
                continue;
            if (c.getFlip() == original.getFlip()) return c;
            if (matched == null) matched = c;
        }
        return matched;
    }

    static void multipart(NBTTagCompound tag, CutTransforms.Transform pose) {
        try {
            multipart(tag, pose, false);
        } catch (IOException ignored) { /* Non-strict CUT mode skips unknown/invalid parts. */ }
    }

    static void multipart(NBTTagCompound tag, CutTransforms.Transform pose, boolean strict) throws IOException {
        if (tag == null) return;
        NBTTagList parts = tag.getTagList("parts", 10);
        for (int i = 0; i < parts.tagCount(); i++) {
            NBTTagCompound part = parts.getCompoundTagAt(i);
            String id = part.getString("id");
            if ("ae2_cablebus".equals(id)) {
                ae(part, pose, strict);
                continue;
            }
            int shape = part.getByte("shape") & 255, slot = shape & 15, next = -1;
            if ("mcr_face".equals(id) || "mcr_hllw".equals(id)) next = pose.direction(slot);
            else if ("mcr_cnr".equals(id)) {
                int[] v = pose.vector((slot & 4) == 0 ? -1 : 1, (slot & 1) == 0 ? -1 : 1, (slot & 2) == 0 ? -1 : 1);
                next = (v[0] > 0 ? 4 : 0) | (v[1] > 0 ? 1 : 0) | (v[2] > 0 ? 2 : 0);
            } else if ("mcr_post".equals(id)) {
                if (slot > 2 && reject(strict, "Invalid FMP post axis")) continue;
                int pair = pose.direction(new int[] { 1, 3, 5 }[slot]) >> 1;
                next = pair == 0 ? 0 : pair == 1 ? 1 : 2;
            } else if ("mcr_edge".equals(id)) {
                if (slot >= 12 && reject(strict, "Invalid FMP edge slot")) continue;
                int[] v = edge(slot), wanted = pose.vector(v[0], v[1], v[2]);
                for (int n = 0; n < 12; n++) if (Arrays.equals(edge(n), wanted)) next = n;
                if (next < 0 && reject(strict, "FMP edge has no transformed slot")) continue;
            } else if (reject(strict, "Unsupported FMP part transform: " + id)) continue;
            part.setByte("shape", (byte) ((shape & 240) | next));
        }
    }

    private static boolean reject(boolean strict, String message) throws IOException {
        if (strict) throw new IOException(message);
        return true;
    }

    private static int[] edge(int slot) {
        int axis = slot >> 2,
            bits = axis == 0 ? (slot & 3) << 1 : axis == 1 ? ((slot & 2) >> 1) | ((slot & 1) << 2) : slot & 3;
        return new int[] { axis == 2 ? 0 : (bits & 4) == 0 ? -1 : 1, axis == 0 ? 0 : (bits & 1) == 0 ? -1 : 1,
            axis == 1 ? 0 : (bits & 2) == 0 ? -1 : 1 };
    }
}
