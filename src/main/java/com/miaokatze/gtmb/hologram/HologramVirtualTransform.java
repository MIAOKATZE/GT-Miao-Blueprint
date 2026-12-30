// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

/** World-axis quarter turns shared by geometry, machine fronts and StructureLib controller alignment. */
final class HologramVirtualTransform {

    private HologramVirtualTransform() {}

    static int[] turn(int x, int y, int z, boolean vertical) {
        return HologramCutTransformDirections.step(vertical)
            .vector(x, y, z);
    }

    static int front(int facing, boolean vertical) {
        return HologramCutTransformDirections.step(vertical)
            .direction(facing);
    }

    static ExtendedFacing alignment(ExtendedFacing original, boolean vertical) {
        // Preserve handedness/flip; matching only front would lose roll when pitching an east/west controller.
        ExtendedFacing matched = HologramCutTransformDirections
            .extendedFacing(original, HologramCutTransformDirections.step(vertical));
        if (matched == null || matched.getFlip() != original.getFlip())
            throw new IllegalStateException("quarter turn did not preserve controller alignment");
        return matched;
    }

    static ExtendedFacing controller(HologramPresets.Preset preset) {
        if (preset.controllerFacing != null) return ExtendedFacing.byIndex(preset.controllerFacing);
        for (HologramPresets.Cell cell : preset.cells)
            if (cell.controller) return ExtendedFacing.of(ForgeDirection.getOrientation(cell.facing));
        return ExtendedFacing.DEFAULT;
    }

    static HologramCapture.Cell at(HologramCapture.Cell old, int x, int y, int z) {
        HologramCapture.Cell cell = new HologramCapture.Cell(old.element, x, y, z, old.elementTrigger);
        cell.sourceAuthority = old.sourceAuthority;
        cell.sourceDependencies = old.sourceDependencies;
        cell.block = old.block;
        cell.meta = old.meta;
        cell.unknown = old.unknown;
        cell.anchor = old.anchor;
        cell.userPosition = old.userPosition;
        cell.role = old.role;
        cell.family = old.family;
        cell.iconOnly = old.iconOnly;
        cell.renderKind = old.renderKind;
        cell.hintIcons = old.hintIcons;
        cell.hintTint = old.hintTint;
        cell.hintIndex = old.hintIndex;
        cell.candidates = old.candidates;
        cell.candidateComplete = old.candidateComplete;
        cell.candidateBoundary = old.candidateBoundary;
        return cell;
    }
}
