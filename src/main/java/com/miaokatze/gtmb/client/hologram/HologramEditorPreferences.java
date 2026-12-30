// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

import com.miaokatze.miaokatzecore.client.camera.CameraSettings.Automatic;

/** Small, client-only presentation preferences; no world, draft, library or inventory data. */
final class HologramEditorPreferences {

    private static final String LESSON_PREFIX = "tutorial.v2.";
    private static HologramEditorPreferences instance;
    private final File file;
    private final Properties values = new Properties();

    static HologramEditorPreferences get(File directory) {
        if (instance == null)
            instance = new HologramEditorPreferences(new File(directory, "config/gtmb-editor-guide.properties"));
        return instance;
    }

    HologramEditorPreferences(File file) {
        this.file = file;
        if (file.isFile()) try (FileInputStream input = new FileInputStream(file)) {
            values.load(input);
        } catch (IOException | IllegalArgumentException damaged) {
            // Properties.load may have installed a prefix before rejecting a malformed Unicode escape.
            values.clear();
        }
    }

    boolean collapsed() {
        return Boolean.parseBoolean(values.getProperty("guide.collapsed", "false"));
    }

    void collapsed(boolean value) {
        put("guide.collapsed", Boolean.toString(value));
    }

    Automatic automatic() {
        return switch (values.getProperty("camera.automatic", "")) {
            case "OFF" -> Automatic.OFF;
            case "TERRAIN" -> Automatic.TERRAIN;
            default -> Automatic.TERRAIN_AND_ROOFS;
        };
    }

    void automatic(Automatic value) {
        put("camera.automatic", value.name());
    }

    boolean selectionDiscardSuppressed() {
        return Boolean.parseBoolean(values.getProperty("selection.discard.suppressed", "false"));
    }

    void suppressSelectionDiscard() {
        put("selection.discard.suppressed", "true");
    }

    private HologramPlacementView.Entry savedEntry() {
        String saved = values.getProperty("placement.view", "");
        return switch (saved.startsWith("!") ? saved.substring(1) : saved) {
            case "NORMAL" -> HologramPlacementView.NORMAL.entry;
            case "ISO" -> HologramPlacementView.ISO.entry;
            case "FIELD", "NORMAL_PANEL" -> HologramPlacementView.NORMAL_PANEL;
            default -> null;
        };
    }

    HologramPlacementView.Entry entry() {
        var saved = savedEntry();
        return saved == null ? HologramPlacementView.NORMAL.entry : saved;
    }

    HologramPlacementView view() {
        return entry().view();
    }

    HologramPlacementView.Entry automaticEntry(boolean askAgain) {
        return !askAgain && values.getProperty("placement.view", "")
            .startsWith("!") ? savedEntry() : null;
    }

    boolean fixedView() {
        return automaticEntry(false) != null;
    }

    void view(HologramPlacementView.Entry entry, boolean fixed) {
        put(
            "placement.view",
            (fixed ? "!" : "") + (entry.openPanel() ? "NORMAL_PANEL"
                : entry.view()
                    .name()));
    }

    boolean quickControllerPlacementSuppressed() {
        return Boolean.parseBoolean(values.getProperty("placement.carried.skipConfirmation", "false"));
    }

    void suppressQuickControllerPlacement() {
        put("placement.carried.skipConfirmation", "true");
    }

    boolean seen(String topic) {
        return values.containsKey(LESSON_PREFIX + topic);
    }

    String outcome(String topic) {
        return values.getProperty(LESSON_PREFIX + topic, "");
    }

    void finish(String topic, boolean completed) {
        if (!completed && seen(topic)) return;
        put(LESSON_PREFIX + topic, completed ? "completed" : "skipped");
    }

    private void put(String key, String value) {
        if (value.equals(values.getProperty(key))) return;
        values.setProperty(key, value);
        try {
            File parent = file.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) return;
            File pending = new File(parent, file.getName() + ".pending");
            try (FileOutputStream output = new FileOutputStream(pending)) {
                values.store(output, "GTMB editor presentation preferences");
            }
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) { /* Keep the current session usable on read-only installations. */ }
    }
}
