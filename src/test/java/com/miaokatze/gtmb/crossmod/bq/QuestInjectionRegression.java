// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.crossmod.bq;

import static com.miaokatze.gtmb.testutil.SimpleAssert.eq;
import static com.miaokatze.gtmb.testutil.SimpleAssert.that;

import java.io.File;
import java.util.UUID;

import com.miaokatze.gtmb.hologram.TestSupport;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

import betterquesting.api.storage.BQ_Settings;
import betterquesting.handlers.SaveLoadHandler;
import betterquesting.questing.QuestDatabase;
import betterquesting.questing.QuestLineDatabase;
import betterquesting.questing.tasks.TaskRegistry;
import bq_standard.tasks.factory.FactoryTaskCheckbox;
import bq_standard.tasks.factory.FactoryTaskRetrieval;

/** Exercise the shipped chapter in an isolated BQ database, including saves with no missing definitions. */
public final class QuestInjectionRegression {

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(QuestInjectionRegression.class, args)) return;
        BQ_Settings.curWorldDir = new File("empty-world");
        TaskRegistry.INSTANCE.register(FactoryTaskCheckbox.INSTANCE);
        TaskRegistry.INSTANCE.register(FactoryTaskRetrieval.INSTANCE);
        var chapters = QuestLineDatabase.INSTANCE;
        var quests = QuestDatabase.INSTANCE;
        UUID pack = new UUID(0x47544d4200000000L, 1);
        UUID other = new UUID(1, 1);
        chapters.createNew(other);
        chapters.setOrderIndex(other, 0);
        inject(true);
        var line = chapters.get(pack);
        eq(0, chapters.getOrderIndex(pack), "new chapter sorted after insertion");
        eq(34, line.size(), "shipped chapter");
        UUID player = new UUID(2, 1);
        UUID id = line.keySet()
            .iterator()
            .next();
        var saved = quests.get(id);
        saved.setClaimed(player, 42);

        // Reorder other chapters while leaving GTMB at its old numeric position.
        UUID first = new UUID(0x4754535200000000L, 1);
        UUID second = new UUID(0x4754574e00000000L, 1);
        chapters.createNew(first);
        chapters.createNew(second);
        chapters.setOrderIndex(first, 0);
        chapters.setOrderIndex(second, 0);
        eq(2, chapters.getOrderIndex(pack), "already at the expected index");
        inject(true);
        eq(0, chapters.getOrderIndex(first), "repair order even when GTMB itself needs no changes");
        eq(1, chapters.getOrderIndex(second), "other pack remains present");
        eq(3, chapters.getOrderIndex(other), "unrelated chapter retained");
        inject(false);

        line.remove(id);
        inject(true);
        that(chapters.get(pack) == line && line.get(id) != null, "repair missing entry in place");
        that(quests.get(id) == saved && saved.isComplete(player), "retain claimed progress");
        inject(false);
    }

    private static void inject(boolean changed) throws Exception {
        var dirty = TestSupport.field(SaveLoadHandler.class, "isDirty");
        dirty.setBoolean(SaveLoadHandler.INSTANCE, false);
        BqQuestInjector.inject();
        eq(changed, dirty.getBoolean(SaveLoadHandler.INSTANCE), "markDirty only for actual changes");
    }
}
