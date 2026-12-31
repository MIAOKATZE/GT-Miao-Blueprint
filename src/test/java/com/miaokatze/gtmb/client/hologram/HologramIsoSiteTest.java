// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Offline interaction boundaries; these are not world-render or survival-payment evidence. */
class HologramIsoSiteTest {

    @Test
    void exactVisualCopiesCollapseWithoutHidingRotatedOrAdjacentPreviews() {
        var pose = new com.miaokatze.gtmb.hologram.HologramPreviewPose();
        var at = new MiaoVisonLiteRenderer.WorldTransform(3, -4, 5, pose, new int[3]);
        for (int turn = 0; turn <= 4; turn++) {
            assertEquals(
                turn % 4 == 0,
                HologramWorldMesh.coincident(at, new HologramPlacementQueue.Spot(3, -4, 5, pose)));
            assertFalse(HologramWorldMesh.coincident(at, new HologramPlacementQueue.Spot(3, -4, 6, pose)));
            pose = pose.turn(false);
        }
    }

    @Test
    void nativeReachAndUnknownDistanceFailClosed() {
        assertTrue(HologramIsoSite.near(25, 5));
        assertFalse(HologramIsoSite.near(Math.nextUp(25.0), 5));
        assertFalse(HologramIsoSite.near(-1, 5));
        assertFalse(HologramIsoSite.near(Double.NaN, 5));
        assertFalse(HologramIsoSite.near(Double.POSITIVE_INFINITY, 5));
        assertFalse(HologramIsoSite.near(1, 0));
        assertFalse(HologramIsoSite.near(1, Double.POSITIVE_INFINITY));
        assertFalse(HologramIsoSite.near(1, Double.NaN));
    }

    @Test
    void oldOrVirtualResultsNeverBindANewDimensionWorldPositionOrExtendedFacing() {
        var d = new net.minecraft.nbt.NBTTagCompound();
        assertFalse(HologramIsoSite.sameAnchor(d, 0, 0, 0, 0, 0));
        d.setBoolean("localStandardController", true);
        d.setInteger("dimension", 0);
        d.setInteger("x", -14);
        d.setInteger("y", 64);
        d.setInteger("z", -110);
        d.setInteger("facing", 80);
        assertTrue(HologramIsoSite.sameAnchor(d, 0, -14, 64, -110, 80));
        assertFalse(HologramIsoSite.sameAnchor(d, 1, -14, 64, -110, 80));
        assertFalse(HologramIsoSite.sameAnchor(d, 0, -13, 64, -110, 80));
        assertFalse(HologramIsoSite.sameAnchor(d, 0, -14, 64, -110, 81));
        d.setBoolean("virtual", true);
        assertFalse(HologramIsoSite.sameAnchor(d, 0, -14, 64, -110, 80));
        d.removeTag("virtual");
        d.removeTag("dimension");
        assertFalse(HologramIsoSite.sameAnchor(d, 0, -14, 64, -110, 80));
    }

    @Test
    void onSiteHudNeverFallsBackToTheDragCopiesOrRepeatHint() {
        for (String hint : new String[] { "guide.sitePick", "guide.site" })
            for (boolean compact : new boolean[] { false, true }) {
                var rows = HologramProjectionHud
                    .rows(hint, compact, false, null, null, null, 0, (key, fallback) -> key);
                assertEquals(hint.substring(6), rows.get(0));
            }
    }

    @Test
    void siteTabsNeverFallThroughToPlacementButtons() {
        var face = new HologramDockFace();
        face.context = "SITE";
        face.sitePage = "OVERVIEW";
        assertEquals(HologramDockFace.Action.SITE_CHANNEL, face.hit(14, 63));
        assertEquals(HologramDockFace.Action.SITE_HATCH, face.hit(80, 63));
        assertEquals(HologramDockFace.Action.SITE_REVIEW, face.hit(92, 127));
        assertFalse(face.enabled(HologramDockFace.Action.SITE_REVIEW));
        assertFalse(face.enabled(HologramDockFace.Action.PRIMARY));
        assertFalse(face.enabled(HologramDockFace.Action.REPEAT));
        assertFalse(face.enabled(HologramDockFace.Action.SITE_APPLY));
        face.sitePage = "HATCH";
        face.siteCanEdit = true;
        assertFalse(face.enabled(HologramDockFace.Action.SITE_APPLY));
        face.siteCanApply = true;
        assertTrue(face.enabled(HologramDockFace.Action.SITE_APPLY));
        assertEquals(HologramDockFace.Action.SITE_APPLY, face.hit(100, 109));
        face.context = "WORKSPACE";
        assertFalse(face.enabled(HologramDockFace.Action.SITE_APPLY));
    }

    @Test
    void crowdedMissingCellsDoNotHideTheFirstConflictOrGuessAnUnknownCell() {
        var pins = new HologramIsoSiteDifference.Pins();
        for (int i = 0; i < 200; i++) pins.add(HologramIsoSiteDifference.Kind.MISSING, i, -3, 4);
        pins.add(HologramIsoSiteDifference.Kind.MATCH, 900, 1, 2);
        pins.add(HologramIsoSiteDifference.Kind.CONFLICT, -8, 3, 9);
        pins.add(HologramIsoSiteDifference.Kind.UNKNOWN, 8, 3, -9);
        assertArrayEquals(new int[] { 8, 1, 1 }, pins.count);
        assertArrayEquals(new int[] { -8, 3, 9 }, pins.xyz[1][0]);
        pins.clear(0);
        assertArrayEquals(new int[] { 0, 0, 0 }, pins.count);
    }

