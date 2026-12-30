// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.util.Map;

import com.cleanroommc.modularui.api.IThemeApi;
import com.cleanroommc.modularui.drawable.DrawableSerialization;
import com.cleanroommc.modularui.drawable.UITexture;
import com.google.gson.JsonObject;

/** Verifies that production GTMB panels use the registered Core cat skin in the real MUI serializer. */
public final class HologramEditorNativeThemeRegression {

    private HologramEditorNativeThemeRegression() {}

    public static void run() {
        try {
            Field types = DrawableSerialization.class.getDeclaredField("DRAWABLE_TYPES");
            types.setAccessible(true);
            if (((Map<?, ?>) types.get(null)).isEmpty()) DrawableSerialization.init();

            HologramEditorNativeTheme.install();
            String themeId = HologramEditorNativeTheme.ID;
            var skin = HologramEditorTheme.SKIN.skin();
            check("neko".equals(skin.id()) && skin.isV8(), "GTMB selects the production cat skin");
            var definitions = IThemeApi.get()
                .getJavaDefaultThemes(themeId);
            check(!definitions.isEmpty(), "Core cat theme is registered for native screens");
            int count = definitions.size();
            HologramEditorNativeTheme.install();
            check(definitions.size() == count, "repeated workbench bootstrap does not duplicate the theme");

            var surfaces = skin.surfaces();
            var layers = definitions.get(count - 1)
                .getJson()
                .getAsJsonObject(IThemeApi.PANEL.getFullName())
                .getAsJsonArray(IThemeApi.BACKGROUND);
            check(layers.size() == 2, "panel keeps its separate body and frame");
            check(DrawableSerialization.deserialize(layers.get(0)) == surfaces.panelTile(), "cat panel body");
            check(DrawableSerialization.deserialize(layers.get(1)) == surfaces.panelFrame(), "cat panel frame");
            check(HologramEditorNativeTheme.INPUT == surfaces.input(), "retained inputs use the shared skin");
            check(
                HologramEditorNativeTheme.background(false, true, true, true) == surfaces.buttonDisabled(),
                "disabled state takes precedence over selection and hover");
            check(
                HologramEditorNativeTheme.background(true, false, true, true) == surfaces.buttonPrimaryHover(),
                "primary hover uses the shared primary face");
            for (UITexture texture : new UITexture[] { surfaces.panelTile(), surfaces.panelFrame(), surfaces.input(),
                surfaces.inputFocus(), surfaces.buttonNormal(), surfaces.buttonHover(), surfaces.buttonSelected(),
                surfaces.buttonDisabled(), surfaces.scrollbarThumb() }) {
                String id = DrawableSerialization.getTextureId(texture);
                check(id != null && id.startsWith("miaoui:"), "shared surfaces have registered Core IDs");
                JsonObject encoded = DrawableSerialization.serialize(texture)
                    .getAsJsonObject();
                check(DrawableSerialization.deserialize(encoded) == texture, "cat surface round-trips by identity");
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not bootstrap native MUI theme regression", failure);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
