// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
package com.miaokatze.gtmb.compat;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miaokatze.gtmb.asm.GtmbHologramLateMixinLoader;

/** Checks actual modern GTMB bytecode against each original dev API; never initializes game classes. */
public final class PlatformLinkageContracts {

    private final Map<String, ClassNode> platform = new HashMap<>();
    private final Map<String, ClassNode> production = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private final Set<String> compiledMixins = new HashSet<>();
    private final Set<Set<?>> terrainSelectors = new HashSet<>();
    private int references, selectors, targets;

    private static final String SLICE = "com/gtnewhorizons/angelica/rendering/celeritas/world/WorldSlice";
    private static final String MESHER = "com/gtnewhorizons/angelica/rendering/celeritas/AngelicaChunkBuilderMeshingTask";
    private static final String LIGHT_CACHE = "com/gtnewhorizons/angelica/rendering/celeritas/light/LightDataCache";
    private static final String BLOCK_ACCESS = "net/minecraft/world/IBlockAccess";
    private static final String LOOKUP = "(III)Lnet/minecraft/block/Block;";
    private static final String PACKED_LIGHT = "(IIII)I";
    private static final String BLOCK_MCP = "getBlock";
    private static final String BLOCK_SRG = "func_147439_a";
    private static final String LIGHT_MCP = "getLightBrightnessForSkyBlocks";
    private static final String LIGHT_SRG = "func_72802_i";
    private static final String UPDATE_MANAGER = "gregtech/api/threads/RunnableUpdateManager";
    private static final String MIXIN_PREFIX = "com/miaokatze/gtmb/mixin/";
    private static final String LEGACY_UPDATE_INTERNAL = MIXIN_PREFIX
        + GtmbHologramLateMixinLoader.LEGACY_UPDATE_MIXIN.replace('.', '/');
    private static final String MANAGER_UPDATE_INTERNAL = MIXIN_PREFIX
        + GtmbHologramLateMixinLoader.MANAGER_UPDATE_MIXIN.replace('.', '/');
    private static final List<String> TERRAIN_HOOKS = Arrays.asList(
        "hologram.MixinAssemblyWorldSlice",
        "hologram.MixinAssemblyMeshingTask",
        "hologram.MixinAssemblySectionUpload",
        "hologram.MixinAssemblyEmptyBuildOutput",
        "hologram.MixinAssemblyEmptySectionUpload");
    private static final String CELERITAS = "com/gtnewhorizons/angelica/rendering/celeritas/";
    private static final String CHUNKS = "org/embeddedt/embeddium/impl/render/chunk/";
    private static final Set<String> INJECTOR_ANNOTATIONS = new HashSet<>(
        Arrays.asList(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lorg/spongepowered/asm/mixin/Overwrite;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;",
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;",
            "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;"));

    public static void main(String[] args) throws Exception {
        PlatformLinkageContracts contract = new PlatformLinkageContracts();
        for (String path : args[2].split(File.pathSeparator)) {
            try (JarFile jar = new JarFile(path)) {
                java.util.Enumeration<java.util.jar.JarEntry> entries = jar.entries();
                while (entries.hasMoreElements()) {
                    java.util.jar.JarEntry entry = entries.nextElement();
                    if (entry.getName()
                        .startsWith("META-INF/")
                        || entry.getName()
                            .equals("module-info.class"))
                        continue;
                    if (!entry.getName()
                        .endsWith(".class")) continue;
                    try (InputStream in = jar.getInputStream(entry)) {
                        int flags = entry.getName()
                            .equals(LIGHT_CACHE + ".class") ? 0 : ClassReader.SKIP_CODE;
                        ClassNode type = read(in, flags);
                        contract.platform.put(type.name, type);
                    }
                }
            }
        }
        for (String root : args[1].split(File.pathSeparator)) {
            if (!new File(root).isDirectory()) continue;
            try (Stream<java.nio.file.Path> paths = Files.walk(new File(root).toPath())) {
                for (java.nio.file.Path path : (Iterable<java.nio.file.Path>) paths.filter(
                    p -> p.toString()
                        .endsWith(".class"))::iterator) {
                    try (InputStream in = Files.newInputStream(path)) {
                        ClassNode node = read(in, 0);
                        contract.production.put(node.name, node);
                        if (isMixinClass(node)) contract.compiledMixins.add(node.name);
                    }
                }
            }
        }
        Set<String> selectedMixins = contract.checkRegistrations(args[0]);
        Set<String> unselectedMixins = new HashSet<>(contract.compiledMixins);
        unselectedMixins.removeAll(selectedMixins);
        contract.verifyBytecode(selectedMixins, unselectedMixins);
        contract.checkTerrainRenderer(new File(args[3]));
        if (!contract.failures.isEmpty()) throw new AssertionError(String.join("\n", contract.failures));
        // The original 16 hooks plus all seven client assembly hooks plus the 293 update manager hook must survive.
        if (contract.references < 100 || contract.selectors < 25
            || contract.compiledMixins.size() < 24
            || selectedMixins.size() < 23
            || contract.targets < 3)
            throw new AssertionError(
                "Incomplete platform coverage: references=" + contract.references
                    + ", selectors="
                    + contract.selectors
                    + ", compiledMixins="
                    + contract.compiledMixins.size()
                    + ", selectedMixins="
                    + selectedMixins.size()
                    + ", targets="
                    + contract.targets);
        System.out.println(
            "GTNH " + args[0]
                + ": "
                + contract.references
                + " external member links and "
                + contract.selectors
                + " Mixin selectors, "
                + selectedMixins.size()
                + "/"
                + contract.compiledMixins.size()
                + " selected/compiled Mixin classes and "
                + contract.targets
                + " injection target members verified; no game/GL execution");
    }

