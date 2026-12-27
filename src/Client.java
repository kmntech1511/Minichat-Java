import java.io.*;
import java.net.*;
import java.util.Scanner;

/**
 * MiniChat Client (giao diện dòng lệnh - CMD)
 * Theo đề bài: "Ứng dụng có hoặc không có giao diện (chạy cmd) đều được"
 *
 * Cac lenh go trong lúc chat:
 *   /create <ten_nhom>        -> tạo nhóm mới và tự động tham gia
 *   /join <ten_nhom>          -> tham gia nhóm có sẵn
 *   /gm <ten_nhom> <noi_dung> -> gửi tin nhắn trong nhóm
 *   /pm <username> <noi_dung> -> gửi tin nhắn riêng
 *   /groups                   -> xem danh sách nhóm
 *   /users                    -> xem danh sách người đang online
 *   /help                     -> xem lại hướng dẫn
 *   /quit                     -> thoát
 *   (gõ thẳng nội dung, không có dấu "/") -> gửi tin nhắn chung (public)
 */
public class Client {

    public static void main(String[] args) throws IOException {
        Scanner sc = new Scanner(System.in);

        System.out.print("Nhập địa chỉ server (Enter để dùng localhost): ");
        if (!sc.hasNextLine()) return;
        String host = Validation.clean(sc.nextLine());
        if (host.isEmpty()) host = "localhost";
        int port = Integer.getInteger("minichat.port", 12345);

        Socket socket;
        try {
            socket = new Socket();
            try {
                socket.connect(new InetSocketAddress(host, port), 5000);
                socket.setKeepAlive(true);
            } catch (IOException e) {
                socket.close();
                throw e;
            }
        } catch (IOException e) {
            System.out.println("Không thể kết nối tới server " + host + ":" + port
                    + ". Hãy chắc chắn Server.java đang chạy trước.");
            return;
        }

        try (socket) {
            runChat(sc, socket);
        } catch (IOException e) {
            System.out.println("Đã mất kết nối. Hãy mở lại MiniChat để đăng nhập.");
        }
    }

