package com.loontail.network.agent.test;

import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.HookSpec;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.NextGen26Profile;
import com.loontail.network.agent.minecraft.version.VersionProfile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

/**
 * Verifies {@link NextGen26Profile}'s bindings + hooks against the <em>real</em> deobfuscated
 * 26.x {@code client.jar}. The calendar era ships no {@code client_mappings}, so the offline
 * {@code VersionVerify} (which resolves Mojmap names through a ProGuard table) can only resolve 26.x
 * against an identity table — a tautology. The jar itself, however, carries the real Mojmap names,
 * so this reads each owner class straight out of the jar with ASM and checks that the member the
 * profile names actually exists, by name + parameter descriptor (return type ignored). It needs only
 * the {@code client.jar} (Minecraft + bundled blaze3d classes); library-owned types (authlib, joml,
 * jdk) are stable across the deobfuscation and are not jar-verified — same rule the offline verifier
 * uses for what counts as a Mojang-obfuscated class.
 *
 * <p>Usage: {@code Nextgen26JarVerify <path-to-26.x-client.jar>}. Exits non-zero if a CORE member is
 * missing (the in-game UI would drop to safe mode on that version).
 */
public final class Nextgen26JarVerify {

    private record ClassInfo(String superName, Set<String> methods, Set<String> fields) {
    }

    private final JarFile jar;
    private final Map<String, ClassInfo> cache = new HashMap<>();

