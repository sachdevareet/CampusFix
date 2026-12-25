package com.campusfix.api;

import com.campusfix.config.DBConnection;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ApiServer {
    private static final SecureRandom RNG = new SecureRandom();

    public static void start(int port) throws IOException {
        ensureSchema();
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", ApiServer::handle);
        server.setExecutor(null);
        server.start();
        System.out.println("CampusFix Web Server running at http://localhost:" + port + "/index.html");
    }

    private static String hashPassword(String plain) {
        byte[] salt = new byte[16];
        RNG.nextBytes(salt);
        String saltHex = HexFormat.of().formatHex(salt);
        return saltHex + "$" + sha256Hex(saltHex + ":" + plain);
    }

    private static boolean verifyPassword(String plain, String stored) {
        if (stored == null || stored.isBlank()) return false;
        int sep = stored.indexOf('$');
        if (sep <= 0) {
            return plain.equals(stored);
        }
        String saltHex = stored.substring(0, sep);
        String expected = stored.substring(sep + 1);
        String actual = sha256Hex(saltHex + ":" + plain);
        return MessageDigest.isEqual(
            actual.getBytes(StandardCharsets.UTF_8),
            expected.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static boolean isHashed(String stored) {
        return stored != null && stored.indexOf('$') > 0;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void ensureSchema() {
        try (Connection c = DBConnection.getConnection(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS complaint_assignments (" +
                       "complaint_id INT PRIMARY KEY, " +
                       "department VARCHAR(100) NOT NULL DEFAULT 'Unassigned', " +
                       "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP)");
            try {
                st.execute("ALTER TABLE users ADD COLUMN password_hash VARCHAR(255) NOT NULL DEFAULT 'student123'");
            } catch (SQLException ignore) {}
            try {
                st.execute("ALTER TABLE users ADD COLUMN department VARCHAR(100) NOT NULL DEFAULT 'ALL'");
            } catch (SQLException ignore) {}
            try {
                st.execute("ALTER TABLE complaints ADD COLUMN resolution_note VARCHAR(500) NOT NULL DEFAULT ''");
            } catch (SQLException ignore) {}

            seedStaff(c, "Main Admin", "admin@campusfix.local", "admin123", "ADMIN", "ALL");
            seedStaff(c, "Second Admin", "admin2@campusfix.local", "admin2@2026", "ADMIN", "ALL");
            seedStaff(c, "Electrical Desk", "electrical@campusfix.local", "elec@2026", "ADMIN", "Electrical");
            seedStaff(c, "IT & WiFi Desk", "it@campusfix.local", "wifi@2026", "ADMIN", "IT & WiFi");
            seedStaff(c, "Plumbing Desk", "plumbing@campusfix.local", "plumb@2026", "ADMIN", "Plumbing");
            seedStaff(c, "Housekeeping Desk", "housekeeping@campusfix.local", "clean@2026", "ADMIN", "Housekeeping");
            seedStaff(c, "Hostel Maintenance", "hostel@campusfix.local", "hostel@2026", "ADMIN", "Hostel Maintenance");

            st.execute("UPDATE users SET password_hash = '" + hashPassword("admin123") + "' WHERE LOWER(email) = 'admin@campusfix.local' AND (password_hash IS NULL OR password_hash = '')");
            st.execute("UPDATE users SET department = 'ALL' WHERE role = 'ADMIN' AND (department IS NULL OR department = '')");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void seedStaff(Connection c, String name, String email, String pass, String role, String dept) {
        String check = "SELECT user_id FROM users WHERE LOWER(email) = ? LIMIT 1";
        try (PreparedStatement ps = c.prepareStatement(check)) {
            ps.setString(1, email.toLowerCase());
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return;
        } catch (Exception ignored) {}

        String ins = "INSERT INTO users (full_name, email, role, password_hash, department) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ips = c.prepareStatement(ins)) {
            ips.setString(1, name);
            ips.setString(2, email.toLowerCase());
            ips.setString(3, role);
            ips.setString(4, hashPassword(pass));
            ips.setString(5, dept);
            ips.executeUpdate();
        } catch (Exception ignored) {}
    }

    private static void handle(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();

        if ("OPTIONS".equalsIgnoreCase(method)) {
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            ex.getResponseHeaders().add("Access-Control-Allow-Methods", "GET,POST,PATCH,OPTIONS");
            ex.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type,X-User-Id");
            ex.sendResponseHeaders(204, -1);
            return;
        }

        if (path.startsWith("/api/")) {
            handleApi(ex, method, path);
            return;
        }

        if ("/".equals(path)) path = "/index.html";
        Path file = Paths.get("web", path.substring(1)).normalize();
        if (!file.startsWith(Paths.get("web").normalize()) || !Files.exists(file)) {
            sendText(ex, 404, "Not found");
            return;
        }
        String ct = contentType(file.toString());
        byte[] bytes = Files.readAllBytes(file);
        ex.getResponseHeaders().add("Content-Type", ct);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static int getRequestUserId(HttpExchange ex) {
        String headerId = ex.getRequestHeaders().getFirst("X-User-Id");
        if (headerId != null && !headerId.isBlank()) {
            try { return Integer.parseInt(headerId.trim()); } catch (NumberFormatException ignored) {}
        }
        String rawQuery = ex.getRequestURI().getRawQuery();
        if (rawQuery != null) {
            for (String pair : rawQuery.split("&")) {
                String[] kv = pair.split("=", 2);
                if (kv.length == 2 && "userId".equals(URLDecoder.decode(kv[0], StandardCharsets.UTF_8))) {
                    try { return Integer.parseInt(URLDecoder.decode(kv[1], StandardCharsets.UTF_8).trim()); } catch (NumberFormatException ignored) {}
                }
            }
        }
        return -1;
    }

    private static void handleApi(HttpExchange ex, String method, String path) throws IOException {
        if ("POST".equalsIgnoreCase(method) && "/api/auth/login".equals(path)) {
            String body = readBody(ex);
            String email = extractString(body, "email").trim().toLowerCase();
            String password = extractString(body, "password").trim();
            String role = extractString(body, "role").trim().toUpperCase();
            String mode = extractString(body, "mode").trim().toUpperCase();
            String fullName = extractString(body, "fullName").trim();

            if (email.isBlank() || password.isBlank()) {
                sendJson(ex, 400, "{\"error\":\"Email and password are required.\"}");
                return;
            }

            String sql = "SELECT user_id, full_name, email, role, password_hash, COALESCE(department, 'ALL') AS department FROM users WHERE LOWER(email) = ? LIMIT 1";
            try (Connection c = DBConnection.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, email);
                ResultSet rs = ps.executeQuery();

                if (rs.next()) {
                    if ("REGISTER".equals(mode)) {
                        sendJson(ex, 409, "{\"error\":\"Account already exists! Click 'Already a user? Sign In' to enter your old password.\"}");
                        return;
                    }
                    int userId = rs.getInt("user_id");
                    String dbRole = rs.getString("role");
                    String dbPass = rs.getString("password_hash");
                    String dbDept = rs.getString("department");

                    if (!role.equalsIgnoreCase(dbRole)) {
                        sendJson(ex, 403, "{\"error\":\"Access denied: this email belongs to " + esc(dbRole) + ", not " + esc(role) + ".\"}");
                        return;
                    }
                    if (!verifyPassword(password, dbPass)) {
                        sendJson(ex, 401, "{\"error\":\"Incorrect password for this account.\"}");
                        return;
                    }
                    if (!isHashed(dbPass)) {
                        try (PreparedStatement ups = c.prepareStatement("UPDATE users SET password_hash = ? WHERE user_id = ?")) {
                            ups.setString(1, hashPassword(password));
                            ups.setInt(2, userId);
                            ups.executeUpdate();
                        } catch (Exception ignored) {}
                    }

                    String json = String.format(
                        "{\"userId\":%d,\"fullName\":\"%s\",\"email\":\"%s\",\"role\":\"%s\",\"department\":\"%s\"}",
                        userId,
                        esc(rs.getString("full_name")),
                        esc(rs.getString("email")),
                        esc(dbRole),
                        esc(dbDept)
                    );
                    sendJson(ex, 200, json);
                    return;
                }

                if ("ADMIN".equals(role)) {
                    sendJson(ex, 403, "{\"error\":\"Admin/staff account not found. Student accounts cannot access the Admin portal.\"}");
                    return;
                }
                if (!"REGISTER".equals(mode)) {
                    sendJson(ex, 404, "{\"error\":\"No account found with this email. Please register as a New User first.\"}");
                    return;
                }

                if (fullName.isBlank()) {
                    String prefix = email.contains("@") ? email.substring(0, email.indexOf('@')) : email;
                    fullName = prefix.replace('.', ' ').replace('_', ' ');
                }

                String ins = "INSERT INTO users (full_name, email, role, password_hash, department) VALUES (?, ?, 'STUDENT', ?, 'NONE')";
                try (PreparedStatement ips = c.prepareStatement(ins, Statement.RETURN_GENERATED_KEYS)) {
                    ips.setString(1, fullName);
                    ips.setString(2, email);
                    ips.setString(3, hashPassword(password));
                    ips.executeUpdate();
                    ResultSet keys = ips.getGeneratedKeys();
                    int newId = keys.next() ? keys.getInt(1) : 0;
                    String json = String.format(
                        "{\"userId\":%d,\"fullName\":\"%s\",\"email\":\"%s\",\"role\":\"STUDENT\",\"department\":\"NONE\"}",
                        newId, esc(fullName), esc(email)
                    );
                    sendJson(ex, 200, json);
                }
            } catch (Exception e) {
                sendJson(ex, 500, "{\"error\":\"" + esc(e.getMessage()) + "\"}");
            }
            return;
        }

        if ("POST".equalsIgnoreCase(method) && "/api/admin/staff".equals(path)) {
            int reqUserId = getRequestUserId(ex);
            String body = readBody(ex);
            String fullName = extractString(body, "fullName").trim();
            String email = extractString(body, "email").trim().toLowerCase();
            String password = extractString(body, "password").trim();
            String department = extractString(body, "department").trim();
            if (department.isBlank()) department = "ALL";

            if (fullName.isBlank() || email.isBlank() || password.isBlank()) {
                sendJson(ex, 400, "{\"error\":\"Name, email, and password are required.\"}");
                return;
            }

            try (Connection c = DBConnection.getConnection()) {
                if (reqUserId > 0) {
                    String authSql = "SELECT role, COALESCE(department, 'ALL') AS department FROM users WHERE user_id = ?";
                    try (PreparedStatement aps = c.prepareStatement(authSql)) {
                        aps.setInt(1, reqUserId);
                        ResultSet ars = aps.executeQuery();
                        if (!ars.next() || !"ADMIN".equalsIgnoreCase(ars.getString("role")) || !"ALL".equalsIgnoreCase(ars.getString("department"))) {
                            sendJson(ex, 403, "{\"error\":\"Only Main Admin can create staff accounts.\"}");
                            return;
                        }
                    }
                }
                String check = "SELECT user_id FROM users WHERE LOWER(email) = ? LIMIT 1";
                try (PreparedStatement ps = c.prepareStatement(check)) {
                    ps.setString(1, email);
                    if (ps.executeQuery().next()) {
                        sendJson(ex, 409, "{\"error\":\"This email already has an account.\"}");
                        return;
                    }
                }
                String ins = "INSERT INTO users (full_name, email, role, password_hash, department) VALUES (?, ?, 'ADMIN', ?, ?)";
                try (PreparedStatement ips = c.prepareStatement(ins)) {
                    ips.setString(1, fullName);
                    ips.setString(2, email);
                    ips.setString(3, hashPassword(password));
                    ips.setString(4, department);
                    ips.executeUpdate();
                }
                sendJson(ex, 201, "{\"created\":true}");
            } catch (Exception e) {
                sendJson(ex, 500, "{\"error\":\"" + esc(e.getMessage()) + "\"}");
            }
            return;
        }

        if ("GET".equalsIgnoreCase(method) && "/api/complaints".equals(path)) {
            int reqUserId = getRequestUserId(ex);
            String role = "ADMIN";
            String scopeDept = "ALL";

            try (Connection c = DBConnection.getConnection()) {
                if (reqUserId > 0) {
                    String uSql = "SELECT role, COALESCE(department, 'ALL') AS department FROM users WHERE user_id = ?";
                    try (PreparedStatement ups = c.prepareStatement(uSql)) {
                        ups.setInt(1, reqUserId);
                        ResultSet urs = ups.executeQuery();
                        if (!urs.next()) {
                            sendJson(ex, 401, "{\"error\":\"Unauthorized user.\"}");
                            return;
                        }
                        role = urs.getString("role").toUpperCase();
                        scopeDept = urs.getString("department");
                    }
                }

                StringBuilder sql = new StringBuilder(
                    "SELECT c.complaint_id, c.user_id, u.full_name, u.email, c.title, c.description, c.priority, c.status, " +
                    "COALESCE(c.resolution_note, '') AS resolution_note, COALESCE(a.department, 'Unassigned') AS department " +
                    "FROM complaints c " +
                    "LEFT JOIN users u ON c.user_id = u.user_id " +
                    "LEFT JOIN complaint_assignments a ON c.complaint_id = a.complaint_id "
                );

                boolean filterByUser = "STUDENT".equals(role) && reqUserId > 0;
                boolean filterByDept = "ADMIN".equals(role) && !"ALL".equalsIgnoreCase(scopeDept);

                if (filterByUser) sql.append("WHERE c.user_id = ? ");
                else if (filterByDept) sql.append("WHERE LOWER(COALESCE(a.department, 'Unassigned')) = LOWER(?) ");
                sql.append("ORDER BY c.complaint_id DESC");

                StringBuilder sb = new StringBuilder("[");
                try (PreparedStatement ps = c.prepareStatement(sql.toString())) {
                    if (filterByUser) ps.setInt(1, reqUserId);
                    else if (filterByDept) ps.setString(1, scopeDept);

                    try (ResultSet rs = ps.executeQuery()) {
                        boolean first = true;
                        while (rs.next()) {
                            if (!first) sb.append(",");
                            first = false;
                            sb.append(String.format(
                                "{\"complaintId\":%d,\"userId\":%d,\"studentName\":\"%s\",\"studentEmail\":\"%s\",\"title\":\"%s\",\"description\":\"%s\",\"priority\":\"%s\",\"status\":\"%s\",\"resolutionNote\":\"%s\",\"department\":\"%s\"}",
                                rs.getInt("complaint_id"),
                                rs.getInt("user_id"),
                                esc(rs.getString("full_name")),
                                esc(rs.getString("email")),
                                esc(rs.getString("title")),
                                esc(rs.getString("description")),
                                esc(rs.getString("priority")),
                                esc(rs.getString("status")),
                                esc(rs.getString("resolution_note")),
                                esc(rs.getString("department"))
                            ));
                        }
                    }
                }
                sb.append("]");
                sendJson(ex, 200, sb.toString());
            } catch (Exception e) {
                sendJson(ex, 500, "{\"error\":\"" + esc(e.getMessage()) + "\"}");
            }
            return;
        }

        if ("POST".equalsIgnoreCase(method) && "/api/complaints".equals(path)) {
            String body = readBody(ex);
            int userId = extractInt(body, "userId", 1);
            String title = extractString(body, "title");
            String desc = extractString(body, "description");
            String prio = extractString(body, "priority");
            String dept = extractString(body, "department").trim();
            if (prio.isBlank()) prio = "MEDIUM";
            if (dept.isBlank()) dept = "Unassigned";

            String sql = "INSERT INTO complaints (user_id, title, description, priority, status, resolution_note) VALUES (?, ?, ?, ?, 'PENDING', '')";
            try (Connection c = DBConnection.getConnection(); PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setInt(1, userId);
                ps.setString(2, title);
                ps.setString(3, desc);
                ps.setString(4, prio);
                ps.executeUpdate();
                ResultSet keys = ps.getGeneratedKeys();
                int complaintId = keys.next() ? keys.getInt(1) : 0;

                if (complaintId > 0) {
                    String up = "INSERT INTO complaint_assignments (complaint_id, department) VALUES (?, ?) " +
                                "ON DUPLICATE KEY UPDATE department = VALUES(department)";
                    try (PreparedStatement aps = c.prepareStatement(up)) {
                        aps.setInt(1, complaintId);
                        aps.setString(2, dept);
                        aps.executeUpdate();
                    }
                }
                sendJson(ex, 201, "{\"created\":true,\"complaintId\":" + complaintId + "}");
            } catch (Exception e) {
                sendJson(ex, 500, "{\"error\":\"" + esc(e.getMessage()) + "\"}");
            }
            return;
        }

        Matcher m = Pattern.compile("^/api/complaints/(\\d+)/status$").matcher(path);
        if ("PATCH".equalsIgnoreCase(method) && m.matches()) {
            int id = Integer.parseInt(m.group(1));
            int reqUserId = getRequestUserId(ex);
            String body = readBody(ex);
            String status = extractString(body, "status");
            String dept = extractString(body, "department").trim();
            String note = extractString(body, "note").trim();

            try (Connection c = DBConnection.getConnection()) {
                if (reqUserId > 0) {
                    String uSql = "SELECT role, COALESCE(department, 'ALL') AS department FROM users WHERE user_id = ?";
                    try (PreparedStatement ups = c.prepareStatement(uSql)) {
                        ups.setInt(1, reqUserId);
                        ResultSet urs = ups.executeQuery();
                        if (!urs.next() || !"ADMIN".equalsIgnoreCase(urs.getString("role"))) {
                            sendJson(ex, 403, "{\"error\":\"Only admin/staff can update complaint status.\"}");
                            return;
                        }
                        String scopeDept = urs.getString("department");
                        if (!"ALL".equalsIgnoreCase(scopeDept)) {
                            String curDept = "Unassigned";
                            try (PreparedStatement cps = c.prepareStatement("SELECT COALESCE(department, 'Unassigned') FROM complaint_assignments WHERE complaint_id = ?")) {
                                cps.setInt(1, id);
                                ResultSet crs = cps.executeQuery();
                                if (crs.next()) curDept = crs.getString(1);
                            }
                            if (!scopeDept.equalsIgnoreCase(curDept)) {
                                sendJson(ex, 403, "{\"error\":\"Access denied: this complaint belongs to " + esc(curDept) + ".\"}");
                                return;
                            }
                            dept = scopeDept;
                        }
                    }
                }

                String upSql = body.contains("\"note\"")
                    ? "UPDATE complaints SET status = ?, resolution_note = ? WHERE complaint_id = ?"
                    : "UPDATE complaints SET status = ? WHERE complaint_id = ?";
                try (PreparedStatement ps = c.prepareStatement(upSql)) {
                    ps.setString(1, status);
                    if (body.contains("\"note\"")) {
                        ps.setString(2, note);
                        ps.setInt(3, id);
                    } else {
                        ps.setInt(2, id);
                    }
                    ps.executeUpdate();
                }
                if (!dept.isBlank()) {
                    String up = "INSERT INTO complaint_assignments (complaint_id, department) VALUES (?, ?) " +
                                "ON DUPLICATE KEY UPDATE department = VALUES(department)";
                    try (PreparedStatement ps2 = c.prepareStatement(up)) {
                        ps2.setInt(1, id);
                        ps2.setString(2, dept);
                        ps2.executeUpdate();
                    }
                }
                sendJson(ex, 200, "{\"updated\":true}");
            } catch (Exception e) {
                sendJson(ex, 500, "{\"error\":\"" + esc(e.getMessage()) + "\"}");
            }
            return;
        }

        sendJson(ex, 404, "{\"error\":\"Endpoint not found\"}");
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String extractString(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    private static int extractInt(String json, String key, int def) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(\\d+)").matcher(json);
        return m.find() ? Integer.parseInt(m.group(1)) : def;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }

    private static void sendJson(HttpExchange ex, int code, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static void sendText(HttpExchange ex, int code, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/plain; charset=UTF-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static String contentType(String p) {
        if (p.endsWith(".html")) return "text/html; charset=UTF-8";
        if (p.endsWith(".css")) return "text/css; charset=UTF-8";
        if (p.endsWith(".js")) return "application/javascript; charset=UTF-8";
        return "application/octet-stream";
    }
}