// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab;

import net.minecraft.util.ChunkCoordinates;

import com.miaokatze.miaokatzecore.testlab.base.TestLabWorldProviderBase;

/** Inert canvas. No weather writes to WorldServerMulti's shared overworld WorldInfo. */
public final class TestLabWorldProvider extends TestLabWorldProviderBase {

    @Override
    protected float defaultRainfall() {
        return 0.5F;
    }

    @Override
    protected boolean hasNoSkyDefault() {
        return true;
    }

    @Override
    protected boolean initializeVoidBiomes() {
        return true;
    }

    @Override
    protected String chunkProviderLabel() {
        return "GTMB owned testlab void canvas";
    }

    @Override
    public String getDimensionName() {
        return "GTMB Agent TestLab";
    }

    @Override
    protected ChunkCoordinates entrancePortalLocation() {
        TestLabZone zone = TestLab.configuredEntrance();
        return zone == null ? null : new ChunkCoordinates(zone.x + 8, zone.y + 1, zone.z + 8);
    }
}
