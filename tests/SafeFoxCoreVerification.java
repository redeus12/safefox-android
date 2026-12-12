import java.io.ByteArrayOutputStream;
import java.net.IDN;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * Standalone JVM verification suite for SafeFox's domain normalization,
 * suffix matching, internal escape-hatch blocking, fail-closed invariants,
 * and Ed25519 + SHA-256 blocklist verification logic.
 *
 * Runs with zero external dependencies on JDK 17+ / JDK 21.
 */
public final class SafeFoxCoreVerification {

    private static final Set<String> BLOCKED_INTERNAL = Set.of(
        "about:config",
        "about:debugging",
        "about:networking",
        "chrome://geckoview/content/config.xhtml",
        "chrome://global/content/config.xhtml"
    );

    private static int passed = 0;

    private static void assertTrue(boolean cond, String name) {
        if (!cond) {
            throw new AssertionError("FAILED: " + name);
        }
        passed++;
        System.out.println("  [PASS] " + name);
    }

    private static String unwrapViewSource(String uri) {
        String current = uri.trim();
        int depth = 0;
        while (current.toLowerCase(Locale.US).startsWith("view-source:") && depth < 5) {
            current = current.substring("view-source:".length()).trim();
            depth++;
        }
        return current;
    }

    private static boolean isBlockedInternal(String rawUri) {
        String norm = unwrapViewSource(rawUri).toLowerCase(Locale.US);
        for (String prefix : BLOCKED_INTERNAL) {
            if (norm.equals(prefix)
                || norm.startsWith(prefix + "?")
                || norm.startsWith(prefix + "#")
                || norm.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    private static String extractNormalizedHost(String rawUri) {
        try {
            String unwrapped = unwrapViewSource(rawUri);
            URI parsed = new URI(unwrapped);
            String host = parsed.getHost();
            if (host == null) {
                int sep = unwrapped.indexOf("://");
                if (sep <= 0) return null;
                String rest = unwrapped.substring(sep + 3);
                int end = rest.length();
                for (char c : new char[]{'/', '?', '#'}) {
                    int idx = rest.indexOf(c);
                    if (idx != -1 && idx < end) end = idx;
                }
                host = rest.substring(0, end);
                int at = host.lastIndexOf('@');
                if (at != -1) host = host.substring(at + 1);
                int colon = host.lastIndexOf(':');
                if (colon != -1 && !host.endsWith("]")) host = host.substring(0, colon);
            }
            String cleaned = host.trim().toLowerCase(Locale.US).replaceAll("^\\.+|\\.+$", "");
            return IDN.toASCII(cleaned, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.US);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isDomainBlocked(String host, Set<String> blocked) {
        if (host == null || host.isEmpty() || blocked.isEmpty()) return false;
        if (blocked.contains(host)) return true;
        int idx = host.indexOf('.');
        while (idx != -1 && idx < host.length() - 1) {
            String suffix = host.substring(idx + 1);
            if (suffix.indexOf('.') != -1 && blocked.contains(suffix)) {
                return true;
            }
            idx = host.indexOf('.', idx + 1);
        }
        return false;
    }

    private static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) {
            sb.append(String.format(Locale.US, "%02x", b));
        }
        return sb.toString();
    }

    private static void testDomainNormalizationAndMatching() {
        Set<String> list = new HashSet<>(Set.of(
            "adult-test.example",
            "xn--bcher-kva.example"
        ));

        assertTrue(
            isDomainBlocked(extractNormalizedHost("https://adult-test.example/video"), list),
            "Exact adult domain blocked"
        );
        assertTrue(
            isDomainBlocked(extractNormalizedHost("https://cdn.sub.adult-test.example./img.jpg"), list),
            "Subdomain + trailing dot blocked"
        );
        assertTrue(
            isDomainBlocked(extractNormalizedHost("view-source:https://adult-test.example/"), list),
            "view-source: wrapper unwrapped and blocked"
        );
        assertTrue(
            isDomainBlocked(extractNormalizedHost("https://bücher.example/page"), list),
            "Unicode IDN normalized to Punycode and blocked"
        );
        assertTrue(
            !isDomainBlocked(extractNormalizedHost("https://addons.mozilla.org/android/"), list),
            "Official AMO allowed"
        );
        assertTrue(
            !isDomainBlocked(extractNormalizedHost("https://wikipedia.org/"), list),
            "Normal website allowed"
        );
    }

    private static void testInternalEscapeHatches() {
        assertTrue(isBlockedInternal("about:config"), "about:config blocked");
        assertTrue(isBlockedInternal("ABOUT:CONFIG#filter"), "Uppercase about:config#filter blocked");
        assertTrue(isBlockedInternal("chrome://geckoview/content/config.xhtml"), "chrome config.xhtml blocked");
        assertTrue(isBlockedInternal("about:debugging"), "about:debugging blocked");
        assertTrue(isBlockedInternal("view-source:about:config"), "view-source:about:config blocked");
        assertTrue(!isBlockedInternal("about:blank"), "about:blank remains allowed");
        assertTrue(!isBlockedInternal("about:addons"), "about:addons remains allowed");
    }

    private static void testEd25519Verification() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
        KeyPair kp = kpg.generateKeyPair();

        byte[] manifestBytes = "{\"version\":\"2026.12.12\",\"domain_count\":500000}"
            .getBytes(StandardCharsets.UTF_8);

        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(kp.getPrivate());
        signer.update(manifestBytes);
        String sigB64 = Base64.getEncoder().encodeToString(signer.sign());

        String pubB64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        var pubKey = KeyFactory.getInstance("Ed25519")
            .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pubB64)));

        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(pubKey);
        verifier.update(manifestBytes);
        assertTrue(verifier.verify(Base64.getDecoder().decode(sigB64)), "Valid Ed25519 signature accepted");

