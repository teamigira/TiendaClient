import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Seller tool: writes the signed update manifest (tienda-update.json) for a
 * new installer. Tienda checks the signature with the public key built into
 * the app, so only someone holding the private key can publish an update.
 *
 * <pre>
 *   java tools/release/TiendaReleaseTool.java --version 2.2.0 \
 *       --file "target/installer/Tienda POS-2.2.0.msi" \
 *       --url "https://github.com/teamigira/TiendaClient/releases/download/v2.2.0/TiendaPOS-2.2.0.msi" \
 *       --notes "Faster reports"
 * </pre>
 *
 * The private key is read from ~/.tienda-licensing/private.key (or
 * $TIENDA_LICENSING_DIR), the same key used for licences. It is never written
 * into the manifest or the repository.
 *
 * @author Nkanabo
 */
public class TiendaReleaseTool {

    public static void main(String[] args) throws Exception {
        Map<String, String> o = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            o.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        }
        String version = need(o, "version");
        Path file = Paths.get(need(o, "file"));
        String url = need(o, "url");
        String notes = o.getOrDefault("notes", "");
        if (!url.startsWith("https://") && !url.startsWith("http://localhost:")
                && !url.startsWith("http://127.0.0.1:")) {
            throw new IllegalArgumentException("--url must be an https address (http only for localhost tests)");
        }
        byte[] data = Files.readAllBytes(file);
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));

        String env = System.getenv("TIENDA_LICENSING_DIR");
        Path dir = env != null ? Paths.get(env) : Paths.get(System.getProperty("user.home"), ".tienda-licensing");
        byte[] pkcs8 = Base64.getDecoder().decode(new String(
                Files.readAllBytes(dir.resolve("private.key")), StandardCharsets.US_ASCII).trim());
        PrivateKey pk = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(pk);
        s.update(signedText(version, url, sha256).getBytes(StandardCharsets.UTF_8));
        String signature = Base64.getEncoder().encodeToString(s.sign());

        String json = "{\n"
                + "  \"version\": \"" + esc(version) + "\",\n"
                + "  \"url\": \"" + esc(url) + "\",\n"
                + "  \"sha256\": \"" + sha256 + "\",\n"
                + "  \"size\": " + data.length + ",\n"
                + "  \"notes\": \"" + esc(notes) + "\",\n"
                + "  \"signature\": \"" + signature + "\"\n"
                + "}\n";
        Path out = Paths.get(o.getOrDefault("out", file.resolveSibling("tienda-update.json").toString()));
        Files.writeString(out, json);
        System.out.println("Wrote " + out.toAbsolutePath());
        System.out.println("Upload BOTH files to the release: " + file.getFileName() + " and " + out.getFileName());
    }

    /** Must match UpdateChecker.signedText in the app. */
    static String signedText(String version, String url, String sha256) {
        return "TIENDA-UPDATE|" + version + "|" + url + "|" + sha256.toLowerCase();
    }

    static String need(Map<String, String> o, String k) {
        String v = o.get(k);
        if (v == null || v.isBlank()) {
            System.err.println("usage: --version X.Y.Z --file installer.msi --url https://... [--notes text] [--out path]");
            throw new IllegalArgumentException("missing --" + k);
        }
        return v;
    }

    static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}
