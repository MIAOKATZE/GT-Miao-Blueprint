// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramPlacementView.ISO;
import static com.miaokatze.gtmb.client.hologram.HologramPlacementView.NORMAL;
import static com.miaokatze.gtmb.client.hologram.HologramPlacementView.NORMAL_PANEL;
import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Headless regressions for editor admission; direct input wiring is checked separately from live camera behaviour. */
class HologramPlacementViewPhase6ATest {

    @Test
    void freshFileAsksWithNormalPreselectedAndChoiceSurvivesChangingTheDefault(@TempDir Path temp) {
        var file = temp.resolve("editor.properties")
            .toFile();
        var prefs = new HologramEditorPreferences(file);
        assertSame(NORMAL.entry, prefs.entry());
        assertArrayEquals(new HologramPlacementView[] { NORMAL, ISO }, HologramPlacementView.values());
        assertFalse(prefs.fixedView());
        assertFalse(file.exists(), "reading the default is not a user choice");
        prefs.collapsed(true); // The placement setting shares a file with unrelated preferences.
        for (var mode : HologramPlacementView.values()) {
            for (boolean fixed : new boolean[] { true, false }) {
                prefs.view(mode.entry, fixed);
                prefs = new HologramEditorPreferences(file);
                assertEquals(mode, prefs.view());
                assertEquals(fixed, prefs.fixedView());
                assertTrue(prefs.collapsed());
            }
        }
    }

    @Test
    void unknownModesNeverSilentlyBecomeFixed(@TempDir Path temp) throws Exception {
        var file = temp.resolve("editor.properties");
        for (String token : new String[] { "", "!", "future-view", "!future-view", "!!FIELD", "!iso" }) {
            byte[] original = ("placement.view=" + token + "\n").getBytes(StandardCharsets.ISO_8859_1);
            Files.write(file, original);
            var prefs = new HologramEditorPreferences(file.toFile());
            assertSame(NORMAL.entry, prefs.entry(), token);
            assertFalse(prefs.fixedView(), token);
            assertArrayEquals(original, Files.readAllBytes(file), "reading a damaged choice must not rewrite it");
        }
    }

    @Test
    void malformedPropertiesFileDoesNotPreventAskingAgain(@TempDir Path temp) throws Exception {
        var file = temp.resolve("editor.properties");
        for (String broken : new String[] { "placement.view=\\u12G4\n",
            "guide.collapsed=true\nplacement.view=!ISO\nbroken=\\u12G4\n" }) {
            byte[] original = broken.getBytes(StandardCharsets.ISO_8859_1);
            Files.write(file, original);
            var prefs = assertDoesNotThrow(() -> new HologramEditorPreferences(file.toFile()));
            assertSame(NORMAL.entry, prefs.entry());
            assertFalse(prefs.fixedView(), "a partially loaded mode must not bypass asking");
            assertFalse(prefs.collapsed(), "a partially loaded prefix must be discarded");
            assertArrayEquals(original, Files.readAllBytes(file), "reading is never a write");
            prefs.view(NORMAL.entry, true);
            var recovered = new HologramEditorPreferences(file.toFile());
            assertEquals(NORMAL, recovered.view());
            assertTrue(recovered.fixedView());
        }
    }

