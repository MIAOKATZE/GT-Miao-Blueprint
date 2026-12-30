// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovementInput;
import net.minecraft.util.Vec3;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;

class HologramFieldCursorTest {

    private static final int[] ORIGIN = { 101, -32, 300 }, PIVOT = { 3, -4, 2 };
    private static final int[][] OFFSETS = { { -2, 5, 1 }, { 6, -3, 0 }, { 1, 4, -7 } };

    private static HologramState declaration() {
        NBTTagCompound root = new NBTTagCompound();
        root.setInteger("x", ORIGIN[0]);
        root.setInteger("y", ORIGIN[1]);
        root.setInteger("z", ORIGIN[2]);
        NBTTagList cells = new NBTTagList();
        for (int[] p : OFFSETS) {
            NBTTagCompound c = new NBTTagCompound();
            c.setInteger("x", ORIGIN[0] + p[0]);
            c.setInteger("y", ORIGIN[1] + p[1]);
            c.setInteger("z", ORIGIN[2] + p[2]);
            c.setInteger("dx", p[0]);
            c.setInteger("dy", p[1]);
            c.setInteger("dz", p[2]);
            c.setString("wantId", "minecraft:stone");
            cells.appendTag(c);
        }
        root.setTag("cells", cells);
        return new HologramState(root);
    }

    private static void point(Vec3 actual, double x, double y, double z) {
        assertNotNull(actual);
        assertEquals(x, actual.xCoord, 1e-10);
        assertEquals(y, actual.yCoord, 1e-10);
        assertEquals(z, actual.zCoord, 1e-10);
    }

    @Test
    void siteFollowsTheSurvivingSelectionNotTheToggleClick() {
        HologramState site = declaration();
        HologramSelection chosen = new HologramSelection();
        var hit = new HologramAdjustPick.Pick(22, 23, 24, 1);
        point(HologramFieldCursor.target(hit, null, null, null), 22.5, 23.5, 24.5);
        chosen.click(0, false);
        chosen.click(1, true);
        point(HologramFieldCursor.target(hit, chosen, site, null), 103.5, -30.5, 301);
        chosen.click(1, true);
        point(HologramFieldCursor.target(hit, chosen, site, null), 99.5, -26.5, 301.5);
        chosen.click(0, true);
        assertNull(HologramFieldCursor.target(hit, chosen, site, null));
    }

    @Test
    void all24LocalPosesFollowDrawnCellCentersAcrossNonzeroOriginsAndPivots() {
        HologramState authoring = declaration();
        HologramSelection chosen = new HologramSelection();
        var hit = new HologramAdjustPick.Pick(OFFSETS[0][0], OFFSETS[0][1], OFFSETS[0][2], 1);
        ArrayDeque<HologramPreviewPose> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(new HologramPreviewPose());
        while (!queue.isEmpty()) {
            var pose = queue.remove();
            if (!seen.add(Arrays.toString(pose.apply(1, 2, 3)))) continue;
            var placement = new MiaoVisonLiteRenderer.WorldTransform(-171, 67, 248, pose, PIVOT);
            chosen.clear();
            double x = 0, y = 0, z = 0;
            for (int i = 0; i < OFFSETS.length; i++) {
                chosen.click(i, true);
                int[] p = OFFSETS[i];
                // Rendering's native cuboid bounds are an independent oracle for the cursor target.
                double[] b = HologramWorldMesh.bounds(placement, p[0], p[1], p[2], p[0] + 1, p[1] + 1, p[2] + 1);
                x += (b[0] + b[3]) / 2;
                y += (b[1] + b[4]) / 2;
                z += (b[2] + b[5]) / 2;
                if (i == 0) point(HologramFieldCursor.target(hit, null, null, placement), x, y, z);
                point(
                    HologramFieldCursor.target(hit, chosen, authoring, placement),
                    x / (i + 1),
                    y / (i + 1),
                    z / (i + 1));
            }
            queue.add(pose.turn(false));
            queue.add(pose.turn(true));
        }
        assertEquals(24, seen.size());
    }

