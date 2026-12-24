package com.otogarment.otomail;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Password encrypted with an Android Keystore AES-GCM key; never leaves the phone. */
final class CredStore {
    private static final String PREFS = "otomail";
    private static final String KEY_ALIAS = "otomail_cred_key";

    static void save(Context ctx, String username, String password) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
        prefs(ctx).edit()
                .putString("username", username)
                .putString("pw_iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString("pw_ct", Base64.encodeToString(ct, Base64.NO_WRAP))
                .apply();
    }

    static String username(Context ctx) {
        return prefs(ctx).getString("username", "");
    }

    static String password(Context ctx) {
        try {
            String iv = prefs(ctx).getString("pw_iv", null);
            String ct = prefs(ctx).getString("pw_ct", null);
            if (iv == null || ct == null) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(ct, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean hasCredentials(Context ctx) {
        return !username(ctx).isEmpty() && password(ctx) != null;
    }

    static void clear(Context ctx) {
        prefs(ctx).edit().remove("username").remove("pw_iv").remove("pw_ct").apply();
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return (SecretKey) ks.getKey(KEY_ALIAS, null);
        }
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }
}
