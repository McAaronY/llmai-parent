package com.yangyun.llmai.common.crypto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import com.yangyun.llmai.common.config.AppProperties;

/**
 * AES-CBC 加解密工具（对应 Go internal/utils/enToDe.go）。
 *
 * <p>
 * <b>新格式</b>：key = SHA-256(KEY)，随机 16 字节 IV，输出 hex(IV ‖ ciphertext)。
 * </p>
 * <p>
 * <b>旧格式回退</b>（历史数据兼容）：直接以 KEY 原始字节（16/24/32 字节）作密钥， 取数据前 16 字节作 IV。解密时先试新格式、失败再回退旧格式——存量 bot token
 * 密文必须能解开。
 * </p>
 */
@Component
public class AesCipher {

    private static final int BLOCK = 16;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] derivedKey; // SHA-256(KEY)
    private final byte[] rawKey; // KEY 原始字节

    public AesCipher(AppProperties props) throws Exception {
        String keyEnv = props.getKey();
        if (keyEnv == null || keyEnv.isEmpty()) {
            throw new IllegalStateException("环境变量 KEY 未配置");
        }
        this.rawKey = keyEnv.getBytes(StandardCharsets.UTF_8);
        this.derivedKey = MessageDigest.getInstance("SHA-256").digest(this.rawKey);
    }

    /** 加密：PKCS7 填充 + 随机 IV，输出 hex(iv ‖ ciphertext)。 */
    public String encrypt(String plainText) {
        try {
            byte[] data = plainText.getBytes(StandardCharsets.UTF_8);
            byte[] padded = pkcs7Pad(data, BLOCK);
            byte[] iv = new byte[BLOCK];
            RANDOM.nextBytes(iv);

            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(derivedKey, "AES"),
                    new IvParameterSpec(iv));
            byte[] cipherText = cipher.doFinal(padded);

            byte[] out = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(cipherText, 0, out, iv.length, cipherText.length);
            return toHex(out);
        } catch (Exception e) {
            throw new IllegalStateException("加密失败: " + e.getMessage(), e);
        }
    }

    /** 解密：先按新格式尝试，失败回退旧格式（历史兼容）。 */
    public String decrypt(String hexString) {
        if (hexString == null || hexString.isEmpty()) {
            throw new IllegalArgumentException("密文为空");
        }
        byte[] all = fromHex(hexString);
        // 1) 新格式：前 16 字节为 IV
        try {
            if (all.length > BLOCK && all.length % BLOCK == 0) {
                byte[] iv = Arrays.copyOfRange(all, 0, BLOCK);
                byte[] cipherText = Arrays.copyOfRange(all, BLOCK, all.length);
                Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(derivedKey, "AES"),
                        new IvParameterSpec(iv));
                return new String(stripPkcs7(cipher.doFinal(cipherText)), StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) {
            // 回退旧格式
        }
        // 2) 旧格式：KEY 原始字节当密钥（16/24/32），前 16 字节作 IV
        int keyLen = rawKey.length;
        if (keyLen != 16 && keyLen != 24 && keyLen != 32) {
            throw new IllegalArgumentException("填充数据非法");
        }
        try {
            if (all.length <= BLOCK || all.length % BLOCK != 0) {
                throw new IllegalArgumentException("填充数据非法");
            }
            byte[] iv = Arrays.copyOfRange(all, 0, BLOCK);
            byte[] cipherText = Arrays.copyOfRange(all, BLOCK, all.length);
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(rawKey, "AES"),
                    new IvParameterSpec(iv));
            return new String(stripPkcs7(cipher.doFinal(cipherText)), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("填充数据非法", e);
        }
    }

    /** 手动 PKCS7 填充。 */
    private byte[] pkcs7Pad(byte[] data, int blockSize) {
        int pad = blockSize - (data.length % blockSize);
        byte[] out = Arrays.copyOf(data, data.length + pad);
        Arrays.fill(out, data.length, out.length, (byte) pad);
        return out;
    }

    /** 去 PKCS7 填充并校验（padding 值 >16 或 >总长 → 报错）。 */
    private byte[] stripPkcs7(byte[] data) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("密文为空");
        }
        int pad = data[data.length - 1] & 0xFF;
        if (pad <= 0 || pad > BLOCK || pad > data.length) {
            throw new IllegalArgumentException("填充数据非法");
        }
        for (int i = data.length - pad; i < data.length; i++) {
            if ((data[i] & 0xFF) != pad) {
                throw new IllegalArgumentException("填充数据非法");
            }
        }
        return Arrays.copyOfRange(data, 0, data.length - pad);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
        }
        return sb.toString();
    }

    private static byte[] fromHex(String s) {
        int len = s.length();
        if (len % 2 != 0) {
            throw new IllegalArgumentException("非法十六进制字符串");
        }
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(s.charAt(i), 16);
            int lo = Character.digit(s.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("非法十六进制字符串");
            }
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
