package com.mera.aistudio;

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

/** Settings. API keys and the token are encrypted with a key held by the Android Keystore. */
final class Store {
    private final SharedPreferences prefs;

    Store(Context c) { prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    String get(String k) { return prefs.getString(k, ""); }
    void put(String k, String v) { prefs.edit().putString(k, v.trim()).apply(); }
    int provider() { return prefs.getInt("provider", AiClient.GEMINI); }
    void setProvider(int p) { prefs.edit().putInt("provider", p).apply(); }
    boolean privateRepo() { return prefs.getBoolean("private", true); }
    void setPrivateRepo(boolean b) { prefs.edit().putBoolean("private", b).apply(); }

    AiClient client() {
        int p = provider();
        String model = get("model" + p);
        if (model.isEmpty() && p == AiClient.PUTER) model = "gpt-5.4-nano";
        if (model.isEmpty() && p == AiClient.POLLINATIONS) model = "openai-fast";
        return new AiClient(p, secret("key" + p), model, get("base" + p));
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias("aistudio")) {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder("aistudio",
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            g.generateKey();
        }
        return (SecretKey) ks.getKey("aistudio", null);
    }

    void putSecret(String name, String value) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] data = c.doFinal(value.trim().getBytes(StandardCharsets.UTF_8));
            put(name, Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(data, Base64.NO_WRAP));
        } catch (Exception e) {
            throw new IllegalStateException("Key सेव नहीं हुई", e);
        }
    }

    String secret(String name) {
        String[] parts = get(name).split(":");
        if (parts.length != 2) return "";
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
