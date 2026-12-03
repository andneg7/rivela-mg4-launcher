package com.mg4.launcher.svc;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 1.0.1.112: valori segreti (token e chiave ABRP) cifrati con una chiave AES-GCM dell'Android Keystore, che non esce
 * mai dal Keystore. Nelle preferenze resta solo «iv + testo cifrato» in Base64. Al posto di EncryptedSharedPreferences,
 * che richiederebbe AndroidX (il progetto si compila senza librerie esterne).
 */
public final class SecretStore {
    private static final String ALIAS = "mg4-segreti";
    private static final String PREFS = "mg4launcher";

    private SecretStore() { }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    public static synchronized void put(Context c, String name, String value) {
        try {
            if (value == null || value.isEmpty()) {
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("seg." + name).apply();
                return;
            }
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = ci.getIV(), ct = ci.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length + 1];
            all[0] = (byte) iv.length;
            System.arraycopy(iv, 0, all, 1, iv.length);
            System.arraycopy(ct, 0, all, 1 + iv.length, ct.length);
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("seg." + name, Base64.encodeToString(all, Base64.NO_WRAP)).apply();
        } catch (Exception e) {
            Diag.error("segreti", name + ": " + e.getClass().getSimpleName());   // mai il valore
        }
    }

    /** "" se non c'è o non si decifra. */
    public static synchronized String get(Context c, String name) {
        String s = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("seg." + name, null);
        if (s == null) return "";
        try {
            byte[] all = Base64.decode(s, Base64.NO_WRAP);
            int n = all[0];
            Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
            ci.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 1, n));
            return new String(ci.doFinal(all, 1 + n, all.length - 1 - n), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Diag.error("segreti", name + ": " + e.getClass().getSimpleName());
            return "";
        }
    }

    /** Versione da mostrare: pallini e le ultime 4 lettere. */
    public static String masked(String v) {
        if (v == null || v.isEmpty()) return "";
        return "••••••••" + (v.length() > 4 ? v.substring(v.length() - 4) : "");
    }
}
