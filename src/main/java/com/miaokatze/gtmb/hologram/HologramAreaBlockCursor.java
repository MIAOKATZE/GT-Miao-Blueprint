// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.item.EntityItemFrame;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MathHelper;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/** Disjoint mask traversal. Each step visits one cell or skips one clipped empty chunk section. */
final class HologramAreaBlockCursor {

    interface Sections {

        /** Must reject missing chunks without loading them. */
        boolean empty(int chunkX, int sectionY, int chunkZ) throws IOException;
    }

    private final List<HologramAreaSelection.Region> boxes;
    private final long total;
    private final java.util.Set<java.util.UUID> frames = new java.util.HashSet<>();
    private int boxIndex, chunkX, chunkZ, sectionY;
    private int scanX, scanY, scanZ, left, bottom, back, right, top, front;
    private boolean sectionStarted;
    private long completed;
    int x, y, z;

    HologramAreaBlockCursor(List<HologramAreaSelection.Region> boxes) throws IOException {
        if (boxes.isEmpty()) throw new IOException("减选后没有可导入的区域");
        this.boxes = new ArrayList<>(boxes);
        long count = 0;
        for (HologramAreaSelection.Region box : boxes) count = Math.addExact(
            count,
            Math.multiplyExact(
                Math.multiplyExact((long) box.maxX - box.minX + 1, (long) box.maxY - box.minY + 1),
                (long) box.maxZ - box.minZ + 1));
        total = count;
        beginBox();
    }

    boolean emptySection(Chunk chunk, int y, HologramPresets.Preset draft, int minX, int minY, int minZ) {
        if (y >= 0 && y < chunk.entityLists.length && !Boolean.TRUE.equals(draft.sourceItemFramesTruncated)) {
            readFrames(chunk.entityLists[y], draft, minX, minY, minZ);
        }
        ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
        return y >= sections.length || sections[y] == null || sections[y].isEmpty();
    }

    // Entity notes use the same resolved mask as block traversal, including disjoint sections and subtractions.
    void readFrames(List<?> entities, HologramPresets.Preset draft, int minX, int minY, int minZ) {
        for (Object entity : entities) {
            if (!(entity instanceof EntityItemFrame frame) || frame.isDead) continue;
            int x = MathHelper.floor_double(frame.posX), y = MathHelper.floor_double(frame.posY),
                z = MathHelper.floor_double(frame.posZ);
            if (!contains(x, y, z) || !frames.add(frame.getUniqueID())) continue;
            if (frames.size() > 1024) {
                draft.sourceItemFramesTruncated = true;
                break;
            }
            HologramPresets.FrameNote note = new HologramPresets.FrameNote();
            note.x = x - minX;
            note.y = y - minY;
            note.z = z - minZ;
            note.facing = frame.hangingDirection;
            note.rotation = frame.getRotation();
            ItemStack displayed = frame.getDisplayedItem();
            if (displayed != null && displayed.getItem() != null) {
                note.item = Item.itemRegistry.getNameForObject(displayed.getItem());
                note.damage = displayed.getItemDamage();
            }
            if (draft.sourceItemFrames == null) draft.sourceItemFrames = new ArrayList<>();
            draft.sourceItemFrames.add(note);
        }
    }

    private boolean contains(int x, int y, int z) {
        for (var box : boxes) if (box.contains(x, y, z)) return true;
        return false;
    }

    boolean done() {
        return boxIndex >= boxes.size();
    }

    long completed() {
        return completed;
    }

    long total() {
        return total;
    }

    /** False means a bounded empty-section skip, or completion; callers still charge the step to their quota. */
    boolean step(Sections sections) throws IOException {
        if (done()) return false;
        if (!sectionStarted) {
            HologramAreaSelection.Region box = boxes.get(boxIndex);
            left = Math.max(box.minX, chunkX << 4);
            right = Math.min(box.maxX, (chunkX << 4) + 15);
            back = Math.max(box.minZ, chunkZ << 4);
            front = Math.min(box.maxZ, (chunkZ << 4) + 15);
            bottom = Math.max(box.minY, sectionY << 4);
            top = Math.min(box.maxY, (sectionY << 4) + 15);
            if (sections.empty(chunkX, sectionY, chunkZ)) {
                completed += (long) (right - left + 1) * (top - bottom + 1) * (front - back + 1);
                nextSection();
                return false;
            }
            scanX = left;
            scanY = bottom;
            scanZ = back;
            sectionStarted = true;
        }
        x = scanX;
        y = scanY;
        z = scanZ;
        completed++;
        if (++scanX > right) {
            scanX = left;
            if (++scanZ > front) {
                scanZ = back;
                if (++scanY > top) nextSection();
            }
        }
        return true;
    }

    private void beginBox() {
        HologramAreaSelection.Region box = boxes.get(boxIndex);
        chunkX = box.minX >> 4;
        chunkZ = box.minZ >> 4;
        sectionY = box.minY >> 4;
        sectionStarted = false;
    }

    private void nextSection() {
        sectionStarted = false;
        HologramAreaSelection.Region box = boxes.get(boxIndex);
        if (++sectionY <= box.maxY >> 4) return;
        sectionY = box.minY >> 4;
        if (++chunkX <= box.maxX >> 4) return;
        chunkX = box.minX >> 4;
        if (++chunkZ <= box.maxZ >> 4) return;
        if (++boxIndex < boxes.size()) beginBox();
    }
}
