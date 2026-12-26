package io.github.guanxiangkai.jpa.plus.field.encrypt.hutool;

/** 提供字段加解密和 Base64 存储编码的算法契约。 */
public interface HutoolBacked {

    /**
     * 加密并返回 Base64 密文。
     *
     * @param plainText 明文字符串
     * @param keyBytes  原始密钥字节（已由 EncryptFieldHandler 按算法要求填充/截断至正确长度）
     * @return Base64 编码的密文
     */
    String encryptBase64(String plainText, byte[] keyBytes);

    /**
     * 解密 Base64 密文并返回明文。
     *
     * @param cipherBase64 Base64 编码的密文
     * @param keyBytes     原始密钥字节
     * @return 解密后的明文字符串
     */
    String decryptStr(String cipherBase64, byte[] keyBytes);
}

