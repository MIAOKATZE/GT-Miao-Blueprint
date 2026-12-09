// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Arrays;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.api.CutTransforms;

/** FMP's documented side/corner/edge/post encodings. Unknown parts remain complete and unchanged in CUT mode. */
final class HologramCutTransformMultipart {

    private HologramCutTransformMultipart() {}

    static void apply(NBTTagCompound tag, CutTransforms.Transform pose) {
        try {
            apply(tag, pose, false);
        } catch (IOException ignored) { /* Non-strict CUT mode skips unknown/invalid parts. */ }
    }

    static void apply(NBTTagCompound tag, CutTransforms.Transform pose, boolean strict) throws IOException {
        if (tag == null) return;
        NBTTagList parts = tag.getTagList("parts", 10);
        for (int i = 0; i < parts.tagCount(); i++) {
            NBTTagCompound part = parts.getCompoundTagAt(i);
            String id = part.getString("id");
            if ("ae2_cablebus".equals(id)) {
                HologramCutTransformDirections.ae(part, pose, strict);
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