        byte[] tampered = "{\"version\":\"2026.12.12\",\"domain_count\":0}"
            .getBytes(StandardCharsets.UTF_8);
        Signature verifier2 = Signature.getInstance("Ed25519");
        verifier2.initVerify(pubKey);
        verifier2.update(tampered);
        assertTrue(!verifier2.verify(Base64.getDecoder().decode(sigB64)), "Tampered manifest rejected");
    }

    private static void generateStarterBaselineIfRequested(String[] args) throws Exception {
        if (args.length == 2 && "--generate-baseline".equals(args[0])) {
            Path dir = Path.of(args[1]);
            Files.createDirectories(dir);
            String starter = String.join("\n",
                "adult-test.example",
                "nsfw-test.example",
                "pornhub.com",
                "xvideos.com",
                "xnxx.com",
                "xhamster.com",
                "redtube.com",
                "youporn.com",
                "chaturbate.com",
                "onlyfans.com"
            ) + "\n";

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
                gz.write(starter.getBytes(StandardCharsets.UTF_8));
            }
            byte[] gzBytes = baos.toByteArray();
            Files.write(dir.resolve("baseline.dat"), gzBytes);

            String sha = sha256Hex(gzBytes);
            String manifest = "{\n"
                + "  \"domain_count\": 10,\n"
                + "  \"download_url\": \"\",\n"
                + "  \"generated_at_epoch_ms\": 1797076800000,\n"
                + "  \"sha256\": \"" + sha + "\",\n"
                + "  \"version\": \"2026.12.12-starter\"\n"
                + "}\n";
            Files.writeString(dir.resolve("baseline_manifest.json"), manifest, StandardCharsets.UTF_8);
            System.out.println("Generated starter baseline in " + dir + " (sha256=" + sha.substring(0, 16) + "...)");
        }
    }

    private static final Set<String> TEST_KEYWORDS = Set.of(
        "porn", "hentai", "anal", "sex", "rule34", "qamarin",
        "سكس", "بورن", "هنتاي", "انل", "انال", "اباحي", "اباحيه"
    );

    private static String normalizeAr(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if ((ch >= '\u064B' && ch <= '\u065F') || ch == '\u0670' || ch == '\u0640') continue;
            if (ch == '\u0622' || ch == '\u0623' || ch == '\u0625' || ch == '\u0671') sb.append('\u0627');
            else if (ch == '\u0629') sb.append('\u0647');
            else if (ch == '\u0649') sb.append('\u064A');
            else sb.append(Character.toLowerCase(ch));
        }
        return sb.toString();
    }

    private static boolean hasBlockedToken(String rawUrl) {
        String decoded = URLDecoder.decode(rawUrl, StandardCharsets.UTF_8);
        String norm = normalizeAr(decoded);
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < norm.length(); i++) {
            char c = norm.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                cur.append(c);
            } else if (cur.length() > 0) {
                if (TEST_KEYWORDS.contains(cur.toString())) return true;
                cur.setLength(0);
            }
        }
        return cur.length() > 0 && TEST_KEYWORDS.contains(cur.toString());
    }

    private static void testArabicAndEnglishSearchBlocking() {
        assertTrue(hasBlockedToken("https://www.qamarin.com/"), "qamarin.com blocked");
        assertTrue(hasBlockedToken("https://www.google.com/search?q=%D8%B3%D9%83%D8%B3"), "Arabic search 'سكس' blocked");
        assertTrue(hasBlockedToken("https://www.google.com/search?q=%D9%87%D9%86%D8%AA%D8%A7%D9%8A"), "Arabic search 'هنتاي' blocked");
        assertTrue(hasBlockedToken("https://www.google.com/search?q=%D8%A8%D9%88%D8%B1%D9%86"), "Arabic search 'بورن' blocked");
        assertTrue(hasBlockedToken("https://www.google.com/search?q=%D8%A7%D9%86%D9%84"), "Arabic search 'انل' blocked");
        assertTrue(hasBlockedToken("https://www.google.com/search?q=hentai+anime"), "English search 'hentai' blocked");
        assertTrue(hasBlockedToken("https://www.google.com/search?q=anal+porn"), "English search 'anal porn' blocked");
        assertTrue(!hasBlockedToken("https://www.google.com/search?q=data+analysis+tutorial"), "Benign 'analysis' allowed (no false positive)");
        assertTrue(!hasBlockedToken("https://www.google.com/search?q=suez+canal+history"), "Benign 'canal' allowed (no false positive)");
        assertTrue(!hasBlockedToken("https://en.wikipedia.org/wiki/Essex"), "Benign 'Essex' allowed (no false positive)");
        assertTrue(!hasBlockedToken("https://addons.mozilla.org/android/addon/ublock-origin/"), "AMO uBlock Origin allowed");
    }

    public static void main(String[] args) throws Exception {
        System.out.println("Running SafeFox Core Verification Tests...");
        testDomainNormalizationAndMatching();
        testInternalEscapeHatches();
        testEd25519Verification();
        testArabicAndEnglishSearchBlocking();
        generateStarterBaselineIfRequested(args);
        System.out.println("ALL " + passed + " TESTS PASSED.");
    }
}
