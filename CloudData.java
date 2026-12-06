import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.sql.*;
import java.util.*;

final class CloudData {
    private final Path cache;
    private final Path seed;
    private final String url;
    private final Properties credentials = new Properties();
    private final SecretKeySpec cookieKey;
    private final Set<Path> changed = new LinkedHashSet<>();
    private Connection connection;
    private long cachedVersion = -1;
    private long version;
    private boolean committed;

    CloudData(Path cache, Path seed, String url, String user, String password) {
        this.cache = cache.toAbsolutePath().normalize();
        this.seed = seed.toAbsolutePath().normalize();
        this.url = url;
        if (this.cache.startsWith(this.seed) || this.seed.startsWith(this.cache)) {
            throw new IllegalArgumentException("Cloud cache and seed directories must be separate");
        }
        if (user.isBlank() || password.isBlank()) {
            throw new IllegalArgumentException("Cloud database credentials are required");
        }
        byte[] key = hmac(new SecretKeySpec(password.getBytes(StandardCharsets.UTF_8), "HmacSHA256"),
            "Hungry Terps reviewer cookie v1");
        cookieKey = new SecretKeySpec(key, "HmacSHA256");
        credentials.setProperty("user", user);
        credentials.setProperty("password", password);
        credentials.setProperty("sslmode", "verify-full");
        credentials.setProperty("sslrootcert", System.getenv().getOrDefault("SUPABASE_CA_CERT", "prod-ca-2021.crt"));
        credentials.setProperty("connectTimeout", "8");
        credentials.setProperty("prepareThreshold", "-1");
        credentials.setProperty("socketTimeout", "90");
        credentials.setProperty("ApplicationName", "Hungry Terps");
    }

