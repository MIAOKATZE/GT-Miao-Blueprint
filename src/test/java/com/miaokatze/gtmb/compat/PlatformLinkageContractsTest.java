// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.compat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import com.miaokatze.gtmb.asm.GtmbHologramLateMixinLoader;

/** Negative contracts for conditional mixin selection, staticness, registration, and old-graph isolation. */
public final class PlatformLinkageContractsTest {

    private static final String LEGACY_TARGET = "gregtech/api/threads/RunnableMachineUpdate";
    private static final String MANAGER_TARGET = "gregtech/api/threads/RunnableUpdateManager";
    private static final String LEGACY_MIXIN = "com/miaokatze/gtmb/mixin/hologram/MixinHologramMachineUpdateBatch";
    private static final String MANAGER_MIXIN = "com/miaokatze/gtmb/mixin/hologram/MixinHologramMachineUpdateManager";

    @Test
    void rejectsMissingMixinTarget() {
        Map<String, ClassNode> platform = new HashMap<>();
        platform.put(LEGACY_TARGET, targetClass(LEGACY_TARGET, true));
        // Deliberately omit MANAGER_TARGET while selecting MANAGER_MIXIN.
        Map<String, ClassNode> production = baseProduction(false);
        Set<String> all = new HashSet<>(Arrays.asList(LEGACY_MIXIN, MANAGER_MIXIN));
        List<String> failures = PlatformLinkageContracts
            .verifySynthetic(platform, production, all, Collections.singleton(MANAGER_MIXIN), true);
        assertFalse(failures.isEmpty(), "Missing Mixin target class must fail");
        assertTrue(
            failures.stream()
                .anyMatch(f -> f.contains("Mixin class missing") || f.contains("Mixin selector missing")),
            "Unexpected failure list: " + failures);
    }

    @Test
    void rejectsBothUpdateImplementationsSelectedSimultaneously() {
        Map<String, ClassNode> platform = new HashMap<>();
        platform.put(LEGACY_TARGET, targetClass(LEGACY_TARGET, true));
        platform.put(MANAGER_TARGET, targetClass(MANAGER_TARGET, false));
        Map<String, ClassNode> production = baseProduction(false);
        Set<String> both = new HashSet<>(Arrays.asList(LEGACY_MIXIN, MANAGER_MIXIN));
        List<String> failures = PlatformLinkageContracts.verifySynthetic(platform, production, both, both, true);
        assertTrue(
            failures.stream()
                .anyMatch(f -> f.contains("selected together")),
            "Both update mixins active simultaneously must fail: " + failures);
    }

    @Test
    void rejectsMissingRequiredRegistration() {
        Map<String, ClassNode> platform = new HashMap<>();
        platform.put(MANAGER_TARGET, targetClass(MANAGER_TARGET, false));
        Map<String, ClassNode> production = baseProduction(false);
        // Compiled set has both mixins, but registration omitted MANAGER_MIXIN.
        Set<String> incompleteReg = Collections.singleton(LEGACY_MIXIN);
        List<String> failures = PlatformLinkageContracts
            .verifySynthetic(platform, production, incompleteReg, Collections.emptySet(), true);
        assertTrue(
            failures.stream()
                .anyMatch(f -> f.contains("Neither legacy nor 2.9.3") || f.contains("registration differs")),
            "Missing required registration must fail: " + failures);
    }

    @Test
    void onlyExactEndTickMatchesDespiteOverloads() {
        Set<String> all = new HashSet<>(Arrays.asList(LEGACY_MIXIN, MANAGER_MIXIN));
        for (boolean modern : new boolean[] { false, true }) {
            String owner = modern ? MANAGER_TARGET : LEGACY_TARGET;
            String selected = modern ? MANAGER_MIXIN : LEGACY_MIXIN;
            for (String args : Arrays.asList("", "I", "J", "[I", "Ljava/lang/Object;")) {
                for (String result : Arrays.asList("V", "Z", "Ljava/lang/Object;")) {
                    for (boolean isStatic : new boolean[] { false, true }) {
                        ClassNode target = targetClass(owner, isStatic);
                        target.superName = null; // Keep this synthetic hierarchy independent of the host JDK.
                        String desc = "(" + args + ")" + result;
                        target.methods.get(0).desc = desc;
                        target.methods.add(new MethodNode(Opcodes.ACC_PUBLIC, "endTick", "(DD)V", null, null));
                        List<String> failures = PlatformLinkageContracts.verifySynthetic(
                            Collections.singletonMap(owner, target),
                            baseProduction(false),
                            all,
                            Collections.singleton(selected),
                            modern);
                        String sample = owner + desc + " static=" + isStatic + " " + failures;
                        if (!"()V".equals(desc)) {
                            assertTrue(
                                failures.stream()
                                    .anyMatch(f -> f.contains("Mixin selector missing")),
                                sample);
                        } else if (isStatic == modern) {
                            assertTrue(
                                failures.stream()
                                    .anyMatch(f -> f.contains("staticness mismatch")),
                                sample);
                        } else {
                            assertTrue(failures.isEmpty(), sample);
                        }
                    }
                }
            }
        }
    }

