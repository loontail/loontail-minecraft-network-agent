package com.loontail.network.agent;

import com.loontail.network.core.model.MinecraftSessionData;

import java.util.Locale;
import java.util.UUID;

/**
 * Reads the safe subset of the Minecraft session from the JVM launch arguments,
 * the agent-native replacement for the Fabric {@code FabricSessionReader}.
 *
 * <p>Minecraft is launched as {@code net.minecraft.client.main.Main --username X
 * --uuid Y --version Z --accessToken ... --userType ...}. We parse only
 * {@code --username}, {@code --uuid}, {@code --version} and {@code --userType}.
 *
 * <p><strong>Security:</strong> the command line also contains
 * {@code --accessToken} (the Minecraft access token) and {@code --xuid} /
 * {@code --clientId}. Those are deliberately never read into any field and never
 * logged. Only UUID, username, account type and the game version leave this class.
 */
public final class LaunchSession {

    /** The parsed result; any field may be {@code null} if not present yet. */
    public record Result(MinecraftSessionData session, String minecraftVersion, String gameDir) {
        public boolean hasIdentity() {
            return session != null && session.minecraftUuid() != null;
        }
    }

    private LaunchSession() {
    }

    public static Result read() {
        String command = System.getProperty("sun.java.command");
        if (command == null || command.isBlank()) {
            return new Result(null, null, null);
        }
        // Tokenise on whitespace. username/uuid/version/userType never contain spaces,
        // but gameDir does on Windows (e.g. C:\Users\John Doe\.minecraft), and
        // sun.java.command is unquoted — so gameDir is rejoined greedily up to the next flag.
        String[] tokens = command.trim().split("\\s+");
        String username = null;
        String uuid = null;
        String version = null;
        String userType = null;
        String gameDir = null;
        for (int i = 0; i + 1 < tokens.length; i++) {
            switch (tokens[i]) {
                case "--username" -> username = value(tokens, i + 1);
                case "--uuid" -> uuid = value(tokens, i + 1);
                case "--version" -> version = value(tokens, i + 1);
                case "--userType" -> userType = value(tokens, i + 1);
                case "--gameDir" -> gameDir = joinUntilNextFlag(tokens, i + 1);
                default -> {
                    // Ignore everything else — crucially --accessToken/--xuid/--clientId.
                }
            }
        }

        String uuidString = normalizeUuid(uuid);
        String accountType = userType == null ? null : userType.toLowerCase(Locale.ROOT);
        MinecraftSessionData session = (uuidString == null && username == null)
                ? null
                : new MinecraftSessionData(uuidString, username, accountType);
        return new Result(session, blankToNull(version), blankToNull(gameDir));
    }

    /**
     * The value token at {@code index}, unless it is itself a {@code --flag} — a missing value
     * (e.g. {@code --username --uuid 069a…}) must not capture the following flag as the value
     * (audit agent-config#25). Returns {@code null} in that case.
     */
    private static String value(String[] tokens, int index) {
        String token = tokens[index];
        return token.startsWith("--") ? null : token;
    }

    /**
     * Rejoin the tokens of a value that may contain spaces (the game directory),
     * starting at {@code start} and stopping at the next {@code --flag}. Returns
     * {@code null} if there is no value.
     */
    private static String joinUntilNextFlag(String[] tokens, int start) {
        StringBuilder value = new StringBuilder();
        for (int i = start; i < tokens.length && !tokens[i].startsWith("--"); i++) {
            if (value.length() > 0) {
                value.append(' ');
            }
            value.append(tokens[i]);
        }
        return value.length() == 0 ? null : value.toString();
    }

    /**
     * Minecraft passes the UUID undashed (32 hex chars). Normalise it to the dashed canonical
     * form the service expects (matching the Fabric reader, which sent {@code UUID#toString()}).
     * Returns {@code null} when blank OR unparseable, so a malformed {@code --uuid} never becomes
     * a non-null identity — {@code hasIdentity()} stays false and bootstrap is deferred rather
     * than sending an invalid identity to the service (audit agent-config#23).
     */
    private static String normalizeUuid(String raw) {
        String value = blankToNull(raw);
        if (value == null) {
            return null;
        }
        if (value.length() == 32 && value.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
            String dashed = value.replaceFirst(
                    "(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{12})",
                    "$1-$2-$3-$4-$5");
            try {
                return UUID.fromString(dashed).toString();
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