    // Only data fields and vanilla rotation/eye methods are needed; never create a world, connection or GL window.
    private static <T> T fieldsOnly(Class<T> type) throws Exception {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        Field f = allocator.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return type.cast(
            allocator.getMethod("allocateInstance", Class.class)
                .invoke(f.get(null), type));
    }

    private static EntityClientPlayerMP player() throws Exception {
        var p = fieldsOnly(EntityClientPlayerMP.class);
        p.eyeHeight = p.getDefaultEyeHeight();
        return p;
    }

    private static Vec3 bearing(double yaw, double pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        return Vec3
            .createVectorHelper(-10 * Math.sin(y) * Math.cos(p), -10 * Math.sin(p), 10 * Math.cos(y) * Math.cos(p));
    }

    @Test
    void realHalfLifeIsIndependentOfFpsAndYawTurnsOnlyTwoDegreesAcrossTheSeam() throws Exception {
        for (int sign : new int[] { -1, 1 }) {
            Vec3 ahead = bearing(-179 * sign, -23);
            for (int fps : new int[] { 20, 30, 60, 144, 240 }) {
                var p = player();
                p.prevRotationYaw = p.rotationYaw = sign * 179;
                for (int frame = 0; frame < fps / 2; frame++) {
                    float before = p.rotationYaw;
                    HologramFieldCursor.lookAt(p, frame % 5 * .25f, 1.0 / fps, ahead);
                    assertTrue(sign * (p.rotationYaw - before) >= 0);
                    assertEquals(p.rotationYaw, p.prevRotationYaw);
                }
                double left = Math.pow(.5, .5 / .06);
                assertEquals(sign * (181 - 2 * left), p.rotationYaw, .00018, "FPS " + fps);
                assertEquals(-23 * (1 - left), p.rotationPitch, .00006);
            }
        }
    }

    @Test
    void movingPlayerUsesPartialEyeAndInterpolatedOrientationWithoutMovingThePlayer() throws Exception {
        for (float t : new float[] { 0, .25f, .5f, .75f, 1 }) {
            var p = player();
            p.prevPosX = 0;
            p.prevPosY = 60;
            p.prevPosZ = -1;
            p.posX = 8;
            p.posY = 64;
            p.posZ = 2;
            p.eyeHeight += .375f;
            p.prevRotationYaw = 179;
            p.rotationYaw = -177;
            p.prevRotationPitch = -12;
            p.rotationPitch = 4;
            p.motionX = .75;
            p.noClip = false;
            p.onGround = true;
            double dx = -4 - 8 * t, dy = 66 - (60 + 4 * t + .375), dz = -12 - (-1 + 3 * t);
            double wantYaw = Math.toDegrees(Math.atan2(-dx, dz));
            double wantPitch = Math.toDegrees(Math.atan2(-dy, Math.hypot(dx, dz)));
            float yaw = 179 + 4 * t, pitch = -12 + 16 * t;
            HologramFieldCursor.lookAt(p, t, .06, Vec3.createVectorHelper(-4, 66, -12));
            float visibleYaw = p.prevRotationYaw + (p.rotationYaw - p.prevRotationYaw) * t;
            assertEquals(
                0,
                MathHelper
                    .wrapAngleTo180_double(visibleYaw - (yaw + MathHelper.wrapAngleTo180_double(wantYaw - yaw) * .5)),
                .00003);
            assertEquals(
                (pitch + wantPitch) / 2,
                p.prevRotationPitch + (p.rotationPitch - p.prevRotationPitch) * t,
                .00003);
            assertEquals(8, p.posX);
            assertEquals(64, p.posY);
            assertEquals(2, p.posZ);
            assertEquals(.75, p.motionX);
            assertTrue(p.onGround);
            assertFalse(p.noClip);
        }
    }

    @Test
    void walkingAcrossTicksKeepsTurningContinuouslyAtDifferentFrameRates() throws Exception {
        double reference = 0;
        for (int fps : new int[] { 240, 144, 60, 30, 20 }) {
            var p = player();
            Vec3 target = Vec3.createVectorHelper(0, 0, 10);
            // Real movement updates at 20 Hz; the target is stationary in the world.
            for (int frame = 1; frame <= fps; frame++) {
                double tick = 20.0 * frame / fps;
                p.prevPosX = Math.floor(tick) * .125;
                p.posX = p.prevPosX + .125;
                float last = p.rotationYaw;
                HologramFieldCursor.lookAt(p, (float) (tick % 1), 1.0 / fps, target);
                assertTrue(p.rotationYaw > last && p.rotationYaw - last < 16.0 / fps, "FPS " + fps);
            }
            if (fps == 240) reference = p.rotationYaw;
            else assertEquals(reference, p.rotationYaw, .3, "FPS " + fps);
        }
    }

