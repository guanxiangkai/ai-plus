package io.github.guanxiangkai.jpa.plus.field.encrypt.hutool;

import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HutoolEncryptAlgorithmTest {
    private static final byte[] KEY = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesPersistedFieldBytesAcrossBlockBoundary() {
        String sm4 = "mz1h13CyoV5TiPGnw1XHtxq09YkwodBvMwsE0jOWmDw=";
        verify(HutoolEncryptAlgorithm.SM4_ECB, sm4);
        verify(HutoolEncryptAlgorithm.SM4_CBC, sm4);
        verify(HutoolEncryptAlgorithm.AES_HUTOOL, "BpYJyvauFUeVhpQA5ztK6uYRWJAlyNR6sdbrvnGOGIQ=");
    }

    @Test
    void aesWorksWithOnlyJdkAndFieldClasses() throws Exception {
        Class<?> algorithm = HutoolEncryptAlgorithm.class;
        URL classes = algorithm.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[]{classes}, ClassLoader.getPlatformClassLoader())) {
            Class<?> type = loader.loadClass(algorithm.getName());
            Object aes = type.getField("AES_HUTOOL").get(null);
            assertEquals("7HcwVWuWB75I8gikTadqtw==",
                    type.getMethod("encryptBase64", String.class, byte[].class).invoke(aes, "fixture", KEY));
        }
    }

    private void verify(HutoolEncryptAlgorithm algorithm, String expected) {
        String text = "x".repeat(31);
        assertEquals(expected, algorithm.encryptBase64(text, KEY));
        assertEquals(text, algorithm.decryptStr(expected, KEY));
        String unicode = "字段中文";
        assertEquals(unicode, algorithm.decryptStr(algorithm.encryptBase64(unicode, KEY), KEY));
        assertThrows(IllegalArgumentException.class, () -> algorithm.decryptStr("AA==", KEY));
    }
}
