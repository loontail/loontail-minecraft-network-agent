package com.loontail.network.agent.minecraft;

import java.nio.file.Path;

/**
 * Why a version's mapping table is (or is not) usable. Replaces the old boolean
 * "identity" sentinel so that "no official mappings, deobfuscated runtime" is no
 * longer conflated with "the mappings could not be obtained" (a missing-metadata,
 * download, or parse failure). Only {@link Obfuscated} and {@link IdentityRuntime}
 * are usable; the three failure variants force safe-mode (in-game UI disabled) and
 * are never treated as identity.
 */
public sealed interface MappingSource {

    /** Official ProGuard mappings located; the table is parsed from this file. */
    record Obfuscated(Path clientTxt) implements MappingSource {
        @Override
        public String describe() {
            return "OBFUSCATED (" + clientTxt + ")";
        }
    }

    /**
     * A deobfuscated runtime that already ships Mojmap names. Chosen only for the
     * calendar-versioned era (&ge; 26.1), where Mojang publishes no client_mappings
     * by design — never inferred from a missing file on an obfuscated version.
     */
    record IdentityRuntime(String version) implements MappingSource {
        @Override
        public String describe() {
            return "IDENTITY_RUNTIME (deobfuscated " + version + ")";
        }
    }

    /** No game directory or no version metadata: nothing to load. */
    record MissingMetadata(String detail) implements MappingSource {
        @Override
        public String describe() {
            return "MISSING_METADATA (" + detail + ")";
        }
    }

    /** The mappings download failed (threw or returned non-200). */
    record DownloadFailed(String detail) implements MappingSource {
        @Override
        public String describe() {
            return "DOWNLOAD_FAILED (" + detail + ")";
        }
    }

    /** client.txt (or the version metadata) was present but could not be read/parsed. */
    record ParseFailed(String detail) implements MappingSource {
        @Override
        public String describe() {
            return "PARSE_FAILED (" + detail + ")";
        }
    }

    /** True when this source yields a usable mapping table (obfuscated table or identity). */
    default boolean usable() {
        return this instanceof Obfuscated || this instanceof IdentityRuntime;
    }

    /** A short human-readable description for logs and the verifier. */
    String describe();
}
