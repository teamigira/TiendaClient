package com.nkanabo.Tienda;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.json.JSONObject;

/**
 * Software updates.
 *
 * <ol>
 * <li>At start Tienda reads a small manifest from {@code update.url}
 * (resources/application.properties; blank turns updates off):
 * <pre>
 *   {"version": "2.2.0",
 *    "url": "https://…/TiendaPOS-2.2.0.msi",
 *    "sha256": "…", "notes": "…",
 *    "signature": "…"}
 * </pre>
 * The signature is made by the seller with {@code tools/release/TiendaReleaseTool.java}
 * and checked against the public key built into the app, so a manifest that
 * was not published by the seller is ignored.</li>
 * <li>If the version is newer, the owner can download the installer; its
 * SHA-256 must match the signed manifest, otherwise it is deleted.</li>
 * <li>The verified installer is run now (Tienda closes) or the next time
 * Tienda starts. The Windows .msi upgrades the installed app in place and
 * keeps the data folder.</li>
 * </ol>
 * Nothing about the shop or its sales is sent; only the app version is in the
 * User-Agent header.
 *
 * @author Nkanabo
 */
public final class UpdateChecker {

    private static final Logger LOG = Logger.getLogger(UpdateChecker.class.getName());

    /** A newer, signed release. */
    public static final class Release {
        public final String version;
        public final String url;
        public final String sha256;
        public final String notes;
        public final long size;

        Release(String version, String url, String sha256, String notes, long size) {
            this.version = version;
            this.url = url;
            this.sha256 = sha256;
            this.notes = notes;
            this.size = size;
        }
    }

    private UpdateChecker() {
    }

    /** Check in the background; {@code onNewer} runs (off the UI thread) only if a newer version exists. */
    public static void checkInBackground(Consumer<Release> onNewer) {
        Thread t = new Thread(() -> {
            Release r = check();
            if (r != null) {
                onNewer.accept(r);
            }
        }, "update-check");
        t.setDaemon(true);
        t.start();
    }

