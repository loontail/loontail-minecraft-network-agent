package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * Parsing of the safe launch args: an undashed 32-hex {@code --uuid} normalizes to the dashed
 * canonical form, an already-dashed uuid is unchanged, a {@code --gameDir} containing spaces (the
 * common Windows {@code C:\Users\John Doe\.minecraft}) is rejoined in full rather than truncated,
 * a malformed {@code --uuid} yields no identity (never a non-null invalid one), and a value flag
 * whose next token is itself a flag does not capture that flag as the value.
 */
class LaunchSessionParseTest {

    @Test
    void parsesSafeLaunchArgsAndNormalizesUuids() {
        String saved = System.getProperty("sun.java.command");
        try {
            LaunchSession.Result undashed = read(
                    "Main --uuid 069a79f444e94726a5befca90e38aaf5 --version 1.21.4");
            assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", undashed.session().minecraftUuid(),
                    "undashed 32-hex uuid -> dashed canonical");

            LaunchSession.Result dashed = read(
                    "Main --uuid 069a79f4-44e9-4726-a5be-fca90e38aaf5 --version 1.21.4");
            assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", dashed.session().minecraftUuid(),
                    "already-dashed uuid is unchanged");

            LaunchSession.Result spaced = read(
                    "Main --gameDir C:\\Users\\John Doe\\.minecraft --width 925 --height 530");
            assertEquals("C:\\Users\\John Doe\\.minecraft", spaced.gameDir(),
                    "gameDir with spaces is rejoined, not truncated");

            // A malformed uuid must NOT become a non-null identity (audit agent-config#23): the
            // normalized uuid is null, so hasIdentity() is false and bootstrap is deferred.
            LaunchSession.Result badUuid = read(
                    "Main --username Steve --uuid not-a-uuid --version 1.21.4");
            assertFalse(badUuid.hasIdentity(), "a malformed --uuid yields no identity");
            assertNull(badUuid.session().minecraftUuid(), "the malformed uuid is dropped, not forwarded");
            assertEquals("Steve", badUuid.session().username(), "the valid username is still read");

            // A value flag immediately followed by another flag must not swallow that flag as its
            // value (audit agent-config#25): --username --uuid X stores no username, not "--uuid".
            LaunchSession.Result missingValue = read(
                    "Main --username --uuid 069a79f444e94726a5befca90e38aaf5 --version 1.21.4");
            assertNull(missingValue.session().username(),
                    "--username with a flag as its next token captures no username");
            assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", missingValue.session().minecraftUuid(),
                    "the following --uuid is still parsed as the uuid, not consumed as the username");
        } finally {
            if (saved == null) {
                System.clearProperty("sun.java.command");
            } else {
                System.setProperty("sun.java.command", saved);
            }
        }
    }

    private static LaunchSession.Result read(String command) {
        System.setProperty("sun.java.command", command);
        return LaunchSession.read();
    }
}
