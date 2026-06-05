package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.MemberRef;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

/**
 * The resolved result of binding a {@link com.loontail.network.agent.minecraft.version.VersionProfile}
 * against the running Minecraft's obfuscated classes: a lookup from each stable
 * {@link MemberRef} to its reflective handle, plus the set of {@link FeatureGroup}s
 * that resolved completely. {@code MinecraftBridge} reads members through here and
 * gates features on {@link #supports(Capability)}.
 *
 * <p>Produced by {@link MemberResolver}; immutable once built.
 */
public final class MinecraftBindings {

    private final Map<MemberRef, Object> members;
    private final EnumSet<FeatureGroup> readyGroups;

    MinecraftBindings(Map<MemberRef, Object> members, EnumSet<FeatureGroup> readyGroups) {
        this.members = new EnumMap<>(members);
        this.readyGroups = EnumSet.copyOf(readyGroups);
    }

    /**
     * Test-only factory that builds bindings from prebuilt handles and a ready-group
     * set, bypassing reflective resolution. The map and set are copied so the result
     * is immutable: mutating either input afterwards does not affect the bindings.
     * Production binds via {@link MemberResolver#resolve} only.
     */
    static MinecraftBindings of(Map<MemberRef, Object> handles, EnumSet<FeatureGroup> readyGroups) {
        return new MinecraftBindings(handles, readyGroups);
    }

    /** Whether the version provides {@code capability} (its binding group resolved). */
    public boolean supports(Capability capability) {
        return readyGroups.contains(capability.requiredGroup());
    }

    /**
     * Whether {@code ref} resolved on the running version. Lets the bridge pick between
     * two era-specific bindings of the same operation (e.g. the {@code RenderPipeline}
     * blit vs the older {@code Function} blit) without a separate version check.
     */
    public boolean has(MemberRef ref) {
        return members.containsKey(ref);
    }

    public Class<?> type(MemberRef ref) {
        return (Class<?>) require(ref);
    }

    public Method method(MemberRef ref) {
        return (Method) require(ref);
    }

    public Field field(MemberRef ref) {
        return (Field) require(ref);
    }

    public Constructor<?> constructor(MemberRef ref) {
        return (Constructor<?>) require(ref);
    }

    private Object require(MemberRef ref) {
        Object member = members.get(ref);
        if (member == null) {
            throw new IllegalStateException("unbound Minecraft member: " + ref);
        }
        return member;
    }
}