    @Test
    void lookingStraightUpPreservesYawAndNearEyeDoesNotTurn() throws Exception {
        var p = player();
        p.prevRotationYaw = p.rotationYaw = 131;
        HologramFieldCursor.lookAt(p, .4f, 1, Vec3.createVectorHelper(.01, 0, 0));
        assertEquals(131f, p.rotationYaw);
        assertEquals(0f, p.rotationPitch);
        HologramFieldCursor.lookAt(p, .4f, .06, Vec3.createVectorHelper(0, 2, 0));
        assertEquals(131f, p.rotationYaw);
        assertEquals(-45, p.rotationPitch, .00002);
    }

    @Test
    void rightPressRejectsStalePixelsAndReplacedWorldEvidenceAndFollowCanRelock() throws Exception {
        HologramState state = declaration(), replacement = declaration();
        state.data.setBoolean("localPreview", true);
        int[] anchor = { 7, -10, 21 };
        var pick = new HologramAdjustPick.Pick(1, 2, 3, 1);
        Field receipt = field(MiaoVisonLiteRenderer.class, "worldRenderWitness");
        Object priorReceipt = receipt.get(null);
        Class<?> type = HologramFieldCursor.class;
        Field evidence = field(type, "downHit"), target = field(type, "target");
        HologramFieldCursor cursor = new HologramFieldCursor();
        try (LocalLease ignored = new LocalLease(state, anchor)) {
            field(type, "source").set(cursor, state);
            field(type, "hit").set(cursor, pick);
            field(type, "px").set(cursor, 20);
            field(type, "py").set(cursor, 20);
            for (int probe = 0; probe < 6; probe++) {
                receipt.set(
                    null,
                    probe == 0 ? null
                        : new MiaoVisonLiteRenderer.WorldRenderWitness(
                            probe == 1 ? replacement : state,
                            probe == 2 ? new int[3] : anchor,
                            0,
                            0,
                            0,
                            1,
                            probe == 3 ? 0 : 1));
                cursor.press(probe == 4 ? 24 : 20, 20, 1);
                assertSame(probe == 5 ? pick : null, evidence.get(cursor), "witness case " + probe);
            }
            cursor.cancel();
            cursor.follow(replacement, false, pick);
            assertNull(target.get(cursor));
            cursor.follow(state, false, pick);
            assertNotNull(field(type, "lock").get(cursor)); // Re-armed; this fixture has no ready declaration.
            assertNull(target.get(cursor));
            cursor.resolveLocal(state, new HologramControllerSelection(state, new HologramSelection(), OFFSETS[0]));
            assertNotNull(target.get(cursor)); // Once a cell is published the original relock contract still holds.
            cursor.reset();
            assertNull(field(type, "lock").get(cursor));
            assertNull(target.get(cursor));
        } finally {
            receipt.set(null, priorReceipt);
        }
    }

    /** Two native cells, A and B, with the same coordinates as the delayed Ctrl-pick regression. */
    private static HologramState delayState(boolean preview) {
        NBTTagCompound root = new NBTTagCompound();
        root.setBoolean("localPreview", preview);
        NBTTagList cells = new NBTTagList();
        for (int x : new int[] { 0, 8 }) {
            NBTTagCompound n = new NBTTagCompound();
            n.setInteger("x", x);
            n.setInteger("dx", x);
            n.setInteger("z", 8);
            n.setInteger("dz", 8);
            n.setString("wantId", "minecraft:stone");
            cells.appendTag(n);
        }
        root.setTag("cells", cells);
        return new HologramState(root);
    }

    private static final class LocalLease implements AutoCloseable {

