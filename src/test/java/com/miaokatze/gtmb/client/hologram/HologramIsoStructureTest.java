// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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
    void controllerSelectionFollowsOffsetsAcrossViewsAndReorderedSnapshots() {
        var authoring = controller(92, 2, 3, 0, 4, 1);
        var preview = new HologramSelection();
        preview.previewClick(authoring, 1, "", false, false);
        preview.previewClick(authoring, 0, "", false, true);
        var site = controller(-18, 3, 0, 4, 1, 2);
        var shared = new HologramSelection();
        var edit = new HologramControllerSelection(site, shared, preview.controllerOffsets(authoring));
        assertArrayEquals(new int[] { 0, 4 }, shared.indices());
        assertEquals(3, edit.primary().dx);
        assertTrue(edit.outlines(null, Integer.MAX_VALUE).length > 0);
        assertSame(edit.outlines(null, Integer.MAX_VALUE), edit.outlines(null, Integer.MAX_VALUE));
        assertEquals(0, edit.outlines(null, 12).length);
        assertFalse(edit.command("unknown"));
        assertEquals(Integer.MAX_VALUE, edit.layer(0, "allLayers"));
        assertEquals(0, edit.layer(Integer.MAX_VALUE, "allLayers"));
        edit.pick(4, false, true);
        assertArrayEquals(new int[] { 0 }, shared.indices());
        assertTrue(edit.command("sameType"));
        assertEquals(3, shared.size(), "the adjacent structure has the same material");
        assertFalse(shared.contains(2));
        edit.box(3, 4, false);
        assertArrayEquals(new int[] { 3, 4 }, shared.indices());
        edit.command("selectAll");
        assertFalse(shared.contains(1), "the controller is never a hatch target");
        var changed = new HologramControllerSelection(controller(0, 2, 0), new HologramSelection(), edit.offsets());
        assertEquals(1, changed.cells.size());
        assertEquals(2, changed.primary().dx);
        assertTrue(edit.command("clearSelection"));
        assertNull(edit.primary());
        assertEquals(0, edit.offsets().length);
    }

    private static HologramState controller(int origin, int... offsets) {
        var data = new NBTTagCompound();
        data.setInteger("x", origin);
        var rows = new NBTTagList();
        for (int dx : offsets) {
            var row = new NBTTagCompound();
            row.setInteger("x", origin + dx);
            row.setInteger("dx", dx);
            row.setString("structureId", dx == 4 ? "second" : "first");
            row.setString("wantId", dx == 0 ? "controller" : "casing");
            row.setBoolean("anchor", dx == 0);
            rows.appendTag(row);
        }
        data.setTag("cells", rows);
        return new HologramState(data);
    }

    @Test
    void undoAdvancesOnlyAtAcceptanceAndNewEditsDiscardRedo() {
        var history = new HologramEditHistory<Integer>();
        for (int i = 0; i < 80; i++) history.record(i);
        assertEquals(79, history.peek(false));
        assertEquals(79, history.peek(false));
        assertEquals(79, history.travel(false, 80));
        assertEquals(80, history.peek(true));
        history.record(81);
        assertNull(history.peek(true));
        for (int i = 0; i < 64; i++) history.travel(false, -1);
        assertNull(history.peek(false));
    }

    @Test
    void dragsOnlySelectVisibleLegalAxesAndIgnoreTremor() {
        int[] legal = { 1, 2, 5, 9 };
        var drag = new HologramHatchDrag(0, 0, 0, 0, 0, legal);
        assertEquals(HologramHatchDrag.CLICK, drag.update(2, -2));
        assertEquals(1, drag.update(0, -8));
        assertEquals(5, drag.update(19, 3));
        assertEquals(HologramHatchDrag.CANCEL, drag.update(-15, 0));
        assertEquals(HologramHatchDrag.CANCEL, drag.update(0, 8));
        assertEquals(HologramHatchDrag.CANCEL, new HologramHatchDrag(0, 0, 0, 0, 0, new int[0]).update(20, 0));
    }

    @Test
    void inlineChannelStepsFollowSignalsNotOptionOrder() {
        var cap = new NBTTagCompound();
        cap.setInteger("current", 3);
        var options = new NBTTagList();
        options.appendTag(new NBTTagCompound());
        for (int value : new int[] { 9, 1, 5, 3 }) {
            var row = new NBTTagCompound();
            row.setBoolean("present", true);
            row.setInteger("value", value);
            options.appendTag(row);
        }
        cap.setTag("options", options);
        assertEquals(0, HologramChannelChoices.selected(cap));
        assertEquals(3, HologramChannelChoices.value(cap, 0));
        assertEquals(3, HologramChannelChoices.adjacentValue(cap, 0, 1));
        assertEquals(2, HologramChannelChoices.adjacentValue(cap, 0, -1));
        assertEquals(-1, HologramChannelChoices.adjacentValue(cap, 1, 1));
        assertEquals(0, HologramChannelChoices.adjacentValue(cap, 2, -1));
        assertEquals(-1, HologramChannelChoices.find(cap, 2));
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
