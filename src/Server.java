import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * MiniChat Server
 * Giao thức văn bản, các trường cách nhau bởi dấu "|"
 *
 * Client gửi:
 *   REGISTER|username|password
 *   LOGIN|username|password
 *   CREATE|groupName
 *   JOIN|groupName
 *   MSG|PUBLIC|noiDung
 *   MSG|GROUP|groupName|noiDung
 *   MSG|PRIVATE|toUser|noiDung
 *   LISTGROUPS
 *   LISTUSERS
 *
 * Server trả về:
 *   OK|LOGIN|username
 *   OK|REGISTER|thongBao
 *   ERR|thongBao
 *   INFO|thongBao
 *   MSG|PUBLIC|from|noiDung
 *   MSG|GROUP|groupName|from|noiDung
 *   MSG|PRIVATE|from|noiDung
 *   MSG|PRIVATE_SENT|toUser|noiDung
 *   GROUPS|g1,g2,g3
 *   USERS|u1,u2,u3
 */
public class Server {

    private static final int PORT = Integer.getInteger("minichat.port", 12345);
    private static final String ACCOUNTS_FILE = "accounts.txt";
    private static final String GROUPS_FILE = "groups.txt";
    private static final String HISTORY_FILE = "messages.txt";
    private static final String MEDIA_DIR = "media";
    private static final String AVATAR_DIR = "avatars";
    private static final String COVER_DIR = "covers";
    private static final String PROFILES_FILE = "profiles.txt";