    private Nextgen26JarVerify(JarFile jar) {
        this.jar = jar;
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.out.println("usage: Nextgen26JarVerify <client.jar>");
            System.exit(2);
        }
        try (JarFile jar = new JarFile(Path.of(args[0]).toFile())) {
            new Nextgen26JarVerify(jar).run();
        }
    }

    private void run() {
        VersionProfile profile = new NextGen26Profile();
        System.out.println("=== " + profile.id() + " vs real jar: " + jar.getName() + " ===");

        Map<FeatureGroup, Integer> total = new EnumMap<>(FeatureGroup.class);
        Map<FeatureGroup, List<String>> missing = new EnumMap<>(FeatureGroup.class);
        for (MemberBinding binding : profile.bindings()) {
            total.merge(binding.group(), 1, Integer::sum);
            String error = resolve(binding);
            if (error != null) {
                missing.computeIfAbsent(binding.group(), key -> new ArrayList<>()).add(error);
            }
        }

        for (FeatureGroup group : FeatureGroup.values()) {
            if (!total.containsKey(group)) {
                continue;
            }
            int bad = missing.getOrDefault(group, List.of()).size();
            String status = bad == 0 ? "OK(" + total.get(group) + ")"
                    : "DRIFTED(" + bad + "/" + total.get(group) + ")";
            System.out.printf("  %-18s %s%n", group, status);
        }

        Map<HookKind, Boolean> hookOk = new EnumMap<>(HookKind.class);
        for (HookSpec hook : profile.hooks()) {
            boolean ok = hasMethod(internal(hook.declaringClass()), methodName(hook.signature()),
                    paramDescriptor(hook.signature()));
            hookOk.merge(hook.kind(), ok, (a, b) -> a || b);
        }
        StringBuilder hooks = new StringBuilder("  hooks              ");
        for (HookKind kind : HookKind.values()) {
            hooks.append(kind).append('=').append(hookOk.getOrDefault(kind, false) ? "ok " : "DRIFT ");
        }
        System.out.println(hooks.toString().stripTrailing());

        List<String> drift = new ArrayList<>();
        missing.values().forEach(drift::addAll);
        hookOk.forEach((kind, ok) -> {
            if (!ok) {
                drift.add("HOOK " + kind + " — no declaring class resolves the method");
            }
        });
        if (!drift.isEmpty()) {
            System.out.println("  -- drift / missing on this jar --");
            drift.forEach(line -> System.out.println("     " + line));
        }

        boolean coreOk = missing.getOrDefault(FeatureGroup.CORE, List.of()).isEmpty();
        System.out.println();
        System.out.println(coreOk
                ? "RESULT: CORE OK -> overlay would run on this 26.x jar"
                : "RESULT: CORE DRIFTED -> overlay would drop to safe mode (no window)");
        System.exit(coreOk ? 0 : 1);
    }

    /** Returns null if the binding's member exists in the jar, else a human-readable drift line. */
    private String resolve(MemberBinding binding) {
        String owner = binding.ownerMojClass();
        if (!isJarVerifiable(owner)) {
            return null; // library type (authlib/joml/jdk) — stable across deobfuscation, not in client.jar
        }
        String ownerInternal = internal(owner);
        boolean ok = switch (binding.kind()) {
            case CLASS, CONSTRUCTOR -> binding.kind() == com.loontail.network.agent.minecraft.version.MemberKind.CLASS
                    ? classExists(ownerInternal)
                    : classExists(ownerInternal)
                            && hasMethod(ownerInternal, "<init>", paramDescriptor(binding.signature()));
            case METHOD -> hasMethod(ownerInternal, methodName(binding.signature()),
                    paramDescriptor(binding.signature()));
            case FIELD -> hasField(ownerInternal, binding.signature());
        };
        return ok ? null
                : binding.ref() + " [" + binding.group() + "] " + binding.kind() + " " + owner + "#"
                        + binding.signature();
    }

    // --- Jar class index (ASM, no class loading) ---------------------------

    private ClassInfo info(String internalName) {
        if (cache.containsKey(internalName)) {
            return cache.get(internalName);
        }
        ClassInfo loaded = read(internalName);
        cache.put(internalName, loaded);
        return loaded;
    }

    private ClassInfo read(String internalName) {
        ZipEntry entry = jar.getEntry(internalName + ".class");
        if (entry == null) {
            return null;
        }
        Set<String> methods = new HashSet<>();
        Set<String> fields = new HashSet<>();
        String[] superName = {null};
        try (InputStream in = jar.getInputStream(entry)) {
            new ClassReader(in.readAllBytes()).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(int version, int access, String name, String signature,
                                  String superClass, String[] interfaces) {
                    superName[0] = superClass;
                }

                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    methods.add(name + descriptor.substring(0, descriptor.indexOf(')') + 1));
                    return null;
                }

                @Override
                public FieldVisitor visitField(int access, String name, String descriptor,
                                               String signature, Object value) {
                    fields.add(name);
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (IOException ex) {
            return null;
        }
        return new ClassInfo(superName[0], methods, fields);
    }

    private boolean classExists(String internalName) {
        return info(internalName) != null;
    }

    /** Whether {@code owner} (walking its superclass chain in the jar) declares {@code name+paramDesc}. */
    private boolean hasMethod(String owner, String name, String paramDesc) {
        for (String type = owner; type != null; ) {
            ClassInfo info = info(type);
            if (info == null) {
                return false;
            }
            if (info.methods().contains(name + paramDesc)) {
                return true;
            }
            type = info.superName();
        }
        return false;
    }

    private boolean hasField(String owner, String name) {
        for (String type = owner; type != null; ) {
            ClassInfo info = info(type);
            if (info == null) {
                return false;
            }
            if (info.fields().contains(name)) {
                return true;
            }
            type = info.superName();
        }
        return false;
    }

    // --- Mojmap signature -> JVM descriptor --------------------------------

    private static boolean isJarVerifiable(String mojClass) {
        return mojClass.startsWith("net.minecraft.") || mojClass.startsWith("com.mojang.blaze3d.");
    }

    private static String internal(String mojClass) {
        return mojClass.replace('.', '/');
    }

    private static String methodName(String signature) {
        int paren = signature.indexOf('(');
        return paren < 0 ? signature : signature.substring(0, paren);
    }

    /** The {@code (...)} parameter descriptor of a {@code "name(type,...)"} Mojmap signature. */
    private static String paramDescriptor(String signature) {
        int open = signature.indexOf('(');
        int close = signature.indexOf(')');
        String inside = signature.substring(open + 1, close).trim();
        StringBuilder out = new StringBuilder("(");
        if (!inside.isEmpty()) {
            for (String part : inside.split(",")) {
                out.append(typeDescriptor(part.trim()));
            }
        }
        return out.append(')').toString();
    }

    private static String typeDescriptor(String mojType) {
        if (mojType.endsWith("[]")) {
            return "[" + typeDescriptor(mojType.substring(0, mojType.length() - 2));
        }
        return switch (mojType) {
            case "int" -> "I";
            case "long" -> "J";
            case "float" -> "F";
            case "double" -> "D";
            case "boolean" -> "Z";
            case "byte" -> "B";
            case "char" -> "C";
            case "short" -> "S";
            case "void" -> "V";
            default -> "L" + mojType.replace('.', '/') + ";";
        };
    }
}