    @Test
    void rejectsWrongStaticnessOnSelectedMixin() {
        Map<String, ClassNode> platform = new HashMap<>();
        platform.put(MANAGER_TARGET, targetClass(MANAGER_TARGET, false));
        // Build MANAGER_MIXIN with an erroneously STATIC @WrapMethod against instance endTick()V.
        Map<String, ClassNode> production = baseProduction(true);
        Set<String> all = new HashSet<>(Arrays.asList(LEGACY_MIXIN, MANAGER_MIXIN));
        List<String> failures = PlatformLinkageContracts
            .verifySynthetic(platform, production, all, Collections.singleton(MANAGER_MIXIN), true);
        assertTrue(
            failures.stream()
                .anyMatch(f -> f.contains("staticness mismatch")),
            "Static injector targeting instance method must fail: " + failures);
    }

    @Test
    void rejectsOldGraphLoadingNewTypeInSharedCode() {
        Map<String, ClassNode> platform = new HashMap<>();
        platform.put(LEGACY_TARGET, targetClass(LEGACY_TARGET, true));
        Map<String, ClassNode> production = baseProduction(false);
        ClassNode shared = new ClassNode();
        shared.name = "com/miaokatze/gtmb/hologram/BadSharedCaller";
        shared.superName = "java/lang/Object";
        MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "call", "()V", null, null);
        m.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, MANAGER_TARGET, "endTick", "()V", false));
        shared.methods.add(m);
        production.put(shared.name, shared);

        Set<String> all = new HashSet<>(Arrays.asList(LEGACY_MIXIN, MANAGER_MIXIN));
        List<String> failures = PlatformLinkageContracts
            .verifySynthetic(platform, production, all, Collections.singleton(LEGACY_MIXIN), false);
        assertTrue(
            failures.stream()
                .anyMatch(f -> f.contains("hard-links 2.9.3-only type")),
            "Shared code hard-linking RunnableUpdateManager on old graph must fail: " + failures);
    }

    @Test
    void lateLoaderSelectsExactlyOneUpdateMixinPerGraph() {
        List<String> legacy = GtmbHologramLateMixinLoader.forEnvironment(true, Collections.emptySet(), r -> false);
        List<String> modern = GtmbHologramLateMixinLoader
            .forEnvironment(true, Collections.emptySet(), GtmbHologramLateMixinLoader.UPDATE_MANAGER_RESOURCE::equals);
        assertTrue(legacy.contains(GtmbHologramLateMixinLoader.LEGACY_UPDATE_MIXIN));
        assertFalse(legacy.contains(GtmbHologramLateMixinLoader.MANAGER_UPDATE_MIXIN));
        assertTrue(modern.contains(GtmbHologramLateMixinLoader.MANAGER_UPDATE_MIXIN));
        assertFalse(modern.contains(GtmbHologramLateMixinLoader.LEGACY_UPDATE_MIXIN));
    }

    private static Map<String, ClassNode> baseProduction(boolean wrongManagerStaticness) {
        Map<String, ClassNode> map = new HashMap<>();
        map.put(LEGACY_MIXIN, updateMixin(LEGACY_MIXIN, LEGACY_TARGET, true));
        map.put(MANAGER_MIXIN, updateMixin(MANAGER_MIXIN, MANAGER_TARGET, wrongManagerStaticness));
        return map;
    }

    private static ClassNode targetClass(String internalName, boolean staticEndTick) {
        ClassNode node = new ClassNode();
        node.name = internalName;
        node.superName = "java/lang/Object";
        int access = Opcodes.ACC_PUBLIC | (staticEndTick ? Opcodes.ACC_STATIC : 0);
        node.methods.add(new MethodNode(access, "endTick", "()V", null, null));
        return node;
    }

    private static ClassNode updateMixin(String mixinName, String targetInternal, boolean staticHandler) {
        ClassNode node = new ClassNode();
        node.name = mixinName;
        node.superName = "java/lang/Object";
        AnnotationNode mixinAnn = new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
        mixinAnn.values = Arrays.asList("targets", Collections.singletonList(targetInternal.replace('/', '.')));
        node.visibleAnnotations = Collections.singletonList(mixinAnn);
        int access = Opcodes.ACC_PRIVATE | (staticHandler ? Opcodes.ACC_STATIC : 0);
        MethodNode handler = new MethodNode(access, "gtmb$preserveDrainEvents", "()V", null, null);
        AnnotationNode wrap = new AnnotationNode("Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;");
        wrap.values = Arrays.asList("method", Collections.singletonList("endTick()V"));
        handler.visibleAnnotations = Collections.singletonList(wrap);
        node.methods.add(handler);
        return node;
    }
}