    /** In-memory verification entry point for deterministic unit/negative tests. */
    static List<String> verifySynthetic(Map<String, ClassNode> platformTypes, Map<String, ClassNode> productionTypes,
        Set<String> registeredAll, Set<String> selectedMixins, boolean expectManagerUpdate) {
        PlatformLinkageContracts contract = new PlatformLinkageContracts();
        contract.platform.putAll(platformTypes);
        contract.production.putAll(productionTypes);
        for (ClassNode node : productionTypes.values()) if (isMixinClass(node)) contract.compiledMixins.add(node.name);
        contract.checkRegistrationSets(registeredAll, selectedMixins, expectManagerUpdate);
        Set<String> unselected = new HashSet<>(contract.compiledMixins);
        unselected.removeAll(selectedMixins);
        contract.verifyBytecode(selectedMixins, unselected);
        return Collections.unmodifiableList(contract.failures);
    }

    private static boolean isMixinClass(ClassNode node) {
        return hasAnnotation(node.visibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;")
            || hasAnnotation(node.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/Mixin;");
    }

    private static boolean hasAnnotation(List<AnnotationNode> annotations, String desc) {
        if (annotations == null) return false;
        for (AnnotationNode annotation : annotations) if (desc.equals(annotation.desc)) return true;
        return false;
    }

    private static ClassNode read(InputStream in, int flags) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(in).accept(node, flags | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return node;
    }

    private boolean hasPlatformClassResource(String resource) {
        return resource != null && resource.endsWith(".class")
            && platform.containsKey(resource.substring(0, resource.length() - 6));
    }

    private static boolean expectedUpdateManagerForPack(String label) {
        if ("2.9.0".equals(label) || "2.9.1".equals(label) || "2.9.2".equals(label)) return false;
        if ("2.9.3".equals(label)) return true;
        throw new AssertionError("Unmapped GTNH pack label in expected conditional-mixin matrix: " + label);
    }

    private Set<String> checkRegistrations(String packLabel) throws Exception {
        Set<String> staticMixins = new HashSet<>();
        Set<String> optional = new HashSet<>(Arrays.asList("chisel", "angelica"));
        String hologramPrefix = null;
        for (String name : Arrays.asList("mixins.gtmb.json", "mixins.gtmb.hologram.json")) {
            try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream(name)) {
                if (in == null) throw new AssertionError("Mixin config missing: " + name);
                JsonObject config = new JsonParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject();
                String prefix = config.get("package")
                    .getAsString()
                    .replace('.', '/') + "/";
                if (name.equals("mixins.gtmb.hologram.json")) hologramPrefix = prefix;
                for (String side : Arrays.asList("mixins", "client", "server")) if (config.has(side)) {
                    for (var mixin : config.getAsJsonArray(side)) {
                        String relative = mixin.getAsString();
                        if (TERRAIN_HOOKS.contains(relative))
                            failures.add("Optional Angelica hook must be selected by the late loader");
                        staticMixins.add(prefix + relative.replace('.', '/'));
                    }
                }
            }
        }
        Predicate<String> probe = this::hasPlatformClassResource;
        boolean expectManager = expectedUpdateManagerForPack(packLabel);
        if (probe.test(GtmbHologramLateMixinLoader.UPDATE_MANAGER_RESOURCE) != expectManager) failures.add(
            "Tested graph " + packLabel
                + " RunnableUpdateManager presence="
                + !expectManager
                + " disagrees with expected matrix="
                + expectManager);
        List<String> selectedClient = GtmbHologramLateMixinLoader.forEnvironment(true, optional, probe);
        List<String> selectedServer = GtmbHologramLateMixinLoader.forEnvironment(false, optional, probe);
        List<String> selectedNoOptional = GtmbHologramLateMixinLoader
            .forEnvironment(true, Collections.emptySet(), probe);
        for (String hook : TERRAIN_HOOKS)
            if (!selectedClient.contains(hook) || selectedServer.contains(hook) || selectedNoOptional.contains(hook))
                failures.add(hook + " was not gated by both client side and installed mod");
        assertSingleUpdateChoice(packLabel + " client", selectedClient, expectManager);
        assertSingleUpdateChoice(packLabel + " server", selectedServer, expectManager);
        assertSingleUpdateChoice(packLabel + " no-optional", selectedNoOptional, expectManager);

        Set<String> registeredAll = new HashSet<>(staticMixins);
        for (boolean hasManager : new boolean[] { false, true }) {
            Predicate<String> envProbe = r -> hasManager
                && GtmbHologramLateMixinLoader.UPDATE_MANAGER_RESOURCE.equals(r);
            for (String relative : GtmbHologramLateMixinLoader.forEnvironment(true, optional, envProbe))
                registeredAll.add(hologramPrefix + relative.replace('.', '/'));
        }
        Set<String> selectedFull = new HashSet<>(staticMixins);
        for (String relative : selectedClient) selectedFull.add(hologramPrefix + relative.replace('.', '/'));
        checkRegistrationSets(registeredAll, selectedFull, expectManager);
        return selectedFull;
    }

    private void assertSingleUpdateChoice(String label, List<String> selected, boolean expectManager) {
        boolean hasLegacy = selected.contains(GtmbHologramLateMixinLoader.LEGACY_UPDATE_MIXIN);
        boolean hasManager = selected.contains(GtmbHologramLateMixinLoader.MANAGER_UPDATE_MIXIN);
        if (hasLegacy == hasManager) failures.add(
            label + " must select exactly one GT machine update mixin (legacy="
                + hasLegacy
                + ", manager="
                + hasManager
                + ")");
        if (expectManager && !hasManager)
            failures.add(label + " must select " + GtmbHologramLateMixinLoader.MANAGER_UPDATE_MIXIN);
        if (!expectManager && !hasLegacy)
            failures.add(label + " must select " + GtmbHologramLateMixinLoader.LEGACY_UPDATE_MIXIN);
    }

    private void checkRegistrationSets(Set<String> registeredAll, Set<String> selected, boolean expectManager) {
        boolean hasLegacy = selected.contains(LEGACY_UPDATE_INTERNAL);
        boolean hasManager = selected.contains(MANAGER_UPDATE_INTERNAL);
        if (hasLegacy && hasManager) failures.add("Both legacy and 2.9.3 machine update mixins are selected together");
        if (!hasLegacy && !hasManager) failures.add("Neither legacy nor 2.9.3 machine update mixin is selected");
        if (expectManager && !hasManager) failures.add("Expected 2.9.3 machine update mixin to be selected");
        if (!expectManager && !hasLegacy) failures.add("Expected legacy machine update mixin to be selected");
        Set<String> unregistered = new HashSet<>(compiledMixins);
        unregistered.removeAll(registeredAll);
        Set<String> missingCompiled = new HashSet<>(registeredAll);
        missingCompiled.removeAll(compiledMixins);
        if (!missingCompiled.isEmpty() || !unregistered.isEmpty()) failures.add(
            "Mixin registration differs from compiled bytecode: missing=" + missingCompiled
                + ", unused="
                + unregistered);
        Set<String> unknownSelected = new HashSet<>(selected);
        unknownSelected.removeAll(compiledMixins);
        if (!unknownSelected.isEmpty())
            failures.add("Selected mixins missing from compiled bytecode: " + unknownSelected);
    }

    private void verifyBytecode(Set<String> selectedMixins, Set<String> unselectedMixins) {
        for (ClassNode source : production.values()) {
            boolean isMixin = compiledMixins.contains(source.name);
            if (isMixin && unselectedMixins.contains(source.name)) continue;
            check(source, isMixin, unselectedMixins);
        }
    }

    /** Check the actual declaring override in each namespace and the worker call that reaches it. */
    private void checkTerrainRenderer(File normal) throws Exception {
        Set<Set<String>> aliases = new HashSet<>(
            Arrays.asList(
                new HashSet<>(Arrays.asList(BLOCK_MCP + LOOKUP, BLOCK_SRG + LOOKUP)),
                new HashSet<>(Arrays.asList(LIGHT_MCP + PACKED_LIGHT, LIGHT_SRG + PACKED_LIGHT))));
        if (!terrainSelectors.equals(aliases)) failures.add("WorldSlice selector pairs changed: " + terrainSelectors);
        ClassNode devSlice = platform.get(SLICE);
        checkTerrainOverride(devSlice, BLOCK_MCP, LOOKUP);
        checkTerrainOverride(devSlice, LIGHT_MCP, PACKED_LIGHT);
        checkTerrainLightConsumer(platform.get(LIGHT_CACHE), LIGHT_MCP);
        try (JarFile jar = new JarFile(normal)) {
            ClassNode releaseSlice = entry(jar, SLICE + ".class");
            checkTerrainOverride(releaseSlice, BLOCK_SRG, LOOKUP);
            checkTerrainOverride(releaseSlice, LIGHT_SRG, PACKED_LIGHT);
            checkTerrainLightConsumer(entry(jar, LIGHT_CACHE + ".class"), LIGHT_SRG);
            checkLandingUpload(jar);
            for (String path : Arrays.asList(MESHER + ".class", "META-INF/versions/17/" + MESHER + ".class")) {
                ClassNode worker = entry(jar, path);
                boolean terrainRead = false;
                for (MethodNode method : worker.methods)
                    if ("execute".equals(method.name)) for (AbstractInsnNode op : method.instructions.toArray())
                        if (op instanceof MethodInsnNode call && BLOCK_ACCESS.equals(call.owner)
                            && BLOCK_SRG.equals(call.name)
                            && LOOKUP.equals(call.desc)) terrainRead = true;
                if (!terrainRead) failures.add(normal.getName() + ": no terrain block lookup in " + path + " execute");
            }
        }
    }

    private void checkTerrainLightConsumer(ClassNode cache, String name) {
        if (cache != null)
            for (MethodNode method : cache.methods) if (method.name.equals("compute") && method.desc.equals("(III)I"))
                for (AbstractInsnNode op : method.instructions.toArray())
                    if (op instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKEINTERFACE
                        && BLOCK_ACCESS.equals(call.owner)
                        && name.equals(call.name)
                        && PACKED_LIGHT.equals(call.desc)) return;
        failures.add("Missing terrain brightness read in LightDataCache.compute: " + name + PACKED_LIGHT);
    }

    private void checkLandingUpload(JarFile jar) throws Exception {
        for (String root : Arrays.asList("", "META-INF/versions/17/")) {
            ClassNode worker = entry(jar, root + MESHER + ".class");
            String data = CELERITAS + "AngelicaBuiltRenderSectionData";
            String signature = "(L" + CHUNKS
                + "compile/ChunkBuildBuffers;L"
                + data
                + ";III)L"
                + CHUNKS
                + "compile/ChunkBuildOutput;";
            if (worker.methods.stream()
                .noneMatch(m -> m.name.equals("finalizeSection") && m.desc.equals(signature)))
                failures.add(jar.getName() + " missing exact mesh finalizer in " + root + MESHER);
            ClassNode manager = entry(jar, root + CHUNKS + "RenderSectionManager.class");
            boolean ordered = false, emptyOutput = false;
            for (MethodNode method : manager.methods) if (method.name.equals("submitRebuildTasks")) {
                boolean emptyData = false;
                for (AbstractInsnNode op : method.instructions.toArray()) {
                    if (op instanceof FieldInsnNode field && field.owner.equals(CHUNKS + "RenderSection")
                        && field.name.equals("EMPTY_DATA")
                        && field.getOpcode() == Opcodes.GETSTATIC) emptyData = true;
                    if (op instanceof MethodInsnNode call && call.owner.equals(CHUNKS + "compile/ChunkBuildOutput")
                        && call.name.equals("<init>")
                        && emptyData) emptyOutput = true;
                }
            }
            for (MethodNode method : manager.methods) if (method.name.equals("processChunkBuildResults")) {
                boolean filtered = false, uploaded = false;
                for (AbstractInsnNode op : method.instructions.toArray()) if (op instanceof MethodInsnNode call) {
                    if (call.owner.equals(manager.name) && call.name.equals("filterChunkBuildResults")) filtered = true;
                    if (call.owner.equals(CHUNKS + "region/RenderRegionManager") && call.name.equals("uploadMeshes")
                        && filtered) uploaded = true;
                    if (call.owner.equals(manager.name) && call.name.equals("updateSectionInfo") && uploaded)
                        ordered = true;
                }
            }
            if (!ordered) failures.add(jar.getName() + " missing mesh upload before section publication in " + root);
            if (!emptyOutput) failures.add(jar.getName() + " missing synchronous empty section output in " + root);
        }
        ClassNode renderer = entry(jar, CELERITAS + "AngelicaRenderSectionManager.class");
        boolean receipt = false;
        for (MethodNode m : renderer.methods)
            if (m.name.equals("updateSectionInfo")) for (AbstractInsnNode op : m.instructions.toArray())
                if (op instanceof MethodInsnNode call && call.owner.equals(CELERITAS + "AngelicaBuiltRenderSectionData")
                    && call.name.equals("applySectionBuilt")
                    && call.desc.equals("()V")) receipt = true;
        if (!receipt) failures.add(jar.getName() + " does not publish the uploaded build's own section data");
    }

    private static ClassNode entry(JarFile jar, String path) throws Exception {
        var entry = jar.getJarEntry(path);
        if (entry == null) throw new AssertionError(jar.getName() + ": class missing " + path);
        try (InputStream in = jar.getInputStream(entry)) {
            return read(in, 0);
        }
    }

    private void checkTerrainOverride(ClassNode slice, String name, String descriptor) {
        if (slice != null) for (MethodNode method : slice.methods) if (method.name.equals(name)
            && method.desc.equals(descriptor)
            && (method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_PUBLIC)) == Opcodes.ACC_PUBLIC)
            return;
        failures.add("Missing public WorldSlice override " + name + descriptor);
    }