    // Exercise the real synchronous admission callback without opening an MUI dialog.
    private static void dispatch(HologramPlacementView.Entry choice, Runnable action) {
        try {
            var method = HologramPlacementView.class
                .getDeclaredMethod("dispatch", HologramPlacementView.Entry.class, Runnable.class);
            method.setAccessible(true);
            method.invoke(null, choice, action);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException failure) throw failure;
            if (e.getCause() instanceof Error failure) throw failure;
            throw new AssertionError(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void eachAdmissionSeesOnlyItsChoiceEvenWhenAnInnerRequestFails() {
        assertNull(HologramPlacementView.requested());
        RuntimeException rejected = new IllegalStateException("cancelled admission");
        dispatch(ISO.entry, () -> {
            assertSame(ISO.entry, HologramPlacementView.requested());
            assertSame(rejected, assertThrows(IllegalStateException.class, () -> dispatch(NORMAL_PANEL, () -> {
                assertSame(NORMAL_PANEL, HologramPlacementView.requested());
                throw rejected;
            })));
            assertSame(
                ISO.entry,
                HologramPlacementView.requested(),
                "inner cancellation cannot steal the outer request");
        });
        assertNull(HologramPlacementView.requested(), "an ordinary follow-up must not inherit ISO");
        dispatch(NORMAL.entry, () -> assertSame(NORMAL.entry, HologramPlacementView.requested()));
        assertNull(HologramPlacementView.requested());
        assertSame(
            rejected,
            assertThrows(IllegalStateException.class, () -> dispatch(NORMAL_PANEL, () -> { throw rejected; })));
        assertNull(HologramPlacementView.requested(), "exceptional completion must also release its choice");
    }

    @Test
    void replacedAndExitedPlacementsConsumeTheirOwnDeferredViewOnly() throws Exception {
        var local = HologramLocalPlacement.INSTANCE;
        Field display = field(HologramLocalPlacement.class, "display");
        Field expected = field(HologramPlacementView.class, "expected");
        Field pending = field(HologramPlacementView.class, "pending");
        assertFalse(local.active());
        assertNull(display.get(local));
        assertNull(pending.get(null));
        assertNull(expected.get(null));
        var a = new HologramState(new NBTTagCompound());
        var b = new HologramState(new NBTTagCompound()); // Different projection, even with identical metadata.
        try {
            display.set(local, a);
            HologramPlacementView.installed(ISO.entry);
            assertSame(a, expected.get(null));
            assertSame(ISO.entry, pending.get(null));
            display.set(local, b);
            HologramPlacementView.tick();
            assertSame(b, local.display());
            assertNull(pending.get(null));
            assertNull(expected.get(null));
            HologramPlacementView.installed(NORMAL_PANEL);
            assertSame(b, expected.get(null));
            display.set(local, null);
            HologramPlacementView.tick();
            assertNull(expected.get(null));
            assertNull(pending.get(null));
            display.set(local, a);
            HologramPlacementView.installed(ISO.entry);
            HologramPlacementView.installed(NORMAL.entry); // Explicit NORMAL supersedes ISO, even behind an open
                                                           // camera.
            assertSame(a, expected.get(null));
            assertSame(NORMAL.entry, pending.get(null));
            display.set(local, b);
            HologramPlacementView.tick();
            assertSame(b, local.display());
            assertNull(pending.get(null));
            assertNull(expected.get(null));
        } finally {
            display.set(local, null);
            HologramPlacementView.installed(null);
        }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Test
    void deferredPickerChecksCurrentOwnerBeforeStartingOrStoringAChoice() throws Exception {
        // The default JUnit runtime does not link LWJGL. Inspect the actual deferred handler, not a copy of its logic.
        var picker = readClass("HologramPlacementView$Picker");
        var answer = method(picker, "answer");
        String pkg = picker.name.substring(0, picker.name.lastIndexOf('/') + 1);
        assertNotNull(call(answer, pkg + "HologramScreen", "deferAction"));
        Handle action = null;
        for (var node : answer.instructions.toArray()) {
            if (!(node instanceof InvokeDynamicInsnNode indy)) continue;
            for (Object arg : indy.bsmArgs) {
                if (arg instanceof Handle handle && handle.getOwner()
                    .equals(picker.name)) action = handle;
            }
        }
        assertNotNull(action, "check the callback wired into answer, not a similarly named helper");
        var handler = method(picker, action.getName());
        var close = call(handler, "com/cleanroommc/modularui/screen/ModularPanel", "closeIfOpen");
        var finish = call(handler, pkg + "HologramPlacementView", "completeChoice");
        assertNotNull(close, "answering closes the actual dialog before the placement callback");
        assertNotNull(finish);
        assertTrue(handler.instructions.indexOf(close) < handler.instructions.indexOf(finish));
    }

    @Test
    void historicalTokensMapToTwoViewsWithoutLosingRememberOrPanelIntent(@TempDir Path temp) throws Exception {
        var file = temp.resolve("guide.properties");
        for (var old : new String[] { "NORMAL", "FIELD", "ISO" }) {
            var expected = old.equals("FIELD") ? NORMAL_PANEL : old.equals("ISO") ? ISO.entry : NORMAL.entry;
            for (boolean fixed : new boolean[] { false, true }) {
                var raw = ("placement.view=" + (fixed ? "!" : "") + old + "\nguide.collapsed=true\n")
                    .getBytes(StandardCharsets.ISO_8859_1);
                Files.write(file, raw);
                var prefs = new HologramEditorPreferences(file.toFile());
                assertSame(expected, prefs.entry());
                assertEquals(old.equals("ISO") ? ISO : NORMAL, prefs.view());
                assertEquals(
                    old.equals("FIELD"),
                    prefs.entry()
                        .openPanel());
                assertEquals(fixed, prefs.fixedView());
                assertSame(fixed ? expected : null, prefs.automaticEntry(false));
                assertNull(prefs.automaticEntry(true), "holding Shift asks even for a remembered view");
                assertArrayEquals(raw, Files.readAllBytes(file));
                HologramPlacementView.completeChoice(
                    true,
                    () -> true,
                    prefs,
                    prefs.entry(),
                    fixed,
                    () -> assertSame(expected, HologramPlacementView.requested()));
                var saved = new HologramEditorPreferences(file.toFile());
                assertSame(expected, saved.entry());
                assertEquals(fixed, saved.fixedView());
                assertTrue(saved.collapsed());
                if (old.equals("FIELD"))
                    assertFalse(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).contains("FIELD"));
            }
        }
    }

    @Test
    void cancellingEitherVisibleChoiceOrLosingOwnerDoesNotSaveOrStart(@TempDir Path temp) throws Exception {
        var file = temp.resolve("guide.properties");
        for (var mode : HologramPlacementView.values()) for (boolean remember : new boolean[] { false, true }) {
            byte[] old = "placement.view=!FIELD\n".getBytes(StandardCharsets.ISO_8859_1);
            Files.write(file, old);
            var prefs = new HologramEditorPreferences(file.toFile());
            HologramPlacementView
                .completeChoice(false, () -> true, prefs, mode.entry, remember, () -> fail("cancel must not start"));
            HologramPlacementView.completeChoice(
                true,
                () -> false,
                prefs,
                mode.entry,
                remember,
                () -> fail("invalid owner must not start"));
            assertArrayEquals(old, Files.readAllBytes(file));
            assertSame(NORMAL_PANEL, prefs.entry());
            int[] starts = { 0 };
            HologramPlacementView.completeChoice(true, () -> true, prefs, mode.entry, remember, () -> {
                starts[0]++;
                assertSame(mode.entry, HologramPlacementView.requested());
                assertSame(mode.entry, new HologramEditorPreferences(file.toFile()).entry());
            });
            assertEquals(1, starts[0]);
            assertEquals(remember, new HologramEditorPreferences(file.toFile()).fixedView());
            assertNull(HologramPlacementView.requested());
        }
    }

    @Test
    void bothSourceButtonsPassTheirOriginalActionThroughTheSameTwoChoicePicker() throws Exception {
        assertTrue(refs("HologramPlacementView$Picker.build").contains("HologramPlacementView.values"));
        var shell = readClass("HologramEditorShell");
        // There is also a convenience build overload without the two native button declarations.
        MethodNode build = null;
        for (var item : shell.methods) {
            var candidate = (MethodNode) item;
            if (!candidate.name.equals("build")) continue;
            for (var node : candidate.instructions.toArray())
                if (node instanceof LdcInsnNode tag && "view.onsite".equals(tag.cst)) build = candidate;
        }
        assertNotNull(build);
        for (var pair : new String[][] { { "view.onsite", "projectHere" },
            { "picker.prepare", "prepareCarriedPlacement" } }) {
            boolean named = false, verified = false;
            for (var node : build.instructions.toArray()) {
                if (node instanceof LdcInsnNode literal && pair[0].equals(literal.cst)) named = true;
                if (!named || !(node instanceof MethodInsnNode button) || !button.name.equals("action")) continue;
                var handler = method(shell, callbackBefore(button).getName());
                var choose = call(handler, HOLOGRAM + "HologramPlacementView", "choose");
                assertNotNull(choose, pair[0] + " bypasses the picker");
                var start = callbackBefore(choose);
                assertEquals(shell.name, start.getOwner());
                assertNotNull(call(method(shell, start.getName()), HOLOGRAM + "HologramScreen", pair[1]), pair[0]);
                verified = true;
                break;
            }
            assertTrue(verified, pair[0]);
        }
    }

    private static Handle callbackBefore(MethodInsnNode call) {
        AbstractInsnNode factory = call.getPrevious();
        while (factory != null && factory.getOpcode() < 0) factory = factory.getPrevious();
        var indy = assertInstanceOf(InvokeDynamicInsnNode.class, factory);
        for (var arg : indy.bsmArgs) if (arg instanceof Handle handle) return handle;
        return fail("no callback bound to " + call.name);
    }

    @Test
    void placementSourcesKeepTheSelectedEntryThroughTheirExistingRoutes() throws Exception {
        var site = refs("HologramScreen.projectHere");
        assertTrue(
            site.containsAll(
                Arrays.asList(
                    "HologramIsoSite.selectTarget",
                    "HologramPlacementView.requested",
                    "HologramPlacementView.enter")));
        assertFalse(site.contains("HologramLibraryClient.prepareCarriedPlacement"));
        var carried = refs("HologramScreen.prepareCarriedPlacement");
        assertTrue(
            carried.containsAll(
                Arrays.asList("HologramPlacementView.requested", "HologramLibraryClient.prepareCarriedPlacement")));
        assertFalse(carried.contains("HologramIsoSite.selectTarget"));
        var screen = readClass("HologramScreen");
        var prepare = method(screen, "prepareCarriedPlacement");
        boolean completionInstallsView = false;
        for (var node : prepare.instructions.toArray()) if (node instanceof InvokeDynamicInsnNode indy) {
            for (var arg : indy.bsmArgs) if (arg instanceof Handle h && h.getOwner()
                .equals(screen.name)) {
                    if (call(method(screen, h.getName()), HOLOGRAM + "HologramPlacementView", "installed") != null)
                        completionInstallsView = true;
                }
        }
        assertTrue(completionInstallsView, "the carried controller applies the view on successful installation");
        assertTrue(refs("HologramLibraryClient.displayReady").contains("HologramPlacementView.installed"));
        var apply = refs("HologramPlacementView.apply");
        assertTrue(
            apply.containsAll(
                Arrays.asList(
                    "HologramIsometricCamera.open",
                    "HologramIsometricCamera.close",
                    "HologramFieldScreen.begin")));
        assertFalse(apply.contains("HologramLocalPlacement.install"), "a view change must not install a new plan");
        assertFalse(apply.contains("HologramIsoSite.selectTarget"));
        var click = refs("HologramClient.trySiteUse");
        assertTrue(
            click.containsAll(
                Arrays
                    .asList("HologramClient.shiftHeld", "HologramIsoSite.selectTarget", "HologramFieldScreen.begin")));
    }

    private static AbstractInsnNode nextInstruction(AbstractInsnNode instruction) {
        while (instruction != null && instruction.getOpcode() < 0) instruction = instruction.getNext();
        assertNotNull(instruction);
        return instruction;
    }

    private static MethodInsnNode call(MethodNode method, String owner, String name) {
        for (var ref : method.instructions.toArray())
            if (ref instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) return call;
        return null;
    }

    private static MethodNode method(ClassNode node, String name) {
        for (Object item : node.methods) {
            var method = (MethodNode) item;
            if (method.name.equals(name)) return method;
        }
        return fail("missing compiled method " + node.name + "." + name);
    }

    @Test
    void directViewSwitchWiringDoesNotPickAMachineOrSaveAChoice() throws Exception {
        for (String route : new String[] { "HologramFieldScreen.begin", "HologramFieldScreen.enterIso",
            "HologramFieldScreen.returnAfterIso", "HologramIsometricCamera.open" }) {
            var direct = refs(route);
            assertFalse(direct.contains("HologramIsoSite.selectTarget"), route);
            assertFalse(direct.contains("HologramPlacementView.choose"), route);
            assertFalse(direct.contains("HologramEditorPreferences.view"), route);
        }
        assertTrue(
            refs("HologramFieldScreen.keyTyped").containsAll(
                Arrays.asList(
                    "HologramIsometricCamera.toggleKey",
                    "HologramFieldScreen.enterIso",
                    "HologramIsometricCamera.fieldKey",
                    "HologramFieldScreen.finish")));
        assertTrue(
            refs("HologramIsometricCamera.tick").containsAll(
                Arrays.asList("HologramIsometricCamera.openFromKey", "HologramIsometricCamera.closeFromKey")));
        assertTrue(
            refs("HologramClient.use", true).contains("HologramIsoSite.selectTarget"),
            "selecting a machine from the actual click is separate from switching views");
    }

    private static final String MOD = "com/miaokatze/gtmb/";
    private static final String HOLOGRAM = MOD + "client/hologram/";

    @Test
    void shiftVFieldEntryPreservesTheLastAim() throws Exception {
        String path = new AimGraph().fromShiftV();
        assertNull(path, () -> "Shift+V resamples the crosshair: " + path);
    }

    @Test
    void newPlacementTickCanSampleButShiftVCannotReachEitherSamplingEntry() throws Exception {
        String tail = "HologramLocalPlacement.anchor -> HologramClient.localPlacementAnchor -> "
            + "HologramClient.worldTarget -> Minecraft.objectMouseOver";
        var graph = new AimGraph();
        // ISO framing can also reach worldTarget. Check the fresh-panel aim edge explicitly, not the first BFS path.
        assertTrue(refs("HologramPlacementView.tick").contains("HologramPlacementView.apply"));
        assertTrue(refs("HologramPlacementView.apply").contains("HologramLocalPlacement.initializeAim"));
        assertEquals(
            "HologramLocalPlacement.initializeAim -> " + tail,
            graph.fromMethod("HologramLocalPlacement", "initializeAim"));

        // Reinsert either observed old edge or the tempting indirect helper into the current begin, in memory only.
        for (String entry : new String[] { "anchor", "initializeAim" }) {
            var screen = readClass("HologramFieldScreen");
            var call = new InsnList();
            var local = HOLOGRAM + "HologramLocalPlacement";
            call.add(new FieldInsnNode(Opcodes.GETSTATIC, local, "INSTANCE", "L" + local + ";"));
            boolean anchor = entry.equals("anchor");
            call.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, local, entry, anchor ? "()[I" : "()V", false));
            if (anchor) call.add(new InsnNode(Opcodes.POP));
            method(screen, "begin").instructions.insert(call);
            assertEquals(
                "HologramClient.cutWorldKey -> HologramFieldScreen.begin -> "
                    + (anchor ? "" : "HologramLocalPlacement.initializeAim -> ")
                    + tail,
                new AimGraph(screen).fromShiftV());
        }
    }

