// SPDX-License-Identifier: AGPL-3.0-only
package com.miaokatze.gtmb.compat;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Checks actual modern GTMB bytecode against each original dev API; never initializes game classes. */
public final class PlatformLinkageContracts {

    private final Map<String, ClassNode> platform = new HashMap<>();
    private final List<String> failures = new ArrayList<>();
    private int references, selectors, mixins, targets;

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
                        ClassNode type = read(in);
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
                        contract.check(read(in));
                    }
                }
            }
        }
        if (!contract.failures.isEmpty()) throw new AssertionError(String.join("\n", contract.failures));
        // Includes GT formation and successful piece tracking, StructureLib, world sound and optional Chisel hooks.
        if (contract.references < 100 || contract.selectors < 25 || contract.mixins != 16 || contract.targets < 3)
            throw new AssertionError(
                "Incomplete platform coverage: references=" + contract.references
                    + ", selectors="
                    + contract.selectors
                    + ", mixins="
                    + contract.mixins
                    + ", targets="
                    + contract.targets);
        System.out.println(
            "GTNH " + args[0]
                + ": "
                + contract.references
                + " external member links and "
                + contract.selectors
                + " Mixin selectors, "
                + contract.mixins
                + " Mixin classes and "
                + contract.targets
                + " injection target members verified; no game/GL execution");
    }

    private static ClassNode read(InputStream in) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(in).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return node;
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
            return in == null ? null : read(in);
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

    private void link(String source, String owner, String name, String desc, boolean field, boolean isStatic) {
        if (owner.equals("codechicken/nei/ClientHandler") && name.equals("loadSettingsFile"))
            failures.add(source + " must use the compatible bundled-default helper, not " + owner + "." + name + desc);
        if (!owned(owner)) return;
        references++;
        Integer access = member(owner, name, desc, field, new HashSet<>());
        if (access == null || ((access & Opcodes.ACC_STATIC) != 0) != isStatic)
            failures.add(source + " -> " + owner + "." + name + desc + " missing or staticness changed");
    }

    private void check(ClassNode source) {
        for (MethodNode method : source.methods) {
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (instruction instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) instruction;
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
                        call.getOpcode() == Opcodes.INVOKESTATIC);
                } else if (instruction instanceof FieldInsnNode) {
                    FieldInsnNode call = (FieldInsnNode) instruction;
                    link(
                        source.name,
                        call.owner,
                        call.name,
                        call.desc,
                        true,
                        call.getOpcode() == Opcodes.GETSTATIC || call.getOpcode() == Opcodes.PUTSTATIC);
                } else if (instruction instanceof InvokeDynamicInsnNode) {
                    for (Object argument : ((InvokeDynamicInsnNode) instruction).bsmArgs) {
                        if (argument instanceof Handle) checkHandle(source.name, (Handle) argument);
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
                    String owner = value instanceof org.objectweb.asm.Type
                        ? ((org.objectweb.asm.Type) value).getInternalName()
                        : value.toString()
                            .replace('.', '/');
                    mixins++;
                    if (type(owner) == null) failures.add(source.name + " Mixin class missing: " + owner);
                    for (MethodNode method : source.methods) {
                        checkSelectors(source.name, owner, method.visibleAnnotations);
                        checkSelectors(source.name, owner, method.invisibleAnnotations);
                        checkShadow(source.name, owner, method.name, method.desc, false, method.visibleAnnotations);
                    }
                    for (FieldNode field : source.fields)
                        checkShadow(source.name, owner, field.name, field.desc, true, field.visibleAnnotations);
                }
            }
        }
    }

    private void checkHandle(String source, Handle handle) {
        int tag = handle.getTag();
        boolean field = tag >= Opcodes.H_GETFIELD && tag <= Opcodes.H_PUTSTATIC;
        boolean isStatic = tag == Opcodes.H_GETSTATIC || tag == Opcodes.H_PUTSTATIC || tag == Opcodes.H_INVOKESTATIC;
        link(source, handle.getOwner(), handle.getName(), handle.getDesc(), field, isStatic);
    }

    private void checkSelectors(String source, String owner, List<AnnotationNode> annotations) {
        if (annotations == null) return;
        for (AnnotationNode annotation : annotations) {
            if (annotation.values == null) continue;
            checkTargets(source, annotation);
            for (int i = 0; i < annotation.values.size(); i += 2) {
                if (!annotation.values.get(i)
                    .equals("method")) continue;
                Object values = annotation.values.get(i + 1);
                List<?> alternatives = values instanceof List<?> ? (List<?>) values
                    : java.util.Collections.singletonList(values);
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
                    selectors++;
                    if (member(owner, name, desc, false, new HashSet<>()) == null)
                        failures.add(source + " Mixin selector missing: " + owner + "." + selector);
                }
            }
        }
    }

    private void checkShadow(String source, String owner, String name, String desc, boolean field,
        List<AnnotationNode> annotations) {
        if (annotations == null) return;
        for (AnnotationNode annotation : annotations) {
            if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/Shadow;")) continue;
            targets++;
            if (member(owner, name, desc, field, new HashSet<>()) == null)
                failures.add(source + " Mixin shadow missing: " + owner + "." + name + desc);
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
