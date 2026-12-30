// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;

import net.minecraft.entity.player.EntityPlayerMP;

/** Shared guard for exclusive construction, regardless of source or machine entry. */
final class HologramConstructionAuthority {

    private HologramConstructionAuthority() {}

    static boolean competingWork(EntityPlayerMP player) {
        return competingWork(player, false);
    }

    static boolean competingWork(EntityPlayerMP player, boolean preserveIdleDraft) {
        return HologramNativeLocalConstruction.active(player)
            || !quiet(player, HologramWorkspace.find(player.getUniqueID()), preserveIdleDraft);
    }

    static boolean hasKnownRecovery(EntityPlayerMP player) {
        return HologramConstructionJournal.pending(player) || HologramPrepaidMaterials.pending(player)
            || HologramMaterials.Context.pendingWorldRecovery(player);
    }

    static boolean closePreviousForPreparedJob(EntityPlayerMP player) throws IOException {
        boolean retired = HologramConstructionJournal.closePrevious(player);
        if (HologramMaterials.Context.pendingWorldRecovery(player)) {
            HologramDemolition.resumeRecovery(player);
            throw new IOException(retired ? "旧施工凭据已关闭，仍有待交付施工记录。" : "存在待交付施工记录。");
        }
        return retired;
    }

    private static boolean quiet(EntityPlayerMP player, HologramSession origin, boolean preserveIdleDraft) {
        if (HologramWorkspace.find(player.getUniqueID()) != origin || HologramDemolition.active(player)
            || HologramAeCraftingOrders.active(player)) return false;
        HologramArea area = HologramWorkspace.AREAS.get(player.getUniqueID());
        return (area == null || !area.selecting && !area.importing)
            && (origin == null || origin.player == player && HologramEditorWorkspaceRegistry.idle(origin)
                && origin.nativeReadyPlacement == null
                && origin.nativeCompactStart == null
                && origin.presentationTransition == null
                && !HologramSnapshotPreparation.pending(origin)
                && (preserveIdleDraft || !HologramAuthoringWorkflow.blueprintHasUnsavedChanges(origin)));
    }

}
