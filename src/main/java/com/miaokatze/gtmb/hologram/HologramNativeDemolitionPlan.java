// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.WorldServer;

import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;

/** Frozen demolition members. Body precedes the authenticated controller. */
final class HologramNativeDemolitionPlan {

    static final int PREVIEW_LIFETIME_TICKS = 1200;
    static final String EXPIRED = "拆除清单已失效，请重新预览。";
    private static final int SMALL_PREVIEW = 8192;

    private final List<HologramFormedMember> members;
    private final HologramFormedStructure.Layout layout;
    private final long preparedTick = HologramWorkBudget.serverTickSerial();

    HologramNativeDemolitionPlan(List<HologramFormedMember> members, HologramFormedStructure.Layout layout) {
        this.members = Collections.unmodifiableList(members);
        this.layout = layout;
    }

    List<HologramFormedMember> members() {
        return members;
    }

    boolean expired() {
        return HologramWorkBudget.serverTickSerial() - preparedTick >= PREVIEW_LIFETIME_TICKS;
    }

    boolean formationCurrent(MTEEnhancedMultiBlockBase<?> machine) {
        try {
            return layout.current(machine);
        } catch (IOException | RuntimeException | LinkageError changed) {
            return false;
        }
    }

    void requireSmallPlanCurrent(WorldServer world, LongHashMap chunks) throws IOException {
        if (members.size() <= 128) for (var member : members) requireOriginal(member, world, chunks);
    }

    static void requireOriginal(HologramFormedMember member, WorldServer world, LongHashMap chunks) throws IOException {
        if (!member.chunkCurrent(world, chunks)) throw HologramFormedMember.unloaded();
        if (!member.originalInChunk()) throw HologramFormedMember.changed();
    }

    NBTTagCompound preview(int destination) {
        var metadata = new NBTTagCompound();
        metadata.setInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT, members.size() - 1);
        metadata.setInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT, 1);
        metadata.setInteger(HologramStockNativeWire.DEMOLITION_DESTINATION, destination);
        if (members.size() <= SMALL_PREVIEW) {
            var origin = members.get(members.size() - 1);
            int[] offsets = new int[members.size() * 3];
            int next = 0;
            for (var member : members) {
                offsets[next++] = member.x() - origin.x();
                offsets[next++] = member.y() - origin.y();
                offsets[next++] = member.z() - origin.z();
            }
            metadata.setIntArray(HologramStockNativeWire.DEMOLITION_OFFSETS, offsets);
        }
        return metadata;
    }
}