    private static boolean owned(String owner) {
        return owner.startsWith("com/creativemd/littletiles/") || owner.startsWith("crazypants/enderio/")
            || owner.startsWith("baubles/")
            || owner.startsWith("com/miaokatze/miaokatzecore/")
            || owner.startsWith("com/gtnewhorizons/lwjgl3ify/")
            || owner.startsWith("codechicken/core/")
            || owner.startsWith("gregtech/")
            || owner.startsWith("bartworks/")
            || owner.startsWith("betterquesting/")
            || owner.startsWith("com/cleanroommc/modularui/")
            || owner.startsWith("com/gtnewhorizon/gtnhlib/")
            || owner.startsWith("codechicken/nei/")
            || owner.startsWith("com/gtnewhorizons/angelica/")
            || owner.startsWith(CHUNKS)
            || owner.startsWith("appeng/")
            || owner.startsWith("com/gtnewhorizons/modularui/")
            || owner.startsWith("com/gtnewhorizon/structurelib/")
            || owner.startsWith("vazkii/botania/")
            || owner.startsWith("mcp/mobius/waila/")
            || owner.startsWith("gtPlusPlus/")
            || owner.startsWith("tectech/")
            || owner.startsWith("kekztech/")
            || owner.startsWith("goodgenerator/")
            || owner.startsWith("ggfab/");
    }

