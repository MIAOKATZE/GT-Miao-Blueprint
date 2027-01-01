// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.hologram.HologramConflictWire.Notice;

class HologramConflictDialogTest {

    private static Notice notice(UUID request, String reason) {
        return new Notice(request, UUID.randomUUID(), 0, 3, 0, 4, 64, 8, reason, 1);
    }

    @Test
    void repeatedPromptsAndLateFailuresCannotReopenARetiredQuestion() {
        var receipts = new HologramConflictDialog.Receipts();
        var request = UUID.randomUUID();
        var question = notice(request, "");
        assertTrue(receipts.accept(question));
        assertFalse(receipts.accept(question));
        assertTrue(receipts.accept(notice(request, "protected")));
        assertFalse(receipts.accept(question));
        assertFalse(receipts.accept(notice(request, "protected")));
        receipts.decline(request);
        assertFalse(receipts.declined(request));
    }

    @Test
    void decliningSurvivesTheSeparateDismissalAndNeverAppliesToASibling() {
        var receipts = new HologramConflictDialog.Receipts();
        var request = UUID.randomUUID();
        var sibling = UUID.randomUUID();
        assertTrue(receipts.accept(notice(request, "")));
        receipts.decline(request);
        assertFalse(receipts.accept(notice(request, "dismiss")));
        assertTrue(receipts.accept(notice(sibling, "")));
        assertTrue(receipts.declined(request));
        assertFalse(receipts.declined(sibling));
        assertTrue(receipts.accept(notice(sibling, "timeout")));
        assertFalse(receipts.accept(notice(sibling, "")));
    }
}
