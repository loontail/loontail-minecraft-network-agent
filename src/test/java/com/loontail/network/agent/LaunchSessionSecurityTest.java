package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

/**
 * Converts the load-bearing "the Minecraft access token is never read" guarantee from prose
 * into a regression-protected invariant: a full, realistic client command (including
 * {@code --accessToken}/{@code --xuid}/{@code --clientId}) must leave none of those secrets
 * in any parsed {@code Result} field, while the safe args (uuid/username/version) are read.
 */
class LaunchSessionSecurityTest {

    @Test
    void parsedResultNeverCarriesTheAccessTokenOrSecrets() {
        String saved = System.getProperty("sun.java.command");
        try {
            System.setProperty("sun.java.command",
                    "net.minecraft.client.main.Main --username Steve "
                            + "--uuid 069a79f444e94726a5befca90e38aaf5 --version 1.21.4 "
                            + "--accessToken SECRETTOKEN123 --userType msa "
                            + "--xuid XUID987 --clientId CLIENT654 --gameDir C:\\mc");

            LaunchSession.Result result = LaunchSession.read();
            String[] secrets = {"SECRETTOKEN123", "XUID987", "CLIENT654"};
            String[] fields = {
                    String.valueOf(result.gameDir()),
                    String.valueOf(result.minecraftVersion()),
                    String.valueOf(result.session() == null ? "" : result.session().minecraftUuid()),
                    String.valueOf(result.session() == null ? "" : result.session().username()),
                    String.valueOf(result.session() == null ? "" : result.session().accountType()),
            };
            for (String secret : secrets) {
                for (String field : fields) {
                    assertFalse(field.contains(secret),
                            "secret '" + secret + "' must not appear in a parsed field (was '" + field + "')");
                }
            }

            // The safe fields were still read.
            assertEquals("1.21.4", result.minecraftVersion(), "version is read");
            assertEquals("Steve", result.session().username(), "username is read");
            assertNotNull(result.session().minecraftUuid(), "uuid is read");
        } finally {
            if (saved == null) {
                System.clearProperty("sun.java.command");
            } else {
                System.setProperty("sun.java.command", saved);
            }
        }
    }
}
