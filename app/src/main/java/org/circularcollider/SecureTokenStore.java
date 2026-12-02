package org.circularcollider;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypt the device-local token using a non-exportable Android Keystore key. */
public final class SecureTokenStore {
    private static final String KEY_ALIAS = "circular_collider_access_token";
    private final SharedPreferences preferences;

    public SecureTokenStore(Context context) {
        preferences = context.getSharedPreferences("secure_configuration", Context.MODE_PRIVATE);
    }

    public static String normalise(String value) {
        String token = value.replaceFirst("^\\uFEFF", "").trim();
        if (token.isEmpty() || token.length() > 4096 || token.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))) {
            throw new IllegalArgumentException("Specify one token without internal spaces or line breaks.");
        }
        return token;
    }

    public boolean has_token() { return preferences.contains("encrypted_token"); }

    public void save(String value) throws GeneralSecurityException, IOException {
        String token = normalise(value);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] ciphertext = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        ByteBuffer payload = ByteBuffer.allocate(4 + iv.length + ciphertext.length);
        payload.putInt(iv.length).put(iv).put(ciphertext);
        if (!preferences.edit().putString("encrypted_token", Base64.encodeToString(payload.array(), Base64.NO_WRAP)).commit()) {
            throw new IOException("Cannot save token.");
        }
    }

    public String load() throws GeneralSecurityException, IOException {
        String encoded = preferences.getString("encrypted_token", null);
        if (encoded == null) { return null; }
        try {
            ByteBuffer payload = ByteBuffer.wrap(Base64.decode(encoded, Base64.NO_WRAP));
            if (payload.remaining() < 4) { throw new IllegalArgumentException(); }
            int iv_length = payload.getInt();
            if (iv_length != 12 || payload.remaining() < iv_length + 16) { throw new IllegalArgumentException(); }
            byte[] iv = new byte[iv_length];
            payload.get(iv);
            byte[] ciphertext = new byte[payload.remaining()];
            payload.get(ciphertext);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return normalise(new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException error) {
            throw new GeneralSecurityException("Stored token is unreadable.");
        }
    }

    public void clear() throws IOException {
        if (!preferences.edit().remove("encrypted_token").commit()) { throw new IOException("Cannot delete token."); }
    }

    private SecretKey key() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(KEY_ALIAS, null);
        if (existing instanceof SecretKey) { return (SecretKey) existing; }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }
}
