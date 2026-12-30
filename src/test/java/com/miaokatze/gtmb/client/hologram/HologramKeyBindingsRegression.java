// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Exercises saved user bindings without initializing a window or reading native keyboard state. */
public final class HologramKeyBindingsRegression {

    private HologramKeyBindingsRegression() {}

    public static void main(String[] args) {
        run(true);
        System.out
            .println("PASS: legacy/editor files, shared UI/world bindings, rebind, modifiers, conflict and key labels");
    }

    public static void run() {
        run(false);
    }

    private static void run(boolean checkLwjglKeyName) {
        HologramEditorCommands commands = new HologramEditorCommands(null);
        SimpleAssert.eq(
            "clearWorkspace",
            commands.match(Keyboard.KEY_DELETE, 3),
            "Ctrl Shift Delete clears the current workspace");
        SimpleAssert.that(
            !"clearWorkspace".equals(commands.match(Keyboard.KEY_DELETE, 0)),
            "plain Delete retains its cell edit meaning");
        SimpleAssert
            .that(!commands.bind(commands.index("clearWorkspace"), Keyboard.KEY_E, 0), "E remains a return key");
        Path directory = null;
        try {
            directory = Files.createTempDirectory("gtmb-hologram-bindings-");
            sharedEditorBindings(directory, checkLwjglKeyName);
            Path config = directory.resolve("keys.properties");
            HologramKeyBindings bindings = new HologramKeyBindings();
            bindings.load(config.toFile());
            SimpleAssert.eq(1, bindings.match(Keyboard.KEY_C, 1), "Ctrl C copies by default");
            SimpleAssert.eq(-1, bindings.match(Keyboard.KEY_C, 0), "plain C cannot copy accidentally");
            SimpleAssert.eq(3, bindings.match(Keyboard.KEY_DELETE, 0), "Delete restores casing");
            SimpleAssert.eq(4, bindings.match(Keyboard.KEY_R, 0), "R cycles legal block faces");
            SimpleAssert.eq(-1, bindings.match(Keyboard.KEY_R, 1), "Ctrl R has no default planner action");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_C, 1), "duplicate shortcut rejected");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_ESCAPE, 0), "Esc stays available to close dialogs");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_1, 0), "mode key stays reserved");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_T, 0), "held T exact-type key stays reserved");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_T, 1), "Ctrl T cannot overlap additive type selection");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_G, 0), "legal movement handle toggle stays reserved");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_A, 1), "Ctrl A remains the whole-selection shortcut");
            SimpleAssert.that(!bindings.bind(0, Keyboard.KEY_R, 8), "unknown modifier bit rejected");
            SimpleAssert.that(bindings.bind(0, Keyboard.KEY_K, 3), "Ctrl Shift K can replace cut shortcut");
            SimpleAssert.that(bindings.save(), "user bindings persisted");
            HologramKeyBindings restored = new HologramKeyBindings();
            restored.load(config.toFile());
            SimpleAssert.eq(0, restored.match(Keyboard.KEY_K, 3), "custom modifiers restored");
            SimpleAssert.eq(-1, restored.match(Keyboard.KEY_X, 1), "old shortcut no longer active");
            Files.write(config, "editCut=46:1\neditCopy=46:1\n".getBytes(StandardCharsets.UTF_8));
            restored.load(config.toFile());
            SimpleAssert.eq(0, restored.match(Keyboard.KEY_X, 1), "invalid conflicting file falls back atomically");
            SimpleAssert.eq(1, restored.match(Keyboard.KEY_C, 1), "all defaults restored after invalid file");
        } catch (java.io.IOException failure) {
            throw new AssertionError(failure);
        } finally {
            if (directory != null) try {
                Files.deleteIfExists(directory.resolve("config/gtmb-hologram-editor-keys.properties"));
                Files.deleteIfExists(directory.resolve("config/gtmb-hologram-keys.properties"));
                Files.deleteIfExists(directory.resolve("config"));
                Files.deleteIfExists(directory.resolve("keys.properties"));
                Files.deleteIfExists(directory);
            } catch (java.io.IOException cleanupFailure) {
                throw new AssertionError(cleanupFailure);
            }
        }
    }

    private static void sharedEditorBindings(Path directory, boolean checkLwjglKeyName) throws IOException {
        Path config = Files.createDirectory(directory.resolve("config"));
        Path legacy = config.resolve("gtmb-hologram-keys.properties");
        Path current = config.resolve("gtmb-hologram-editor-keys.properties");
        String original = "editCut=" + Keyboard.KEY_E + ":0\neditCopy=" + Keyboard.KEY_T + ":0\nfutureOption=keep\n";
        Files.write(legacy, original.getBytes(StandardCharsets.ISO_8859_1));

        // Construct the file-backed model before the blueprint facade: there is no host, screen or key registration.
        HologramEditorBindings world = checkLwjglKeyName ? HologramEditorBindings.shared()
            : new HologramEditorBindings();
        SimpleAssert.that(world.load(directory.toFile()), "old seven-command file is readable");
        if (checkLwjglKeyName) SimpleAssert.that(world == HologramEditorBindings.shared(), "world accessor is shared");
        HologramEditorCommands editor = checkLwjglKeyName ? new HologramEditorCommands(null)
            : new HologramEditorCommands(null, world);
        SimpleAssert.eq("editCopy", world.match(Keyboard.KEY_T, 0), "legacy shortcut wins over new held default");
        SimpleAssert.that(editor.get("editCopy") == world.get("editCopy"), "both views reference one entry");
        SimpleAssert.eq(Keyboard.KEY_NONE, editor.get("sameType").key, "shadowed new default unbound");
        SimpleAssert.eq(Keyboard.KEY_NONE, editor.get("editCut").key, "legacy E retired without losing other keys");
        SimpleAssert.that(!Files.exists(current), "reading the legacy file does not migrate it on disk");
        SimpleAssert.eq("", world.match(Keyboard.KEY_NONE, 0), "unbound never matches");
        SimpleAssert.that(!world.matches("missing", Keyboard.KEY_NONE, 0), "unknown name never matches");
        SimpleAssert.eq(world.shortcut("missing"), editor.shortcut("editCut"), "unbound label uses one lookup");
        int undo = editor.index("editUndo");
        SimpleAssert.that(!editor.bind(undo, Keyboard.KEY_T, 0), "occupied legacy chord rejected");
        SimpleAssert.that(!editor.bind(undo, Keyboard.KEY_ESCAPE, 0), "Esc reserved");
        SimpleAssert.that(!editor.bind(undo, Keyboard.KEY_E, 1), "E reserved even with modifiers");
        SimpleAssert.that(!editor.bind(undo, Keyboard.KEY_LCONTROL, 1), "tap commands cannot take modifier keys");
        SimpleAssert.that(!editor.bind(undo, Keyboard.KEY_K, 8), "unknown modifier bits rejected");
        SimpleAssert.eq("editUndo", world.match(Keyboard.KEY_Z, 1), "failed rebind leaves old shortcut live");
        SimpleAssert.that(editor.bind(undo, Keyboard.KEY_K, 3), "Ctrl Shift K accepted");
        SimpleAssert.eq("editUndo", world.match(Keyboard.KEY_K, 3), "world immediately observes unsaved UI change");
        SimpleAssert.that(!world.matches("editUndo", Keyboard.KEY_Z, 1), "old shortcut gone in world");
        SimpleAssert.that(!world.matches("editUndo", Keyboard.KEY_K, 1), "modifier mask must match exactly");
        SimpleAssert.that(editor.bind(editor.index("air"), Keyboard.KEY_RMENU, 5), "held Ctrl Alt key accepted");
        SimpleAssert.that(world.matches("air", Keyboard.KEY_RMENU, 5), "held key strips its own Alt bit");
        SimpleAssert.eq("air", world.match(Keyboard.KEY_RMENU, 1), "lookup also accepts normalized modifiers");
        SimpleAssert.that(!world.matches("air", Keyboard.KEY_RMENU, 4), "required Ctrl retained");
        if (checkLwjglKeyName) {
            SimpleAssert.eq("Ctrl+Shift+K", world.shortcut("editUndo"), "LWJGL chord label includes both modifiers");
            SimpleAssert.eq(world.shortcut("editUndo"), editor.shortcut("editUndo"), "both views show the same label");
        }
        SimpleAssert.that(editor.save(), "save through the existing editor facade");
        SimpleAssert
            .eq(original, new String(Files.readAllBytes(legacy), StandardCharsets.ISO_8859_1), "legacy file unchanged");
        Properties saved = new Properties();
        try (InputStream input = Files.newInputStream(current)) {
            saved.load(input);
        }
        SimpleAssert.eq("2", saved.getProperty("editorKeySchema"), "current file and schema retained");
        SimpleAssert.eq("keep", saved.getProperty("futureOption"), "unrecognized preference retained");
        HologramEditorBindings restarted = new HologramEditorBindings();
        SimpleAssert.that(restarted.load(directory.toFile()), "fresh reader loads saved bindings");
        SimpleAssert.eq("editUndo", restarted.match(Keyboard.KEY_K, 3), "editor file wins over legacy on restart");
        SimpleAssert.that(restarted.matches("air", Keyboard.KEY_RMENU, 5), "normalized modifier round-trips");

        Files.write(current, ("editUndo=" + Keyboard.KEY_C + ":1\n").getBytes(StandardCharsets.ISO_8859_1));
        if (checkLwjglKeyName)
            SimpleAssert.that(world == HologramEditorBindings.shared(), "world reuses the live table");
        SimpleAssert.eq("editUndo", world.match(Keyboard.KEY_K, 3), "world input does not reread the edited file");
        HologramEditorBindings broken = new HologramEditorBindings();
        SimpleAssert.that(!broken.load(directory.toFile()), "duplicate persisted chord rejected");
        SimpleAssert.eq("editUndo", broken.match(Keyboard.KEY_Z, 1), "all defaults restored for invalid file");
        Files.write(current, "clearWorkspace=0:0\n".getBytes(StandardCharsets.ISO_8859_1));
        HologramEditorBindings schemaOne = new HologramEditorBindings();
        SimpleAssert.that(schemaOne.load(directory.toFile()), "legacy editor schema accepted");
        SimpleAssert.that(schemaOne.matches("clearWorkspace", Keyboard.KEY_DELETE, 3), "unused new default migrated");
        Files.write(current, "editorKeySchema=2\nclearWorkspace=0:0\n".getBytes(StandardCharsets.ISO_8859_1));
        HologramEditorBindings schemaTwo = new HologramEditorBindings();
        SimpleAssert.that(schemaTwo.load(directory.toFile()), "current editor schema accepted");
        SimpleAssert.eq("", schemaTwo.match(Keyboard.KEY_DELETE, 3), "explicit modern unbinding preserved");
        SimpleAssert.that(editor.load(directory.toFile()), "explicit editor reload still observes external file edits");
        SimpleAssert.eq("", world.match(Keyboard.KEY_DELETE, 3), "explicit editor reload updates world input");
        editor.defaults();
        SimpleAssert
            .that(world.matches("clearWorkspace", Keyboard.KEY_DELETE, 3), "UI reset immediately visible to world");
    }
}