    private static void runChat(Scanner sc, Socket socket) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"));
        PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), "UTF-8"), true);

        System.out.println("Đã kết nối tới MiniChat Server!");

        // ----- Bước 1: Đăng nhập hoặc đăng ký (xử lý đồng bộ trước khi mở thread lắng nghe) -----
        boolean loggedIn = false;
        String myAlias;
        while (!loggedIn) {
            System.out.println("\n1. Đăng nhập\n2. Đăng ký");
            System.out.print("Chọn (1/2): ");
            if (!sc.hasNextLine()) break;
            String choice = sc.nextLine().trim();
            System.out.print("Tên đăng nhập: ");
            if (!sc.hasNextLine()) break;
            String u = Validation.clean(sc.nextLine());
            System.out.print("Mật khẩu: ");
            if (!sc.hasNextLine()) break;
            String pw = sc.nextLine();

            if (choice.equals("2")) {
                System.out.print("Tên hiển thị (Enter để dùng tên tài khoản): ");
                if (!sc.hasNextLine()) break;
                String alias = Validation.clean(sc.nextLine());
                if (alias.isEmpty()) alias = u;
                System.out.print("Nhập lại mật khẩu: ");
                if (!sc.hasNextLine()) break;
                String confirmation = Validation.clean(sc.nextLine());
                pw = Validation.clean(pw);
                if (invalid(Validation.username(u)) || invalid(Validation.password(pw))
                        || invalid(Validation.alias(alias)) || invalid(Validation.confirmation(pw, confirmation))) continue;
                out.println("REGISTER|" + u + "|" + pw + "|" + alias + "|" + confirmation);
                String resp = in.readLine();
                handleAuthResponse(resp);
                if (resp == null) break;
            } else {
                if (invalid(Validation.loginUser(u)) || invalid(Validation.loginPassword(pw))) continue;
                out.println("LOGIN|" + u + "|" + pw);
                String resp = in.readLine();
                if (resp != null && resp.startsWith("OK|LOGIN")) {
                    loggedIn = true;
                    String[] loginParts = resp.split("\\|", -1);
                    myAlias = loginParts.length > 3 ? loginParts[3] : u;
                    System.out.println(">> Đăng nhập thành công! Xin chào, " + myAlias);
                } else {
                    handleAuthResponse(resp);
                    if (resp == null) break;
                }
            }
        }

        // ----- Bước 2: Mở thread riêng để lắng nghe tin nhắn từ server -----
        if (!loggedIn) {
            socket.close();
            return;
        }
        Thread listener = new Thread(() -> {
            String line;
            try {
                while ((line = in.readLine()) != null) {
                    printServerMessage(line);
                }
            } catch (IOException ignored) {
                // Đóng socket và EOF đi qua cùng một nhánh.
            } finally {
                if (!socket.isClosed()) System.out.println("\n[Mất kết nối tới server]");
            }
        });
        listener.setDaemon(true);
        listener.start();

        printHelp();

        // ----- Bước 3: Vòng lặp nhập lệnh từ bàn phím -----
        String line;
        while (sc.hasNextLine()) {
            line = Validation.clean(sc.nextLine());
            if (line.isEmpty()) {
                invalid(Validation.message(line));
                continue;
            }

            if (line.equals("/quit")) {
                break;
            } else if (line.equals("/help")) {
                printHelp();
            } else if (line.equals("/groups")) {
                out.println("LISTGROUPS");
            } else if (line.equals("/users")) {
                out.println("LISTUSERS");
            } else if (line.startsWith("/create ")) {
                String g = line.substring(8).trim();
                if (!invalid(Validation.group(g))) out.println("CREATE|" + g);
            } else if (line.startsWith("/join ")) {
                String g = line.substring(6).trim();
                out.println("JOIN|" + g);
            } else if (line.startsWith("/gm ")) {
                String rest = line.substring(4).trim();
                int sp = rest.indexOf(' ');
                if (sp < 0) {
                    System.out.println("Cú pháp: /gm <ten_nhom> <noi_dung>");
                } else {
                    String g = rest.substring(0, sp);
                    String msg = Validation.clean(rest.substring(sp + 1));
                    if (invalid(Validation.message(msg))) continue;
                    out.println("MSG|GROUP|" + g + "|" + encodePayload(msg));
                }
            } else if (line.startsWith("/pm ")) {
                String rest = line.substring(4).trim();
                int sp = rest.indexOf(' ');
                if (sp < 0) {
                    System.out.println("Cú pháp: /pm <username> <noi_dung>");
                } else {
                    String to = rest.substring(0, sp);
                    String msg = Validation.clean(rest.substring(sp + 1));
                    if (invalid(Validation.message(msg))) continue;
                    out.println("MSG|PRIVATE|" + to + "|" + encodePayload(msg));
                }
            } else {
                // Mặc định: gửi tin nhắn chung (public)
                if (!invalid(Validation.message(line))) out.println("MSG|PUBLIC|" + encodePayload(line));
            }
        }

        socket.close();
        System.out.println("Đã thoát MiniChat.");
    }

    private static boolean invalid(String error) {
        if (error.isEmpty()) return false;
        System.out.println(">> Lỗi: " + error);
        return true;
    }

    private static void handleAuthResponse(String resp) {
        if (resp == null) {
            System.out.println(">> Mất kết nối với server");
            return;
        }
        String[] p = resp.split("\\|", -1);
        if (p[0].equals("OK")) {
            System.out.println(">> " + p[2]);
        } else if (p[0].equals("ERR")) {
            System.out.println(">> Lỗi: " + p[1]);
        }
    }

    private static void printServerMessage(String line) {
        String[] p = line.split("\\|", -1);
        String cmd = p[0];
        switch (cmd) {
            case "MSG": {
                String type = p[1];
                if (type.equals("PUBLIC")) {
                    System.out.println("[Chung] " + p[2] + ": " + decodePayload(p[3]));
                } else if (type.equals("GROUP")) {
                    System.out.println("[Nhóm:" + p[2] + "] " + p[3] + ": " + decodePayload(p[4]));
                } else if (type.equals("PRIVATE")) {
                    System.out.println("[Riêng tư " + p[2] + "] " + decodePayload(p[3]));
                } else if (type.equals("PRIVATE_SENT")) {
                    System.out.println("[Riêng đến " + p[2] + "] " + decodePayload(p[3]));
                }
                break;
            }
            case "HISTORY":
                if (p.length >= 5) {
                    String historyType = p[1];
                    String historyScope = p[2];
                    String historyFrom = p[3];
                    String historyMessage = decodePayload(p[4]);
                    if (historyType.equals("PUBLIC")) {
                        System.out.println("[Lịch sử chung] " + historyFrom + ": " + historyMessage);
                    } else if (historyType.equals("GROUP")) {
                        System.out.println("[Lịch sử nhóm " + historyScope + "] " + historyFrom + ": " + historyMessage);
                    } else {
                        System.out.println("[Lịch sử riêng] " + historyFrom + ": " + historyMessage);
                    }
                }
                break;
            case "INFO":
                System.out.println(">> " + p[1]);
                break;
            case "ERR":
                System.out.println(">> Lỗi: " + p[1]);
                break;
            case "GROUPS":
                System.out.println(">> Danh sách nhóm: " + (p.length > 1 && !p[1].isEmpty() ? p[1] : "(chưa có nhóm nào)"));
                break;
            case "USERS":
                System.out.println(">> Đang online: " + (p.length > 1 ? p[1] : ""));
                break;
            case "HISTORY_FILE", "FILE":
                if (p.length >= 9) System.out.println(">> File: " + decodePayload(p[6]) + " (mở ClientGUI để lưu)");
                break;
            case "PROFILE", "AVATAR", "AVATAR_USER", "HISTORY_IMAGE", "IMG":
                break;
            default:
                System.out.println(line);
        }
    }

    private static void printHelp() {
        System.out.println("\n===== HƯỚNG DẪN LỆNH MINICHAT =====");
        System.out.println("/create <ten_nhom>        : tạo nhóm mới");
        System.out.println("/join <ten_nhom>          : tham gia nhóm có sẵn");
        System.out.println("/gm <ten_nhom> <noi_dung> : gửi tin nhắn trong nhóm");
        System.out.println("/pm <username|bi_danh> <noi_dung> : gửi tin nhắn riêng");
        System.out.println("/groups                   : xem danh sách nhóm");
        System.out.println("/users                    : xem danh sách người online");
        System.out.println("/help                     : xem lại hướng dẫn này");
        System.out.println("/quit                     : thoát chương trình");
        System.out.println("(gõ thẳng nội dung)       : gửi tin nhắn chung (public)");
        System.out.println("====================================\n");
    }

    private static String encodePayload(String value) {
        return java.util.Base64.getEncoder().encodeToString(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String decodePayload(String value) {
        try { return new String(java.util.Base64.getDecoder().decode(value), java.nio.charset.StandardCharsets.UTF_8); }
        catch (IllegalArgumentException e) { return value; }
    }
}