    @Test
    void affectedWorldBoundsTrackMultipleAndNegativeBlocksWithoutExpandingABoxIntoAChangeCount() {
        var bounds = new HologramIsoSiteImpact.Bounds();
        bounds.add(-14, 8, 3);
        bounds.add(-3, 5, -10);
        bounds.add(-20, 9, 1);
        assertEquals(3, bounds.count);
        assertArrayEquals(
            new int[] { -20, 5, -10, -3, 9, 3 },
            new int[] { bounds.x0, bounds.y0, bounds.z0, bounds.x1, bounds.y1, bounds.z1 });
    }

    @Test
    void isolatedPreviewNeverReadsOrPublishesTypePreferencesEvenAfterANewerWorkbenchEdit() {
        var east = com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing
            .of(net.minecraftforge.common.util.ForgeDirection.EAST);
        var north = com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing
            .of(net.minecraftforge.common.util.ForgeDirection.NORTH);
        var a = new HologramClientStockNative.DeclarationSite(null, null, 1000, east.ordinal());
        var b = new HologramClientStockNative.DeclarationSite(null, null, 1000, north.ordinal());
        var defaults = prefs(1, 0);
        var abandonedDraft = prefs(3, 12737);
        var ordinary = HologramControllerPreferences.Scope.WORKBENCH;
        var site = HologramControllerPreferences.Scope.ISO_SITE;
        HologramControllerPreferences.clear();
        try {
            assertSame(defaults, site.recall(a, defaults));
            site.remember(a, abandonedDraft);
            assertSame(
                defaults,
                ordinary.recall(b, defaults),
                "An accepted preview cannot create a new connection-wide preference");
            ordinary.remember(a, prefs(2, 12741));
            assertEquals(
                2,
                ordinary.recall(b, defaults)
                    .getCompoundTag("channels")
                    .getInteger("coil"));
            assertSame(defaults, site.recall(b, defaults), "An existing workbench preference is not a site value");

            ordinary.remember(b, prefs(4, 12742));
            site.remember(a, abandonedDraft); // Late preparation from an exited/invalid A cannot restore or overwrite.
            var current = ordinary.recall(b, defaults);
            assertEquals(
                4,
                current.getCompoundTag("channels")
                    .getInteger("coil"));
            assertEquals(
                12742,
                current.getTagList("nativeHatchChoices", 10)
                    .getCompoundTagAt(0)
                    .getInteger("id"));
            assertSame(defaults, site.recall(b, defaults));
        } finally {
            HologramControllerPreferences.clear();
        }
    }

    private static net.minecraft.nbt.NBTTagCompound prefs(int coil, int hatch) {
        var settings = new net.minecraft.nbt.NBTTagCompound();
        var channels = new net.minecraft.nbt.NBTTagCompound();
        channels.setInteger("coil", coil);
        settings.setTag("channels", channels);
        var rows = new net.minecraft.nbt.NBTTagList();
        if (hatch > 0) {
            var row = new net.minecraft.nbt.NBTTagCompound();
            row.setInteger("z", 1);
            row.setInteger("id", hatch);
            row.setInteger("facing", 2);
            rows.appendTag(row);
        }
        settings.setTag("nativeHatchChoices", rows);
        return settings;
    }

    @Test
    void siteDifferenceTooltipNeverBorrowsAnotherTabOrTargetLabel() {
        var face = new HologramDockFace();
        face.hover = HologramDockFace.Action.SITE_DIFFERENCE;
        face.beginSitePage(HologramIsoSite.Page.DIFFERENCE, null);
        String general = HologramDockPainter.help(face);
        assertFalse(general.isEmpty());
        for (var previous : new HologramIsoSite.Page[] { HologramIsoSite.Page.CHANNEL, HologramIsoSite.Page.HATCH }) {
            face.beginSitePage(previous, "a previous impact");
            face.siteAux = previous == HologramIsoSite.Page.CHANNEL ? "Heating coil tier" : "169,19,184";
            face.siteNext = "previous option";
            assertEquals(general, HologramDockPainter.help(face));
            face.beginSitePage(HologramIsoSite.Page.DIFFERENCE, null);
            assertEquals("", face.siteAux);
            assertEquals("", face.siteNext);
            assertEquals(general, HologramDockPainter.help(face));
        }
        face.beginSitePage(HologramIsoSite.Page.DIFFERENCE, "Impact: 169,19,184");
        assertEquals("Impact: 169,19,184", HologramDockPainter.help(face));
        face.beginSitePage(HologramIsoSite.Page.DIFFERENCE, null); // A different site, same hover.
        assertEquals(general, HologramDockPainter.help(face));
    }

    @Test
    void backgroundReaderIsSeparateFromMaterialPermissions() {
        assertFalse(HologramIsoSite.owns(null));
        assertNull(HologramIsoSite.get());
        assertNull(HologramIsoSite.reader());
        assertFalse(HologramIsoSite.render(true, 0));
    }
}
