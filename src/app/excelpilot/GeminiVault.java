package app.excelpilot;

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

/** Three explicitly selected slots, encrypted with a device-local Android Keystore key. */
final class GeminiVault {
    private static final String ALIAS = "app.excelpilot.gemini.v1";
    private final SharedPreferences prefs;
    GeminiVault(Context ctx) { prefs = ctx.getSharedPreferences("gemini.keys", Context.MODE_PRIVATE); }
    int active() { return prefs.getInt("active", 0); }
    String model() { return prefs.getString("model", "gemini-flash-latest"); }
    boolean has(int slot) { return prefs.contains("slot" + slot); }
    void forget(int slot) { prefs.edit().remove("slot" + slot).apply(); }
    void save(int slot, String key, String model) throws Exception {
        SharedPreferences.Editor editor = prefs.edit();
        if (!key.isEmpty()) {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, master()); cipher.updateAAD(new byte[]{(byte) slot});
            editor.putString("slot" + slot, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(cipher.doFinal(key.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP));
        }
        if (!editor.putInt("active", slot).putString("model", model).commit()) throw new IllegalStateException("Could not save key settings.");
    }
    String unlock(int slot) throws Exception {
        String[] parts = prefs.getString("slot" + slot, "").split(":", 2);
        if (parts.length != 2) throw new IllegalStateException("No key in the selected slot.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, master(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        cipher.updateAAD(new byte[]{(byte)slot});
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
    private static SecretKey master() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key != null) return key;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
}
