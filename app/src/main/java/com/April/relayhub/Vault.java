package com.April.relayhub;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 凭据保护。
 *
 * 本机：Android Keystore 里的 AES-256-GCM 密钥（不可导出）加密 API Key / 面板令牌 / Cookie，
 * 落盘只写 {@code enc:v1:} 密文；换机或清数据后密钥不存在，解密失败按空值处理，不会崩。
 *
 * 备份：导出用用户自己设的密码（PBKDF2-HMAC-SHA256 12 万次 + AES-256-GCM）加密整份 JSON，
 * 换机导入只要记得密码就能恢复；忘记密码无法找回。
 */
public final class Vault {

    private static final String PREFIX = "enc:v1:";
    private static final String KS = "AndroidKeyStore";
    private static final String ALIAS = "relayhub-credentials-v1";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int TAG_BITS = 128;

    private static final String BACKUP_ENC = "pbkdf2-aesgcm-v1";
    private static final int BACKUP_ITER = 120000;
    private static final int BACKUP_SALT = 16;
    private static final int BACKUP_IV = 12;

    private Vault() {
    }

    // ------------------------------------------------------------ 本机字段

    /** 明文 → 密文；空值保持空，已是密文则原样返回。加密不可用时原样返回明文（绝不丢数据）。 */
    public static String seal(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        if (plain.startsWith(PREFIX)) return plain;
        try {
            Cipher c = Cipher.getInstance(TRANSFORM);
            // AndroidKeyStore 默认不允许调用方自带 IV：加密时不传 IV，用 Keystore 生成的（getIV）
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = c.getIV();
            if (iv == null || iv.length == 0) throw new IllegalStateException("no iv");
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[1 + iv.length + ct.length];
            all[0] = (byte) iv.length;
            System.arraycopy(iv, 0, all, 1, iv.length);
            System.arraycopy(ct, 0, all, 1 + iv.length, ct.length);
            String out = PREFIX + Base64.encodeToString(all, Base64.NO_WRAP);
            synchronized (CACHE) {
                CACHE.put(out, plain);
            }
            return out;
        } catch (Exception e) {
            // 关键：加密不可用时保留明文，宁可不加密也不能把凭据写成空
            android.util.Log.e("Vault", "seal failed: " + e, e);
            return plain;
        }
    }

    /** 本机能否正常加密：先做一次 seal → open 往返自检。 */
    public static boolean usable() {
        try {
            String probe = "probe-" + System.nanoTime();
            String sealed = seal(probe);
            if (!isSealed(sealed)) return false;
            return probe.equals(open(sealed));
        } catch (Exception e) {
            android.util.Log.e("Vault", "self-check failed: " + e, e);
            return false;
        }
    }

    /** 密文 → 明文；不是密文则原样返回（兼容旧版与导入的明文备份）。 */
    public static String open(String stored) {
        if (stored == null || stored.isEmpty()) return "";
        if (!stored.startsWith(PREFIX)) return stored;
        synchronized (CACHE) {
            String hit = CACHE.get(stored);
            if (hit != null) return hit;
        }
        String pt = decrypt(stored);
        if (!pt.isEmpty()) {
            synchronized (CACHE) {
                CACHE.put(stored, pt);
            }
        }
        return pt;
    }

    private static String decrypt(String stored) {
        try {
            byte[] all = Base64.decode(stored.substring(PREFIX.length()), Base64.NO_WRAP);
            if (all.length < 2) return "";
            int ivLen = all[0] & 0xFF;
            if (ivLen < 12 || ivLen > 16 || all.length <= 1 + ivLen) return "";
            Cipher c = Cipher.getInstance(TRANSFORM);
            c.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(TAG_BITS, all, 1, ivLen));
            byte[] pt = c.doFinal(all, 1 + ivLen, all.length - 1 - ivLen);
            return new String(pt, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // Keystore 密钥被清掉（换机恢复、撤销锁屏等）时无法解密，按空值处理
            return "";
        }
    }

    /** 解密结果小缓存：Keystore 单次解密是毫秒级，界面每秒重绘不能再走它。 */
    private static final java.util.LinkedHashMap<String, String> CACHE =
            new java.util.LinkedHashMap<String, String>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, String> e) {
                    return size() > 64;
                }
            };

    public static boolean isSealed(String v) {
        return v != null && v.startsWith(PREFIX);
    }

    /** 解密失败且确实是密文：用于提示用户重新填写。 */
    public static boolean lost(String stored) {
        return isSealed(stored) && open(stored).isEmpty();
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance(KS);
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            java.security.Key k = ks.getKey(ALIAS, null);
            if (k instanceof SecretKey) return (SecretKey) k;
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KS);
        kg.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build());
        return kg.generateKey();
    }

    // ------------------------------------------------------------ 备份

    /** 备份是否为本 App 的密码加密格式。 */
    public static boolean isEncryptedBackup(String text) {
        if (text == null) return false;
        try {
            JSONObject o = new JSONObject(text);
            return BACKUP_ENC.equals(o.optString("enc", ""));
        } catch (Exception e) {
            return false;
        }
    }

    /** 用密码加密整份备份 JSON；密码至少 6 位。 */
    public static String encryptBackup(String plain, String password) throws Exception {
        if (password == null || password.length() < 6) {
            throw new IllegalArgumentException("密码至少 6 位");
        }
        byte[] salt = new byte[BACKUP_SALT];
        byte[] iv = new byte[BACKUP_IV];
        SecureRandom r = new SecureRandom();
        r.nextBytes(salt);
        r.nextBytes(iv);
        SecretKey k = derive(password, salt);
        Cipher c = Cipher.getInstance(TRANSFORM);
        c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, iv));
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        JSONObject o = new JSONObject();
        o.put("app", "relayhub");
        o.put("enc", BACKUP_ENC);
        o.put("iter", BACKUP_ITER);
        o.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
        o.put("iv", Base64.encodeToString(iv, Base64.NO_WRAP));
        o.put("ct", Base64.encodeToString(ct, Base64.NO_WRAP));
        return o.toString(2);
    }

    /** 解密备份；密码不对或文件损坏抛异常。 */
    public static String decryptBackup(String text, String password) throws Exception {
        JSONObject o = new JSONObject(text);
        if (!BACKUP_ENC.equals(o.optString("enc", ""))) {
            throw new IllegalArgumentException("不是加密备份");
        }
        int iter = o.optInt("iter", BACKUP_ITER);
        if (iter < 10000 || iter > 2000000) iter = BACKUP_ITER;
        byte[] salt = Base64.decode(o.getString("salt"), Base64.NO_WRAP);
        byte[] iv = Base64.decode(o.getString("iv"), Base64.NO_WRAP);
        byte[] ct = Base64.decode(o.getString("ct"), Base64.NO_WRAP);
        SecretKey k = derive(password, salt, iter);
        Cipher c = Cipher.getInstance(TRANSFORM);
        c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(TAG_BITS, iv));
        byte[] pt = c.doFinal(ct);
        return new String(pt, StandardCharsets.UTF_8);
    }

    private static SecretKey derive(String password, byte[] salt) throws Exception {
        return derive(password, salt, BACKUP_ITER);
    }

    private static SecretKey derive(String password, byte[] salt, int iter) throws Exception {
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] raw = f.generateSecret(new PBEKeySpec(password.toCharArray(), salt, iter, 256))
                .getEncoded();
        return new SecretKeySpec(raw, "AES");
    }
}