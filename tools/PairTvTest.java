import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

public final class PairTvTest {
    private static final String BUCKET = "example-wallpaper-bucket";
    private static final String REGION = "ap-southeast-1";
    private static final String ID = "MockReadOnlyKey01";
    private static final String SECRET = "FakeSecretForOfflineTestOnly01";
    private static final String SERIAL = "emulator-5554";

    public static void main(String[] ignored) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair device = generator.generateKeyPair();
        PairTv.Options options = PairTv.Options.parse(new String[] {
                "pair", "--serial", SERIAL, "--bucket", BUCKET, "--region", REGION,
                "--package", PairTv.APP + ".debug", "--adb", "path with spaces/adb",
                "--adb-server-port", "15037", "--credentials-from-env"
        });
        String publicKey = "KEY_" + Base64.getUrlEncoder().withoutPadding().encodeToString(device.getPublic().getEncoded());
        roundTrip(device, options, publicKey);
        PairTv.Options manual=PairTv.Options.parse(new String[] {
                "pair","--serial",SERIAL,"--bucket",BUCKET,"--region",REGION,"--manual"
        });
        String linked=PairTv.execute(manual,(config,command,envelope)->{
            if ("prepare".equals(command)) return publicKey;
            require("pair-manual".equals(command) && envelope!=null,"Manual pairing must not start a sync");
            return "PAIRED";
        },env->new PairTv.Credentials(ID.toCharArray(),SECRET.toCharArray()));
        require("PAIRED".equals(linked),"Manual pairing did not complete");
        PairTv.Options more=PairTv.Options.parse(new String[] {
                "add","--serial",SERIAL,"--bucket",BUCKET,"--region",REGION
        });
        String appended=PairTv.execute(more,(config,command,envelope)->{
            if ("prepare-add".equals(command)) return publicKey;
            require("add".equals(command) && envelope!=null,"Additional pairing needs a separate encrypted request");
            return "PAIRED";
        },env->new PairTv.Credentials(ID.toCharArray(),SECRET.toCharArray()));
        require("PAIRED".equals(appended),"Additional pairing did not complete");
        rejectsUnsafeInputs(options, publicKey);
        checksBroadcastReplies();
        managesStatusAndRefresh();
        System.out.println("PairTv offline tests passed.");
    }

    private static void roundTrip(KeyPair device, PairTv.Options options, String publicKey) throws Exception {
        char[] id = ID.toCharArray(), secret = SECRET.toCharArray();
        AtomicInteger calls = new AtomicInteger();
        String confirmation = PairTv.execute(options, (config, command, envelope) -> {
            if (calls.getAndIncrement() == 0) {
                require(command.equals("prepare") && envelope == null, "Expected one initial prepare broadcast");
                return publicKey;
            }
            require(command.equals("pair") && envelope.length() == 342 && !envelope.contains("="), "Wrong envelope shape");
            require(Arrays.equals(id, new char[id.length]) && Arrays.equals(secret, new char[secret.length]),
                    "Credential buffers must be wiped before the second broadcast");
            ProcessBuilder process = PairTv.adbProcess(config, command, envelope);
            require(process.command().equals(List.of("path with spaces/adb", "-H", "localhost", "-P", "15037",
                    "-s", SERIAL, "shell", "am", "broadcast", "--user", "current", "--include-stopped-packages",
                    "-n", PairTv.APP + ".debug/com.gathin.tvhome.WallpaperPairReceiver", "--es", "command", "pair",
                    "--es", "envelope", envelope)), "Unexpected ADB argv");
            require(process.command().stream().noneMatch(arg -> arg.contains(ID) || arg.contains(SECRET)),
                    "Only ciphertext belongs in the subprocess arguments");
            require(process.environment().keySet().stream().noneMatch(key -> key.equalsIgnoreCase(PairTv.KEY_ID_ENV)
                    || key.equalsIgnoreCase(PairTv.KEY_SECRET_ENV) || key.equalsIgnoreCase("ADB_SERVER_SOCKET")),
                    "Credential variables and server redirects were passed to ADB");
            decrypt(device, envelope);
            return "PAIRED";
        }, fromEnv -> {
            require(fromEnv, "Environment input requires explicit opt-in");
            return new PairTv.Credentials(id, secret);
        });
        require(calls.get() == 2 && confirmation.equals("PAIRED"), "Unexpected pairing result");
    }

    private static void decrypt(KeyPair device, String envelope) {
        byte[] actual = null;
        try {
            Cipher tv = Cipher.getInstance("RSA/ECB/OAEPPadding");
            tv.init(Cipher.DECRYPT_MODE, device.getPrivate(),
                    new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
            actual = tv.doFinal(Base64.getUrlDecoder().decode(envelope));
            String expected = "TVOSS1\n" + BUCKET + "\n" + REGION + "\n" + ID + "\n" + SECRET;
            require(Arrays.equals(actual, expected.getBytes(StandardCharsets.UTF_8)), "Unexpected TVOSS1 payload");
        } catch (Exception error) {
            throw new AssertionError("The receiver cannot decrypt the envelope", error);
        } finally {
            if (actual != null) Arrays.fill(actual, (byte) 0);
        }
    }

    private static void rejectsUnsafeInputs(PairTv.Options pairing, String publicKey) throws Exception {
        require(PairTv.supportedApp("org.example.home", "org.example.home"), "configured app");
        require(!PairTv.supportedApp("org.example.home", "org.example.other"), "mismatched app");
        for (String invalid : List.of("org..test", "org.example;id", "org.a/b", "x", "org." + "a".repeat(200))) {
            require(!PairTv.supportedApp(invalid, invalid), "unsafe app");
        }
        rejects(PairTv.UsageError.class, () -> PairTv.Options.parse(new String[] {"status"}));
        rejects(PairTv.UsageError.class, () -> PairTv.Options.parse(new String[] {"status", "--serial", "dev;echo"}));
        rejects(PairTv.UsageError.class, () -> PairTv.Options.parse(new String[] {"status", "--serial", SERIAL,
                "--package", PairTv.APP + ".arbitrary"}));
        rejects(PairTv.UsageError.class, () -> PairTv.Options.parse(new String[] {"status", "--serial", SERIAL, "--credentials-from-env"}));
        rejects(PairTv.UsageError.class, () -> PairTv.Options.parse(new String[] {"status", "--serial", SERIAL,
                "--adb-server-port", "65536"}));
        require(PairTv.Options.parse(new String[] {"status", "--serial", "[::1]:5555"}).serial().equals("[::1]:5555"),
                "Bracketed IPv6 serial is a valid ADB serial");
        rejects(PairTv.SetupError.class, () -> PairTv.execute(pairing, (options, cmd, envelope) -> "ALREADY_BOUND", unused -> {
            throw new AssertionError("Already-bound TV must not trigger credential input");
        }));
        rejects(PairTv.SetupError.class, () -> PairTv.execute(pairing, (options, cmd, envelope) -> "KEY_invalid", unused -> {
            throw new AssertionError("Invalid key must not trigger credential input");
        }));
        rejects(PairTv.SetupError.class, () -> PairTv.execute(pairing, (options, cmd, envelope) -> {
            require(cmd.equals("prepare"), "Invalid credentials must not trigger pair");
            return publicKey;
        }, unused -> new PairTv.Credentials(ID.toCharArray(), "line\nbreak".toCharArray())));
        rejects(PairTv.SetupError.class, () -> PairTv.execute(pairing, (options, cmd, envelope) ->
                cmd.equals("prepare") ? publicKey : "ALREADY_BOUND",
                unused -> new PairTv.Credentials(ID.toCharArray(), SECRET.toCharArray())));
    }

    private static void checksBroadcastReplies() throws Exception {
        String complete = "Broadcast completed: result=0, data=\"PAIRED\"";
        require(PairTv.broadcastResult(0, "Broadcasting: Intent {...}\r\n" + complete + "\r\n").equals("PAIRED"),
                "Expected Android am completion format");
        rejects(PairTv.SetupError.class, () -> PairTv.broadcastResult(1, complete));
        rejects(PairTv.SetupError.class, () -> PairTv.broadcastResult(0, "Broadcast completed: result=0"));
        rejects(PairTv.SetupError.class, () -> PairTv.broadcastResult(0, "Broadcast completed: result=1, data=\"PAIRED\""));
        rejects(PairTv.SetupError.class, () -> PairTv.broadcastResult(0, complete + "\n" + complete));
        rejects(PairTv.SetupError.class, () -> PairTv.broadcastResult(0, "Permission Denial\n" + complete));
    }

    private static void managesStatusAndRefresh() throws Exception {
        PairTv.Options status = PairTv.Options.parse(new String[] {"status", "--serial", SERIAL});
        require(status.app().equals(PairTv.APP), "The release package should be the default");
        require(PairTv.execute(status, (options, cmd, envelope) -> "BOUND count=1 busy=false any device text",
                unused -> { throw new AssertionError("Status never uses keys"); }).equals("BOUND count=1 busy=false"),
                "Status output must retain only the known fields");
        PairTv.Options refresh = PairTv.Options.parse(new String[] {"refresh", "--serial", SERIAL});
        require(PairTv.execute(refresh, (options, cmd, envelope) -> "QUEUED",
                unused -> { throw new AssertionError("Refresh never uses keys"); }).equals("QUEUED"),
                "Successful refresh must acknowledge queueing");
        rejects(PairTv.SetupError.class, () -> PairTv.execute(refresh, (options, cmd, envelope) -> "NOT_QUEUED",
                unused -> { throw new AssertionError("Refresh never uses keys"); }));
    }

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }

    private static void rejects(Class<? extends Exception> type, Action action) throws Exception {
        try {
            action.run();
        } catch (Exception failure) {
            if (type.isInstance(failure)) return;
            throw failure;
        }
        throw new AssertionError("Expected " + type.getSimpleName());
    }

    @FunctionalInterface private interface Action {
        void run() throws Exception;
    }
}
