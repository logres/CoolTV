package com.gathin.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

/**
 * One-time setup and app-scoped library controls, protected by android.permission.DUMP.
 * A bound TV refuses to replace a key until the owner explicitly unpairs in the UI.
 */
public final class WallpaperPairReceiver extends BroadcastReceiver {
    private static final String STORE = "AndroidKeyStore", ALIAS = "wallpaper-oss-device-v1";
    private static final String ENVELOPE = "device_envelope";
    static final String BOUND_SOURCE = "device_source";
    private static final int B64 = Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING;

    private static KeyStore store() throws Exception {
        KeyStore keys = KeyStore.getInstance(STORE);
        keys.load(null);
        return keys;
    }

    static boolean paired(Context context) {
        return WallpaperSubscription.prefs(context).contains(ENVELOPE);
    }

    private static synchronized String publicKey() throws Exception {
        KeyStore keys = store();
        if (!keys.containsAlias(ALIAS)) {
            KeyPairGenerator gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORE);
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(2048)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1).build());
            gen.generateKeyPair();
        }
        return Base64.encodeToString(keys.getCertificate(ALIAS).getPublicKey().getEncoded(), B64);
    }

    private static OssWallpaperSource open(String envelope) throws Exception {
        if (envelope == null || !envelope.matches("[A-Za-z0-9_-]{342}")) throw new Exception("Invalid envelope");
        PrivateKey privateKey = (PrivateKey) store().getKey(ALIAS, null);
        Cipher decrypt = Cipher.getInstance("RSA/ECB/OAEPPadding");
        decrypt.init(Cipher.DECRYPT_MODE, privateKey,
                new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
        byte[] value = decrypt.doFinal(Base64.decode(envelope, B64));
        try {
            String[] parts = new String(value, StandardCharsets.UTF_8).split("\n", -1);
            if (parts.length != 5 || !"TVOSS1".equals(parts[0])) throw new Exception("Invalid setup");
            return new OssWallpaperSource(parts[1], parts[2], parts[3], parts[4]);
        } finally {
            Arrays.fill(value, (byte) 0);
        }
    }

    static OssWallpaperSource source(Context context) throws Exception {
        return open(WallpaperSubscription.prefs(context).getString(ENVELOPE, null));
    }

    private static synchronized String pair(Context context, String envelope,boolean manual) throws Exception {
        if (paired(context)) return "ALREADY_BOUND";
        String scope = open(envelope).scope();
        if (!WallpaperSubscription.prefs(context).edit().putString(ENVELOPE, envelope)
                .putString(BOUND_SOURCE, scope)
                .putBoolean("auto", !manual).remove("attempt").remove("success").remove("status")
                .putBoolean(CloudIconSubscription.USE_OSS,!manual)
                .remove(CloudIconSubscription.CHECKED).remove(CloudIconSubscription.FAILED).commit())
            return "STORE_FAILED";
        String cacheScope=scope.equals(WallpaperSubscription.prefs(context).getString("legacyCloudSource",""))?"":scope;
        CloudIconSubscription.selectSource(context,cacheScope);
        if (!manual) WallpaperSubscription.startAfterPair(context);
        else WallpaperSyncJob.reconcile(context);
        return "PAIRED";
    }

    static synchronized boolean forget(Context context) {
        if (WallpaperSubscription.busy()) return false;
        try {
            store().deleteEntry(ALIAS);
            boolean removed = WallpaperSubscription.prefs(context).edit().remove(ENVELOPE)
                    .putBoolean("auto", false).remove("attempt").remove("success").remove("status").commit();
            if (removed) {
                CloudIconSubscription.restoreOfflineSource(context);
                WallpaperSyncJob.reconcile(context);
            }
            return removed;
        } catch (Exception failure) { return false; }
    }

    @Override public void onReceive(Context context, Intent intent) {
        String command = intent.getStringExtra("command");
        Context app = context.getApplicationContext();
        if ("agent-v1".equals(command)) {
            setResultData(WallpaperAgent.respond(app,intent.getStringExtra("request")));
            return;
        }
        if ("status".equals(command)) {
            SharedPreferences settings = WallpaperSubscription.prefs(app);
            setResultData((paired(app) ? "BOUND" : "READY") + " count=" + WallpaperSubscription.items(app).size()
                    + " busy=" + WallpaperSubscription.busy() + " " + settings.getString("status", ""));
            return;
        }
        if ("refresh".equals(command) && paired(app)) {
            setResultData(WallpaperSyncJob.schedule(app) ? "QUEUED" : "NOT_QUEUED");
            return;
        }
        if (!"prepare".equals(command) && !"pair".equals(command) && !"pair-manual".equals(command)) return;
        PendingResult result = goAsync();
        new Thread(() -> {
            try {
                result.setResultData("prepare".equals(command) ? (paired(app) ? "ALREADY_BOUND" : "KEY_" + publicKey())
                        : pair(app, intent.getStringExtra("envelope"),"pair-manual".equals(command)));
            } catch (Exception failure) {
                result.setResultData("SETUP_FAILED_" + failure.getClass().getSimpleName());
            } finally {
                result.finish();
            }
        }, "wallpaper-pair").start();
    }
}
