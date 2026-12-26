package io.github.guanxiangkai.jpa.plus.field.encrypt.hutool;

import io.github.guanxiangkai.jpa.plus.field.encrypt.enums.EncryptionAlgorithm;
import org.bouncycastle.jce.provider.BouncyCastleProvider;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;

/**
 * 确定性字段密文的公开枚举。AES 使用 JDK，SM4 需要运行时提供 bcprov-jdk18on。
 * 相同字段值产生相同密文。两种 SM4 标识均用于既有 ECB 格式，不适用于新字段。
 */
public enum HutoolEncryptAlgorithm implements EncryptionAlgorithm, HutoolBacked {
    /** SM4 ECB 字段格式。 */
    SM4_ECB,
    /** 历史名称。存储格式实际为 ECB，不可用于要求 CBC 的场景。 */
    SM4_CBC,
    /** AES CBC，IV 由字段密钥派生。 */
    AES_HUTOOL;

    private static final class SmProvider {
        static final java.security.Provider INSTANCE = new BouncyCastleProvider();
    }

    @Override
    public String algorithmName() {
        return this == AES_HUTOOL ? "AES" : "SM4";
    }

    @Override
    public String transformation() {
        return algorithmName() + (needsIv() ? "/CBC/PKCS5Padding" : "/ECB/PKCS5Padding");
    }

    @Override
    public boolean needsIv() {
        return this != SM4_ECB;
    }

    protected static byte[] deriveIv(byte[] keyBytes) {
        try {
            return Arrays.copyOf(MessageDigest.getInstance("SHA-256").digest(keyBytes), 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("缺少 SHA-256", e);
        }
    }

    @Override
    public String encryptBase64(String plainText, byte[] keyBytes) {
        byte[] encrypted = crypt(Cipher.ENCRYPT_MODE, plainText.getBytes(StandardCharsets.UTF_8), keyBytes);
        return Base64.getEncoder().encodeToString(encrypted);
    }

    @Override
    public String decryptStr(String cipherBase64, byte[] keyBytes) {
        byte[] decrypted = crypt(Cipher.DECRYPT_MODE, Base64.getDecoder().decode(cipherBase64), keyBytes);
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    private byte[] crypt(int mode, byte[] input, byte[] keyBytes) {
        try {
            var key = new SecretKeySpec(keyBytes, algorithmName());
            Cipher cipher;
            if (this == AES_HUTOOL) {
                cipher = Cipher.getInstance(transformation());
                cipher.init(mode, key, new IvParameterSpec(deriveIv(keyBytes)));
            } else {
                // 两种枚举的持久化字节相同，改写为 CBC 会破坏历史字段读取和等值查询。
                try {
                    cipher = Cipher.getInstance(SM4_ECB.transformation(), SmProvider.INSTANCE);
                } catch (NoClassDefFoundError missing) {
                    throw new IllegalStateException("SM4 需要 org.bouncycastle:bcprov-jdk18on", missing);
                }
                cipher.init(mode, key);
            }
            return cipher.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("字段加解密失败", e);
        }
    }
}