    // Follow statically named GTMB calls, including helper classes and constructors, without loading a client/GL.
    private static final class AimGraph {

        private final Map<String, ClassNode> classes = new HashMap<>();

        AimGraph(ClassNode... overrides) {
            for (var node : overrides) classes.put(node.name, node);
        }

        String fromShiftV() throws Exception {
            var listener = method(load(HOLOGRAM + "HologramClient"), "cutWorldKey");
            var begin = call(listener, HOLOGRAM + "HologramFieldScreen", "begin");
            assertNotNull(begin, "Shift+V's field route must stay anchored to the actual input handler");
            assertEquals(
                Opcodes.RETURN,
                nextInstruction(begin.getNext()).getOpcode(),
                "a changed listener exit needs its suffix added to this analysis");
            var prefix = reaching(listener, begin);
            assertTrue(
                prefix.stream()
                    .anyMatch(
                        node -> node instanceof MethodInsnNode key
                            && key.owner.equals(HOLOGRAM + "HologramIsometricCamera")
                            && key.name.equals("fieldKey")),
                "the checked field entry must be reached through the Shift+V key test");
            return trace("HologramClient.cutWorldKey", prefix);
        }

        String fromMethod(String type, String name) throws Exception {
            return trace(type + "." + name, Arrays.asList(method(load(HOLOGRAM + type), name).instructions.toArray()));
        }