    private static final Path ATTACHMENTS = Path.of("attachments").toAbsolutePath().normalize();
    private static final Map<UUID, Attachment> attachments = new ConcurrentHashMap<>();
    private static final Map<String, ClientHandler> sessions = new ConcurrentHashMap<>();
    private static final Map<String, String> legacyAvatars = new ConcurrentHashMap<>();
    private static final Map<String, String> legacyCovers = new ConcurrentHashMap<>();
    private static final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("minichat-deadline").factory());
    static { deadlines.setRemoveOnCancelPolicy(true); }

    // username -> password verifier
    private static final Map<String, String> accounts = new ConcurrentHashMap<>();
    private static final Map<String, String> aliases = new ConcurrentHashMap<>();
    private static final Map<String, Profile> profiles = new ConcurrentHashMap<>();
    // username -> handler đang online
    private static final Map<String, ClientHandler> onlineUsers = new ConcurrentHashMap<>();
    // groupName -> tập hợp username thành viên
    private static final GroupStore groups = new GroupStore(Path.of(GROUPS_FILE));

    private record Profile(String alias, String gender, String birthDate, String phone,
                           String avatar, String cover) {
        Profile(String alias) {
            this(alias, "", "", "", "", "");
        }
    }

    public static void main(String[] args) throws IOException {
        try (ServerSocket listener = new ServerSocket(PORT)) {
            loadAccounts();
            loadProfiles();
            groups.load(accounts::containsKey);
            Files.createDirectories(ATTACHMENTS);
            if (Files.isSymbolicLink(ATTACHMENTS)) throw new IOException("Thư mục đính kèm không hợp lệ.");
            loadAttachments();
            Files.createDirectories(Path.of(MEDIA_DIR));
            Files.createDirectories(Path.of(AVATAR_DIR));
            Files.createDirectories(Path.of(COVER_DIR));
            System.out.println("[SERVER] MiniChat Server đang chạy tại cổng " + PORT);
            while (true) Thread.startVirtualThread(new ClientHandler(listener.accept()));
        }
    }

    private static void loadAccounts() throws IOException {
        Path file = Path.of(ACCOUNTS_FILE);
        if (!Files.exists(file)) return;
        boolean migrated = false;
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.isBlank()) continue;
                String[] parts = line.split(":", -1);
                if (parts.length < 2) throw new IOException("Dòng tài khoản không hợp lệ.");
                boolean hashed = parts.length >= 4 && "v2".equals(parts[3]) && parts[1].startsWith(Passwords.PREFIX);
                accounts.put(parts[0], hashed ? parts[1] : Passwords.hash(parts[1]));
                aliases.put(parts[0], parts.length >= 3 && !parts[2].isEmpty() ? parts[2] : parts[0]);
                migrated |= !hashed;
            }
        }
        if (migrated) writeAccounts(null, null, null);
    }

    private static void writeAccounts(String newUser, String verifier, String alias) throws IOException {
        writeAtomically(ACCOUNTS_FILE, writer -> {
            for (var entry : accounts.entrySet()) {
                String user = entry.getKey();
                writer.write(user + ":" + entry.getValue() + ":" + aliases.getOrDefault(user, user) + ":v2");
                writer.newLine();
            }
            if (newUser != null) {
                writer.write(newUser + ":" + verifier + ":" + alias + ":v2");
                writer.newLine();
            }
        });
    }

    private static boolean register(String user, String password, String alias) throws IOException {
        String verifier = Passwords.hash(password);
        synchronized (Server.class) {
            if (accounts.keySet().stream().anyMatch(user::equalsIgnoreCase)) return false;
            writeAccounts(user, verifier, alias);
            aliases.put(user, alias);
            accounts.put(user, verifier);
            return true;
        }
    }

    private static void loadProfiles() throws IOException {
        Path file = Path.of(PROFILES_FILE);
        if (!Files.exists(file)) return;
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] p = line.split("\\|", -1);
                if (p.length < 5) continue;
                String user = p[0];
                String alias = decodeText(p[1]);
                if (alias.isEmpty()) alias = user;
                profiles.put(user, new Profile(alias, decodeText(p[2]), decodeText(p[3]), decodeText(p[4]),
                        p.length > 5 ? p[5] : "", p.length > 6 ? p[6] : ""));
            }
        }
    }

    private static Profile profileOf(String user) {
        return profiles.getOrDefault(user, new Profile(aliases.getOrDefault(user, user)));
    }

    private static synchronized void saveProfile(String user, Profile updated) throws IOException {
        // Keep profile text and staged images in the same commit. Older rows and image files are still readable.
        Map<String, Profile> entries = new HashMap<>(profiles);
        entries.put(user, updated);
        writeAtomically(PROFILES_FILE, writer -> {
            for (var entry : entries.entrySet()) {
                Profile profile = entry.getValue();
                writer.write(entry.getKey() + "|" + encodeText(profile.alias) + "|" + encodeText(profile.gender)
                        + "|" + encodeText(profile.birthDate) + "|" + encodeText(profile.phone)
                        + "|" + profile.avatar + "|" + profile.cover + "\n");
            }
        });
        profiles.put(user, updated);
    }

    @FunctionalInterface
    private interface FileContent {
        void write(BufferedWriter writer) throws IOException;
    }

    private static void writeAtomically(String name, FileContent content) throws IOException {
        Path target = Path.of(name).toAbsolutePath();
        Path temporary = Files.createTempFile(target.getParent(), name, ".tmp");
        try {
            try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                content.write(writer);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String decodeText(String value) {
        try { return new String(Base64.getDecoder().decode(value), java.nio.charset.StandardCharsets.UTF_8); }
        catch (IllegalArgumentException e) { return value == null ? "" : value; }
    }

    private static String encodeText(String value) {
        return Base64.getEncoder().encodeToString((value == null ? "" : value).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private record Attachment(String kind, String scope, String from, String to, UUID id,
                              String name, long size, long time) {
        static Attachment parse(String[] fields) {
            if (fields.length != 9 || !"FILE".equals(fields[0])) return null;
            try {
                long size = Long.parseLong(fields[7]);
                if (size < 0 || size > FileExchange.LIMIT) return null;
                return new Attachment(fields[1], fields[2], fields[3], fields[4], UUID.fromString(fields[5]),
                        FileExchange.safeName(decodeText(fields[6])), size, Long.parseLong(fields[8]));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        String recordLine() {
            return "FILE|" + kind + "|" + scope + "|" + from + "|" + to + "|" + id + "|"
                    + encodeText(name) + "|" + size + "|" + time;
        }

        boolean visibleTo(String user) {
            return switch (kind) {
                case "PUBLIC" -> true;
                case "GROUP" -> groupMembers(scope, user);
                case "PRIVATE" -> user.equals(from) || user.equals(to);
                default -> false;
            };
        }

        String event(String user, boolean history) {
            GroupStore.Group group = "GROUP".equals(kind) ? groups.historical(scope) : null;
            String destination = "PRIVATE".equals(kind) ? (user.equals(from) ? to : from) : group == null ? scope : group.name();
            return (history ? "HISTORY_FILE" : "FILE") + "|" + kind + "|" + destination + "|"
                    + from + "|" + encodeText(profileOf(from).alias) + "|" + id + "|" + encodeText(name) + "|" + size + "|" + time
                    + (group == null ? "" : "|" + group.id());
        }

        Path path() {
            // The storage path is based only on a server-generated ID, never the sender's filename.
            return ATTACHMENTS.resolve(id + ".bin");
        }
    }

    private static boolean groupMembers(String scope, String user) {
        GroupStore.Group group = groups.historical(scope);
        return group != null && group.member(user);
    }

    private static void loadAttachments() throws IOException {
        Path history = Path.of(HISTORY_FILE);
        if (!Files.exists(history)) return;
        try (var reader = Files.newBufferedReader(history, StandardCharsets.UTF_8)) {
            for (String line; (line = reader.readLine()) != null;) {
                if (!line.startsWith("FILE|")) continue;
                Attachment file = Attachment.parse(line.split("\\|", -1));
                if (file != null) attachments.put(file.id, file);
            }
        }
    }

    private static void serveTransfer(Socket socket, InputStream in, String request) throws IOException {
        var out = new BufferedOutputStream(socket.getOutputStream());
        String[] fields = request.split("\\|", -1);
        ClientHandler owner = sessions.get(fields[1]);
        if (owner == null || !owner.attach(socket)) {
            FileExchange.header(out, "ERR|Phiên đã hết hạn hoặc đang có quá nhiều lượt truyền.");
            return;
        }
        var limit = deadlines.schedule(() -> closeSocket(socket), FileExchange.TIMEOUT_MS, TimeUnit.MILLISECONDS);
        try {
            if ("UPLOAD".equals(fields[0]) && fields.length == 6) upload(owner, in, out, fields);
            else if ("DOWNLOAD".equals(fields[0]) && fields.length == 3) download(owner, out, fields[2]);
            else FileExchange.header(out, "ERR|Yêu cầu truyền file không hợp lệ.");
        } finally {
            limit.cancel(false);
            owner.detach(socket);
        }
    }

    private static void upload(ClientHandler owner, InputStream in, OutputStream out, String[] fields) throws IOException {
        long size;
        try {
            size = Long.parseLong(fields[5]);
        } catch (NumberFormatException e) {
            size = -1;
        }
        if (size < 0 || size > FileExchange.LIMIT) {
            FileExchange.header(out, "ERR|Chỉ gửi được file tối đa 25 MB.");
            return;
        }
        String kind = fields[2], scope = decodeText(fields[3]), from = owner.username, to = "";
        switch (kind) {
            case "PUBLIC" -> scope = "PUBLIC";
            case "GROUP" -> {
                GroupStore.Group group = groups.find(scope);
                if (group == null || !group.member(from)) {
                    FileExchange.header(out, "ERR|Bạn chưa tham gia nhóm này.");
                    return;
                }
                scope = group.scope();
            }
            case "PRIVATE" -> {
                to = owner.findOnlineUsername(scope);
                if (to == null) {
                    FileExchange.header(out, "ERR|Người nhận không trực tuyến.");
                    return;
                }
                scope = "PRIVATE:" + to;
            }
            default -> {
                FileExchange.header(out, "ERR|Cuộc trò chuyện không hợp lệ.");
                return;
            }
        }
        Path staging = null;
        Attachment file = null;
        boolean moved = false, recorded = false;
        try {
            staging = Files.createTempFile(ATTACHMENTS, "upload-", ".part");
            FileExchange.header(out, "READY");
            try (var target = new BufferedOutputStream(Files.newOutputStream(staging))) {
                FileExchange.copy(in, target, size, ignored -> {});
            }
            if (in.read() != -1 || !owner.connected()
                    || ("GROUP".equals(kind) && !groupMembers(scope, from)))
                throw new IOException("Lượt truyền file không hợp lệ.");
            file = new Attachment(kind, scope, from, to, UUID.randomUUID(),
                    FileExchange.safeName(decodeText(fields[4])), size, System.currentTimeMillis());
            Files.move(staging, file.path(), StandardCopyOption.ATOMIC_MOVE);
            moved = true;
            writeHistory(file.recordLine());
            recorded = true;
            attachments.put(file.id, file);
            for (ClientHandler client : onlineUsers.values()) {
                if (client.username != null && file.visibleTo(client.username))
                    client.sendWhenReady(file.event(client.username, false));
            }
            FileExchange.header(out, "OK|" + file.id);
        } catch (IOException e) {
            if (recorded) throw e;
            FileExchange.header(out, "ERR|Không thể lưu file. Hãy thử gửi lại.");
        } finally {
            if (staging != null) Files.deleteIfExists(staging);
            if (moved && !recorded) Files.deleteIfExists(file.path());
        }
    }

    private static void download(ClientHandler owner, OutputStream out, String id) throws IOException {
        Attachment file;
        try {
            file = attachments.get(UUID.fromString(id));
        } catch (IllegalArgumentException e) {
            file = null;
        }
        if (file == null || !file.visibleTo(owner.username) || !FileExchange.storedFile(file.path(), file.size)) {
            FileExchange.header(out, "ERR|File không còn hoặc bạn không có quyền tải.");
            return;
        }
        try (var in = new BufferedInputStream(Files.newInputStream(file.path(), LinkOption.NOFOLLOW_LINKS))) {
            FileExchange.header(out, "OK|" + file.size);
            FileExchange.copy(in, out, file.size, ignored -> {});
            out.flush();
        }
    }

    private static synchronized void writeHistory(String line) throws IOException {
        try (var writer = Files.newBufferedWriter(Path.of(HISTORY_FILE), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            writer.write(line);
            writer.newLine();
        }
    }

    private static void closeSocket(Socket socket) {
        try { socket.close(); } catch (IOException ignored) {}
    }

    private static final class PeerOutput {
        private final Socket socket;
        private final BlockingQueue<String> queue = new ArrayBlockingQueue<>(80);
        private final Semaphore bytes = new Semaphore(48 * 1024 * 1024);
        private final Thread worker;

        PeerOutput(Socket socket) {
            this.socket = socket;
            worker = Thread.startVirtualThread(() -> {
                try (var writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {
                    while (!socket.isClosed()) {
                        String line = queue.take();
                        try {
                            writer.write(line);
                            writer.newLine();
                            writer.flush();
                        } finally {
                            bytes.release(line.length());
                        }
                    }
                } catch (IOException | InterruptedException ignored) {
                    closeSocket(socket);
                }
            });
        }

        void println(String line) {
            boolean reserved = false;
            try {
                reserved = !socket.isClosed() && bytes.tryAcquire(line.length(), 8, TimeUnit.SECONDS);
                if (reserved && queue.offer(line, 8, TimeUnit.SECONDS)) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (reserved) bytes.release(line.length());
            closeSocket(socket);
        }

        void broadcast(String line) {
            if (socket.isClosed()) return;
            if (bytes.tryAcquire(line.length())) {
                if (queue.offer(line)) return;
                bytes.release(line.length());
            }
            closeSocket(socket);
        }

        void close() {
            closeSocket(socket);
            worker.interrupt();
        }
    }

    static class ClientHandler implements Runnable {
        private final Socket socket;
        private PeerOutput out;
        private volatile String username;
        private final String token = UUID.randomUUID().toString();
        private final Set<Socket> transfers = new HashSet<>();
        private boolean closed;
        private boolean modernClient;
        private boolean groupClient;
        private final Map<String, String> sentGroupAvatars = new ConcurrentHashMap<>();
        private String sentCover;
        private final Map<String, String> sentAvatars = new ConcurrentHashMap<>();

        public ClientHandler(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            try (socket) {
                socket.setSoTimeout(120_000);
                socket.setKeepAlive(true);
                var raw = new BufferedInputStream(socket.getInputStream());
                String first = FileExchange.readHeader(raw);
                if (first == null) return;
                if (first.startsWith("UPLOAD|") || first.startsWith("DOWNLOAD|")) {
                    serveTransfer(socket, raw, first);
                    return;
                }
                out = new PeerOutput(socket);
                try (var reader = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
                    handle(first);
                    for (String line; (line = reader.readLine()) != null;) handle(line);
                }
            } catch (IOException ignored) {
                // Đóng socket giải phóng cả luồng đọc và luồng ghi.
            } finally {
                disconnect();
            }
        }

        private synchronized boolean attach(Socket transfer) {
            if (closed || username == null || transfers.size() >= 3) return false;
            transfers.add(transfer);
            return true;
        }

        private synchronized void detach(Socket transfer) {
            transfers.remove(transfer);
        }

        private synchronized boolean connected() {
            return !closed && !socket.isClosed();
        }

        private void handle(String line) {
            String[] p = line.split("\\|", -1);
            String cmd = p[0];

            int fields = switch (cmd) {
                case "REGISTER", "LOGIN" -> 3;
                case "CREATE", "JOIN", "SETALIAS", "SETAVATAR", "SETCOVER", "GMEMBERS", "GDIRECTORY" -> 2;
                case "GCHANGE" -> 3;
                case "UPDATEPROFILE" -> 5;
                case "MSG", "IMG" -> p.length > 1 && "PUBLIC".equals(p[1]) ? 3 : 4;
                default -> 1;
            };
            if (p.length < fields) {
                out.println("ERR|Lệnh thiếu dữ liệu.");
                return;
            }
            if (username == null && !cmd.equals("REGISTER") && !cmd.equals("LOGIN") && notLoggedIn()) return;
            if (username != null && (cmd.equals("REGISTER") || cmd.equals("LOGIN"))) {
                out.println("ERR|Bạn đã đăng nhập.");
                return;
            }

            switch (cmd) {
                case "REGISTER": {
                    String user = Validation.clean(p[1]), password = Validation.clean(p[2]);
                    String alias = p.length > 3 ? Validation.clean(p[3]) : "";
                    if (alias.isEmpty()) alias = user;
                    if (reject("username", Validation.username(user))
                            || reject("password", Validation.password(password))
                            || reject("alias", Validation.alias(alias))
                            || (p.length > 4 && reject("confirmation",
                                    Validation.confirmation(password, Validation.clean(p[4]))))) return;
                    try {
                        if (register(user, password, alias)) out.println("OK|REGISTER|Đăng ký thành công, hãy đăng nhập");
                        else reject("username", "Tên đăng nhập đã tồn tại.");
                    } catch (IOException e) {
                        out.println("ERR|Không thể lưu tài khoản. Hãy thử lại.");
                    }
                    break;
                }
                case "LOGIN": {
                    String user = Validation.clean(p[1]);
                    if (reject("username", Validation.loginUser(user))) return;
                    String saved = accounts.get(user);
                    // Match the old password exactly first so existing accounts still work.
                    String password = p[2];
                    if (saved == null || !(Passwords.verify(password, saved)
                            || (!password.equals(Validation.clean(password))
                                && Passwords.verify(Validation.clean(password), saved)))) {
                        reject("password", "Sai tên đăng nhập hoặc mật khẩu.");
                        return;
                    }
                    if (onlineUsers.putIfAbsent(user, this) != null) {
                        reject("username", "Tài khoản đang được đăng nhập ở nơi khác.");
                        return;
                    }
                    sessions.put(token, this);
                    out.println("OK|LOGIN|" + user + "|" + getAlias(user) + "|" + token);
                    modernClient = p.length > 3 && "HEARTBEAT".equals(p[3]);
                    groupClient = p.length > 4 && "GROUPS2".equals(p[4]);
                    username = user;
                    setChatTimeout(modernClient);
                    if (groupClient) sendGroups(false);
                    sendAvatars(this);
                    sendProfile(this);
                    sendHistory(this, user);
                    broadcastUsers();
                    broadcastAvatarToOthers(user, avatarData(user));
                    broadcastPublic(null, getAlias(user) + " đã tham gia chat");
                    break;
                }
                case "CREATE", "JOIN":
                    joinOrCreate(cmd, p[1]);
                    break;
                case "GMEMBERS", "GDIRECTORY":
                    sendGroupPeople(p[1], "GDIRECTORY".equals(cmd));
                    break;
                case "GCHANGE":
                    changeGroup(p[1], p[2], p.length > 3 ? p[3] : "");
                    break;
                case "MSG": {
                    String message = Validation.clean(decodePayload(p["PUBLIC".equals(p[1]) ? 2 : 3]));
                    if (reject("message", Validation.message(message))) return;
                    switch (p[1]) {
                        case "PUBLIC" -> {
                            long time = System.currentTimeMillis();
                            saveHistory("PUBLIC", "PUBLIC", username, "", message, time);
                            broadcastPublic(username, message, time);
                        }
                        case "GROUP" -> sendGroup(p[2], username, message);
                        case "PRIVATE" -> sendPrivate(p[2], username, message);
                        default -> out.println("ERR|Loại tin nhắn không hợp lệ.");
                    }
                    break;
                }
                case "IMG": {
                    if (notLoggedIn()) return;
                    String type = p[1];
                    if ("PUBLIC".equals(type)) {
                        broadcastImage(username, p[2]);
                    } else if ("GROUP".equals(type)) {
                        sendGroupImage(p[2], username, p[3]);
                    } else if ("PRIVATE".equals(type)) {
                        sendPrivateImage(p[2], username, p[3]);
                    }
                    break;
                }
                case "PING":
                    out.println("PONG");
                    break;
                case "LISTGROUPS":
                    sendGroups(false);
                    break;
                case "LISTUSERS":
                    out.println(usersLine());
                    break;
                case "SETALIAS": {
                    Profile current = profileOf(username);
                    String alias = Validation.clean(p[1]);
                    if (reject("alias", Validation.alias(alias))) return;
                    persistProfile(new Profile(alias, current.gender, current.birthDate, current.phone,
                            current.avatar, current.cover), "OK|ALIAS|" + alias, false);
                    break;
                }
                case "GETPROFILE":
                    sendProfile(this);
                    break;
                case "UPDATEPROFILE": {
                    Profile current = profileOf(username);
                    String alias = Validation.clean(decodeText(p[1]));
                    String gender = Validation.clean(decodeText(p[2]));
                    String birth = Validation.clean(decodeText(p[3]));
                    String phone = Validation.clean(decodeText(p[4]));
                    if (reject("alias", Validation.alias(alias))
                            || reject("gender", Validation.gender(gender))
                            || reject("birth", Validation.birth(birth))
                            || reject("phone", Validation.phone(phone))) return;
                    String avatar = p.length > 5 ? p[5] : "";
                    String cover = p.length > 6 ? p[6] : "";
                    if (!validAvatar(avatar) || !validCover(cover)) return;
                    persistProfile(new Profile(alias, gender, birth, phone,
                            avatar.isEmpty() ? current.avatar : avatar, cover.isEmpty() ? current.cover : cover),
                            "OK|PROFILE", !avatar.isEmpty());
                    break;
                }
                case "SETCOVER": {
                    if (p[1].isEmpty()) {
                        reject("cover", "Chọn ảnh bìa.");
                        return;
                    }
                    if (!validCover(p[1])) return;
                    Profile current = profileOf(username);
                    persistProfile(new Profile(current.alias, current.gender, current.birthDate, current.phone,
                            current.avatar, p[1]), "OK|COVER", false);
                    break;
                }
                case "SETAVATAR": {
                    if (p[1].isEmpty()) {
                        reject("avatar", "Chọn ảnh đại diện.");
                        return;
                    }
                    if (!validAvatar(p[1])) return;
                    Profile current = profileOf(username);
                    persistProfile(new Profile(current.alias, current.gender, current.birthDate, current.phone,
                            p[1], current.cover), "OK|AVATAR", true);
                    break;
                }
                case "GETAVATAR":
                    out.println("AVATAR|" + avatarData(username));
                    break;
                case "GETAVATARS": {
                    if (notLoggedIn()) return;
                    sendAvatars(this);
                    break;
                }
                default:
                    out.println("ERR|Lệnh không hợp lệ");
            }
        }

        private boolean reject(String field, String error) {
            if (error.isEmpty()) return false;
            out.println("ERR|" + error + "|" + field);
            return true;
        }

        private boolean validAvatar(String encoded) {
            if (encoded.isEmpty()) return true;
            if (encoded.length() > ChatImages.AVATAR_ENCODED_LIMIT) {
                return !reject("avatar", ChatImages.AVATAR_SIZE_ERROR);
            }
            try {
                ChatImages.readAvatar(Base64.getDecoder().decode(encoded), null);
                return true;
            } catch (IllegalArgumentException e) {
                return !reject("avatar", "Ảnh đại diện không hợp lệ.");
            } catch (IOException e) {
                return !reject("avatar", e.getMessage());
            }
        }

        private boolean validCover(String encoded) {
            if (encoded.isEmpty()) return true;
            try {
                if (ChatImages.readImage(Base64.getDecoder().decode(encoded)) != null) return true;
            } catch (IllegalArgumentException ignored) { }
            return !reject("cover", "Ảnh bìa không hợp lệ.");
        }

        private void persistProfile(Profile profile, String acknowledgement, boolean avatarChanged) {
            try {
                saveProfile(username, profile);
                sendProfile(this);
                if (avatarChanged) sendAvatar(username, profile.avatar, true);
                out.println(acknowledgement);
                if (avatarChanged) {
                    broadcastAvatarToOthers(username, profile.avatar);
                }
                broadcastUsers();
            } catch (IOException e) {
                reject("profile", "Không thể lưu thông tin. Hãy thử lại.");
            }
        }

        private void setChatTimeout(boolean heartbeat) {
            try { socket.setSoTimeout(heartbeat ? 75_000 : 0); }
            catch (SocketException e) { closeSocket(socket); }
        }

        private boolean notLoggedIn() {
            if (username == null) {
                out.println("ERR|Bạn cần đăng nhập trước");
                return true;
            }
            return false;
        }

        private void broadcastPublic(String from, String msg) {
            broadcastPublic(from, msg, System.currentTimeMillis());
        }

        private void broadcastPublic(String from, String msg, long time) {
            boolean system = from == null;
            String displayName = system ? "Hệ thống" : getAlias(from);
            for (ClientHandler h : onlineUsers.values()) {
                h.sendWhenReady("MSG|PUBLIC|" + displayName + "|" + encodePayload(msg) + "|" + (system ? "" : from) + "|" + time);
            }
        }

        private String getAlias(String user) { return profileOf(user).alias; }

        private void sendGroup(String key, String from, String msg) {
            GroupStore.Group group = groups.find(key);
            if (group == null || !group.member(from)) {
                reject("group", "Bạn chưa tham gia nhóm này.");
                return;
            }
            long time = System.currentTimeMillis();
            saveHistory("GROUP", group.scope(), from, "", msg, time);
            String line = "MSG|GROUP|" + group.name() + "|" + getAlias(from) + "|" + encodePayload(msg)
                    + "|" + from + "|" + time + "|" + group.id();
            sendToGroup(group, line);
        }

        private void sendToGroup(GroupStore.Group group, String line) {
            for (String user : group.members()) {
                ClientHandler client = onlineUsers.get(user);
                if (client != null) client.sendWhenReady(line);
            }
        }

        private void sendPrivate(String to, String from, String msg) {
            String targetUsername = findOnlineUsername(to);
            ClientHandler h = targetUsername == null ? null : onlineUsers.get(targetUsername);
            if (h == null) {
                out.println("ERR|Người dùng " + to + " không trực tuyến");
            } else {
                long time = System.currentTimeMillis();
                saveHistory("PRIVATE", "PRIVATE:" + targetUsername, from, targetUsername, msg, time);
                h.sendWhenReady("MSG|PRIVATE|" + getAlias(from) + "|" + encodePayload(msg) + "|" + from + "|" + time);
                out.println("MSG|PRIVATE_SENT|" + targetUsername + "|" + encodePayload(msg) + "|" + from + "|" + time);
            }
        }

        private void broadcastImage(String from, String imageData) {
            String fileName = saveImage(imageData);
            if (fileName == null) {
                reject("image", "Không thể lưu ảnh chat. Hãy kiểm tra file rồi thử lại.");
                return;
            }
            long time = System.currentTimeMillis();
            saveImageHistory("PUBLIC", "PUBLIC", from, "", fileName, time);
            for (ClientHandler h : onlineUsers.values()) h.sendWhenReady("IMG|PUBLIC|" + getAlias(from) + "|" + imageData + "|" + from + "|" + time);
        }

        private void sendGroupImage(String key, String from, String imageData) {
            GroupStore.Group group = groups.find(key);
            if (group == null || !group.member(from)) {
                reject("group", "Bạn chưa tham gia nhóm này.");
                return;
            }
            String fileName = saveImage(imageData);
            if (fileName == null) {
                reject("image", "Không thể lưu ảnh chat. Hãy kiểm tra file rồi thử lại.");
                return;
            }
            long time = System.currentTimeMillis();
            saveImageHistory("GROUP", group.scope(), from, "", fileName, time);
            sendToGroup(group, "IMG|GROUP|" + group.name() + "|" + getAlias(from) + "|" + imageData
                    + "|" + from + "|" + time + "|" + group.id());
        }

        private void sendPrivateImage(String to, String from, String imageData) {
            String targetUsername = findOnlineUsername(to);
            ClientHandler h = targetUsername == null ? null : onlineUsers.get(targetUsername);
            if (h == null) { out.println("ERR|Người dùng " + to + " không trực tuyến"); return; }
            String fileName = saveImage(imageData);
            if (fileName == null) {
                reject("image", "Không thể lưu ảnh chat. Hãy kiểm tra file rồi thử lại.");
                return;
            }
            long time = System.currentTimeMillis();
            saveImageHistory("PRIVATE", "PRIVATE:" + targetUsername, from, targetUsername, fileName, time);
            h.sendWhenReady("IMG|PRIVATE|" + getAlias(from) + "|" + imageData + "|" + from + "|" + time);
            out.println("IMG|PRIVATE_SENT|" + targetUsername + "|" + imageData + "|" + from + "|" + time);
        }

        private void sendHistory(ClientHandler client, String user) {
            sendHistory(client, user, null);
        }

        private void sendHistory(ClientHandler client, String user, String groupOnly) {
            File file = new File(HISTORY_FILE);
            if (!file.exists()) return;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] p = line.split("\\|", -1);
                    if (groupOnly != null) {
                        boolean tagged = "FILE".equals(p[0]) || "IMAGE".equals(p[0]);
                        int index = tagged ? 1 : 0;
                        if (p.length < index + 2 || !"GROUP".equals(p[index])) continue;
                        GroupStore.Group group = groups.historical(p[index + 1]);
                        if (group == null || !groupOnly.equals(group.id()) || !group.member(user)) continue;
                    }
                    if ("FILE".equals(p[0])) {
                        Attachment fileRow = Attachment.parse(p);
                        if (fileRow != null && fileRow.visibleTo(user)) client.out.println(fileRow.event(user, true));
                        continue;
                    }
                    if (p.length >= 6 && "IMAGE".equals(p[0])) {
                        String type = p[1], scope = p[2], from = p[3], to = p[4], fileName = p[5];
                        boolean visible = "PUBLIC".equals(type) || ("GROUP".equals(type) && groupMembers(scope, user)) || ("PRIVATE".equals(type) && (user.equals(from) || user.equals(to)));
                        if (visible) {
                            GroupStore.Group group = "GROUP".equals(type) ? groups.historical(scope) : null;
                        String historyScope = "PRIVATE".equals(type) ? (user.equals(from) ? to : from)
                                : group == null ? scope : group.name();
                            File imageFile = new File(MEDIA_DIR, fileName);
                            if (imageFile.exists()) {
                                try {
                                    String imageData = encodeBytes(Files.readAllBytes(imageFile.toPath()));
                                    client.out.println("HISTORY_IMAGE|" + type + "|" + historyScope + "|" + getAlias(from)
                                            + "|" + imageData + "|" + from + "|" + (p.length > 6 ? p[6] : "")
                                            + (group == null ? "" : "|" + group.id()));
                                } catch (IOException ignored) { }
                            }
                        }
                        continue;
                    }
                    if (p.length < 5) continue;
                    String type = p[0], scope = p[1], from = p[2], to = p[3];
                    boolean visible = "PUBLIC".equals(type) || ("GROUP".equals(type) && groupMembers(scope, user)) || ("PRIVATE".equals(type) && (user.equals(from) || user.equals(to)));
                    GroupStore.Group group = "GROUP".equals(type) ? groups.historical(scope) : null;
                        String historyScope = "PRIVATE".equals(type) ? (user.equals(from) ? to : from)
                                : group == null ? scope : group.name();
                    if (visible) client.out.println("HISTORY|" + type + "|" + historyScope + "|" + getAlias(from) + "|" + p[4] + "|" + from + "|" + (p.length > 5 ? p[5] : "") + (group == null ? "" : "|" + group.id()));
                }
            } catch (IOException e) { e.printStackTrace(); }
        }

        private void saveHistory(String type, String scope, String from, String to, String message, long time) {
            appendHistory(type + "|" + scope + "|" + from + "|" + to + "|" + encodePayload(message) + "|" + time);
        }

        private String saveImage(String imageData) {
            try {
                byte[] bytes = Base64.getDecoder().decode(imageData);
                if (ChatImages.readImage(bytes) == null) return null;
                String fileName = java.util.UUID.randomUUID() + ".img";
                java.nio.file.Files.write(new File(MEDIA_DIR, fileName).toPath(), bytes);
                return fileName;
            } catch (IllegalArgumentException | IOException e) { return null; }
        }

        private File avatarFile(String user) {
            String safeUser = user.replaceAll("[^a-zA-Z0-9._-]", "_");
            return new File(AVATAR_DIR, safeUser + ".img");
        }

        private File coverFile(String user) {
            String safeUser = user.replaceAll("[^a-zA-Z0-9._-]", "_");
            return new File(COVER_DIR, safeUser + ".img");
        }

        private void sendProfile(ClientHandler client) {
            Profile profile = profileOf(username);
            String cover = profile.cover.isEmpty()
                    ? legacyCovers.computeIfAbsent(username, key -> legacyImage(coverFile(key))) : profile.cover;
            boolean unchanged = client.modernClient && cover.equals(client.sentCover);
            client.sentCover = cover;
            client.out.println("PROFILE|" + encodeText(profile.alias) + "|" + encodeText(profile.gender)
                    + "|" + encodeText(profile.birthDate) + "|" + encodeText(profile.phone)
                    + "|" + (unchanged ? "|KEEP" : cover));
        }

        private String avatarData(String user) {
            String avatar = profileOf(user).avatar;
            return avatar.isEmpty() ? legacyAvatars.computeIfAbsent(user, key -> legacyImage(avatarFile(key))) : avatar;
        }

        private String legacyImage(File file) {
            try {
                return file.exists() ? encodeBytes(Files.readAllBytes(file.toPath())) : "";
            } catch (IOException e) {
                return "";
            }
        }

        private String usersLine() {
            StringJoiner users = new StringJoiner(",", "USERS|", "");
            for (String user : onlineUsers.keySet()) users.add(user + ":" + encodeText(getAlias(user)));
            return users.toString();
        }

        private void joinOrCreate(String command, String raw) {
            String key = Validation.clean(raw);
            try {
                GroupStore.Group group = "CREATE".equals(command) ? groups.create(key, username) : groups.join(key, username);
                broadcastGroups();
                out.println("OK|GROUP|" + group.name() + "|" + group.id());
            } catch (IllegalArgumentException e) {
                reject("group", e.getMessage());
            } catch (IOException e) {
                reject("group", "Không thể lưu nhóm. Hãy thử lại.");
            }
        }

        private void sendGroupPeople(String key, boolean directory) {
            GroupStore.Group group = groups.find(key);
            if (group == null || !group.member(username)) {
                reject("group", "Bạn không còn trong nhóm.");
                return;
            }
            if (directory && !group.owner().equals(username)) {
                reject("group", "Chỉ chủ nhóm có quyền thêm thành viên.");
                return;
            }
            Collection<String> candidates = directory ? accounts.keySet() : group.members();
            StringJoiner entries = new StringJoiner(",");
            for (String user : new TreeSet<>(candidates)) {
                if (!directory || !group.member(user)) entries.add(encodeText(user) + ":" + encodeText(getAlias(user)));
            }
            out.println((directory ? "GDIRECTORY" : "GMEMBERS") + "|" + group.id() + "|" + encodeText(group.owner()) + "|" + entries);
        }

        private void changeGroup(String key, String operation, String data) {
            try {
                GroupStore.Group current = groups.find(key);
                if ("AVATAR".equals(operation)) {
                    if (current == null || !current.owner().equals(username)) {
                        throw new IllegalArgumentException("Chỉ chủ nhóm có quyền đổi ảnh.");
                    }
                    if (data.isEmpty() || data.length() > ChatImages.AVATAR_ENCODED_LIMIT)
                        throw new IllegalArgumentException("Chọn ảnh JPG/PNG tối đa 5 MB.");
                    try {
                        ChatImages.readAvatar(Base64.getDecoder().decode(data), null);
                    } catch (IOException | IllegalArgumentException e) {
                        throw new IllegalArgumentException("Ảnh nhóm bị hỏng hoặc sai định dạng JPG/PNG.");
                    }
                }
                groups.change(key, username, operation, "AVATAR".equals(operation) ? data : decodeText(data), accounts::containsKey);
                broadcastGroups();
                out.println("OK|GCHANGE|" + key + "|" + operation);
                if ("ADD".equals(operation)) {
                    GroupStore.Group updated = groups.find(key);
                    if (updated == null) return;
                    for (String user : updated.members()) {
                        if (current != null && current.member(user)) continue;
                        ClientHandler client = onlineUsers.get(user);
                        if (client != null) Thread.startVirtualThread(() -> sendHistory(client, user, updated.id()));
                    }
                }
            } catch (IllegalArgumentException e) {
                out.println("ERR|" + e.getMessage() + "|group|" + key + "|" + operation);
            } catch (IOException e) {
                out.println("ERR|Không thể lưu thay đổi của nhóm.|group|" + key + "|" + operation);
            }
        }

        private void broadcastGroups() {
            for (ClientHandler client : onlineUsers.values()) if (client.username != null) client.sendGroups(true);
        }

        private synchronized void sendGroups(boolean broadcast) {
            StringJoiner entries = new StringJoiner(",", groupClient ? "GROUPS2|" : "GROUPS|", "");
            List<GroupStore.Group> visible = groups.all().stream().filter(g -> g.mayJoin(username))
                    .sorted(Comparator.comparing(GroupStore.Group::name, String.CASE_INSENSITIVE_ORDER)).toList();
            for (GroupStore.Group group : visible) {
                entries.add(groupClient ? group.id() + ":" + encodeText(group.name()) + ":" + encodeText(group.owner())
                        + ":" + (group.member(username) ? "1" : "0") : group.name());
            }
            if (broadcast) out.broadcast(entries.toString());
            else out.println(entries.toString());
            if (!groupClient) return;
            sentGroupAvatars.keySet().retainAll(visible.stream().map(GroupStore.Group::id).toList());
            for (GroupStore.Group group : visible) {
                String avatar = group.avatar();
                if (!avatar.equals(sentGroupAvatars.put(group.id(), avatar)) && !avatar.isEmpty()) {
                    String line = "GROUP_AVATAR|" + group.id() + "|" + avatar;
                    if (broadcast) out.broadcast(line);
                    else out.println(line);
                }
            }
        }

        private void broadcastUsers() {
            String users = usersLine();
            for (ClientHandler client : onlineUsers.values()) client.sendWhenReady(users);
        }

        private void sendAvatars(ClientHandler client) {
            for (String user : onlineUsers.keySet()) {
                client.sendAvatar(user, avatarData(user), true);
            }
        }

        private void broadcastAvatarToOthers(String user, String data) {
            for (ClientHandler client : onlineUsers.values())
                if (client != this && client.username != null) client.sendAvatar(user, data, false);
        }

        private synchronized void sendAvatar(String user, String data, boolean initial) {
            if (data.equals(sentAvatars.put(user, data))) return;
            String line = "AVATAR_USER|" + user + "|" + data;
            if (initial) out.println(line);
            else out.broadcast(line);
        }

        private void sendWhenReady(String line) {
            if (username != null) out.broadcast(line);
        }

        private void saveImageHistory(String type, String scope, String from, String to, String fileName, long time) {
            appendHistory("IMAGE|" + type + "|" + scope + "|" + from + "|" + to + "|" + fileName + "|" + time);
        }

        private static void appendHistory(String line) {
            try {
                writeHistory(line);
            } catch (IOException e) {
                System.err.println("Không thể ghi lịch sử chat.");
            }
        }

        private String encodeBytes(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }

        private String encodePayload(String value) { return Base64.getEncoder().encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        private String decodePayload(String value) { try { return new String(Base64.getDecoder().decode(value), java.nio.charset.StandardCharsets.UTF_8); } catch (IllegalArgumentException e) { return value; } }

        private String findOnlineUsername(String nameOrAlias) {
            if (onlineUsers.containsKey(nameOrAlias)) return nameOrAlias;
            for (String user : onlineUsers.keySet()) {
                if (getAlias(user).equalsIgnoreCase(nameOrAlias)) return user;
            }
            return null;
        }

        private void disconnect() {
            synchronized (this) {
                closed = true;
                sessions.remove(token, this);
                transfers.forEach(Server::closeSocket);
                transfers.clear();
            }
            if (out != null) out.close();
            if (username != null) {
                onlineUsers.remove(username, this);
                broadcastUsers();
                broadcastPublic(null, getAlias(username) + " đã rời khỏi chat");
                System.out.println("[SERVER] " + username + " ngắt kết nối");
            }
            closeSocket(socket);
        }
    }
}