    private ClassNode type(String name) {
        ClassNode node = platform.get(name);
        if (node != null || owned(name)) return node;
        try (InputStream in = getClass().getClassLoader()
            .getResourceAsStream(name + ".class")) {
            return in == null ? null : read(in, ClassReader.SKIP_CODE);
        } catch (Exception e) {
            throw new AssertionError(name, e);
        }
    }

    private Integer member(String owner, String name, String desc, boolean field, Set<String> visited) {
        if (owner == null || !visited.add(owner)) return null;
        ClassNode node = type(owner);
        if (node == null) return null;
        if (field) {
            for (FieldNode f : node.fields) if (f.name.equals(name) && f.desc.equals(desc)) return f.access;
        } else {
            for (MethodNode m : node.methods)
                if (m.name.equals(name) && (desc == null || m.desc.equals(desc))) return m.access;
            if ("<init>".equals(name)) return null;
        }
        Integer result = member(node.superName, name, desc, field, visited);
        if (result != null) return result;
        for (String itf : node.interfaces) {
            result = member(itf, name, desc, field, visited);
            if (result != null) return result;
        }
        return null;
    }

    private void checkForbiddenTypeRef(String source, String referencedInternal, boolean isMixin,
        Set<String> unselectedMixins) {
        if (referencedInternal == null) return;
        if (!isMixin && UPDATE_MANAGER.equals(referencedInternal))
            failures.add(source + " shared path hard-links 2.9.3-only type " + UPDATE_MANAGER);
        if (unselectedMixins.contains(referencedInternal))
            failures.add(source + " reaches unselected conditional mixin " + referencedInternal);
        if (owned(referencedInternal) && type(referencedInternal) == null)
            failures.add(source + " references missing platform type " + referencedInternal);
    }