    private static byte[] hmac(SecretKeySpec key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cookie signing unavailable", e);
        }
    }

    String signCookie(String id) {
        return HexFormat.of().formatHex(hmac(cookieKey, id));
    }

    boolean validCookie(String id, String signature) {
        return signature != null && MessageDigest.isEqual(
            hmac(cookieKey, id), HexFormat.of().parseHex(signature));
    }

    void initialize() throws IOException, SQLException {
        try {
            begin();
            if (version == 0) {
                if (!Files.isDirectory(seed)) throw new IOException("Missing seed data directory");
                try (var walk = Files.walk(seed)) {
                    var files = walk.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        .filter(path -> !path.getFileName().toString().startsWith(".")).toList();
                    if (files.isEmpty()) throw new IOException("Seed data directory is empty");
                    try (var insert = writeStatement()) {
                        for (Path file : files) {
                            insert.setString(1, seed.relativize(file).toString());
                            insert.setBytes(2, Files.readAllBytes(file));
                            insert.setLong(3, 1);
                            insert.executeUpdate();
                        }
                    }
                }
                advanceVersion();
                connection.commit();
                committed = true;
            }
        } finally {
            finish();
        }
    }

    void begin() throws SQLException {
        committed = false;
        if (connection == null || connection.isClosed() || !connection.isValid(3)) {
            if (connection != null) connection.close();
            connection = DriverManager.getConnection(url, credentials);
            connection.setAutoCommit(false);
        }
        try (var statement = connection.createStatement()) {
            statement.execute("set local lock_timeout = '25s'");
            try (var result = statement.executeQuery(
                "select version from hungry_terps.state where singleton for update")) {
                if (!result.next()) throw new SQLException("Hungry Terps schema is missing its state row");
                version = result.getLong(1);
            }
        }
    }

    boolean restore() throws IOException, SQLException {
        if (cachedVersion == version) return false;
        List<String> reused = List.of();
        if (cachedVersion < 0) {
            clearCache();
            reused = copyUnchangedSeed();
        }
        var excluded = connection.createArrayOf("text", reused.toArray(String[]::new));
        try (var statement = connection.prepareStatement(
            "select path, body from hungry_terps.files where version > ? and not (path = any (?)) order by path")) {
            statement.setLong(1, cachedVersion);
            statement.setArray(2, excluded);
            statement.setFetchSize(24);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    Path path = cache.resolve(relativePath(rows.getString(1)));
                    byte[] bytes = rows.getBytes(2);
                    if (bytes == null) {
                        Files.deleteIfExists(path);
                        Path parent = path.getParent();
                        while (!parent.equals(cache)) {
                            try { Files.deleteIfExists(parent); }
                            catch (DirectoryNotEmptyException e) { break; }
                            parent = parent.getParent();
                        }
                    } else {
                        Files.createDirectories(path.getParent());
                        Files.write(path, bytes);
                    }
                }
            }
        } finally {
            excluded.free();
        }
        cachedVersion = version;
        return true;
    }

    boolean cacheReady() {
        return cachedVersion >= 0;
    }

    private Path relativePath(String name) throws IOException {
        Path relative = Path.of(name).normalize();
        if (relative.isAbsolute() || relative.toString().isEmpty() || relative.startsWith("..")) {
            throw new IOException("Invalid cloud data path");
        }
        return relative;
    }

    private List<String> copyUnchangedSeed() throws SQLException, IOException {
        var copied = new ArrayList<String>();
        if (!Files.isDirectory(seed)) return copied;
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery(
                 "select path, sha256(body) from hungry_terps.files where version = 1 and body is not null")) {
            while (rows.next()) {
                String name = rows.getString(1);
                Path relative = relativePath(name);
                Path source = seed.resolve(relative);
                if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) continue;
                byte[] bytes = Files.readAllBytes(source);
                if (!MessageDigest.isEqual(digest.digest(bytes), rows.getBytes(2))) continue;
                Path dest = cache.resolve(relative);
                Files.createDirectories(dest.getParent());
                Files.write(dest, bytes);
                copied.add(name);
            }
        }
        return copied;
    }

    private void clearCache() throws IOException {
        if (Files.exists(cache)) {
            try (var walk = Files.walk(cache)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        Files.createDirectories(cache);
    }

    void changed(Path file) {
        Path absolute = file.toAbsolutePath().normalize();
        if (!absolute.startsWith(cache) || absolute.equals(cache)) {
            throw new IllegalArgumentException("Cloud data path is outside the cache");
        }
        changed.add(absolute);
    }

    private PreparedStatement writeStatement() throws SQLException {
        return connection.prepareStatement("""
            insert into hungry_terps.files (path, body, version) values (?, ?, ?)
            on conflict (path) do update set body = excluded.body, version = excluded.version
            """);
    }

    private void advanceVersion() throws SQLException {
        try (var statement = connection.prepareStatement(
            "update hungry_terps.state set version = ? where singleton")) {
            statement.setLong(1, version + 1);
            statement.executeUpdate();
        }
        version++;
    }

    void commit() throws IOException, SQLException {
        if (!changed.isEmpty()) {
            try (var write = writeStatement()) {
                for (Path path : changed) {
                    write.setString(1, cache.relativize(path).toString());
                    write.setBytes(2, Files.exists(path) ? Files.readAllBytes(path) : null);
                    write.setLong(3, version + 1);
                    write.executeUpdate();
                }
            }
            advanceVersion();
        }
        connection.commit();
        cachedVersion = version;
        committed = true;
    }

    void finish() {
        if (!committed) {
            cachedVersion = -1;
            if (connection != null) {
                try { connection.rollback(); }
                catch (SQLException e) {
                    try { connection.close(); } catch (SQLException ignored) {}
                    connection = null;
                }
            }
        }
        changed.clear();
    }

    HttpExchange committingExchange(HttpExchange exchange) {
        return new HttpExchange() {
            @Override public void sendResponseHeaders(int status, long length) throws IOException {
                if (status < 500) {
                    try { commit(); }
                    catch (SQLException e) { throw new IOException("Cloud write failed", e); }
                }
                exchange.sendResponseHeaders(status, length);
            }

            @Override public Headers getRequestHeaders() { return exchange.getRequestHeaders(); }
            @Override public Headers getResponseHeaders() { return exchange.getResponseHeaders(); }
            @Override public URI getRequestURI() { return exchange.getRequestURI(); }
            @Override public String getRequestMethod() { return exchange.getRequestMethod(); }
            @Override public HttpContext getHttpContext() { return exchange.getHttpContext(); }
            @Override public void close() { exchange.close(); }
            @Override public InputStream getRequestBody() { return exchange.getRequestBody(); }
            @Override public OutputStream getResponseBody() { return exchange.getResponseBody(); }
            @Override public InetSocketAddress getRemoteAddress() { return exchange.getRemoteAddress(); }
            @Override public int getResponseCode() { return exchange.getResponseCode(); }
            @Override public InetSocketAddress getLocalAddress() { return exchange.getLocalAddress(); }
            @Override public String getProtocol() { return exchange.getProtocol(); }
            @Override public Object getAttribute(String name) { return exchange.getAttribute(name); }
            @Override public void setAttribute(String name, Object value) { exchange.setAttribute(name, value); }
            @Override public void setStreams(InputStream in, OutputStream out) { exchange.setStreams(in, out); }
            @Override public HttpPrincipal getPrincipal() { return exchange.getPrincipal(); }
        };
    }
}
