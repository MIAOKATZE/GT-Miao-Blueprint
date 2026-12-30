// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Real library values and bytecode structure only; native rendering is witnessed by the separate FML addon. */
public final class HologramMuiMigrationRegression {

    private static final String BASE = "com/miaokatze/gtmb/client/hologram/";
    private static final String WRAPPER = "com/cleanroommc/modularui/screen/GuiScreenWrapper";
    private static final String MODULAR = "com/cleanroommc/modularui/screen/ModularScreen";

    private HologramMuiMigrationRegression() {}

    public static void run() {
        semanticNativeGuidance();
        var surfaces = HologramEditorTheme.SKIN.skin()
            .surfaces();
        SimpleAssert.eq(
            surfaces.panelTile().location,
            HologramMuiTheme.PANEL.location,
            "canvas and native panels share the Core cat surface");
        SimpleAssert.that(
            HologramMuiTheme.CLOTH == HologramMuiTheme.PANEL,
            "independent and embedded panels use the same background");
        SimpleAssert.that(
            HologramMuiTheme.BUTTON == surfaces.buttonNormal(),
            "normal native canvas actions use the shared skin");
        SimpleAssert.that(
            HologramMuiTheme.PRESSED == surfaces.buttonHover(),
            "canvas hover controls use the shared hover face");
        ButtonWidget<?> button = HologramMuiTheme.button(() -> "test", 0, 0, 100, 20, () -> {});
        TextFieldWidget field = HologramMuiTheme.textField(new StringValue("draft"), 0, 0, 100, 20, 64);
        SimpleAssert.that(
            button.getBackground() != null && button.getHoverBackground() != null
                && button.getBackground() != button.getHoverBackground(),
            "actual native buttons have separate normal and hover render policies");
        SimpleAssert.that(
            field.getBackground() != null
                && calls("HologramMuiTheme", "codegt/mui2/v7/modules/V8ControlSurfaces", "skinInput") == 1,
            "actual native text fields bind the Core input, focus and read-only faces");
        SimpleAssert.that(
            HologramMuiTheme.panel("test", 100, 100)
                .getBackground() == HologramMuiTheme.CLOTH,
            "actual native panels bind the shared editor surface");
        nativeButtonStates();
        String[] screens = { "HologramScreen", "HologramSettingsScreen", "HologramQuantumGroupsScreen",
            "HologramCutModeScreen", "HologramCutStorageScreen", "HologramCutConfirmScreen",
            "HologramCutTransformScreen", "HologramCutNameScreen", "HologramAeContainerScreen",
            "HologramTextEditorScreen", "HologramPictureEditorScreen" };
        try {
            noEagerFallbackResources();
            Set<String> inspected = new HashSet<>();
            for (String screen : screens) {
                ClassReader reader = reader(BASE + screen);
                SimpleAssert.that(
                    inherits(reader.getClassName(), WRAPPER) || inherits(reader.getClassName(), MODULAR),
                    screen + " uses the real MUI2 screen route");
                inspect(reader.getClassName(), inspected);
            }
            // The workstation drafts sit in workflow adapters, so inspect those owners as well as the Screens.
            for (String type : new String[] { "HologramMuiCanvasScreen", "HologramMuiTextField", "HologramUiCanvas",
                "HologramUiConfiguration", "HologramUiLibrary", "HologramUiAnnotations", "HologramUiNetworkBindings",
                "HologramUiPosition", "HologramUiProcessing", "HologramUiNbtEditor" }) inspect(BASE + type, inspected);
            SimpleAssert.that(
                inherits(
                    BASE + "HologramMuiTextField$NativeField",
                    "com/cleanroommc/modularui/widgets/textfield/TextFieldWidget"),
                "workflow draft adapters retain the actual MUI2 text editing and focus implementation");
        } catch (IOException failure) {
            throw new AssertionError("Cannot inspect actual migration classes", failure);
        }
    }

