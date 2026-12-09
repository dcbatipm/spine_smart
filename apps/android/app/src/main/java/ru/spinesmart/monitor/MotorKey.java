package ru.spinesmart.monitor;

import android.security.keystore.KeyProperties;
import android.security.keystore.KeyProtection;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

final class MotorKey {
    private static final String ALIAS = "spinesmart-motor";

    private static KeyStore store() throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        return keyStore;
    }

    private static String alias(String device) {
        return DeviceSelection.ORIGINAL.equals(device) ? ALIAS : ALIAS + "-" + device;
    }

    static SecretKey get(String device) throws GeneralSecurityException, IOException {
        return (SecretKey)store().getKey(alias(device), null);
    }

    static void save(String device, String code) throws GeneralSecurityException, IOException {
        if (!code.matches("[a-fA-F0-9]{64}")) throw new IllegalArgumentException("Invalid code");
        byte[] key = new byte[32];
        try {
            for (int i = 0; i < key.length; i++) key[i] = (byte)Integer.parseInt(code.substring(2*i, 2*i+2), 16);
            store().setEntry(alias(device), new KeyStore.SecretKeyEntry(new SecretKeySpec(key, "HmacSHA256")),
                    new KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
                            .setDigests(KeyProperties.DIGEST_SHA256).build());
        } finally {
            Arrays.fill(key, (byte)0);
        }
    }
}
