// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab;

/** Opt-in for the owned integrated run, available during early Testlab mixin selection. */
public final class GtmbIntegratedCenterScenario {

    private GtmbIntegratedCenterScenario() {}

    public static String action() {
        return actionForHost();
    }

    public static String formedAction() {
        String dedicated = System.getProperty("gtmb.testlab.formedAction");
        return dedicated == null ? action() : dedicated;
    }

    public static boolean isDemolition(String action) {
        return "creative-baseline".equals(action) || "creative-demolish".equals(action)
            || "survival-demolish".equals(action);
    }

    private static String actionForHost() {
        if (!Boolean.getBoolean("miaotest.host.environment")
            || !"center-construction-timing".equals(System.getProperty("miaotest.host.profile"))
            || System.getProperty("miaotest.host.runId") == null) return "";
        String action = System.getenv("GTMB_TESTLAB_INTEGRATED_FORMED_ACTION");
        if (action == null || action.isEmpty()) return "";
        if ("cold-baseline".equals(action) || "cold".equals(action) || isDemolition(action)) return action;
        throw new IllegalArgumentException("Unsupported controlled integrated center action: " + action);
    }
}
