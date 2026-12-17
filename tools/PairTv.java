import java.io.Console;
import java.io.IOException;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

public final class PairTv {
    static final String APP = "io.github.logres.cooltv";
    static boolean supportedApp(String app, String configured) {
        return APP.equals(app) || (APP + ".debug").equals(app) ||
                (app != null && app.equals(configured) && app.length() <= 200 &&
                 app.matches("[A-Za-z][A-Za-z0-9_]*([.][A-Za-z][A-Za-z0-9_]*)+"));
    }
    static final String KEY_ID_ENV = "COOLTV_OSS_KEY_ID";
    static final String KEY_SECRET_ENV = "COOLTV_OSS_KEY_SECRET";
    private static final String RECEIVER = "com.gathin.tvhome.WallpaperPairReceiver";
    private static final Set<String> CHILD_ENV_REMOVE = Set.of(
            KEY_ID_ENV, KEY_SECRET_ENV, "ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_ADDRESS", "ANDROID_ADB_SERVER_PORT");
    private static final Pattern SERIAL = Pattern.compile("[A-Za-z0-9\\[][A-Za-z0-9._:%\\[\\]-]{0,191}");
    private static final Pattern BUCKET = Pattern.compile("[a-z0-9][a-z0-9-]{1,61}[a-z0-9]");
    private static final Pattern REGION = Pattern.compile("[a-z][a-z0-9-]{2,34}");
    private static final Pattern KEY_ID = Pattern.compile("[a-zA-Z0-9]{12,48}");
    private static final Pattern KEY_SECRET = Pattern.compile("[a-zA-Z0-9_+/=.-]{16,80}");
    private static final Pattern RESULT = Pattern.compile("Broadcast completed: result=0, data=\"([^\\r\\n]*)\"[ \\t]*");
    private static final Pattern STATUS = Pattern.compile("(BOUND|READY) count=([0-9]{1,9}) busy=(true|false)(?: .*)?");
    private static final Pattern PUBLIC_KEY = Pattern.compile("KEY_([A-Za-z0-9_-]{300,512})");
    private static final Pattern ENVELOPE = Pattern.compile("[A-Za-z0-9_-]{342}");
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
    private static final int MAX_OUTPUT = 64 * 1024;
    private static final String USAGE = """
            CoolTV OSS pairing (JDK 17+)
              java tools/PairTv.java pair --serial SERIAL --bucket BUCKET --region REGION [options]
              java tools/PairTv.java add --serial SERIAL --bucket BUCKET --region REGION [options]
              java tools/PairTv.java status --serial SERIAL [options]
              java tools/PairTv.java refresh --serial SERIAL [options]

            Options:
              --package PACKAGE             Release, debug or explicit COOLTV_APPLICATION_ID
              --adb PATH                    ADB executable, defaults to adb on PATH
              --adb-server-port PORT        Local ADB server port, defaults to 5037
              --manual                      Pair only, without downloading or subscribing (CoolTV 1.6+)
              --credentials-from-env        For pair or add; use COOLTV_OSS_KEY_ID and COOLTV_OSS_KEY_SECRET

            Use add to pair another private bucket without removing existing ones (CoolTV 1.7+).
            By default, pairing reads a read-only RAM AccessKey ID and secret from the terminal without echo.
            """;

    private PairTv() {}

    public static void main(String[] args) {
        if (args.length == 0 || args.length == 1 && (args[0].equals("--help") || args[0].equals("-h"))) {
            System.out.print(USAGE);
            return;
        }
        try {
            System.out.println(execute(Options.parse(args), PairTv::broadcast, PairTv::readCredentials));
        } catch (UsageError error) {
            System.err.println(error.getMessage());
            System.err.println("Run java tools/PairTv.java --help for usage.");
            System.exit(2);
        } catch (SetupError error) {
            System.err.println(error.getMessage());
            System.exit(1);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            System.err.println("Pairing command interrupted.");
            System.exit(1);
        }
    }