    private void checkDescriptor(String source, String desc, boolean isMixin, Set<String> unselectedMixins) {
        if (desc == null) return;
        if (desc.startsWith("(")) {
            for (Type arg : Type.getArgumentTypes(desc)) checkType(source, arg, isMixin, unselectedMixins);
            checkType(source, Type.getReturnType(desc), isMixin, unselectedMixins);
        } else {
            checkType(source, Type.getType(desc), isMixin, unselectedMixins);
        }
    }

    private void checkType(String source, Type type, boolean isMixin, Set<String> unselectedMixins) {
        if (type.getSort() == Type.ARRAY) type = type.getElementType();
        if (type.getSort() == Type.OBJECT)
            checkForbiddenTypeRef(source, type.getInternalName(), isMixin, unselectedMixins);
    }

    private void link(String source, String owner, String name, String desc, boolean field, boolean isStatic,
        boolean isMixin, Set<String> unselectedMixins) {
        if (owner.equals("codechicken/nei/ClientHandler") && name.equals("loadSettingsFile"))
            failures.add(source + " must use the compatible bundled-default helper, not " + owner + "." + name + desc);
        checkForbiddenTypeRef(source, owner, isMixin, unselectedMixins);
        checkDescriptor(source, desc, isMixin, unselectedMixins);
        if (!owned(owner)) return;
        references++;
        Integer access = member(owner, name, desc, field, new HashSet<>());
        if (access == null || ((access & Opcodes.ACC_STATIC) != 0) != isStatic)
            failures.add(source + " -> " + owner + "." + name + desc + " missing or staticness changed");
    }

