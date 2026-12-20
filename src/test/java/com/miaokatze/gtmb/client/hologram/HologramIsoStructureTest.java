// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintMigration;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPng;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;

class HologramIsoStructureTest {

    @Test
    void pickReturnsFirstRenderedSourcePositionAcrossRotationsNotBoundingBoxOrPaletteIndex() {
        var pose = new HologramPreviewPose();
        for (int a = 0; a < 4; a++, pose = pose.turn(false)) {
            var pitch = pose;
            for (int b = 0; b < 4; b++, pitch = pitch.turn(true)) {
                var yaw = pitch;
                for (int c = 0; c < 4; c++, yaw = yaw.turn(false)) {
                    int[] direction = yaw.apply(0, 0, 1);
                    var tx = new MiaoVisonLiteRenderer.WorldTransform(-21, 64, -7, yaw, new int[] { 3, 5, -2 });
                    var ray = new CameraRay(
                        -20.5 - 3 * direction[0],
                        64.5 - 3 * direction[1],
                        -6.5 - 3 * direction[2],
                        direction[0],
                        direction[1],
                        direction[2]);
                    var range = new RayInterval(ray, 0, 20);
                    int[] bounds = { 2, 5, -2, 5, 6, 3 };
                    HologramAssemblyField.Occupied door = (x, y, z) -> x != 3 || z >= 1;
                    var hit = HologramAdjustPick.tracePick(range, HeightSlice.disabled(), tx, bounds, door);
                    assertNotNull(hit);
                    assertArrayEquals(new int[] { 3, 5, 1 }, new int[] { hit.x, hit.y, hit.z });
                    assertEquals(5.5, hit.distance, 1e-9);
                    assertNull(
                        HologramAdjustPick
                            .tracePick(new RayInterval(ray, 0, 5), HeightSlice.disabled(), tx, bounds, door));
                    if (direction[1] != 0) {
                        int h = 64 + 4 * direction[1];
                        var clipped = HologramAdjustPick
                            .tracePick(range, HeightSlice.between(h, h + 1, 0), tx, bounds, door);
                        assertNotNull(clipped);
                        assertArrayEquals(new int[] { 3, 5, 2 }, new int[] { clipped.x, clipped.y, clipped.z });
                    }
                }
            }
        }
    }

    @Test
    void mapsRawGroundedCoordinatesBackToTheExactDeclarationCellAndExcludesItsController() {
        var data = new NBTTagCompound();
        data.setString("session", "detached-test");
        data.setInteger("x", 105);
        data.setInteger("y", 64);
        data.setInteger("z", -32);
        var rows = new NBTTagList();
        // Declaration order differs from native spatial order. Repeated descriptors have distinct positions.
        for (int dz : new int[] { 3, 0, -2 }) {
            var row = new NBTTagCompound();
            row.setInteger("x", 105);
            row.setInteger("y", dz == 0 ? 64 : 63);
            row.setInteger("z", -32 + dz);
            row.setInteger("dx", 0);
            row.setInteger("dy", dz == 0 ? 0 : -1);
            row.setInteger("dz", dz);
            row.setBoolean("anchor", dz == 0);
            rows.appendTag(row);
        }
        data.setTag("cells", rows);
        var model = new HologramState(data);
        assertEquals(2, HologramIsoDeclaration.selectedAt(model, 0, -1, -2).index);
        assertEquals(0, HologramIsoDeclaration.selectedAt(model, 0, -1, 3).index);
        assertNull(HologramIsoDeclaration.selectedAt(model, 0, 0, 0));
        assertNull(HologramIsoDeclaration.selectedAt(model, 0, 0, 1));
    }

    @Test
    void dragsOnlySelectVisibleLegalAxesAndIgnoreTremor() {
        int[] legal = { 1, 2, 5, 9 };
        double[] x = { 0, 0, 0, 0, -5, 5 }, y = { 0, -6, 0, 2, 0, 0 };
        assertEquals(-1, HologramIsoStructure.dragFacing(2, -2, legal, x, y));
        assertEquals(1, HologramIsoStructure.dragFacing(0, -8, legal, x, y));
        assertEquals(5, HologramIsoStructure.dragFacing(19, 3, legal, x, y));
        assertEquals(-1, HologramIsoStructure.dragFacing(-15, 0, legal, x, y));
        assertEquals(-1, HologramIsoStructure.dragFacing(0, 8, legal, x, y));
        assertEquals(-1, HologramIsoStructure.dragFacing(20, 0, new int[0], x, y));
    }

    @Test
    void channelEditsOnlyAcceptDeclaredOptionsAndKeepIndependentPreferences() {
        var opts = new NBTTagList();
        opts.appendTag(new NBTTagCompound());
        var two = new NBTTagCompound();
        two.setBoolean("present", true);
        two.setInteger("value", 2);
        opts.appendTag(two);
        var cap = new NBTTagCompound();
        cap.setString("id", "coil");
        cap.setBoolean("editable", true);
        cap.setTag("options", opts);
        var settings = new NBTTagCompound();
        settings.setInteger("main", 1);
        var channels = new NBTTagCompound();
        channels.setInteger("other", 7);
        settings.setTag("channels", channels);
        assertTrue(HologramIsoDeclaration.setChannel(settings, cap, 1));
        assertEquals(2, channels.getInteger("coil"));
        assertFalse(HologramIsoDeclaration.setChannel(settings, cap, 2));
        assertEquals(2, channels.getInteger("coil"));
        assertTrue(HologramIsoDeclaration.setChannel(settings, cap, 0));
        assertFalse(channels.hasKey("coil"));
        assertTrue(HologramIsoDeclaration.channelReplayed(settings, cap, 0));
        assertFalse(HologramIsoDeclaration.channelReplayed(settings, cap, 1));
        assertEquals(7, channels.getInteger("other"));
        cap.setString("id", "main");
        assertFalse(HologramIsoDeclaration.setChannel(settings, cap, 0));
        assertTrue(HologramIsoDeclaration.setChannel(settings, cap, 1));
        assertEquals(2, settings.getInteger("main"));
        assertTrue(settings.getBoolean("mainExplicit"));
        assertTrue(HologramIsoDeclaration.channelReplayed(settings, cap, 1));
        settings.setInteger("main", 3);
        assertFalse(HologramIsoDeclaration.channelReplayed(settings, cap, 1));
        cap.setBoolean("editable", false);
        assertFalse(HologramIsoDeclaration.setChannel(settings, cap, 1));
    }

    @Test
    void replacementRejectsDifferentSourceOrImageAtTheSamePath(@TempDir Path temporary) throws Exception {
        byte[] a = NativeBlueprintMigration
            .convert("{\"cells\":[{\"x\":1,\"block\":\"minecraft:stone\"}]}".getBytes(StandardCharsets.UTF_8)).bytes;
        byte[] b = NativeBlueprintMigration.convert(
            "{\"cells\":[{\"x\":2,\"block\":\"minecraft:iron_block\"}]}".getBytes(StandardCharsets.UTF_8)).bytes;
        var receipt = NativeBlueprintPairStore.writeTemporary(temporary, "iso_a", a, NativeBlueprintPng.blankPreview());
        HologramIsoDeclaration.verifyReceipt(receipt);
        Files.write(receipt.source, b);
        assertThrows(IOException.class, () -> HologramIsoDeclaration.verifyReceipt(receipt));
        Files.write(receipt.source, a);
        HologramIsoDeclaration.verifyReceipt(receipt);
        Files.write(receipt.png, NativeBlueprintPng.blankPreview());
        assertThrows(IOException.class, () -> HologramIsoDeclaration.verifyReceipt(receipt));
    }
}
