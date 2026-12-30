// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.UUID;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramHatchPreferences;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Real NBT persistence for explicitly named presets, without automatic recording. */
public final class HologramConfigurationPresetsRegression {

    private HologramConfigurationPresetsRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramConfigurationPresetsRegression.class, args)) return;
        run();
        HologramControllerDetailsRegression.hatchFacings();
        System.out.println("PASS preset UI selection, named combinations and manual-preserving undo");
    }

    public static void run() {
        try {
            inheritedChannelSelection();
            explicitPresetSelection();
            Path parent = Paths.get("build", "tmp");
            Files.createDirectories(parent);
            Path directory = Files.createTempDirectory(parent, "hatch-presets-");
            Path file = directory.resolve("presets.nbt");
            try {
                exercise(file);
                playerPresets(directory);
            } finally {
                Files.deleteIfExists(file);
                Files.deleteIfExists(directory);
            }
        } catch (Exception failure) {
            throw new IllegalStateException("Configuration preset regression failed", failure);
        }
    }

    private static void playerPresets(Path directory) throws Exception {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        Path config = directory.resolve("config"), legacy = config.resolve("gtmb-hologram-presets.nbt");
        Path collection = config.resolve("gtmb-hologram-presets");
        Path firstFile = collection.resolve(first + ".nbt"), secondFile = collection.resolve(second + ".nbt");
        Path prior = collection.resolve("first-before-failed-write.nbt");
        NBTTagCompound empty = HologramHatchPreferences.encode(Collections.emptyList());
        NBTTagCompound selection = HologramHatchPreferences.encode(
            Collections.singletonList(
                new HologramHatchPreferences.Choice(
                    "role.InputHatch",
                    44,
                    "gregtech:gt.blockmachines",
                    "fixture_input")));
        NBTTagCompound exact = profile(2, 3);
        try {
            new HologramConfigurationPresets(legacy.toFile()).save("Plant", exact, false);
            var one = HologramConfigurationPresets.forPlayer(directory.toFile(), first);
            var two = HologramConfigurationPresets.forPlayer(directory.toFile(), second);
            one.save("", "Plant", selection);
            two.save("", "Plant", empty);
            SimpleAssert.eq(
                selection,
                HologramConfigurationPresets.forPlayer(directory.toFile(), first)
                    .get("Plant"),
                "the same account reopens its own presets independently of world or server");
            SimpleAssert.eq(
                empty,
                HologramConfigurationPresets.forPlayer(directory.toFile(), second)
                    .get("Plant"),
                "the second account can use the same name without inheriting the first account's models");
            SimpleAssert.eq(1, one.importLegacy(), "an explicit import keeps the colliding exact preset");
            SimpleAssert
                .eq(exact, one.get("Plant (2)"), "legacy model identities, amounts and item tags are unchanged");
            SimpleAssert.eq(
                0,
                HologramConfigurationPresets.forPlayer(directory.toFile(), first)
                    .importLegacy(),
                "legacy import is persisted for just this player");
            SimpleAssert.that(two.canImport(), "the other account still chooses whether to import the shared file");
            one.rename("Plant", "Refinery");
            Files.move(firstFile, prior);
            Files.createDirectory(firstFile);
            try {
                one.rename("Refinery", "Lost");
                throw new AssertionError("renaming through a failed file replacement did not report an error");
            } catch (IOException expected) {
                SimpleAssert.eq(selection, one.get("Refinery"), "failed writes leave the in-memory preset untouched");
                SimpleAssert.eq(null, one.get("Lost"), "a failed rename does not appear in the list");
            } finally {
                Files.delete(firstFile);
                Files.move(prior, firstFile);
            }
            var reopened = HologramConfigurationPresets.forPlayer(directory.toFile(), first);
            SimpleAssert.eq(selection, reopened.get("Refinery"), "the last successful rename is on disk");
            reopened.delete("Refinery");
            SimpleAssert.eq(
                Collections.singletonList("Plant (2)"),
                HologramConfigurationPresets.forPlayer(directory.toFile(), first)
                    .names(),
                "deleting the chosen preset preserves all other rows");
        } finally {
            Files.deleteIfExists(firstFile);
            Files.deleteIfExists(secondFile);
            Files.deleteIfExists(prior);
            Files.deleteIfExists(collection);
            Files.deleteIfExists(legacy);
            Files.deleteIfExists(config);
        }
    }

    private static void inheritedChannelSelection() {
        HologramUiModules ui = new HologramUiModules(null);
        NBTTagCompound channel = new NBTTagCompound();
        channel.setString("id", "ore_center_sectors");
        channel.setInteger("current", 4);
        NBTTagList options = new NBTTagList();
        NBTTagCompound inherited = new NBTTagCompound();
        inherited.setBoolean("present", false);
        inherited.setString("label", "Restore default");
        options.appendTag(inherited);
        for (int value = 1; value <= 6; value++) {
            NBTTagCompound option = new NBTTagCompound();
            option.setBoolean("present", true);
            option.setInteger("value", value);
            options.appendTag(option);
        }
        channel.setTag("options", options);
        SimpleAssert.that(
            ui.config.optionIndex(channel) == 0 && !ui.config.canStep(channel, -1),
            "an inherited sector channel selects restore-default even when the main signal matches preset four");
        channel.setBoolean("explicit", true);
        SimpleAssert.eq(4, ui.config.optionIndex(channel), "an explicit sector four selects its integer preset");
        channel.setBoolean("explicit", false);
        SimpleAssert
            .eq(0, ui.config.optionIndex(channel), "removing the named override restores inheritance selection");
        options.removeTag(0);
        SimpleAssert.eq(
            3,
            ui.config.optionIndex(channel),
            "a main signal without an inheritance option still selects its matching integer");
    }

    private static void explicitPresetSelection() throws Exception {
        HologramUiModules ui = new HologramUiModules(null);
        NBTTagCompound metadata = new NBTTagCompound();
        metadata.setBoolean("supported", true);
        metadata.setBoolean("localStandardController", true);
        metadata.setInteger("hatchTierMax", 12);
        var stateField = HologramUiSession.class.getDeclaredField("state");
        stateField.setAccessible(true);
        stateField.set(ui.session, new HologramState(metadata));
        ui.config.activateControl(94);
        SimpleAssert.that(
            !ui.config.nativePresetRow(0)
                .startsWith("✓"),
            "fresh projection never preselects ULV");
        SimpleAssert.that(!ui.config.basicPresetActionAvailable(), "fresh projection requires an explicit tier");
        ui.config.activateControl(1700);
        SimpleAssert
            .that(!ui.config.basicPresetActionAvailable(), "an unowned graph cannot apply even an explicit tier");
        SimpleAssert.that(
            ui.config.nativePresetRow(0)
                .startsWith("✓"),
            "explicit ULV selection is visible");
        NBTTagCompound draft = ui.config.backgroundUiState();
        ui.config.restoreBackgroundUiState(new NBTTagCompound());
        SimpleAssert.that(!ui.config.basicPresetActionAvailable(), "missing background draft has no selected tier");
        ui.config.restoreBackgroundUiState(draft);
        SimpleAssert.that(
            ui.config.nativePresetRow(0)
                .startsWith("✓"),
            "background restoration preserves explicit ULV");
        metadata.setInteger("nativeAction", Operation.REPLACE.uiIndex());
        stateField.set(ui.session, new HologramState(metadata));
        SimpleAssert.that(!ui.config.targetEditingMode(), "replacement waits for the controller observation");
        metadata.setString("nativeStage", "FORMED");
        stateField.set(ui.session, new HologramState(metadata));
        SimpleAssert.that(
            ui.config.targetEditingMode() && !ui.config.presetEditingMode(),
            "replacement retains selected-block editing and leaves whole-machine presets in Build");
        metadata.setInteger("nativeAction", Operation.DEMOLISH.uiIndex());
        metadata.setBoolean("presetAvailable", true);
        stateField.set(ui.session, new HologramState(metadata));
        SimpleAssert.that(
            !ui.config.targetEditingMode() && !ui.config.presetEditingMode(),
            "demolition keeps selected targets and presets read-only");
        SimpleAssert
            .that(!ui.config.basicPresetActionAvailable(), "available metadata cannot bypass missing owner identity");
        metadata.setInteger("nativeAction", Operation.BUILD.uiIndex());
        metadata.setString("nativeStage", "UNFORMED");
        metadata.setBoolean("capturePending", true);
        stateField.set(ui.session, new HologramState(metadata));
        SimpleAssert.that(
            ui.config.nativePresetRow(0)
                .startsWith("✓"),
            "a target recomputation does not erase the explicit tier draft");
        metadata.setBoolean("capturePending", false);
        metadata.setInteger("hatchTier", 0);
        metadata.setBoolean("presetActive", true);
        stateField.set(ui.session, new HologramState(metadata));
        ui.config.activateControl(94);
        SimpleAssert.that(
            ui.config.nativePresetRow(0)
                .startsWith("✓"),
            "applied ULV survives reopening");
        metadata.setBoolean("presetActive", false);
        stateField.set(ui.session, new HologramState(metadata));
        ui.config.activateControl(94);
        SimpleAssert.that(!ui.config.basicPresetActionAvailable(), "cleared preset cannot revive a stale tier");
    }

    private static void exercise(Path file) throws Exception {
        HologramConfigurationPresets store = new HologramConfigurationPresets(file.toFile());
        NBTTagCompound profile = profile(2, 3);
        store.save("Mixed voltage", profile, false);
        profile.getTagList("entries", 10)
            .getCompoundTagAt(0)
            .setInteger("count", 90);
        SimpleAssert.eq(
            2,
            store.get("Mixed voltage")
                .getTagList("entries", 10)
                .getCompoundTagAt(0)
                .getInteger("count"),
            "saved combinations detach caller-owned NBT");
        NBTTagCompound detached = store.get("Mixed voltage");
        detached.getTagList("entries", 10)
            .getCompoundTagAt(1)
            .getCompoundTag("tag")
            .setString("variant", "edited");
        HologramConfigurationPresets reopened = new HologramConfigurationPresets(file.toFile());
        SimpleAssert.eq(
            "declared",
            reopened.get("Mixed voltage")
                .getTagList("entries", 10)
                .getCompoundTagAt(1)
                .getCompoundTag("tag")
                .getString("variant"),
            "reload retains machine-definition NBT and getter edits stay isolated");
        SimpleAssert.eq(
            3,
            reopened.get("Mixed voltage")
                .getTagList("entries", 10)
                .getCompoundTagAt(1)
                .getInteger("count"),
            "the complete second role and quantity survive disk reload");
        boolean rejected = false;
        try {
            reopened.save("Mixed voltage", profile(1, 1), false);
        } catch (java.io.IOException expected) {
            rejected = true;
        }
        SimpleAssert.that(rejected, "duplicate names require an explicit overwrite");
        reopened.save("Mixed voltage", profile(4, 5), true);
        SimpleAssert.eq(
            1,
            reopened.names()
                .size(),
            "overwriting preserves one named entry");
        SimpleAssert.eq(
            5,
            new HologramConfigurationPresets(file.toFile()).get("Mixed voltage")
                .getTagList("entries", 10)
                .getCompoundTagAt(1)
                .getInteger("count"),
            "overwrite persists the complete replacement");

        try (var input = Files.newInputStream(file)) {
            NBTTagCompound stored = net.minecraft.nbt.CompressedStreamTools.readCompressed(input);
            SimpleAssert.that(
                !stored.hasKey("lastHatch") && !stored.hasKey("lastSources"),
                "the named preset store does not automatically create a last-used profile");
        }
        reopened.delete("Mixed voltage");
        SimpleAssert.that(
            new HologramConfigurationPresets(file.toFile()).names()
                .isEmpty(),
            "deletion persists");
    }

    private static NBTTagCompound profile(int inputCount, int energyCount) {
        NBTTagCompound profile = new NBTTagCompound();
        profile.setInteger("tier", 4);
        profile.setBoolean("downgrade", false);
        NBTTagList entries = new NBTTagList();
        for (int i = 0; i < 2; i++) {
            NBTTagCompound entry = new NBTTagCompound();
            entry.setString("role", i == 0 ? "InputHatch" : "Energy");
            entry.setString("item", "gregtech:gt.blockmachines");
            entry.setInteger("damage", i == 0 ? 44 : 48);
            entry.setInteger("count", i == 0 ? inputCount : energyCount);
            NBTTagCompound definition = new NBTTagCompound();
            definition.setString("variant", "declared");
            entry.setTag("tag", definition);
            entries.appendTag(entry);
        }
        profile.setTag("entries", entries);
        return profile;
    }
}
