package com.winlator.aidiag;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Stores the user's own API key encrypted with an Android Keystore AES-GCM key.
 * The ciphertext lives in noBackupFilesDir so it is not part of system backup.
 * The key is never written to logs, preferences or diagnostic packages.
 */
public abstract class AiKeys {
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String ALIAS = "winlator_ai_diag_v1";
    private static final String FILE_NAME = "ai_diag_key.bin";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private static File getFile(Context context) {
        return new File(context.getNoBackupFilesDir(), FILE_NAME);
    }

    public static boolean hasKey(Context context) {
        File file = getFile(context);
        return file.isFile() && file.length() > 0;
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE);
        keyStore.load(null);
        if (keyStore.containsAlias(ALIAS)) {
            return (SecretKey)keyStore.getKey(ALIAS, null);
        }

        KeyGenerator keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .build();
        keyGenerator.init(spec);
        return keyGenerator.generateKey();
    }

    public static void store(Context context, String apiKey) throws Exception {
        if (apiKey == null || apiKey.trim().isEmpty()) throw new IllegalArgumentException("empty key");
        SecretKey key = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(apiKey.trim().getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(bytes);
        output.writeInt(iv.length);
        output.write(iv);
        output.write(encrypted);
        output.flush();

        File file = getFile(context);
        File temp = new File(file.getParentFile(), file.getName()+".tmp");
        try (FileOutputStream stream = new FileOutputStream(temp)) {
            stream.write(bytes.toByteArray());
        }
        if (!temp.renameTo(file)) {
            try (FileOutputStream stream = new FileOutputStream(file)) {
                stream.write(bytes.toByteArray());
            }
            temp.delete();
        }
    }

    public static String load(Context context) throws Exception {
        File file = getFile(context);
        if (!file.isFile()) return null;

        byte[] data;
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) != -1) bytes.write(buffer, 0, count);
            data = bytes.toByteArray();
        }
        if (data.length < 4) return null;

        DataInputStream input = new DataInputStream(new java.io.ByteArrayInputStream(data));
        int ivLength = input.readInt();
        if (ivLength <= 0 || ivLength > 64 || ivLength + 4 > data.length) return null;
        byte[] iv = new byte[ivLength];
        input.readFully(iv);
        byte[] encrypted = new byte[data.length - 4 - ivLength];
        input.readFully(encrypted);

        SecretKey key = getOrCreateKey();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }

    public static void clear(Context context) {
        getFile(context).delete();
    }
}