        private ClassNode load(String owner) throws Exception {
            var node = classes.get(owner);
            if (node != null) return node;
            node = readClass("/" + owner + ".class", owner);
            classes.put(owner, node);
            return node;
        }

        private MethodNode body(String owner, String name, String desc) throws Exception {
            while (owner != null && owner.startsWith(MOD)) {
                var clazz = load(owner);
                for (Object member : clazz.methods) {
                    var m = (MethodNode) member;
                    if (m.name.equals(name) && m.desc.equals(desc)) return m;
                }
                owner = clazz.superName;
            }
            return null;
        }

        private String trace(String root, List<AbstractInsnNode> input) throws Exception {
            var todo = new ArrayDeque<CallFrame>();
            var seen = new HashSet<String>();
            todo.add(new CallFrame(root, input));
            while (!todo.isEmpty()) {
                var frame = todo.removeFirst();
                for (var node : frame.instructions) {
                    if (node instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD
                        && field.owner.equals("net/minecraft/client/Minecraft")
                        && field.name.equals("objectMouseOver")) return frame.path + " -> Minecraft.objectMouseOver";
                    if (node instanceof MethodInsnNode call && call.owner.startsWith(MOD)
                        && seen.add(call.owner + "." + call.name + call.desc)) {
                        var m = body(call.owner, call.name, call.desc);
                        if (m != null) todo.add(
                            new CallFrame(
                                frame.path + " -> " + simpleName(call.owner) + "." + call.name,
                                Arrays.asList(m.instructions.toArray())));
                    }
                }
            }
            return null;
        }

