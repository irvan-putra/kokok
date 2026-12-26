package com.vanipy.kokok;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Cross-implementation vector: the envelope fixture was produced by tools/feed_write.py (Python Tink). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FeedCryptoTest {
    private static String fixture(String name) throws Exception {
        return new String(Files.readAllBytes(Paths.get("src/test/resources/" + name)), StandardCharsets.UTF_8);
    }

    @Test
    public void opensPythonProducedEnvelope() throws Exception {
        String out = FeedCrypto.openEnvelope(fixture("envelope.json"), fixture("sign-pub.json"),
                FeedCrypto.readJsonKeyset(fixture("app-priv.json")));
        FeedModel.Feed f = FeedModel.parse(out);
        assertEquals(1, f.rev);
        assertEquals(1, f.alarms.size());
        assertEquals("t-0001", f.alarms.get(0).id);
        assertEquals(1763598600000L, f.alarms.get(0).atMillis);
    }

    @Test
    public void refusesAnEnvelopeFromANewerFormat() throws Exception {
        // The version is checked before anything is decrypted, so a feed written for a newer
        // envelope shape cannot be read as if it were this one.
        try {
            FeedCrypto.openEnvelope("{\"v\":999,\"kid\":\"x\",\"enc\":\"\",\"sig\":\"\"}",
                    fixture("sign-pub.json"), FeedCrypto.readJsonKeyset(fixture("app-priv.json")));
            fail("an envelope from a newer format must not open");
        } catch (GeneralSecurityException expected) {
            assertEquals("unsupported envelope version", expected.getMessage());
        }
    }

    @Test
    public void rejectsTamperedCiphertext() throws Exception {
        String env = fixture("envelope.json");
        // flip a byte inside the base64 ciphertext payload
        int i = env.indexOf("\"enc\":\"") + 7;
        char[] chars = env.toCharArray();
        chars[i + 10] = chars[i + 10] == 'A' ? 'B' : 'A';
        String bad = new String(chars);
        try {
            FeedCrypto.openEnvelope(bad, fixture("sign-pub.json"),
                    FeedCrypto.readJsonKeyset(fixture("app-priv.json")));
            fail("tampered envelope must not open");
        } catch (GeneralSecurityException expected) {
            assertTrue(true);
        }
    }

    @Test
    public void rejectsBadSignature() throws Exception {
        String env = fixture("envelope.json");
        int i = env.indexOf("\"sig\":\"") + 7;
        char[] chars = env.toCharArray();
        chars[i + 20] = chars[i + 20] == 'A' ? 'C' : 'A';
        String bad = new String(chars);
        try {
            FeedCrypto.openEnvelope(bad, fixture("sign-pub.json"),
                    FeedCrypto.readJsonKeyset(fixture("app-priv.json")));
            fail("bad signature must not open");
        } catch (GeneralSecurityException expected) {
            assertTrue(true);
        }
    }

    @Test
    public void rejectsWrongOrMissingPublisherKeyId() throws Exception {
        org.json.JSONObject env = new org.json.JSONObject(fixture("envelope.json"));
        for (String kid : new String[]{"", "wrong-publisher"}) {
            env.put("kid", kid);
            try {
                FeedCrypto.openEnvelope(env.toString(), fixture("sign-pub.json"),
                        FeedCrypto.readJsonKeyset(fixture("app-priv.json")));
                fail("wrong key id must fail closed");
            } catch (GeneralSecurityException expected) {
                assertTrue(expected.getMessage().contains("key id"));
            }
        }
        env.remove("kid");
        try {
            FeedCrypto.openEnvelope(env.toString(), fixture("sign-pub.json"),
                    FeedCrypto.readJsonKeyset(fixture("app-priv.json")));
            fail("missing key id must fail closed");
        } catch (GeneralSecurityException expected) {
            assertTrue(true);
        }
    }
}