    private void check(ClassNode source, boolean isMixin, Set<String> unselectedMixins) {
        if (!isMixin) {
            checkForbiddenTypeRef(source.name, source.superName, false, unselectedMixins);
            if (source.interfaces != null)
                for (String itf : source.interfaces) checkForbiddenTypeRef(source.name, itf, false, unselectedMixins);
            for (FieldNode field : source.fields) checkDescriptor(source.name, field.desc, false, unselectedMixins);
        }
        for (MethodNode method : source.methods) {
            if (!isMixin) checkDescriptor(source.name, method.desc, false, unselectedMixins);
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode call) {
                    // Forge strips the S35 NBT getter on a dedicated server. Only the receiving hook may use it.
                    if (source.name.endsWith("/MixinHologramControllerFormation")
                        && call.owner.equals("net/minecraft/network/play/server/S35PacketUpdateTileEntity")
                        && call.desc.equals("()Lnet/minecraft/nbt/NBTTagCompound;")
                        && !method.desc.contains("Lnet/minecraft/network/play/server/S35PacketUpdateTileEntity;")) {
                        failures.add(source.name + "." + method.name + " reads S35 NBT on its sending side");
                    }
                    link(
                        source.name,
                        call.owner,
                        call.name,
                        call.desc,
                        false,
                        call.getOpcode() == Opcodes.INVOKESTATIC,
                        isMixin,
                        unselectedMixins);
                } else if (instruction instanceof FieldInsnNode call) {
                    link(
                        source.name,
                        call.owner,
                        call.name,
                        call.desc,
                        true,
                        call.getOpcode() == Opcodes.GETSTATIC || call.getOpcode() == Opcodes.PUTSTATIC,
                        isMixin,
                        unselectedMixins);
                } else if (instruction instanceof TypeInsnNode typeInsn) {
                    String internal = typeInsn.desc.startsWith("[") ? Type.getType(typeInsn.desc)
                        .getElementType()
                        .getInternalName() : typeInsn.desc;
                    checkForbiddenTypeRef(source.name, internal, isMixin, unselectedMixins);
                } else if (instruction instanceof LdcInsnNode ldc && ldc.cst instanceof Type type) {
                    checkType(source.name, type, isMixin, unselectedMixins);
                } else if (instruction instanceof InvokeDynamicInsnNode indy) {
                    for (Object argument : indy.bsmArgs) {
                        if (argument instanceof Handle handle)
                            checkHandle(source.name, handle, isMixin, unselectedMixins);
                    }
                }
            }
        }
        List<AnnotationNode> annotations = new ArrayList<>();
        if (source.visibleAnnotations != null) annotations.addAll(source.visibleAnnotations);
        if (source.invisibleAnnotations != null) annotations.addAll(source.invisibleAnnotations);
        for (AnnotationNode annotation : annotations) {
            if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) continue;
            for (int i = 0; i < annotation.values.size(); i += 2) {
                String key = (String) annotation.values.get(i);
                if (!key.equals("targets") && !key.equals("value")) continue;
                for (Object value : (List<?>) annotation.values.get(i + 1)) {
                    String owner = value instanceof Type ? ((Type) value).getInternalName()
                        : value.toString()
                            .replace('.', '/');
                    if (type(owner) == null) failures.add(source.name + " Mixin class missing: " + owner);
                    for (MethodNode method : source.methods) {
                        checkSelectors(source.name, owner, method, method.visibleAnnotations);
                        checkSelectors(source.name, owner, method, method.invisibleAnnotations);
                        checkShadow(
                            source.name,
                            owner,
                            method.name,
                            method.desc,
                            false,
                            (method.access & Opcodes.ACC_STATIC) != 0,
                            method.visibleAnnotations);
                    }
                    for (FieldNode field : source.fields) checkShadow(
                        source.name,
                        owner,
                        field.name,
                        field.desc,
                        true,
                        (field.access & Opcodes.ACC_STATIC) != 0,
                        field.visibleAnnotations);
                }
            }
        }
    }

    private void checkHandle(String source, Handle handle, boolean isMixin, Set<String> unselectedMixins) {
        int tag = handle.getTag();
        boolean field = tag >= Opcodes.H_GETFIELD && tag <= Opcodes.H_PUTSTATIC;
        boolean isStatic = tag == Opcodes.H_GETSTATIC || tag == Opcodes.H_PUTSTATIC || tag == Opcodes.H_INVOKESTATIC;
        link(source, handle.getOwner(), handle.getName(), handle.getDesc(), field, isStatic, isMixin, unselectedMixins);
    }

    private void checkSelectors(String source, String owner, MethodNode handler, List<AnnotationNode> annotations) {
        if (annotations == null) return;
        boolean handlerStatic = (handler.access & Opcodes.ACC_STATIC) != 0;
        for (AnnotationNode annotation : annotations) {
            if (annotation.values == null) continue;
            checkTargets(source, annotation);
            boolean checkStaticness = INJECTOR_ANNOTATIONS.contains(annotation.desc);
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (!annotation.values.get(i)
                    .equals("method")) continue;
                Object values = annotation.values.get(i + 1);
                List<?> alternatives = values instanceof List<?> ? (List<?>) values : Collections.singletonList(values);
                if (owner.equals(SLICE)
                    && annotation.desc.equals("Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;"))
                    terrainSelectors.add(new HashSet<>(alternatives));
                for (Object value : alternatives) {
                    String selector = value.toString();
                    int descriptor = selector.indexOf('(');
                    String name = descriptor < 0 ? selector : selector.substring(0, descriptor);
                    String desc = descriptor < 0 ? null : selector.substring(descriptor);
                    // stable_12 mcp-srg.srg: these dual-name selectors intentionally support both namespaces.
                    // Only normalize a known alias when its exact MCP sibling is present in this annotation.
                    if ("func_145841_b".equals(name) && alternatives.contains("writeToNBT")) name = "writeToNBT";
                    if ("func_145839_a".equals(name) && alternatives.contains("readFromNBT")) name = "readFromNBT";
                    if ("func_149749_a".equals(name) && alternatives.contains("breakBlock")) name = "breakBlock";
                    if ("func_145842_c".equals(name) && alternatives.contains("receiveClientEvent(II)Z"))
                        name = "receiveClientEvent";
                    if (owner.equals(SLICE)) {
                        if (selector.equals(BLOCK_SRG + LOOKUP) && alternatives.contains(BLOCK_MCP + LOOKUP))
                            name = BLOCK_MCP;
                        if (selector.equals(LIGHT_SRG + PACKED_LIGHT)
                            && alternatives.contains(LIGHT_MCP + PACKED_LIGHT)) name = LIGHT_MCP;
                    }
                    selectors++;
                    Integer targetAccess = member(owner, name, desc, false, new HashSet<>());
                    if (targetAccess == null) {
                        failures.add(source + " Mixin selector missing: " + owner + "." + selector);
                    } else if (checkStaticness && !"<init>".equals(name) && !"<clinit>".equals(name)) {
                        boolean targetStatic = (targetAccess & Opcodes.ACC_STATIC) != 0;
                        if (targetStatic != handlerStatic) failures.add(
                            source + "."
                                + handler.name
                                + " staticness mismatch (handlerStatic="
                                + handlerStatic
                                + ", targetStatic="
                                + targetStatic
                                + ") for "
                                + owner
                                + "."
                                + selector);
                    }
                }
            }
        }
    }

    private void checkShadow(String source, String owner, String name, String desc, boolean field, boolean isStatic,
        List<AnnotationNode> annotations) {
        if (annotations == null) return;
        for (AnnotationNode annotation : annotations) {
            if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/Shadow;")) continue;
            targets++;
            Integer access = member(owner, name, desc, field, new HashSet<>());
            if (access == null) {
                failures.add(source + " Mixin shadow missing: " + owner + "." + name + desc);
            } else if (((access & Opcodes.ACC_STATIC) != 0) != isStatic) {
                failures.add(source + " Mixin shadow staticness mismatch: " + owner + "." + name + desc);
            }
        }
    }

    private void checkTargets(String source, AnnotationNode annotation) {
        checkTargets(source, annotation, false);
    }

    private static final String SPAWN_ENTITY_MCP = "Lnet/minecraft/world/World;spawnEntityInWorld(Lnet/minecraft/entity/Entity;)Z";
    private static final String SPAWN_ENTITY_SRG = "Lnet/minecraft/world/World;func_72838_d(Lnet/minecraft/entity/Entity;)Z";

    private void checkTargets(String source, AnnotationNode annotation, boolean spawnEntityMcpSibling) {
        if (annotation.values == null) return;
        for (int i = 0; i < annotation.values.size(); i += 2) {
            String key = annotation.values.get(i)
                .toString();
            Object value = annotation.values.get(i + 1);
            if (value instanceof AnnotationNode) checkTargets(source, (AnnotationNode) value);
            if (value instanceof List<?>children) {
                // Cover drops name the same World call for both SRG production and MCP development.
                boolean hasSpawnEntityMcp = children.stream()
                    .anyMatch(
                        child -> child instanceof AnnotationNode node && node.values != null
                            && node.values.contains(SPAWN_ENTITY_MCP));
                for (Object child : children)
                    if (child instanceof AnnotationNode node) checkTargets(source, node, hasSpawnEntityMcp);
            }
            if (!key.equals("target") || !(value instanceof String)) continue;
            String target = (String) value;
            if (spawnEntityMcpSibling && target.equals(SPAWN_ENTITY_SRG)) target = SPAWN_ENTITY_MCP;
            int end = target.indexOf(';');
            if (!target.startsWith("L") || end < 0) continue;
            String owner = target.substring(1, end);
            String selector = target.substring(end + 1);
            int descriptor = selector.indexOf('(');
            if (descriptor < 0) continue;
            targets++;
            if (member(owner, selector.substring(0, descriptor), selector.substring(descriptor), false, new HashSet<>())
                == null) failures.add(source + " Mixin injection target missing: " + target);
        }
    }
}