        private static String simpleName(String owner) {
            return owner.substring(owner.lastIndexOf('/') + 1);
        }

        private static final class CallFrame {

            final String path;
            final List<AbstractInsnNode> instructions;

            CallFrame(String path, List<AbstractInsnNode> instructions) {
                this.path = path;
                this.instructions = instructions;
            }
        }
    }

    private static List<AbstractInsnNode> reaching(MethodNode method, MethodInsnNode target) {
        var instructions = method.instructions.toArray();
        int n = method.instructions.indexOf(target);
        boolean[] canReach = new boolean[n + 2];
        canReach[n] = true;
        // This listener prefix has no loops or switches. Keep only paths that can reach the Shift+V begin call.
        for (int i = n - 1; i >= 0; --i) {
            var instruction = instructions[i];
            int opcode = instruction.getOpcode();
            assertFalse(
                opcode == Opcodes.TABLESWITCH || opcode == Opcodes.LOOKUPSWITCH || opcode == Opcodes.JSR,
                "new listener control flow needs explicit handling");
            boolean fallThrough = opcode != Opcodes.GOTO && opcode != Opcodes.ATHROW
                && !(opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN);
            boolean reaches = fallThrough && canReach[i + 1];
            if (instruction instanceof JumpInsnNode jump) {
                int edge = method.instructions.indexOf(jump.label);
                assertTrue(edge > i, "new backward listener edge needs explicit handling");
                reaches |= edge <= n && canReach[edge];
            }
            canReach[i] = reaches;
        }
        assertTrue(canReach[0], "the field entry is not reachable from the input handler");
        var prefix = new ArrayList<AbstractInsnNode>();
        for (int i = 0; i <= n; ++i) if (canReach[i]) prefix.add(instructions[i]);
        return prefix;
    }