        final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
        final String[] names = { "display", "locked", "parked", "anchor", "pose", "dockIdentity", "dockGeneration",
            "lockGeneration" };
        final Field[] fields = new Field[names.length];
        final Object[] before = new Object[names.length];

        LocalLease(HologramState display, int[] at) throws Exception {
            Object[] initial = { display, true, false, at, new HologramPreviewPose() };
            for (int i = 0; i < names.length; i++) {
                fields[i] = field(local.getClass(), names[i]);
                before[i] = fields[i].get(local);
                if (i < initial.length) fields[i].set(local, initial[i]);
            }
        }

        @Override
        public void close() throws Exception {
            for (int i = 0; i < fields.length; i++) fields[i].set(local, before[i]);
        }
    }

    @Test
    void queuedLocalPickResolvesOnceFromRestoredSelectionAndEmptyDoesNotTurn() throws Exception {
        HologramState display = delayState(true), declaration = delayState(false);
        var a = new HologramAdjustPick.Pick(0, 0, 8, 1);
        var cursor = new HologramFieldCursor();
        Field target = field(cursor.getClass(), "target"), lock = field(cursor.getClass(), "lock");
        Minecraft mc = fieldsOnly(Minecraft.class);
        var player = mc.thePlayer = player();
        try (LocalLease ignored = new LocalLease(display, new int[] { 0, 64, 0 })) {
            cursor.follow(display, false, a);
            assertNull(target.get(cursor), "loading must not use the raw hit");
            assertNotNull(lock.get(cursor));
            cursor.resolveLocal(null, null);
            assertNull(target.get(cursor));

            var selected = new HologramControllerSelection(declaration, new HologramSelection(), new int[] { 8, 0, 8 });
            selected.pick(0, false, true); // The editor restored B, then applied the queued Ctrl pick of A.
            assertEquals(2, selected.cells.size());
            cursor.resolveLocal(declaration, selected);
            var midpoint = (Vec3) target.get(cursor);
            point(midpoint, 4.5, 64.5, 8.5);
            selected.cells.clear();
            cursor.resolveLocal(declaration, selected);
            assertSame(midpoint, target.get(cursor), "a resolved target does not revisit the selection every frame");

            cursor.follow(display, false, a);
            assertNull(target.get(cursor), "a new pending pick also retires the previous target");
            var empty = new HologramControllerSelection(declaration, new HologramSelection(), new int[] { 0, 0, 8 });
            empty.pick(0, false, true);
            assertEquals(0, empty.cells.size());
            cursor.resolveLocal(declaration, empty);
            assertNull(lock.get(cursor));
            empty.pick(1, false, false);
            cursor.resolveLocal(declaration, empty);
            assertNull(target.get(cursor), "resolved-empty must not resurrect when the editor changes later");
            player.prevRotationYaw = player.rotationYaw = 90;
            cursor.track(mc, .5f);
            assertEquals(90f, player.rotationYaw);
        }
    }

