package com.antigem.streamx;

import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class SecurityStore {
    private static final String TAG = "StreamXSecurity";
    private static final String KEY_ALIAS = "streamx_local_master_v1";
    private static final String PREFIX = "enc1:";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private SecurityStore() {
    }

    private static synchronized SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        kg.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return kg.generateKey();
    }

    public static String seal(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return "";
        }
        if (plaintext.startsWith(PREFIX)) {
            return plaintext;
        }
        try {
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return PREFIX
                    + Base64.encodeToString(iv, Base64.NO_WRAP)
                    + ":"
                    + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Throwable t) {
            Log.w(TAG, "Keystore seal unavailable: " + t.getMessage());
            return plaintext;
        }
    }

    public static String unseal(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (!value.startsWith(PREFIX)) {
            return value;
        }
        try {
            String rest = value.substring(PREFIX.length());
            int colon = rest.indexOf(':');
            if (colon <= 0 || colon >= rest.length() - 1) {
                return "";
            }
            byte[] iv = Base64.decode(rest.substring(0, colon), Base64.NO_WRAP);
            byte[] ct = Base64.decode(rest.substring(colon + 1), Base64.NO_WRAP);
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            Log.w(TAG, "Keystore unseal failed: " + t.getMessage());
            return "";
        }
    }

    public static boolean isSealed(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public static boolean isHttpOrHttps(String url) {
        if (url == null) {
            return false;
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        try {
            Uri uri = Uri.parse(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            return scheme != null
                    && host != null
                    && !host.isEmpty()
                    && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme));
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isSameOrigin(String url, String baseUrl) {
        if (url == null || baseUrl == null) {
            return false;
        }
        try {
            URI u = new URI(url.trim());
            URI b = new URI(baseUrl.trim());
            String s1 = u.getScheme();
            String s2 = b.getScheme();
            String h1 = u.getHost();
            String h2 = b.getHost();
            if (s1 == null || s2 == null || h1 == null || h2 == null) {
                return false;
            }
            if (!"http".equalsIgnoreCase(s1) && !"https".equalsIgnoreCase(s1)) {
                return false;
            }
            if (!s1.equalsIgnoreCase(s2) || !h1.equalsIgnoreCase(h2)) {
                return false;
            }
            return effectivePort(s1, u.getPort()) == effectivePort(s2, b.getPort());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int effectivePort(String scheme, int port) {
        if (port > 0) {
            return port;
        }
        return "https".equalsIgnoreCase(scheme) ? 443 : 80;
    }

    public static boolean isAllowedMediaScheme(String url) {
        if (url == null) {
            return false;
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        try {
            String scheme = Uri.parse(trimmed).getScheme();
            if (scheme == null) {
                return false;
            }
            String s = scheme.toLowerCase(Locale.US);
            return "http".equals(s)
                    || "https".equals(s)
                    || "content".equals(s)
                    || "file".equals(s)
                    || "rtsp".equals(s)
                    || "rtmp".equals(s)
                    || "rtmps".equals(s)
                    || "udp".equals(s)
                    || "rtp".equals(s);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String encodePathSeg(String segment) {
        if (segment == null) {
            return "";
        }
        try {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20");
        } catch (Throwable ignored) {
            return Uri.encode(segment);
        }
    }
}