    /** @return the newer release, or {@code null} (none, disabled, offline or not signed) */
    public static Release check() {
        String url = configuredUrl();
        if (!allowed(url)) {
            return null;
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "TiendaPOS/" + AppInfo.VERSION).GET().build();
            HttpResponse<String> res = client().send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                LOG.log(Level.INFO, "Update check: HTTP {0}", res.statusCode());
                return null;
            }
            return parse(res.body());
        } catch (Exception e) {
            LOG.log(Level.INFO, "Update check failed: {0}", e.toString());
            return null;
        }
    }

    /** Reads a manifest; null unless it is signed by the seller and newer than this version. */
    public static Release parse(String json) {
        JSONObject j = new JSONObject(json);
        String latest = j.optString("version", "").trim();
        String link = j.optString("url", "").trim();
        String sha = j.optString("sha256", "").trim().toLowerCase();
        String sig = j.optString("signature", "");
        if (latest.isEmpty() || !allowed(link) || !sha.matches("[0-9a-f]{64}")) {
            LOG.info("Update manifest ignored: incomplete");
            return null;
        }
        if (!Authentication.LicenseManager.verifySellerSignature(
                signedText(latest, link, sha).getBytes(StandardCharsets.UTF_8), sig)) {
            LOG.warning("Update manifest ignored: signature does not match");
            return null;
        }
        if (AppInfo.compareVersions(latest, AppInfo.VERSION) <= 0) {
            return null;
        }
        return new Release(latest, link, sha, j.optString("notes", ""), j.optLong("size", -1));
    }

    /** What the seller signs. Must match tools/release/TiendaReleaseTool.java. */
    static String signedText(String version, String url, String sha256) {
        return "TIENDA-UPDATE|" + version + "|" + url + "|" + sha256.toLowerCase();
    }

    /**
     * Downloads the installer into the data folder and checks its SHA-256.
     *
     * @param progress receives the number of bytes downloaded so far
     * @return the verified installer
     * @throws Exception if the download fails or the file does not match
     */
    public static Path download(Release r, LongConsumer progress) throws Exception {
        Path dir = updatesDir();
        String name = r.url.substring(r.url.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.isEmpty()) {
            name = "TiendaPOS-" + r.version + ".msi";
        }
        Path target = dir.resolve(name);
        Path part = dir.resolve(name + ".part");
        HttpRequest req = HttpRequest.newBuilder(URI.create(r.url)).timeout(Duration.ofMinutes(10))
                .header("User-Agent", "TiendaPOS/" + AppInfo.VERSION).GET().build();
        HttpResponse<InputStream> res = client().send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() != 200) {
            throw new java.io.IOException("Download failed (HTTP " + res.statusCode() + ")");
        }
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        long done = 0;
        try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(part)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                md.update(buf, 0, n);
                done += n;
                progress.accept(done);
            }
        }
        String got = HexFormat.of().formatHex(md.digest());
        if (!got.equalsIgnoreCase(r.sha256)) {
            Files.deleteIfExists(part);
            throw new SecurityException("The downloaded file does not match the published update "
                    + "and was deleted.");
        }
        Files.move(part, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    /** Remember a verified installer so it is run when Tienda next starts. */
    public static void installAtNextStart(Release r, Path installer) throws Exception {
        Properties p = new Properties();
        p.setProperty("version", r.version);
        p.setProperty("file", installer.toAbsolutePath().toString());
        p.setProperty("sha256", r.sha256);
        try (OutputStream out = Files.newOutputStream(updatesDir().resolve("pending.properties"))) {
            p.store(out, "Tienda update waiting to be installed");
        }
    }

    /**
     * Called first thing at start: if an update is waiting and still matches,
     * run it and return true (the caller then exits). Old or broken pending
     * updates are cleaned up.
     */
    public static boolean runPendingUpdate() {
        try {
            Path pending = updatesDir().resolve("pending.properties");
            if (!Files.exists(pending)) {
                return false;
            }
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(pending)) {
                p.load(in);
            }
            Files.deleteIfExists(pending); // run once only, even if the installer is cancelled
            Path file = Path.of(p.getProperty("file", ""));
            String version = p.getProperty("version", "0");
            if (AppInfo.compareVersions(version, AppInfo.VERSION) <= 0 || !Files.exists(file)) {
                Files.deleteIfExists(file);
                return false;
            }
            String got = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
            if (!got.equalsIgnoreCase(p.getProperty("sha256", ""))) {
                LOG.warning("Pending update does not match; deleted");
                Files.deleteIfExists(file);
                return false;
            }
            return launchInstaller(file);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Could not run pending update", e);
            return false;
        }
    }

    /**
     * Starts the installer. On Windows the .msi runs with a progress window and
     * Tienda is started again afterwards. Elsewhere the folder holding the
     * download is opened so it can be installed by hand.
     *
     * @return true if Tienda should now exit
     */
    public static boolean launchInstaller(Path installer) throws Exception {
        String os = System.getProperty("os.name", "").toLowerCase();
        String file = installer.toAbsolutePath().toString();
        if (os.contains("win") && file.toLowerCase().endsWith(".msi")) {
            String relaunch = ProcessHandle.current().info().command().orElse("");
            boolean canRelaunch = relaunch.toLowerCase().endsWith(".exe")
                    && !relaunch.toLowerCase().endsWith("java.exe") && !relaunch.toLowerCase().endsWith("javaw.exe");
            String cmd = "msiexec /i \"" + file + "\" /passive /norestart"
                    + (canRelaunch ? " && start \"\" \"" + relaunch + "\"" : "");
            LOG.log(Level.INFO, "Starting update: {0}", cmd);
            new ProcessBuilder("cmd", "/c", cmd).start();
            return true;
        }
        LOG.log(Level.INFO, "Update downloaded to {0} (install it by hand on this system)", file);
        if (java.awt.Desktop.isDesktopSupported()) {
            try {
                java.awt.Desktop.getDesktop().open(installer.getParent().toFile());
            } catch (Exception ignore) {
                // No file manager available.
            }
        }
        return false;
    }

    /** Folder for downloaded updates: &lt;data folder&gt;/updates. */
    public static Path updatesDir() throws java.io.IOException {
        Path d = new File(AppPaths.dataDir(), "updates").toPath();
        Files.createDirectories(d);
        return d;
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    /** https only; plain http is accepted for this computer (localhost) so releases can be tested. */
    private static boolean allowed(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        if (url.startsWith("https://")) {
            return true;
        }
        return url.startsWith("http://localhost:") || url.startsWith("http://127.0.0.1:");
    }

    /** The manifest address: -Dtienda.update.url, else update.url in application.properties. */
    static String configuredUrl() {
        String override = System.getProperty("tienda.update.url");
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        try (InputStream in = UpdateChecker.class.getClassLoader()
                .getResourceAsStream("resources/application.properties")) {
            if (in == null) {
                return "";
            }
            Properties p = new Properties();
            p.load(in);
            return p.getProperty("update.url", "").replace("\"", "").trim();
        } catch (Exception e) {
            return "";
        }
    }
}
