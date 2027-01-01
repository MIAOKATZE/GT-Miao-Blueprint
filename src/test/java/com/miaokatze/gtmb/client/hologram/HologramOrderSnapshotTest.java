// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.io.ByteStreams;
import com.miaokatze.gtmb.hologram.HologramOrderRecovery;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;

class HologramOrderSnapshotTest {

    @Property(tries = 96)
    void poseAndLockedAnchorRoundTripWithoutReAiming(@ForAll int turns, @ForAll int x, @ForAll int y, @ForAll int z)
        throws IOException {
        var pose = new HologramPreviewPose();
        for (int i = 0; i < 32; i++) pose = pose.turn((turns & 1 << i) != 0);
        var recovered = HologramOrderSnapshot.orientation(pose.recipe());
        assertArrayEquals(pose.apply(x, y, z), recovered.apply(x, y, z));
        var info = HologramOrderSnapshot.metadata("site", "Controller", null, true, new int[] { x, y, z });
        info.setString(
            "id",
            UUID.randomUUID()
                .toString());
        assertTrue(HologramOrderRecovery.valid(info));
        assertEquals(x, info.getInteger("x"));
        assertEquals(y, info.getInteger("y"));
        assertEquals(z, info.getInteger("z"));
        info.setBoolean("locked", false);
        assertFalse(HologramOrderRecovery.valid(info));
    }

    @Test
    void onlyPrivateOrderOwnsSnapshotAndLivePreviewSurvivesArchiving(@TempDir Path root) throws IOException {
        UUID player = UUID.randomUUID();
        var files = new HologramOrderFiles(root, "save:one", player);
        var snapshot = HologramOrderSnapshot.metadata("blueprint", "Preview", null, true, null);
        String id = UUID.randomUUID()
            .toString();
        snapshot.setString("id", id);
        snapshot.setBoolean("previewOnly", true);
        snapshot.setInteger("previewCopies", 4);
        var options = new NBTTagCompound();
        options.setIntArray("pose", new int[] { 0, 1, 0 });
        byte[] bytes;
        try (var stream = getClass().getResourceAsStream("/native-blueprint-v1/small.gtnb")) {
            bytes = ByteStreams.toByteArray(stream);
        }
        files.store(snapshot, options, bytes);
        bytes[0] ^= 1;
        assertThrows(IOException.class, () -> files.store(snapshot, options, bytes));
        assertThrows(IOException.class, () -> new HologramOrderFiles(root, "save:two", player).load(snapshot));
        assertThrows(
            IOException.class,
            () -> new HologramOrderFiles(root, "save:one", UUID.randomUUID()).load(snapshot));
        assertThrows(IOException.class, () -> files.discard("../other"));
        var reopened = new HologramOrderFiles(root, "save:one", player);
        var restored = reopened.load(snapshot);
        var stale = (NBTTagCompound) snapshot.copy();
        stale.setInteger("x", 100);
        assertThrows(IOException.class, () -> reopened.load(stale));
        assertArrayEquals(options.getIntArray("pose"), restored.getIntArray("pose"));
        var meta = restored.getCompoundTag("snapshot");
        assertTrue(meta.getBoolean("voucher"));
        assertFalse(meta.getBoolean("locked"));
        assertEquals(4, meta.getInteger("previewCopies"));
        var live = reopened.liveCopy(meta);
        Files.write(
            reopened.directory()
                .resolve(id + ".gtnb"),
            bytes);
        assertThrows(IOException.class, () -> reopened.liveCopy(meta));
        reopened.discard(id);
        assertThrows(IOException.class, () -> reopened.load(snapshot));
        try (
            var original = NativeBlueprintPairStore.openExact(live.source, live.png, live.physicalHash, live.pngHash)) {
            assertEquals(4, original.cells());
            assertEquals(meta.getString("sha"), original.revision());
        }
    }

    @Test
    void malformedRotationRecipesCannotRestoreOrAcknowledge() {
        assertThrows(IOException.class, () -> HologramOrderSnapshot.orientation(new int[] { 1, 2 }));
        assertThrows(
            IOException.class,
            () -> HologramOrderSnapshot.orientation(new int[HologramPreviewPose.MAX_RECIPE_LENGTH + 1]));
    }
}
