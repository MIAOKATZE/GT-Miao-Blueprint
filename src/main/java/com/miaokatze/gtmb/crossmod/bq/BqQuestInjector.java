// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.crossmod.bq;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.nbt.NBTTagCompound;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.miaokatzecore.api.bq.QuestDefinitionPreflight;
import com.miaokatze.miaokatzecore.api.bq.QuestPackPreflight;
import com.miaokatze.miaokatzecore.api.bq.QuestProgressRecovery;

import betterquesting.api.questing.IQuestLine;
import betterquesting.api.storage.BQ_Settings;
import betterquesting.api.utils.NBTConverter;
import betterquesting.handlers.SaveLoadHandler;
import betterquesting.questing.QuestDatabase;
import betterquesting.questing.QuestInstance;
import betterquesting.questing.QuestLine;
import betterquesting.questing.QuestLineDatabase;
import betterquesting.questing.QuestLineEntry;

/** Add the bundled chapter after BQ has loaded the world, before native player login sync. */
public final class BqQuestInjector {

    private static final String ROOT = "assets/gtmb/bqquests/";
    private static final long GTMB = 0x47544d4200000000L;

    private BqQuestInjector() {}

    public static void inject() {
        if (BQ_Settings.curWorldDir == null) throw new IllegalStateException("BQ world not loaded");
        JsonArray lines = readJson(ROOT + "index.json").getAsJsonArray("questLines");
        if (lines.size() != 1) throw new IllegalStateException("Expected one GTMB chapter");
        Map<String, NBTTagCompound> resources = QuestPackPreflight
            .prepareResources(lines, BqQuestInjector::readTag, GTMB);
        JsonObject spec = lines.get(0)
            .getAsJsonObject();
        NBTTagCompound chapter = resources.get(
            spec.get("lineFile")
                .getAsString());
        UUID lineId = ownedId(chapter, "questLineID");
        QuestLineDatabase chapters = QuestLineDatabase.INSTANCE;
        IQuestLine line = chapters.get(lineId);
        boolean newLine = line == null;
        if (newLine) {
            line = new QuestLine();
            line.readFromNBT(chapter);
        }

        // Parse missing objects off-database. Never replace saved definitions or a player's live progress.
        Map<UUID, QuestInstance> quests = new LinkedHashMap<>();
        Map<UUID, QuestLineEntry> entries = new LinkedHashMap<>();
        JsonArray rows = spec.getAsJsonArray("entries");
        if (rows.size() == 0) throw new IllegalStateException("Empty GTMB chapter");
        for (JsonElement row : rows) {
            JsonObject entry = row.getAsJsonObject();
            NBTTagCompound tag = resources.get(
                entry.get("questFile")
                    .getAsString());
            UUID id = ownedId(tag, "questID");
            if (QuestDatabase.INSTANCE.get(id) == null) {
                QuestInstance quest = new QuestInstance();
                quest.readFromNBT(tag);
                quests.put(id, quest);
            }
            if (line.get(id) == null) {
                entries.put(
                    id,
                    new QuestLineEntry(
                        resources.get(
                            entry.get("entryFile")
                                .getAsString())));
            }
        }

        // Only move our chapter. GTSR's own chapter order is not the UUID sort order.
        int position = 0;
        for (UUID id : chapters.keySet()) {
            long high = id.getMostSignificantBits();
            if (high == 0x4754535200000000L // GTSR
                || high == 0x4754574e00000000L // GTSWN
                || high == 0x4754495400000000L) position++; // GTIT
        }
        boolean move = newLine || chapters.getOrderIndex(lineId) != position;
        if (!move && quests.isEmpty() && entries.isEmpty()) return;

        quests.forEach(QuestDatabase.INSTANCE::put);
        entries.forEach(line::put);
        if (newLine) chapters.put(lineId, line);
        if (move) chapters.setOrderIndex(lineId, position);
        SaveLoadHandler.INSTANCE.markDirty();
        if (!quests.isEmpty()) {
            QuestProgressRecovery.restore(BQ_Settings.curWorldDir, quests.keySet());
        }
        GTMiaoBlueprint.LOG.info("[BQ] 猫猫蓝图排第 {} 章，补入 {} 个任务、{} 个节点", position + 1, quests.size(), entries.size());
    }

    private static UUID ownedId(NBTTagCompound tag, String prefix) {
        if (tag.getLong(prefix + "High") != GTMB) throw new IllegalStateException("Foreign BQ ID: " + prefix);
        return new UUID(GTMB, tag.getLong(prefix + "Low"));
    }

    private static NBTTagCompound readTag(String path) {
        JsonObject json = readJson(path);
        QuestDefinitionPreflight.validateJsonIds(json);
        return NBTConverter.JSONtoNBT_Object(json, new NBTTagCompound(), true);
    }

    private static JsonObject readJson(String path) {
        if (!path.startsWith(ROOT) || path.contains("..") || path.contains("\\")) {
            throw new IllegalArgumentException("Invalid BQ path: " + path);
        }
        InputStream stream = BqQuestInjector.class.getClassLoader()
            .getResourceAsStream(path);
        if (stream == null) throw new IllegalStateException("Missing BQ resource: " + path);
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader)
                .getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read BQ resource: " + path, e);
        }
    }
}
