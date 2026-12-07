// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.io.File;
import java.util.Arrays;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.widget.WidgetTree;
import com.google.gson.JsonObject;

/** Drives the physical Alt + right press and the three production MUI actions in the dedicated EBF fixture. */
final class HologramCarriedQuickProbe {

    private final Minecraft mc;
    private final JsonObject receipt;
    private final HologramCarriedTurnProbe rotation;
    private int stage, visits;
    private long previousIntent;
    private boolean issued;
    private int heldTicks;

    HologramCarriedQuickProbe(Minecraft mc, JsonObject receipt, java.nio.file.Path output) {
        this.mc = mc;
        this.receipt = receipt;
        rotation = new HologramCarriedTurnProbe(mc, receipt, output);
        require(!preferences().quickControllerPlacementSuppressed(), "Quick fixture requires fresh preferences");
    }

    boolean advance(int[] anchor, boolean second, boolean third) throws Exception {
        var local = HologramLocalPlacement.INSTANCE;
        if (issued) {
            require(
                !(mc.currentScreen instanceof HologramScreen editor && editor.ui.review.materialDialogOpen()),
                "Quick placement opened the ordinary material review");
            long intent = HologramClient.state.data.getLong("controllerIntentId");
            if (intent <= previousIntent) return false;
            if (second && !third) {
                require(suppressedOnDisk(), "Do not ask again was not saved for this player");
                receipt.addProperty("quickPreferencePersisted", true);
            }
            receipt.addProperty(
                third ? "quickRejectedIntent" : second ? "quickLockedSkipIntent" : "quickConfirmedIntent",
                intent);
            issued = false;
            visits++;
            stage = 0;
            return true;
        }
        if (mc.currentScreen instanceof HologramQuickControllerScreen question) {
            if (stage == 1) {
                if (heldTicks++ < 12) {
                    if (heldTicks % 4 == 0) {
                        // The held item's air/block callbacks may both arrive on a vanilla repeat interval.
                        com.miaokatze.gtmb.hologram.HologramNetwork
                            .clientUse(anchor[0], anchor[1], anchor[2], 1, false);
                        com.miaokatze.gtmb.hologram.HologramNetwork.clientUse(0, 0, 0, 1, true);
                        require(
                            mc.currentScreen == question && !local.submitting()
                                && HologramClient.state.data.getLong("controllerIntentId") == previousIntent,
                            "A held use callback submitted the open question");
                    }
                    return false;
                }
                receipt.addProperty("quickRepeatedUseCallbacks", 6);
                click(question, "cut_cancel");
                stage = 2;
            } else if (stage == 3) {
                HologramMuiProbeInput.key(question, (char) 0, Keyboard.KEY_ESCAPE);
                stage = 4;
            } else if (stage == 5) {
                click(question, second ? "cut_confirm_skip" : "cut_confirm");
                issued = true;
            }
            return false;
        }
        if (!local.carried() || mc.currentScreen != null || local.submitting()) return false;
        if (second && !local.locked()) {
            local.lock(anchor);
            return false;
        }
        if (!second) aimAtSupport(anchor);
        var drawn = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        if (drawn == null || drawn.state != local.display() || !Arrays.equals(drawn.anchor(), anchor)) return false;
        if (second && !third && !rotation.advance(local, drawn, anchor)) return false;
        if (stage == 0) {
            previousIntent = HologramClient.state.data.getLong("controllerIntentId");
            if (third) {
                require(
                    visits == 2 && preferences().quickControllerPlacementSuppressed() && suppressedOnDisk(),
                    "Suppression did not survive reading the preferences file");
                altRight();
                require(mc.currentScreen == null && local.submitting(), "Suppressed press opened another prompt");
                receipt.addProperty("quickSkippedDialog", true);
                issued = true;
            } else {
                require(!preferences().quickControllerPlacementSuppressed(), "Confirmation suppressed before opt-in");
                altRight();
                require(mc.currentScreen instanceof HologramQuickControllerScreen, "Quick confirm did not open");
                stage = second ? 5 : 1;
            }
        } else if (stage == 2 || stage == 4) {
            require(
                !local.locked() && !local.submitting()
                    && HologramClient.state.data.getLong("controllerIntentId") == previousIntent,
                "Dismissing quick confirmation changed placement authorization");
            receipt.addProperty(stage == 2 ? "quickFloatingCancelled" : "quickEscapeCancelled", true);
            altRight();
            stage++;
        }
        return false;
    }

    private void aimAtSupport(int[] expected) {
        double dx = expected[0] + .5 - mc.thePlayer.posX;
        double dy = expected[1] - .005 - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
        double dz = expected[2] + .5 - mc.thePlayer.posZ;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        mc.thePlayer.setAngles((yaw - mc.thePlayer.rotationYaw) / .15f, (mc.thePlayer.rotationPitch - pitch) / .15f);
        mc.entityRenderer.getMouseOver(1);
    }

    private static void click(HologramQuickControllerScreen screen, String key) {
        var widget = WidgetTree.findFirstWithName(screen.panel(), key, IWidget.class);
        require(widget != null && widget.isValid(), "Missing confirmation control " + key);
        var area = widget.getArea();
        HologramMuiProbeInput.click(screen, area.x + area.width / 2, area.y + area.height / 2, 0);
    }

    private static void altRight() throws Exception {
        try (var alt = HologramTestLabKey.bind(HologramTestLabKey.Key.ALT)) {
            alt.set(true);
            require(HologramColdOpenTiming.nativeRightMouse(false), "Game did not consume Alt + right");
        }
    }

    private boolean suppressedOnDisk() {
        return new HologramEditorPreferences(new File(mc.mcDataDir, "config/gtmb-editor-guide.properties"))
            .quickControllerPlacementSuppressed();
    }

    private HologramEditorPreferences preferences() {
        return HologramEditorPreferences.get(mc.mcDataDir);
    }

    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }
}
