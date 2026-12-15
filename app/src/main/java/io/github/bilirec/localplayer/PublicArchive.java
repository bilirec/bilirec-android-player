package io.github.bilirec.localplayer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves the guest configuration the public archive publishes for its own web player. */
final class PublicArchive {
    private static final URI SITE = URI.create("https://vtb.bilirec.org");
    private static final int MAX_PAGE_BYTES = 96 * 1024;
    private static final int MAX_ENTRY_BYTES = 4 * 1024 * 1024;
    private static final Pattern ENTRY = Pattern.compile(
            "<script\\b[^>]*\\bsrc=\"(/assets/[A-Za-z0-9_.-]+\\.js)\"[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final String IDENTIFIER = "[A-Za-z_$][\\w$]*";
    private static final String DNS_LABEL = "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?";
    private static final Pattern GUEST_CONFIG = Pattern.compile(
            "\"(https://(?:" + DNS_LABEL + "\\.)+bilirec\\.org(?::443)?)\"(?:\\.trim\\(\\))?\\s*,\\s*"
            + IDENTIFIER + "\\s*=\\s*\"([A-Za-z0-9_.-]{1,100})\"(?:\\.trim\\(\\))?\\s*,\\s*"
            + IDENTIFIER + "\\s*=\\s*\"([A-Za-z0-9_.!@#$%+\\-]{1,256})\"");

    private PublicArchive() {}

    static boolean isAddress(String address) {
        try {
            URI supplied = URI.create(address);
            return "https".equalsIgnoreCase(supplied.getScheme()) && SITE.getHost().equalsIgnoreCase(supplied.getHost())
                    && (supplied.getPort() == -1 || supplied.getPort() == 443)
                    && (supplied.getRawPath().isEmpty() || "/".equals(supplied.getRawPath()))
                    && supplied.getRawUserInfo() == null && supplied.getRawQuery() == null
                    && supplied.getRawFragment() == null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    static Connection resolve() throws IOException {
        String document = get(SITE.resolve("/"), MAX_PAGE_BYTES);
        Matcher entries = ENTRY.matcher(document);
        while (entries.find()) {
            String entry = get(SITE.resolve(entries.group(1)), MAX_ENTRY_BYTES);
            Matcher setup = GUEST_CONFIG.matcher(entry);
            while (setup.find()) {
                if ("guest".equalsIgnoreCase(setup.group(2))) {
                    return new Connection(setup.group(1), setup.group(2), setup.group(3));
                }
            }
        }
        throw new IOException("无法读取公开录播站的访客连接设置");
    }

    private static String get(URI uri, int limit) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        try {
            ReplayUserAgent.applyTo(connection);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(9000);
            connection.setReadTimeout(12000);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("无法读取公开录播站的访客连接设置");
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[16384];
                for (int read; (read = input.read(buffer)) != -1;) {
                    if (output.size() > limit - read) throw new IOException("公开录播站的连接设置过大");
                    output.write(buffer, 0, read);
                }
                return new String(output.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    static final class Connection {
        final String address, user, password;

        Connection(String address, String user, String password) {
            this.address = address;
            this.user = user;
            this.password = password;
        }
    }
}