    @Test
    void cancelledOrReplacedPendingSelectionNeverRearmsOnPublication() throws Exception {
        HologramState display = delayState(true), other = delayState(true), declaration = delayState(false);
        var a = new HologramAdjustPick.Pick(0, 0, 8, 1);
        var chosen = new HologramControllerSelection(declaration, new HologramSelection(), new int[] { 8, 0, 8 });
        chosen.pick(0, false, true);
        Field singleton = field(Minecraft.class, "theMinecraft");
        Object previous = singleton.get(null);
        Minecraft mc = fieldsOnly(Minecraft.class);
        var player = mc.thePlayer = player();
        mc.currentScreen = new GuiScreen();
        mc.displayWidth = mc.currentScreen.width = 640;
        mc.displayHeight = mc.currentScreen.height = 480;
        mc.gameSettings = fieldsOnly(GameSettings.class);
        mc.gameSettings.mouseSensitivity = .5f;
        try (LocalLease lease = new LocalLease(display, new int[] { 0, 64, 0 })) {
            singleton.set(null, mc);
            for (int stop = 0; stop < 6; stop++) {
                HologramFieldCursor cursor = new HologramFieldCursor();
                cursor.follow(display, false, a);
                assertNotNull(field(cursor.getClass(), "lock").get(cursor));
                if (stop == 0) cursor.cancel(); // pointer focus lost
                else if (stop == 1) cursor.reset(); // field closed
                else if (stop == 2) {
                    cursor.press(12, 12, 1);
                    cursor.drag(16, 12);
                    cursor.release(16, 12, 1);
                } else if (stop == 3) {
                    field(lease.local.getClass(), "display").set(lease.local, other);
                    cursor.track(mc, .5f);
                    field(lease.local.getClass(), "display").set(lease.local, display);
                } else if (stop == 4) {
                    Field generation = field(lease.local.getClass(), "lockGeneration");
                    generation.setLong(lease.local, generation.getLong(lease.local) + 1);
                    cursor.track(mc, .5f);
                } else {
                    field(lease.local.getClass(), "locked").setBoolean(lease.local, false);
                    cursor.track(mc, .5f);
                    field(lease.local.getClass(), "locked").setBoolean(lease.local, true);
                }
                float yaw = player.rotationYaw;
                cursor.resolveLocal(declaration, chosen);
                cursor.track(mc, 1);
                assertNull(field(cursor.getClass(), "lock").get(cursor), "stop " + stop);
                assertNull(field(cursor.getClass(), "target").get(cursor));
                assertEquals(yaw, player.rotationYaw, "stop " + stop);
            }
        } finally {
            singleton.set(null, previous);
        }
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test
    void continuousWorldDragUsesLogicalSlopAndNativeSensitivityAndCancelClearsIt() throws Exception {
        Field singleton = Minecraft.class.getDeclaredField("theMinecraft");
        singleton.setAccessible(true);
        Minecraft previous = (Minecraft) singleton.get(null);
        Minecraft mc = fieldsOnly(Minecraft.class);
        var p = mc.thePlayer = player();
        mc.currentScreen = new GuiScreen();
        mc.currentScreen.width = 320;
        mc.currentScreen.height = 240;
        mc.displayWidth = 640;
        mc.displayHeight = 480;
        mc.gameSettings = fieldsOnly(GameSettings.class);
        mc.gameSettings.mouseSensitivity = .5f;
        p.movementInput = new MovementInput();
        p.movementInput.jump = true;
        var cursor = new HologramFieldCursor();
        Field target = HologramFieldCursor.class.getDeclaredField("target");
        target.setAccessible(true);
        Vec3 aim = bearing(100, 30);
        try {
            singleton.set(null, mc);
            target.set(cursor, aim);
            cursor.press(20, 20, 1); // Empty world pixels also start a free-look gesture.
            cursor.drag(23, 20);
            assertSame(aim, target.get(cursor));
            assertEquals(0f, p.rotationYaw);
            cursor.drag(23, 21); // sqrt(10) exceeds 3, full displacement applied once.
            assertNull(target.get(cursor));
            assertEquals(.9f, p.rotationYaw, .00001);
            assertEquals(.3f, p.rotationPitch, .00001);
            cursor.drag(24, 18);
            assertEquals(1.2f, p.rotationYaw, .00001);
            assertEquals(-.6f, p.rotationPitch, .00001);
            cursor.release(22, 20, 1);
            cursor.drag(30, 30);
            cursor.track(mc, .5f);
            assertEquals(.6f, p.rotationYaw, .00001);
            assertEquals(0f, p.rotationPitch, .00001);
            // A release without an intervening drag still accounts for its movement; native inverted pitch is kept.
            mc.gameSettings.invertMouse = true;
            cursor.press(50, 50, 1);
            cursor.release(50, 55, 1);
            assertEquals(-1.5f, p.rotationPitch, .00001);
            target.set(cursor, aim);
            cursor.press(0, 0, 1);
            cursor.cancel(); // HudPointerScreen's focus-loss callback.
            cursor.drag(10, 10);
            cursor.release(10, 10, 1);
            assertNull(target.get(cursor));
            assertEquals(.6f, p.rotationYaw, .00001);
            assertEquals(-1.5f, p.rotationPitch, .00001);
            assertEquals(p.rotationYaw, p.prevRotationYaw);
            assertEquals(p.rotationPitch, p.prevRotationPitch);
            assertTrue(p.movementInput.jump);
        } finally {
            singleton.set(null, previous);
        }
    }
}
