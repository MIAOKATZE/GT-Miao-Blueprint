// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.nio.file.Paths;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

public final class HologramMixedZtonesPlacementRegression {

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramMixedZtonesPlacementRegression.class, args)) return;
        HologramSavedPlacementAdapterRegression
            .realZtonesUsersSource(Paths.get(System.getProperty("gtmb.mixedZtonesSource")));
    }
}