    private static void noEagerFallbackResources() throws IOException {
        assertAllocationSite(
            "HologramMuiCanvasScreen",
            BASE + "HologramMuiCanvasScreen$ControlLayer",
            "fallbackControlLayer");
        assertAllocationSite("HologramUiCanvas", "net/minecraft/client/renderer/entity/RenderItem", "drawItem");
    }

    private static void assertAllocationSite(String owner, String allocation, String expectedMethod)
        throws IOException {
        Set<String> sites = new HashSet<>();
        // The Gradle compile classpath exposes Forge ASM 5; runHologramTest supplies ASM 9.8.
        reader(BASE + owner).accept(new ClassVisitor(9 << 16) {

            @Override
            public MethodVisitor visitMethod(int access, String method, String descriptor, String signature,
                String[] exceptions) {
                return new MethodVisitor(9 << 16) {

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        if (opcode == Opcodes.NEW && type.equals(allocation)) sites.add(method);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        SimpleAssert.eq(
            Collections.singleton(expectedMethod),
            sites,
            owner + " allocates " + allocation + " only on first use");
    }

    private static void nativeButtonStates() {
        int[] actions = { 0 };
        boolean[] available = { true };
        ButtonWidget<?> action = HologramMuiTheme.button(() -> "action", 0, 0, 100, 20, () -> actions[0]++)
            .playClickSound(false);
        action.setEnabledIf(widget -> available[0]);
        action.onUpdate();
        action.onMousePressed(1);
        SimpleAssert.eq(0, actions[0], "a secondary click cannot invoke a primary native action");
        action.onMousePressed(0);
        SimpleAssert.eq(1, actions[0], "the actual native button invokes its bound action once");
        available[0] = false;
        action.onUpdate();
        action.onMousePressed(0);
        SimpleAssert.eq(1, actions[0], "an unavailable native action consumes input without invoking its callback");
        SimpleAssert.that(action.isEnabled(), "unavailable actions remain visible so their explanation can be read");
        available[0] = true;
        action.onUpdate();
        action.onMousePressed(0);
        SimpleAssert.eq(2, actions[0], "availability can recover without replacing the native widget");
        SimpleAssert.that(
            HologramEditorTheme.button(true, false, false) == HologramEditorTheme.BUTTON,
            "an ordinary enabled action uses its normal surface");
        SimpleAssert.that(
            HologramEditorTheme.button(true, false, true) == HologramEditorTheme.HOVER,
            "an enabled action has a distinct hover surface");
        SimpleAssert.that(
            HologramEditorTheme.button(true, true, false) == HologramEditorTheme.PRESSED,
            "selection remains visible without hovering");
        SimpleAssert.that(
            HologramEditorTheme.button(true, true, true) == HologramEditorTheme.SELECTED_HOVER,
            "selection remains distinguishable while hovering");
        for (boolean selected : new boolean[] { false, true })
            for (boolean hover : new boolean[] { false, true }) SimpleAssert.that(
                HologramEditorTheme.button(false, selected, hover) == HologramEditorTheme.DISABLED,
                "an unavailable action cannot acquire an enabled or selected surface");
    }

    private static void semanticNativeGuidance() {
        int[] oldAccents = { 0xef7b7b, 0x68dded, 0x86baff, 0x80efaa };
        int[] colors = { HologramUiAccent.WARNING, HologramUiAccent.SUGGESTION, HologramUiAccent.INFORMATION,
            HologramUiAccent.NEXT };
        int[] paperColors = { HologramEditorTheme.PAPER_WARNING, HologramEditorTheme.PAPER_SUGGESTION,
            HologramEditorTheme.PAPER_INFORMATION, HologramEditorTheme.PAPER_NEXT };
        Set<Integer> paperSemantics = new HashSet<>();
        for (int i = 0; i < oldAccents.length; i++) {
            SimpleAssert.eq(
                colors[i],
                HologramUiAccent.textColor(oldAccents[i], true),
                "native highlighted text preserves the distinct guidance semantic " + i);
            SimpleAssert.eq(
                colors[i],
                HologramUiAccent.borderColor(oldAccents[i], true),
                "the frame retains the same semantic color source as its label " + i);
            SimpleAssert.eq(
                paperColors[i],
                HologramEditorTheme.textColor(oldAccents[i], false),
                "paper labels retain a readable version of guidance semantic " + i);
            paperSemantics.add(paperColors[i]);
            SimpleAssert.that(
                colors[i] != HologramMuiTheme.TITLE,
                "highlighted actions never collapse into the ordinary orange trim");
            SimpleAssert.eq(
                0,
                HologramUiAccent.borderColor(oldAccents[i], false),
                "an unavailable action cannot advertise itself as an active next step");
            SimpleAssert.eq(
                HologramMuiTheme.MUTED,
                HologramUiAccent.textColor(oldAccents[i], false),
                "an unavailable native label cannot retain an active guidance color");
        }
        SimpleAssert.eq(4, paperSemantics.size(), "warning, suggestion, information and next remain distinct on paper");
        SimpleAssert.that(HologramUiAccent.BORDER_WIDTH >= 2, "semantic guidance covers a visible two-pixel edge");
        SimpleAssert.eq(
            1,
            calls("HologramMuiCanvasScreen$NativeButton", BASE + "HologramEditorNativeTheme", "light"),
            "fallback controls use the Core backlight adapter");
        SimpleAssert.eq(
            1,
            calls("HologramEditorNativeTheme", "codegt/mui2/v7/modules/OptionalActionLight", "around"),
            "native backlights decorate the same button overlay");
        SimpleAssert.eq(
            1,
            calls("HologramEditorNativeTheme$PaperButton", "codegt/mui2/v7/modules/PixelActionMark", "overlay"),
            "native commands keep their authored glyph in the shared surround");
        SimpleAssert.eq(
            1,
            calls("HologramMuiTheme", "codegt/mui2/v7/modules/DomainIconButton", "skinNative"),
            "production modal buttons reuse the shared state faces");
    }

    private static int calls(String type, String expectedOwner, String expectedMethod) {
        int[] count = { 0 };
        try {
            reader(BASE + type).accept(new ClassVisitor(9 << 16) {

                @Override
                public MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                    return new MethodVisitor(9 << 16) {

                        @Override
                        public void visitMethodInsn(int op, String owner, String name, String desc, boolean itf) {
                            if (owner.equals(expectedOwner) && name.equals(expectedMethod)) count[0]++;
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (IOException failure) {
            throw new AssertionError("Cannot inspect " + type, failure);
        }
        return count[0];
    }

    private static void inspect(String type, Set<String> inspected) throws IOException {
        if (!inspected.add(type) || !type.startsWith(BASE)) return;
        ClassReader reader = reader(type);
        reader.accept(new ClassVisitor(9 << 16) {

            private void reject(String value) {
                SimpleAssert.that(
                    !value.contains("net/minecraft/client/gui/GuiButton")
                        && !value.contains("net/minecraft/client/gui/GuiTextField"),
                    type + " does not retain a vanilla button/text-field path: " + value);
            }

            @Override
            public FieldVisitor visitField(int a, String n, String d, String s, Object v) {
                reject(d);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                reject(d);
                return new MethodVisitor(9 << 16) {

                    @Override
                    public void visitTypeInsn(int op, String name) {
                        reject(name);
                    }

                    @Override
                    public void visitMethodInsn(int op, String owner, String name, String desc, boolean itf) {
                        reject(owner);
                        reject(desc);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        inspect(reader.getSuperName(), inspected);
    }

    private static boolean inherits(String type, String parent) throws IOException {
        return type != null && (type.equals(parent) || inherits(reader(type).getSuperName(), parent));
    }

    private static ClassReader reader(String type) throws IOException {
        try (InputStream input = HologramMuiMigrationRegression.class.getClassLoader()
            .getResourceAsStream(type + ".class")) {
            if (input == null) throw new IOException("Missing actual class " + type);
            return new ClassReader(input);
        }
    }
}
