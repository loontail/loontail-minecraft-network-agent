package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Pure name-translation table parsed from Mojang's official ProGuard mappings (the
 * per-version {@code client.txt}). Lets the rest of the agent reference Minecraft by
 * stable, readable Mojmap names (e.g. {@code net.minecraft.client.gui.GuiGraphics});
 * this class translates those to the obfuscated runtime names of the installed
 * version. Nothing obfuscated is ever hard-coded — it all comes from the mapping file.
 *
 * <p>This is the IO-free half of the old {@code Mappings}: acquisition (download,
 * cache, integrity) lives in {@link MappingProvider}; both {@link MemberResolver} and
 * {@link com.loontail.network.agent.minecraft.hooks.Hooks} depend only on this pure
 * table, so the obfuscated outputs they share stay byte-stable.
 */
public final class MappingTable implements LoaderNaming {

    /** Per-class member tables (obf names keyed by Mojmap signature). */
    private static final class ClassEntry {
        final Map<String, String> methods = new HashMap<>();
        final Map<String, String> fields = new HashMap<>();
        /** Mojmap return type per method signature — kept so the intermediary namespace can
         *  rebuild the full official descriptor (see {@link #mojReturnType}). */
        final Map<String, String> methodReturns = new HashMap<>();
    }

    private final Map<String, String> classObf = new HashMap<>();
    private final Map<String, ClassEntry> members = new HashMap<>();

    /**
     * True for a deobfuscated runtime that already ships Mojmap names (Minecraft's
     * calendar releases, e.g. 26.x, no longer publish {@code client_mappings}). Every
     * name then resolves to itself — no translation table is needed.
     */
    private final boolean identity;

    private MappingTable(boolean identity) {
        this.identity = identity;
    }

    /** Identity mappings for a runtime that is already Mojmap-named (no obfuscation). */
    public static MappingTable identity() {
        return new MappingTable(true);
    }

    /**
     * Parse a {@code client.txt} into an obfuscated table.
     *
     * @param keepMembersFor only parse member tables for these Mojmap classes
     *                       (class headers for every class are always recorded)
     */
    static MappingTable parse(Path clientTxt, Set<String> keepMembersFor) throws IOException {
        MappingTable table = new MappingTable(false);
        table.read(clientTxt, keepMembersFor);
        return table;
    }

    /** The number of class headers recorded (for logging). */
    int classCount() {
        return classObf.size();
    }

    // --- Parsing -----------------------------------------------------------

    private void read(Path file, Set<String> keepMembersFor) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            ClassEntry current = null;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                if (line.charAt(0) != ' ' && line.charAt(0) != '\t') {
                    current = parseClassHeader(line, keepMembersFor);
                } else if (current != null) {
                    parseMember(line.trim(), current);
                }
            }
        }
    }

    /** Returns the member table to fill if this class is wanted, else null. */
    private ClassEntry parseClassHeader(String line, Set<String> keepMembersFor) {
        int arrow = line.indexOf(" -> ");
        if (arrow < 0 || !line.endsWith(":")) {
            return null;
        }
        String moj = line.substring(0, arrow);
        String obf = line.substring(arrow + 4, line.length() - 1);
        classObf.put(moj, obf);
        if (keepMembersFor.contains(moj)) {
            ClassEntry entry = new ClassEntry();
            members.put(moj, entry);
            return entry;
        }
        return null;
    }

    private void parseMember(String line, ClassEntry entry) {
        int arrow = line.lastIndexOf(" -> ");
        if (arrow < 0) {
            return;
        }
        String obf = line.substring(arrow + 4);
        String decl = line.substring(0, arrow);
        // Strip the optional "start:end:" line-number prefix.
        int colon = decl.indexOf(':');
        if (colon >= 0) {
            int second = decl.indexOf(':', colon + 1);
            if (second >= 0) {
                decl = decl.substring(second + 1);
            }
        }
        int paren = decl.indexOf('(');
        if (paren < 0) {
            // Field: "<type> <name>"
            int space = decl.lastIndexOf(' ');
            if (space > 0) {
                entry.fields.put(decl.substring(space + 1), obf);
            }
        } else {
            // Method: "<rettype> <name>(<params>)"
            int nameStart = decl.lastIndexOf(' ', paren);
            String name = decl.substring(nameStart + 1, paren);
            String params = decl.substring(paren + 1, decl.indexOf(')'));
            String signature = name + "(" + params + ")";
            entry.methods.put(signature, obf);
            // Record the Mojmap return type: Fabric's MappingResolver keys methods by their FULL
            // descriptor, so the intermediary namespace must rebuild params + return before remapping.
            if (nameStart > 0) {
                entry.methodReturns.put(signature, decl.substring(0, nameStart).trim());
            }
        }
    }

    // --- Resolution --------------------------------------------------------

    @Override
    public String runtimeClass(String mojClass) {
        if (identity) {
            return mojClass;
        }
        String obf = classObf.get(mojClass);
        if (obf == null) {
            throw new IllegalStateException("unmapped class: " + mojClass);
        }
        return obf;
    }

    /** @param signature e.g. {@code "fill(int,int,int,int,int)"} (Mojmap types) */
    @Override
    public String runtimeMethod(String mojClass, String signature) {
        if (identity) {
            return methodName(signature);
        }
        ClassEntry entry = members.get(mojClass);
        String obf = entry == null ? null : entry.methods.get(signature);
        if (obf == null) {
            throw new IllegalStateException("unmapped method: " + mojClass + "#" + signature);
        }
        return obf;
    }

    @Override
    public String runtimeField(String mojClass, String fieldName) {
        if (identity) {
            return fieldName;
        }
        ClassEntry entry = members.get(mojClass);
        String obf = entry == null ? null : entry.fields.get(fieldName);
        if (obf == null) {
            throw new IllegalStateException("unmapped field: " + mojClass + "#" + fieldName);
        }
        return obf;
    }

    /**
     * The Mojmap return type recorded for a parsed method signature — e.g. {@code "void"} or
     * {@code "net.minecraft.client.gui.GuiGraphics"} — or throw if none was recorded. The
     * intermediary loader namespace uses it to rebuild the complete official method descriptor
     * (params plus return type), which Fabric's {@code MappingResolver} requires to remap a method.
     */
    public String mojReturnType(String mojClass, String signature) {
        ClassEntry entry = members.get(mojClass);
        String type = entry == null ? null : entry.methodReturns.get(signature);
        if (type == null) {
            throw new IllegalStateException("no recorded return type: " + mojClass + "#" + signature);
        }
        return type;
    }

    /** The bare method name from a {@code "name(params)"} Mojmap signature. */
    private static String methodName(String signature) {
        int paren = signature.indexOf('(');
        return paren < 0 ? signature : signature.substring(0, paren);
    }
}