    record Options(String command, String serial, String bucket, String region,
                   String app, String adb, int serverPort, boolean fromEnv, boolean manual) {
        static Options parse(String[] args) throws UsageError {
            String command = args[0];
            if (!Set.of("pair", "add", "status", "refresh").contains(command)) {
                throw new UsageError("Expected pair, add, status or refresh.");
            }
            String serial = "", bucket = "", region = "", app = APP, adb = "adb";
            int serverPort = 5037;
            boolean fromEnv = false;
            Set<String> seen = new HashSet<>();
            for (int i = 1; i < args.length; i++) {
                String name = args[i];
                if (!seen.add(name)) throw new UsageError("An option was specified more than once.");
                if (name.equals("--manual")) continue;
                if (name.equals("--credentials-from-env")) {
                    fromEnv = true;
                    continue;
                }
                if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                    throw new UsageError("An option is missing its value.");
                }
                String value = args[++i];
                switch (name) {
                    case "--serial" -> serial = value;
                    case "--bucket" -> bucket = value;
                    case "--region" -> region = value;
                    case "--package" -> app = value;
                    case "--adb" -> adb = value;
                    case "--adb-server-port" -> {
                        if (!value.matches("[0-9]{1,5}")) throw new UsageError("Invalid local ADB server port.");
                        serverPort = Integer.parseInt(value);
                    }
                    default -> throw new UsageError("Unknown option.");
                }
            }
            if (!SERIAL.matcher(serial).matches()) throw new UsageError("Provide the target serial from adb devices.");
            if (!supportedApp(app, System.getenv("COOLTV_APPLICATION_ID"))) throw new UsageError("Unsupported CoolTV package.");
            if (adb.isBlank() || adb.chars().anyMatch(Character::isISOControl)) throw new UsageError("Invalid ADB executable path.");
            if (serverPort < 1 || serverPort > 65535) throw new UsageError("Invalid local ADB server port.");
            if (command.equals("pair") || command.equals("add")) {
                if (!BUCKET.matcher(bucket).matches()) throw new UsageError("Provide a valid OSS bucket name.");
                if (!REGION.matcher(region).matches()) throw new UsageError("Provide a valid OSS region ID.");
            } else if (seen.contains("--bucket") || seen.contains("--region") || fromEnv || seen.contains("--manual")) {
                throw new UsageError("OSS settings apply only to pair or add.");
            }
            return new Options(command, serial, bucket, region, app, adb, serverPort, fromEnv, seen.contains("--manual"));
        }
    }

    static final class UsageError extends Exception {
        UsageError(String message) { super(message); }
    }

    static final class SetupError extends Exception {
        SetupError(String message) { super(message); }
    }

    record Credentials(char[] id, char[] secret) implements AutoCloseable {
        @Override public void close() {
            if (id != null) Arrays.fill(id, '\0');
            if (secret != null) Arrays.fill(secret, '\0');
        }
    }

    @FunctionalInterface interface Reader {
        Credentials read(boolean fromEnv) throws SetupError;
    }

    @FunctionalInterface interface Transport {
        String send(Options options, String command, String envelope) throws SetupError, InterruptedException;
    }

    private static Credentials readCredentials(boolean fromEnv) throws SetupError {
        if (fromEnv) {
            String id = System.getenv(KEY_ID_ENV);
            String secret = System.getenv(KEY_SECRET_ENV);
            if (id == null || secret == null) throw new SetupError("Both CoolTV credential environment variables are required.");
            return new Credentials(id.toCharArray(), secret.toCharArray());
        }
        Console terminal = System.console();
        if (terminal == null) {
            throw new SetupError("Open an interactive terminal or explicitly use --credentials-from-env.");
        }
        char[] id = terminal.readPassword("Read-only RAM AccessKey ID: ");
        if (id == null) throw new SetupError("Credential input canceled.");
        char[] secret = null;
        try {
            secret = terminal.readPassword("Read-only RAM AccessKey secret: ");
            if (secret == null) throw new SetupError("Credential input canceled.");
            return new Credentials(id, secret);
        } finally {
            if (secret == null) Arrays.fill(id, '\0');
        }
    }

    static String execute(Options options, Transport transport, Reader reader) throws SetupError, InterruptedException {
        return switch (options.command) {
            case "status" -> {
                String reply = transport.send(options, "status", null);
                Matcher status = STATUS.matcher(reply);
                if (!status.matches()) throw new SetupError("The TV returned an invalid status.");
                yield status.group(1) + " count=" + status.group(2) + " busy=" + status.group(3);
            }
            case "refresh" -> {
                String reply = transport.send(options, "refresh", null);
                if (!reply.equals("QUEUED")) {
                    throw new SetupError("Refresh was not queued. Check status and the subscription settings on the TV.");
                }
                yield "QUEUED";
            }
            case "pair", "add" -> {
                String prepare = transport.send(options, options.command.equals("add") ? "prepare-add" : "prepare", null);
                if (prepare.equals("ALREADY_BOUND")) throw alreadyBound();
                RSAPublicKey key = publicKey(prepare);
                String envelope;
                try (Credentials credentials = reader.read(options.fromEnv)) {
                    envelope = seal(key, options.bucket, options.region, credentials);
                }
                String reply = transport.send(options, options.command + (options.manual ? "-manual" : ""), envelope);
                if (reply.equals("ALREADY_BOUND")) throw alreadyBound();
                if (!reply.equals("PAIRED")) {
                    throw new SetupError("The TV did not save the pairing. Check the package and status before trying again.");
                }
                yield "PAIRED";
            }
            default -> throw new IllegalArgumentException("Invalid command.");
        };
    }

    private static SetupError alreadyBound() {
        return new SetupError("ALREADY_BOUND. Use add for a different bucket. To replace credentials unpair only the matching bucket.");
    }

    private static RSAPublicKey publicKey(String reply) throws SetupError {
        Matcher match = PUBLIC_KEY.matcher(reply);
        if (!match.matches()) throw new SetupError("The TV did not return a pairing key.");
        try {
            byte[] encoded = Base64.getUrlDecoder().decode(match.group(1));
            if (BASE64.encodeToString(encoded).equals(match.group(1))
                    && KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded)) instanceof RSAPublicKey key
                    && key.getModulus().bitLength() == 2048) return key;
        } catch (IllegalArgumentException | GeneralSecurityException error) {
            throw new SetupError("The TV returned an invalid pairing key.");
        }
        throw new SetupError("Expected the TV's 2048-bit RSA public key.");
    }

    static String seal(RSAPublicKey key, String bucket, String region, Credentials credentials) throws SetupError {
        if (credentials.id == null || !KEY_ID.matcher(CharBuffer.wrap(credentials.id)).matches()
                || credentials.secret == null || !KEY_SECRET.matcher(CharBuffer.wrap(credentials.secret)).matches()) {
            throw new SetupError("The read-only RAM AccessKey ID or secret has an invalid format.");
        }
        byte[] header = ("TVOSS1\n" + bucket + "\n" + region + "\n").getBytes(StandardCharsets.US_ASCII);
        int length = header.length + credentials.id.length + 1 + credentials.secret.length;
        if (length > 190) throw new SetupError("The combined OSS settings exceed the pairing payload limit.");
        byte[] body = Arrays.copyOf(header, length);
        int position = header.length;
        for (char value : credentials.id) body[position++] = (byte) value;
        body[position++] = '\n';
        for (char value : credentials.secret) body[position++] = (byte) value;
        try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key,
                    new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT));
            return BASE64.encodeToString(cipher.doFinal(body));
        } catch (GeneralSecurityException error) {
            throw new SetupError("Unable to encrypt the OSS credentials for this TV.");
        } finally {
            Arrays.fill(body, (byte) 0);
        }
    }

    static ProcessBuilder adbProcess(Options options, String command, String envelope) {
        List<String> args = new ArrayList<>(List.of(options.adb, "-H", "localhost", "-P", Integer.toString(options.serverPort),
                "-s", options.serial, "shell", "am", "broadcast", "--user", "current", "--include-stopped-packages",
                "-n", options.app + "/" + RECEIVER, "--es", "command", command));
        if (envelope != null) {
            if (!ENVELOPE.matcher(envelope).matches()) throw new IllegalArgumentException("Invalid pairing envelope.");
            args.addAll(List.of("--es", "envelope", envelope));
        }
        ProcessBuilder builder = new ProcessBuilder(args).redirectErrorStream(true);
        builder.environment().keySet().removeIf(key -> CHILD_ENV_REMOVE.stream().anyMatch(key::equalsIgnoreCase));
        return builder;
    }

    private static String broadcast(Options options, String command, String envelope) throws SetupError, InterruptedException {
        Process adb;
        try {
            adb = adbProcess(options, command, envelope).start();
        } catch (IOException error) {
            throw new SetupError("Unable to start ADB. Check --adb or install Android Platform-Tools.");
        }
        FutureTask<byte[]> read = new FutureTask<>(() -> {
            try (var stream = adb.getInputStream()) { return stream.readNBytes(MAX_OUTPUT + 1); }
        });
        Thread drain = new Thread(read, "cooltv-adb-output");
        drain.setDaemon(true);
        drain.start();
        try {
            if (!adb.waitFor(25, TimeUnit.SECONDS)) {
                throw new SetupError("Timed out waiting for ADB. Check the target before trying again.");
            }
            byte[] bytes = read.get(2, TimeUnit.SECONDS);
            if (bytes.length > MAX_OUTPUT) throw new SetupError("ADB returned an unexpectedly large response.");
            return broadcastResult(adb.exitValue(), new String(bytes, StandardCharsets.UTF_8));
        } catch (ExecutionException | TimeoutException error) {
            throw new SetupError("Unable to read the ADB broadcast response.");
        } finally {
            if (adb.isAlive()) adb.destroyForcibly();
        }
    }

    static String broadcastResult(int exitCode, String output) throws SetupError {
        if (output.contains("unauthorized")) throw new SetupError("Approve the ADB authorization prompt on the TV.");
        if (output.contains("device offline")) throw new SetupError("The ADB target is offline.");
        if (output.contains("Permission Denial") || output.contains("SecurityException")) {
            throw new SetupError("Android rejected the ADB broadcast. Check device debugging permissions.");
        }
        if (exitCode != 0) throw new SetupError("ADB failed. Check adb devices, the selected serial, and the installed package.");
        List<String> replies = output.lines().filter(line -> line.startsWith("Broadcast completed:")).toList();
        if (replies.size() == 1) {
            Matcher result = RESULT.matcher(replies.get(0));
            if (result.matches() && !result.group(1).isEmpty()) return result.group(1);
        }
        throw new SetupError("No valid broadcast reply. Check that CoolTV is installed on the selected TV and user.");
    }
}
