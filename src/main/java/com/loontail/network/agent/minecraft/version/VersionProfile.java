package com.loontail.network.agent.minecraft.version;

import java.util.List;
import java.util.Set;

/**
 * The single seam where Minecraft-version differences live. A profile declares the
 * range of versions it understands and, for that range, supplies:
 *
 * <ul>
 *   <li>{@link #bindings()} — the concrete class/method/field/constructor each
 *       stable {@link MemberRef} maps to (names + Mojmap signatures);</li>
 *   <li>{@link #hooks()} — the methods to instrument so the panel draws and the
 *       client tick is observed.</li>
 * </ul>
 *
 * Everything else in the agent — the reflective {@code MinecraftBridge}, the
 * {@code ScreenTransformer}, the UI — is written against the stable keys and never
 * mentions a version. <strong>Supporting a new Minecraft version is therefore
 * additive: write one profile and register it in {@link VersionProfiles}.</strong>
 *
 * <h2>How to add a version</h2>
 * <ol>
 *   <li>If the target shares all signatures with an existing profile (the common
 *       case for a new patch), just widen that profile's {@link #supports} range —
 *       no new class.</li>
 *   <li>If a handful of signatures drifted (e.g. a method gained a parameter),
 *       copy the nearest profile, adjust only the changed {@link MemberBinding}s
 *       and {@link HookSpec}s, and narrow both profiles' ranges so each owns its
 *       window.</li>
 *   <li>If a structurally new API appeared (e.g. pre-1.20 {@code PoseStack}
 *       instead of {@code GuiGraphics}, or pre-1.19.4 {@code Button} constructors
 *       instead of the builder), bind the equivalent members to the same keys; a
 *       new key is only needed for a capability that did not exist before.</li>
 * </ol>
 * A profile that resolves cleanly but whose {@link FeatureGroup#CORE} members
 * cannot bind on the live classes makes the agent fall back to logging-only — it
 * never opens a window and never crashes the game.
 */
// why: intentionally an OPEN (non-sealed) interface — supporting a new Minecraft version is
// add a profile + register it in VersionProfiles, nothing more (D-addprofile, ADR-0021).
// Sealing would force a `permits` edit for every new version, breaking add-a-profile-only.
public interface VersionProfile {

    /** A short identifier for logs (e.g. {@code "modern-1.20.2+"}). */
    String id();

    /** Whether this profile claims to support {@code version}. */
    boolean supports(McVersion version);

    /** The full binding table for this version, keyed by stable {@link MemberRef}. */
    List<MemberBinding> bindings();

    /** The methods to instrument for the in-game UI and the client tick. */
    List<HookSpec> hooks();

    /**
     * Mojmap classes whose member tables must be parsed from the mappings. Derived
     * from {@link #bindings()}: every method and field binding contributes its
     * owner. (Class and constructor bindings need only the class header, which is
     * always parsed.)
     */
    default Set<String> mappedClasses() {
        java.util.Set<String> classes = new java.util.HashSet<>();
        for (MemberBinding binding : bindings()) {
            if (binding.kind() == MemberKind.METHOD || binding.kind() == MemberKind.FIELD) {
                classes.add(binding.ownerMojClass());
            }
        }
        for (HookSpec hook : hooks()) {
            classes.add(hook.declaringClass());
        }
        return classes;
    }
}
