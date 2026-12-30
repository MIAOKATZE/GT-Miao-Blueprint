// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

/** Stable persisted tool keys. Refactoring must not change on-disk names. */
final class HologramSessionKeys {

    private HologramSessionKeys() {}

    static final String TOOL_ID = "gtitHologramToolId";
    static final String DRAFT = "gtitHologramDraft";
    static final String SELECTED_PRESET = "gtitHologramPreset";

}