    @Test
    void ordinaryControllerOpensTheWorkbenchAndExplicitSiteActionsStayWired() throws Exception {
        assertTrue(
            refs("HologramClient.use")
                .containsAll(java.util.Arrays.asList("HologramScreen.localController", "HologramScreen.openFrom")));
        assertTrue(refs("HologramClient.cameraRotationClick").contains("HologramIsoSite.select"));
        assertTrue(
            refs("HologramMaterialConfirmationDialog.back").containsAll(
                java.util.Arrays.asList(
                    "HologramMaterialConfirmationDialog$LocalAction.BACK",
                    "HologramMaterialConfirmationDialog$LocalView.localAction")));
        assertTrue(refs("HologramIsoMaterialReviewScreen.returnToWorld").contains("Minecraft.displayGuiScreen"));
        assertTrue(refs("HologramIsoSiteEditor.apply", true).contains("HologramScreen.applyIsoSiteDraft"));
    }

    @Test
    void ordinaryViewExitDoesNotClearTheSiteLikeExplicitEscape() throws Exception {
        String clear = "HologramIsoSite.clear";
        for (String route : new String[] { "HologramFieldScreen.finish", "HologramFieldScreen.onGuiClosed",
            "HologramIsometricCamera.clearTrace" }) assertFalse(refs(route).contains(clear), route);
        for (String route : new String[] { "HologramIsometricCamera.escapeFromKey", "HologramClient.worldEscape" })
            assertTrue(refs(route).contains("HologramIsoSite.dismiss"), route);
        assertTrue(refs("HologramIsoSite.dismiss").contains(clear));
    }

