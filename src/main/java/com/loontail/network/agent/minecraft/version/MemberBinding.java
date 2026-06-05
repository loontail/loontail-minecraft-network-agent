package com.loontail.network.agent.minecraft.version;

/**
 * One version-specific binding: it ties a stable {@link MemberRef} to the concrete
 * Minecraft member (by Mojmap owner class and signature) for a particular version,
 * and records which {@link FeatureGroup} it belongs to.
 *
 * @param ref          the stable key the bridge looks the member up by
 * @param group        the feature this member belongs to (degrades together)
 * @param kind         class / method / field / constructor
 * @param ownerMojClass the Mojmap class that declares the member (the bridge walks
 *                      up the runtime hierarchy from here, so a method inherited
 *                      from a superclass may name either the declaring superclass
 *                      or a concrete subtype)
 * @param signature    Mojmap signature: {@code "name(type,...)"} for a method,
 *                      {@code "<init>(type,...)"} for a constructor, the bare field
 *                      name for a field, ignored for a class
 * @param mapped       whether {@code signature}'s member name is obfuscated and
 *                      must be translated through the mappings; {@code false} for
 *                      members whose name is stable across obfuscation (e.g.
 *                      {@code Executor.execute}, inherited from the JDK)
 */
public record MemberBinding(MemberRef ref, FeatureGroup group, MemberKind kind,
                            String ownerMojClass, String signature, boolean mapped) {

    public static MemberBinding clazz(MemberRef ref, FeatureGroup group, String ownerMojClass) {
        return new MemberBinding(ref, group, MemberKind.CLASS, ownerMojClass, "", true);
    }

    public static MemberBinding method(MemberRef ref, FeatureGroup group, String ownerMojClass,
                                       String signature) {
        return new MemberBinding(ref, group, MemberKind.METHOD, ownerMojClass, signature, true);
    }

    /** A method whose name survives obfuscation (looked up literally, not mapped). */
    public static MemberBinding unmappedMethod(MemberRef ref, FeatureGroup group, String ownerMojClass,
                                               String signature) {
        return new MemberBinding(ref, group, MemberKind.METHOD, ownerMojClass, signature, false);
    }

    public static MemberBinding field(MemberRef ref, FeatureGroup group, String ownerMojClass,
                                      String fieldName) {
        return new MemberBinding(ref, group, MemberKind.FIELD, ownerMojClass, fieldName, true);
    }

    /** A field whose name survives obfuscation (looked up literally, not mapped). */
    public static MemberBinding unmappedField(MemberRef ref, FeatureGroup group, String ownerMojClass,
                                              String fieldName) {
        return new MemberBinding(ref, group, MemberKind.FIELD, ownerMojClass, fieldName, false);
    }

    public static MemberBinding constructor(MemberRef ref, FeatureGroup group, String ownerMojClass,
                                            String signature) {
        return new MemberBinding(ref, group, MemberKind.CONSTRUCTOR, ownerMojClass, signature, true);
    }
}
