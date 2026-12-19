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
    static final String BOUND_SOURCE = "device_source";
    private static final int B64 = Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING;

    private static KeyStore store() throws Exception {
        KeyStore keys = KeyStore.getInstance(STORE);
        keys.load(null);
        return keys;
    }

    static boolean paired(Context context) {
        return !OssRepositories.all(context).isEmpty();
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

    static OssWallpaperSource source(Context context,OssRepositories.Repo repo) throws Exception {
        OssWallpaperSource source=open(WallpaperSubscription.prefs(context).getString(repo.envelope(),null));
        if (!repo.id.isEmpty() && !source.scope().equals(repo.id)) throw new Exception("Wrong repository");
        return source;
    }

    private static synchronized String pair(Context context,String envelope,boolean manual,boolean append) throws Exception {
        if (paired(context) && !append) return "ALREADY_BOUND";
        OssRepositories.hydrate(context);
        OssWallpaperSource source=open(envelope);
        if (OssRepositories.find(context,source.scope())!=null) return "ALREADY_BOUND";
        if (!OssRepositories.register(context,envelope,source,manual)) return "STORE_FAILED";
        CloudIconSubscription.reload(context);
        if (!manual) WallpaperSubscription.startAfterPair(context);
        else WallpaperSyncJob.reconcile(context);
        return "PAIRED";
    }

    private static final java.util.concurrent.atomic.AtomicBoolean ADDING=new java.util.concurrent.atomic.AtomicBoolean();

    private static String seal(byte[] body) throws Exception {
        java.security.PublicKey key=java.security.KeyFactory.getInstance("RSA").generatePublic(
                new java.security.spec.X509EncodedKeySpec(Base64.decode(publicKey(),B64)));
        Cipher encrypt=Cipher.getInstance("RSA/ECB/OAEPPadding");
        encrypt.init(Cipher.ENCRYPT_MODE,key,
                new OAEPParameterSpec("SHA-256","MGF1",MGF1ParameterSpec.SHA1,PSource.PSpecified.DEFAULT));
        return Base64.encodeToString(encrypt.doFinal(body),B64);
    }

    static boolean adding() { return ADDING.get(); }

    /** Verify read access using a signed list before committing the same device envelope used by PairTv. */
    static void add(Context context,byte[] body,boolean icons,java.util.function.Consumer<String> done) {
        if (!ADDING.compareAndSet(false,true)) {
            Arrays.fill(body,(byte)0);
            done.accept("正在添加 OSS，请稍候");
            return;
        }
        Context app=context.getApplicationContext();
        android.os.Handler ui=new android.os.Handler(app.getMainLooper());
        new Thread(()->{
            try {
                String encrypted;
                try { encrypted=seal(body); }
                finally { Arrays.fill(body,(byte)0); }
                OssWallpaperSource source=open(encrypted);
                String id=source.scope();
                if (OssRepositories.find(app,id)!=null) throw new WallpaperFeed.Failure("这个 OSS 已连接");
                source.list();
                synchronized (WallpaperPairReceiver.class) {
                    if (OssRepositories.find(app,id)!=null) throw new WallpaperFeed.Failure("这个 OSS 已连接");
                    if (!OssRepositories.register(app,encrypted,source,false,icons)) throw new WallpaperFeed.Failure("未能保存 OSS 配置");
                    CloudIconSubscription.reload(app);
                    WallpaperSyncJob.reconcile(app);
                }
                ui.post(()->{
                    WallpaperSubscription.initialRepository(app,id,icons,ok->done.accept(ok?null:"已连接，内容更新待重试"));
                    ADDING.set(false);
                });
            } catch (Exception | OutOfMemoryError failure) {
                String message=failure instanceof WallpaperFeed.Failure?failure.getMessage():"无法连接，请检查桶地址和只读访问凭证";
                ui.post(()->{ ADDING.set(false); done.accept(message); });
            }
        },"CoolTV OSS setup").start();
    }

    static synchronized boolean forget(Context context,OssRepositories.Repo repo) {
        if (WallpaperSubscription.busy()) return false;
        if (!OssRepositories.remove(context,repo)) return false;
        if (!paired(context)) {
            try { store().deleteEntry(ALIAS); }
            catch (Exception failure) { android.util.Log.w("CoolTV.OSS","Device key cleanup deferred"); }
        }
        CloudIconSubscription.reload(context);
        WallpaperSyncJob.reconcile(context);
        return true;
    }

    @Override public void onReceive(Context context, Intent intent) {
        String command = intent.getStringExtra("command");
        Context app = context.getApplicationContext();
        if ("agent-v1".equals(command)) {
            String raw=intent.getStringExtra("request");
            try {
                String op=WallpaperAgentProtocol.decode(raw).op;
                if("storage".equals(op) || "cleanup".equals(op)) {
                    PendingResult result=goAsync();
                    WallpaperSubscription.runOnWorker(()->{
                        try { result.setResultData(WallpaperAgent.respond(app,raw)); }
                        finally { result.finish(); }
                    });
                    return;
                }
            } catch(WallpaperAgentProtocol.Invalid invalid) { /* Return the normal protocol error below. */ }
            setResultData(WallpaperAgent.respond(app,raw));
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
        boolean prepare="prepare".equals(command) || "prepare-add".equals(command);
        boolean append="prepare-add".equals(command) || "add".equals(command) || "add-manual".equals(command);
        if (!prepare && !append && !"pair".equals(command) && !"pair-manual".equals(command)) return;
        PendingResult result = goAsync();
        new Thread(() -> {
            try {
                result.setResultData(prepare ? (!append && paired(app) ? "ALREADY_BOUND" : "KEY_" + publicKey())
                        : pair(app,intent.getStringExtra("envelope"),command.endsWith("-manual"),append));
            } catch (Exception failure) {
                result.setResultData("SETUP_FAILED_" + failure.getClass().getSimpleName());
            } finally {
                result.finish();
            }
        }, "wallpaper-pair").start();
    }
}