    // Direct compiled wiring; the separate click may delegate to a helper. This does not simulate live input.
    private static ClassNode readClass(String simpleName) throws Exception {
        return readClass(simpleName + ".class", simpleName);
    }

    private static ClassNode readClass(String resource, String label) throws Exception {
        var node = new ClassNode();
        try (InputStream in = HologramPlacementViewPhase6ATest.class.getResourceAsStream(resource)) {
            assertNotNull(in, label);
            new ClassReader(in).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return node;
    }

    private static Set<String> refs(String route) throws Exception {
        return refs(route, false);
    }

    private static Set<String> refs(String route, boolean includeDirectHelpers) throws Exception {
        String[] parts = route.split("\\.");
        var node = readClass(parts[0]);
        Set<String> result = new HashSet<>();
        Set<String> helpers = new HashSet<>();
        boolean found = false;
        for (Object item : node.methods) {
            org.objectweb.asm.tree.MethodNode m = (MethodNode) item;
            if (!m.name.equals(parts[1])) continue;
            found = true;
            for (var ref : m.instructions.toArray()) {
                if (ref instanceof MethodInsnNode call) {
                    result.add(call.owner.substring(call.owner.lastIndexOf('/') + 1) + "." + call.name);
                    if (includeDirectHelpers && call.owner.equals(node.name)) helpers.add(call.name + call.desc);
                } else if (ref instanceof FieldInsnNode member)
                    result.add(member.owner.substring(member.owner.lastIndexOf('/') + 1) + "." + member.name);
            }
        }
        for (Object item : node.methods) {
            var method = (MethodNode) item;
            if (helpers.contains(method.name + method.desc)) {
                for (var ref : method.instructions.toArray()) {
                    if (ref instanceof MethodInsnNode call)
                        result.add(call.owner.substring(call.owner.lastIndexOf('/') + 1) + "." + call.name);
                }
            }
        }
        assertTrue(found, route);
        return result;
    }
}
