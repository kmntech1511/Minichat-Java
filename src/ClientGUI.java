import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.function.Consumer;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** MiniChat Client - giao diện Swing. */
public class ClientGUI {
    private static final int PORT = Integer.getInteger("minichat.port", 12345);
    private static final Color BLUE = ChatForm.BLUE;
    private static final Color PALE_BLUE = ChatForm.PALE_BLUE;
    private static final Color CHAT_BG = ChatStyle.BACKGROUND;
    private static final DateTimeFormatter MESSAGE_TIME = DateTimeFormatter.ofPattern("HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final int AVATAR_SIZE = 40;
    private static final String CONNECTION_ERROR = "Không thể liên lạc với server. Kiểm tra kết nối rồi thử lại.";

    private Session session;
    private String myUsername, myAlias;
    private BufferedImage coverImage;
    private String myGender = "", myBirthDate = "", myPhone = "";
    private boolean profileLoaded;
    private AccountEditor accountEditor;
    private JFrame loginFrame, chatFrame;
    private JTextField hostField, userField;
    private EmojiArt.Text input;
    private JTextArea chatStatus;
    private final EmojiArt emojiArt = new EmojiArt();
    private JPasswordField passField;
    private JTabbedPane tabs;
    private JPanel transferArea;
    private JLabel conversationTitle;
    private JLabel groupNotice;
    private final Timer groupNoticeTimer = new Timer(2000, e -> groupNotice.setVisible(false));
    private final Map<String, JPanel> messagePanels = new HashMap<>();
    private final Map<String, JScrollPane> messageViews = new HashMap<>();
    private final Map<Component, String> tabKeys = new HashMap<>();
    private final Map<String, String> displayByUser = new HashMap<>();
    private final Map<String, BufferedImage> avatarByUsername = new HashMap<>();
    private final Map<String, Icon> cachedAvatars = new HashMap<>();
    private final Map<String, List<ChatEntry>> pendingHistory = new HashMap<>();
    private DefaultListModel<String> userListModel, groupListModel;
    private JList<String> userList, groupList;

    private record GroupCard(String id, String name, String owner, boolean member) {}
    private record GroupRequest(String id, String action) {}
    private final Map<String, GroupCard> groupCards = new HashMap<>();
    private final Map<String, Consumer<String>> groupReplies = new HashMap<>();
    private GroupRequest groupRequest;
    private boolean groupListV2;
    private record Attachment(UUID id, String name, long size) {}
    private record ChatEntry(String title, String user, String display, String text,
                             BufferedImage image, Attachment file, long time) {}

    public static void main(String[] args) {
        EmojiArt.preload();
        SwingUtilities.invokeLater(() -> {
            ChatForm.prepareLookAndFeel();
            new ClientGUI().showLogin("");
        });
    }

    private void showLogin(String notice) {
        loginFrame = new JFrame("MiniChat - Đăng nhập");
        loginFrame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        String previousHost = hostField == null ? "localhost" : hostField.getText();
        String previousUser = !notice.isEmpty() && userField != null ? userField.getText() : "";
        AuthForm form = new AuthForm("Đăng nhập");
        userField = form.text("username", "Tên đăng nhập", "Nhập tên đăng nhập", previousUser, ChatStyle.Glyph.PERSON);
        passField = form.password("password", "Mật khẩu", "Nhập mật khẩu");
        hostField = form.text("host", "Địa chỉ server", "localhost", previousHost, ChatStyle.Glyph.SERVER);
        JButton login = ChatForm.button("Đăng nhập", true);
        JButton register = ChatForm.button("Tạo tài khoản", false);
        form.actions(login, register);
        form.message(notice, false);
        JFrame frame = loginFrame;
        login.addActionListener(e -> {
            form.clearErrors();
            form.message("", false);
            String username = Validation.clean(userField.getText());
            String password = new String(passField.getPassword());
            if (!username.equals(userField.getText())) userField.setText(username);
            boolean invalidUser = form.error("username", Validation.loginUser(username));
            boolean invalidPassword = form.error("password", Validation.loginPassword(Validation.clean(password)));
            if (invalidUser || invalidPassword) {
                (invalidUser ? userField : passField).requestFocusInWindow();
                return;
            }
            form.busy(true);
            login.setEnabled(false);
            register.setEnabled(false);
            form.message("Đang kết nối…", true);
            authenticate(serverHost(), "LOGIN|" + username + "|" + password + "|HEARTBEAT|GROUPS2", true, (connection, response) -> {
                if (!frame.isDisplayable()) {
                    if (connection != null) connection.close();
                    return;
                }
                form.busy(false);
                login.setEnabled(true);
                register.setEnabled(true);
                if (connection != null) {
                    session = connection;
                    myUsername = response[2];
                    myAlias = response[3];
                    passField.setText("");
                    frame.dispose();
                    showChat();
                    startListener(connection);
                    send("LISTGROUPS");
                } else {
                    showAuthError(form, response);
                }
            });
        });
        register.addActionListener(e -> showRegister());
        frame.getRootPane().setDefaultButton(login);
        frame.setContentPane(AuthForm.loginPage(form));
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        frame.setMinimumSize(new Dimension(Math.min(405, screen.width), Math.min(420, screen.height)));
        frame.setSize(Math.min(725, screen.width), Math.min(517, screen.height));
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        (previousUser.isEmpty() ? userField : passField).requestFocusInWindow();
    }

    private String serverHost() {
        String host = Validation.clean(hostField.getText());
        return host.isEmpty() ? "localhost" : host;
    }

    private void showRegister() {
        JDialog dialog = ChatDialogs.dialog(loginFrame, "Tạo tài khoản");
        AuthForm form = new AuthForm(null);
        JTextField user = form.text("username", "Tên đăng nhập", "3–32 ký tự", "", ChatStyle.Glyph.PERSON);
        JTextField alias = form.text("alias", "Tên hiển thị", "Có thể để trống", "", ChatStyle.Glyph.PERSON);
        JPasswordField password = form.password("password", "Mật khẩu", "6–64 ký tự");
        JPasswordField confirm = form.password("confirmation", "Nhập lại mật khẩu", "Nhập lại mật khẩu");
        JButton submit = ChatForm.button("Đăng ký", true), cancel = ChatForm.button("Quay lại đăng nhập", false);
        form.actions(submit, cancel);
        String host = serverHost();
        submit.addActionListener(e -> {
            form.clearErrors();
            form.message("", false);
            String username = Validation.clean(user.getText());
            String display = Validation.clean(alias.getText());
            String secret = Validation.clean(new String(password.getPassword()));
            String repeated = Validation.clean(new String(confirm.getPassword()));
            if (!username.equals(user.getText())) user.setText(username);
            if (!display.equals(alias.getText())) alias.setText(display);
            boolean invalid = form.error("username", Validation.username(username));
            invalid |= form.error("alias", display.isEmpty() ? "" : Validation.alias(display));
            invalid |= form.error("password", Validation.password(secret));
            invalid |= form.error("confirmation", Validation.confirmation(secret, repeated));
            if (invalid) return;
            form.busy(true);
            submit.setEnabled(false);
            form.message("Đang đăng ký…", true);
            authenticate(host, "REGISTER|" + username + "|" + secret + "|" + display + "|" + repeated,
                    false, (connection, response) -> {
                        if (!dialog.isDisplayable()) return;
                        form.busy(false);
                        submit.setEnabled(true);
                        if ("OK".equals(response[0])) {
                            userField.setText(username);
                            passField.setText("");
                            dialog.dispose();
                            ChatDialogs.notice(loginFrame, "Đăng ký thành công", "Bạn có thể đăng nhập bằng tài khoản vừa tạo.");
                            passField.requestFocusInWindow();
                        } else {
                            showAuthError(form, response);
                        }
                    });
        });
        cancel.addActionListener(e -> dialog.dispose());
        ChatDialogs.content(dialog, ChatForm.scroll(form));
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowOpened(WindowEvent e) { user.requestFocusInWindow(); }
        });
        ChatDialogs.show(dialog, submit, 425, 360);
    }

    private void showAuthError(AuthForm form, String[] response) {
        String error = response.length > 1 ? response[1] : CONNECTION_ERROR;
        boolean field = response.length > 2 && form.error(response[2], error);
        form.message(field ? "" : error, false);
    }

    private void authenticate(String host, String request, boolean login,
                              java.util.function.BiConsumer<Session, String[]> callback) {
        new SwingWorker<Session, Void>() {
            private String[] response;

            protected Session doInBackground() throws IOException {
                Session connection = Session.connect(host);
                boolean keep = false;
                try {
                    connection.write(request);
                    String line = connection.in.readLine();
                    if (line == null) throw new EOFException();
                    response = line.split("\\|", -1);
                    if (response.length < 2) throw new IOException();
                    if (login && "OK".equals(response[0]) && response.length > 3) {
                        connection.socket.setSoTimeout(response.length > 4 ? 60_000 : 0);
                        if (response.length > 4)
                            connection.files = new FileClient((InetSocketAddress) connection.socket.getRemoteSocketAddress(), response[4]);
                        keep = true;
                    }
                    return keep ? connection : null;
                } finally {
                    if (!keep) connection.close();
                }
            }

            protected void done() {
                Session result;
                try {
                    result = get();
                } catch (InterruptedException | ExecutionException e) {
                    callback.accept(null, new String[]{"ERR", CONNECTION_ERROR});
                    return;
                }
                callback.accept(result, response);
            }
        }.execute();
    }

    private static final class Session {
        final Socket socket;
        final BufferedReader in;
        final BufferedWriter out;
        FileClient files;
        Timer heartbeat;
        private String previousCover;
        private BufferedImage decodedCover;
        final ExecutorService writer = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "minichat-send");
            thread.setDaemon(true);
            return thread;
        });

        private Session(Socket socket) throws IOException {
            this.socket = socket;
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        }

        static Session connect(String host) throws IOException {
            Socket socket = new Socket();
            try {
                socket.connect(new InetSocketAddress(host, PORT), 5000);
                socket.setSoTimeout(10000);
                socket.setKeepAlive(true);
                return new Session(socket);
            } catch (IOException e) {
                socket.close();
                throw e;
            }
        }

        void write(String line) throws IOException {
            out.write(line);
            out.newLine();
            out.flush();
        }

        void close() {
            writer.shutdownNow();
            if (files != null) files.close();
            if (heartbeat != null) heartbeat.stop();
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void startListener(Session connection) {
        Thread thread = new Thread(() -> {
            try {
                String line;
                while ((line = connection.in.readLine()) != null) {
                    String[] fields = line.split("\\|", -1);
                    BufferedImage image = incomingImage(connection, fields);
                    SwingUtilities.invokeLater(() -> {
                        if (session == connection) handleServerMessage(fields, image);
                    });
                }
            } catch (IOException ignored) {
                // EOF và lỗi đọc đều báo mất kết nối.
            } finally {
                SwingUtilities.invokeLater(() -> connectionLost(connection));
            }
        }, "minichat-receive");
        thread.setDaemon(true);
        thread.start();
        if (connection.files != null) {
            connection.heartbeat = new Timer(15_000, event -> {
                if (session == connection) send("PING");
            });
            connection.heartbeat.start();
        }
    }

    private boolean send(String line) {
        return send(() -> line);
    }

    private boolean send(Supplier<String> command) {
        Session connection = session;
        if (connection == null) return false;
        try {
            connection.writer.execute(() -> {
                try {
                    connection.write(command.get());
                } catch (IOException e) {
                    SwingUtilities.invokeLater(() -> connectionLost(connection));
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            connectionLost(connection);
            return false;
        }
    }

    private void connectionLost(Session connection) {
        if (session != connection) return;
        logout("Đã mất kết nối. Đăng nhập lại để tiếp tục.");
    }

    private BufferedImage incomingImage(Session connection, String[] p) {
        return switch (p[0]) {
            case "PROFILE" -> {
                if (p.length <= 5) yield null;
                if (p.length > 6 && "KEEP".equals(p[6])) yield connection.decodedCover;
                if (!p[5].equals(connection.previousCover)) {
                    connection.previousCover = p[5];
                    connection.decodedCover = scaledImage(decodeImage(p[5]), 1700, 740);
                }
                yield connection.decodedCover;
            }
            case "AVATAR_USER", "GROUP_AVATAR" -> p.length > 2 ? incomingAvatar(p[2]) : null;
            case "HISTORY_IMAGE" -> p.length > 4 ? scaledImage(decodeImage(p[4]), 342, 310) : null;
            case "IMG" -> {
                int index = p.length > 1 && "GROUP".equals(p[1]) ? 4 : 3;
                yield p.length > index ? scaledImage(decodeImage(p[index]), 342, 310) : null;
            }
            default -> null;
        };
    }

    private BufferedImage incomingAvatar(String encoded) {
        if (encoded.isEmpty()) return null;
        byte[] bytes = decodeImage(encoded);
        try {
            return ChatImages.readAvatar(bytes, null);
        } catch (IOException e) {
            // Ảnh cũ có thể thuộc định dạng từng được hỗ trợ.
            return ChatImages.avatarSource(ChatImages.readImage(bytes));
        }
    }

    private void handleServerMessage(String[] p, BufferedImage image) {
        switch (p[0]) {
            case "MSG", "IMG" -> handleChatEntry(p, image, false);
            case "HISTORY", "HISTORY_IMAGE" -> handleChatEntry(p, image, true);
            case "FILE", "HISTORY_FILE" -> handleAttachment(p, "HISTORY_FILE".equals(p[0]));
            case "OK" -> {
                if (p.length > 1 && "PROFILE".equals(p[1]) && accountEditor != null) accountEditor.saved();
                if (p.length > 2 && "GROUP".equals(p[1])) {
                    String id = p.length > 3 ? p[3] : p[2];
                    openTab("GROUP:" + id, "Nhóm: " + p[2]);
                }
                if (p.length > 3 && "GCHANGE".equals(p[1])) finishGroupChange(p[2], p[3], "");
            }
            case "GROUP_AVATAR" -> {
                if (p.length < 3 || image == null || !groupCards.containsKey(p[1])) return;
                String key = "GROUP:" + p[1];
                avatarByUsername.put(key, image);
                cachedAvatars.keySet().removeIf(value -> value.equals("32:" + key));
                groupList.repaint();
            }
            case "AVATAR_USER" -> {
                if (p.length < 3) return;
                if (image == null) avatarByUsername.remove(p[1]);
                else avatarByUsername.put(p[1], image);
                cachedAvatars.keySet().removeIf(key -> key.endsWith(":" + p[1]));
                chatFrame.repaint();
            }
            case "PROFILE" -> {
                if (p.length < 6) return;
                myAlias = decodePayload(p[1]);
                myGender = decodePayload(p[2]);
                myBirthDate = decodePayload(p[3]);
                myPhone = decodePayload(p[4]);
                coverImage = image;
                profileLoaded = true;
            }
            case "INFO" -> appendMessage("PUBLIC", new ChatEntry("Chung", "", "Hệ thống",
                    p.length > 1 ? p[1] : "", null, null, 0));
            case "ERR" -> {
                String error = p.length > 1 ? p[1] : "Có lỗi khi xử lý yêu cầu.";
                String field = p.length > 2 ? p[2] : "";
                if ("group".equals(field) && p.length >= 5) {
                    finishGroupChange(p[3], p[4], error);
                } else if (accountEditor != null && accountEditor.saving
                        && List.of("alias", "gender", "birth", "phone", "avatar", "cover", "profile").contains(field)) {
                    accountEditor.failure(field, error);
                } else {
                    ChatForm.feedback(chatStatus, error);
                }
            }
            case "GROUPS2" -> updateGroups(p.length > 1 ? p[1] : "");
            case "GMEMBERS", "GDIRECTORY" -> receiveGroupPeople(p);
            case "GROUPS" -> {
                if (groupListV2) return;
                groupListModel.clear();
                if (p.length > 1 && !p[1].isEmpty())
                    for (String group : p[1].split(",")) groupListModel.addElement(group);
            }
            case "USERS" -> {
                String selection = userList.getSelectedValue();
                userListModel.clear();
                if (p.length > 1 && !p[1].isEmpty()) {
                    for (String entry : p[1].split(",")) {
                        String[] parts = entry.split(":", 2);
                        String username = parts[0];
                        String display = parts.length > 1 ? decodePayload(parts[1]) : username;
                        if (!display.equals(displayByUser.put(username, display)))
                            cachedAvatars.keySet().removeIf(key -> key.endsWith(":" + username));
                        if (!username.equals(myUsername)) userListModel.addElement(username);
                    }
                }
                if (selection != null) userList.setSelectedValue(selection, false);
                updateConversation();
            }
            default -> { }
        }
    }

    private void handleChatEntry(String[] p, BufferedImage image, boolean history) {
        if (p.length < 4) return;
        boolean hasScope = history || "GROUP".equals(p[1]);
        int payload = hasScope ? 4 : 3;
        if (p.length <= payload) return;
        String display = p[payload - 1];
        String user = p.length > payload + 1 ? p[payload + 1] : display;
        String key;
        String title;
        switch (p[1]) {
            case "PUBLIC" -> {
                key = "PUBLIC";
                title = "Chung";
            }
            case "GROUP" -> {
                key = "GROUP:" + (p.length > payload + 3 ? p[payload + 3] : p[2]);
                title = "Nhóm: " + p[2];
            }
            case "PRIVATE", "PRIVATE_SENT" -> {
                boolean sent = "PRIVATE_SENT".equals(p[1]);
                String target = history || sent ? p[2] : user;
                key = "PRIVATE:" + target;
                title = "Riêng: " + displayByUser.getOrDefault(target, target.equals(user) ? display : target);
                if (sent) {
                    display = myAlias;
                    user = myUsername;
                }
            }
            default -> { return; }
        }
        boolean isImage = "IMG".equals(p[0]) || "HISTORY_IMAGE".equals(p[0]);
        if (isImage && image == null) return;
        long time = p.length > payload + 2 ? parseTime(p[payload + 2]) : 0;
        addChatEntry(key, new ChatEntry(title, user, display, isImage ? "" : decodePayload(p[payload]),
                image, null, time), history);
    }

    private void handleAttachment(String[] p, boolean history) {
        if (p.length < 9) return;
        try {
            long size = Long.parseLong(p[7]);
            if (size < 0 || size > FileExchange.LIMIT) return;
            Attachment file = new Attachment(UUID.fromString(p[5]), FileExchange.safeName(decodePayload(p[6])), size);
            String key = switch (p[1]) {
                case "PUBLIC" -> "PUBLIC";
                case "GROUP" -> "GROUP:" + (p.length > 9 ? p[9] : p[2]);
                case "PRIVATE" -> "PRIVATE:" + p[2];
                default -> "";
            };
            if (key.isEmpty()) return;
            String title = switch (p[1]) {
                case "GROUP" -> "Nhóm: " + p[2];
                case "PRIVATE" -> "Riêng: " + displayByUser.getOrDefault(p[2], p[2].equals(p[3]) ? decodePayload(p[4]) : p[2]);
                default -> "Trò chuyện chung";
            };
            addChatEntry(key, new ChatEntry(title, p[3], decodePayload(p[4]), "",
                    null, file, parseTime(p[8])), history);
        } catch (IllegalArgumentException ignored) {
            // Bỏ qua metadata không hợp lệ.
        }
    }

    private static long parseTime(String value) {
        try { return Long.parseLong(value); }
        catch (NumberFormatException e) { return 0; }
    }

    private void addChatEntry(String key, ChatEntry entry, boolean history) {
        if (groupListV2 && key.startsWith("GROUP:")) {
            GroupCard group = groupCards.get(key.substring(6));
            if (group == null || !group.member) return;
        }
        if (history && key.startsWith("GROUP:") && !messagePanels.containsKey(key)) {
            pendingHistory.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
        } else {
            appendMessage(key, entry);
        }
    }

    private void showChat() {
        chatFrame = new JFrame("MiniChat");
        chatFrame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        Session current = session;
        chatFrame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                if (session == current) {
                    session = null;
                    groupNoticeTimer.stop();
                    current.close();
                }
            }
        });
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        chatFrame.setMinimumSize(new Dimension(Math.min(690, screen.width), Math.min(430, screen.height)));
        chatFrame.setSize(Math.min(1050, screen.width), Math.min(720, screen.height));
        chatFrame.setLocationRelativeTo(null);

        tabs = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
        ChatStyle.tabs(tabs);
        conversationTitle = new JLabel("Trò chuyện chung");
        conversationTitle.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 19f));
        conversationTitle.putClientProperty("html.disable", Boolean.TRUE);
        tabs.addChangeListener(e -> updateConversation());
        tabs.addMouseListener(new MouseAdapter() {
            public void mousePressed(MouseEvent e) {
                if (!SwingUtilities.isRightMouseButton(e)) return;
                int index = tabs.indexAtLocation(e.getX(), e.getY());
                if (index <= 0) return;
                Component view = tabs.getComponentAt(index);
                showActions(tabs, e.getX(), e.getY(), null,
                        List.of(new MenuAction("Đóng tab", ChatStyle.Glyph.CLOSE, false, () -> tabs.remove(view))));
            }
        });
        getOrCreateTab("PUBLIC", "Chung");

        userListModel = new DefaultListModel<>();
        groupListModel = new DefaultListModel<>();
        userList = contactList(userListModel, true);
        groupList = contactList(groupListModel, false);
        userList.addMouseListener(doubleClick(() -> {
            String user = userList.getSelectedValue();
            if (user != null) openTab("PRIVATE:" + user, "Riêng: " + displayByUser.getOrDefault(user, user));
        }));
        groupList.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { groupPopup(e); }
            @Override public void mouseReleased(MouseEvent e) { groupPopup(e); }
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    int index = groupList.locationToIndex(e.getPoint());
                    if (index >= 0 && groupList.getCellBounds(index, index).contains(e.getPoint()))
                        send("JOIN|" + groupListModel.get(index));
                }
            }
        });

        JButton settings = ChatStyle.iconButton(ChatStyle.Glyph.PERSON, "Tài khoản");
        JButton create = ChatStyle.button("Tạo nhóm", ChatStyle.icon(ChatStyle.Glyph.PLUS, 17, Color.WHITE), true, false);
        settings.addActionListener(e -> showSettingsMenu(settings));
        create.addActionListener(e -> {
            String value = ChatDialogs.prompt(chatFrame, "Tạo nhóm", "Tên nhóm", "", Validation::group);
            if (value != null) send("CREATE|" + value);
        });

        JLabel brand = new JLabel("MiniChat");
        brand.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 22f));
        brand.setForeground(BLUE);
        JPanel brandRow = new JPanel(new BorderLayout(8, 0));
        brandRow.setOpaque(false);
        brandRow.add(brand, BorderLayout.CENTER);
        brandRow.add(settings, BorderLayout.EAST);
        JPanel lists = new JPanel(new GridLayout(2, 1, 0, 12));
        lists.setOpaque(false);
        lists.add(sideList("Đang trực tuyến", "Chưa có người dùng khác.", userList));
        lists.add(sideList("Nhóm", "Tạo nhóm để bắt đầu.", groupList));
        JPanel side = ChatStyle.card(new BorderLayout(0, 12), Color.WHITE, ChatStyle.LINE);
        side.setBorder(new EmptyBorder(14, 12, 12, 12));
        side.setPreferredSize(new Dimension(screen.width < 700 ? 180 : 218, 0));
        side.add(brandRow, BorderLayout.NORTH);
        side.add(lists, BorderLayout.CENTER);
        side.add(create, BorderLayout.SOUTH);

        input = new EmojiArt.Text(21, true);
        int textHeight = input.getFontMetrics(input.getFont()).getHeight();
        int editorHeight = Math.max(21, textHeight) + 24;
        int topPadding = (editorHeight - textHeight) / 2;
        input.setBorder(new EmptyBorder(topPadding, 11, editorHeight - textHeight - topPadding, 8));
        input.getAccessibleContext().setAccessibleName("Tin nhắn");
        input.setToolTipText("Enter để gửi · Shift+Enter để xuống dòng");
        input.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "send");
        input.getInputMap().put(KeyStroke.getKeyStroke("shift ENTER"), javax.swing.text.DefaultEditorKit.insertBreakAction);
        input.getActionMap().put("send", new AbstractAction() {
            public void actionPerformed(ActionEvent e) { sendMessage(); }
        });
        updateConversation();

        JButton emojis = ChatStyle.iconButton(ChatStyle.Glyph.SMILE, "Chọn cảm xúc");
        JButton image = ChatStyle.button("Ảnh", ChatStyle.icon(ChatStyle.Glyph.PHOTO, 18, BLUE), false, true);
        JButton file = ChatStyle.button("File", ChatStyle.icon(ChatStyle.Glyph.FILE, 18, BLUE), false, true);
        Icon thumb = EmojiArt.icon("👍", 21);
        JButton like = thumb == null ? ChatStyle.iconButton(ChatStyle.Glyph.LIKE, "Thích")
                : ChatStyle.button("", thumb, false, true);
        emojis.setPreferredSize(new Dimension(34, 34));
        like.setPreferredSize(new Dimension(34, 34));
        like.setToolTipText("Thích");
        like.getAccessibleContext().setAccessibleName("Thích");
        emojis.addActionListener(e -> emojiArt.show(emojis, text -> {
            input.replaceSelection(text);
            input.requestFocusInWindow();
        }));
        image.addActionListener(e -> chooseAndSendImage());
        file.addActionListener(e -> chooseAndUpload());
        file.setEnabled(current.files != null);
        like.addActionListener(e -> sendText("👍"));
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        actions.setOpaque(false);
        actions.add(image);
        actions.add(file);
        JPanel reactionItems = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        reactionItems.setOpaque(false);
        reactionItems.add(emojis);
        reactionItems.add(like);
        JPanel reactions = new JPanel(new GridBagLayout());
        reactions.setOpaque(false);
        reactions.add(reactionItems);

        JScrollPane inputScroll = new JScrollPane(input, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        ChatStyle.scroll(inputScroll);
        inputScroll.setPreferredSize(new Dimension(220, editorHeight));
        inputScroll.getViewport().setOpaque(false);
        inputScroll.setOpaque(false);
        JPanel inputCard = ChatStyle.card(new BorderLayout(3, 0), ChatStyle.SURFACE, ChatStyle.LINE);
        inputCard.setBorder(new EmptyBorder(1, 4, 1, 5));
        inputCard.add(inputScroll, BorderLayout.CENTER);
        inputCard.add(reactions, BorderLayout.EAST);
        JPanel composer = new JPanel(new BorderLayout(0, 7));
        composer.setOpaque(false);
        composer.add(actions, BorderLayout.NORTH);
        composer.add(inputCard, BorderLayout.CENTER);

        chatStatus = ChatForm.feedback();
        chatStatus.setVisible(false);
        transferArea = new JPanel();
        transferArea.setOpaque(false);
        transferArea.setLayout(new BoxLayout(transferArea, BoxLayout.Y_AXIS));
        JPanel bottom = ChatStyle.card(new BorderLayout(0, 4), Color.WHITE, ChatStyle.LINE);
        bottom.setBorder(new EmptyBorder(9, 10, 9, 10));
        bottom.add(transferArea, BorderLayout.NORTH);
        bottom.add(composer, BorderLayout.CENTER);
        bottom.add(chatStatus, BorderLayout.SOUTH);

        groupNotice = new JLabel("Đã cập nhật nhóm.", ChatStyle.icon(ChatStyle.Glyph.CHECK, 15,
                new Color(28, 125, 85)), SwingConstants.LEFT);
        groupNotice.setIconTextGap(5);
        groupNotice.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 12f));
        groupNotice.setForeground(new Color(28, 125, 85));
        groupNotice.setVisible(false);
        groupNoticeTimer.setRepeats(false);
        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setOpaque(false);
        header.setBorder(new EmptyBorder(4, 5, 1, 5));
        header.add(conversationTitle);
        header.add(groupNotice, BorderLayout.EAST);
        JPanel thread = new JPanel(new BorderLayout(0, 4));
        thread.setOpaque(false);
        thread.add(header, BorderLayout.NORTH);
        thread.add(tabs, BorderLayout.CENTER);
        thread.add(bottom, BorderLayout.SOUTH);
        JPanel root = new JPanel(new BorderLayout(12, 0));
        root.setBackground(CHAT_BG);
        root.setBorder(new EmptyBorder(11, 11, 11, 11));
        root.add(side, BorderLayout.WEST);
        root.add(thread, BorderLayout.CENTER);
        chatFrame.setContentPane(root);
        chatFrame.setVisible(true);
        input.requestFocusInWindow();
    }

    private JList<String> contactList(DefaultListModel<String> model, boolean people) {
        JList<String> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(44);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                         boolean selected, boolean focused) {
                String key = String.valueOf(value);
                String name = people ? displayByUser.getOrDefault(key, key) : groupName(key);
                putClientProperty("html.disable", Boolean.TRUE);
                super.getListCellRendererComponent(list, name, index, selected, focused);
                setIcon(people ? avatarIcon(key, name, 32) : avatarIcon("GROUP:" + key, name, 32));
                setIconTextGap(8);
                setBorder(new EmptyBorder(3, 6, 3, 6));
                setToolTipText(people ? key : name);
                boolean hover = Integer.valueOf(index).equals(list.getClientProperty("hoverRow"));
                setOpaque(false);
                setForeground(ChatForm.INK);
                JPanel row = ChatStyle.card(new BorderLayout(), selected || hover ? ChatStyle.HOVER : ChatStyle.SURFACE, null);
                row.add(this);
                return row;
            }
        });
        MouseAdapter hover = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                boolean within = index >= 0 && list.getCellBounds(index, index).contains(e.getPoint());
                list.putClientProperty("hoverRow", within ? index : null);
                list.repaint();
            }
            @Override public void mouseExited(MouseEvent e) {
                list.putClientProperty("hoverRow", null);
                list.repaint();
            }
        };
        list.addMouseListener(hover);
        list.addMouseMotionListener(hover);
        return list;
    }

    private JPanel sideList(String title, String hint, JList<String> list) {
        JLabel label = new JLabel(title);
        label.setForeground(ChatForm.INK);
        label.setFont(ChatForm.FONT.deriveFont(Font.BOLD));
        label.setLabelFor(list);
        JPanel panel = new JPanel(new BorderLayout(0, 5));
        panel.setOpaque(false);
        panel.add(label, BorderLayout.NORTH);

        CardLayout cards = new CardLayout();
        JPanel slot = ChatStyle.card(cards, ChatStyle.SURFACE, null);
        slot.setBorder(new EmptyBorder(4, 4, 4, 4));
        list.setBackground(ChatStyle.SURFACE);
        JScrollPane scroll = new JScrollPane(list);
        ChatStyle.scroll(scroll);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        JTextArea empty = ChatForm.feedback();
        empty.setText(hint);
        empty.setForeground(ChatStyle.MUTED);
        empty.setBorder(new EmptyBorder(8, 4, 4, 4));
        slot.add(empty, "empty");
        slot.add(scroll, "list");
        list.getModel().addListDataListener(new javax.swing.event.ListDataListener() {
            private void show() { cards.show(slot, list.getModel().getSize() == 0 ? "empty" : "list"); }
            public void intervalAdded(javax.swing.event.ListDataEvent e) { show(); }
            public void intervalRemoved(javax.swing.event.ListDataEvent e) { show(); }
            public void contentsChanged(javax.swing.event.ListDataEvent e) { show(); }
        });
        panel.add(slot, BorderLayout.CENTER);
        return panel;
    }

    private void openTab(String key, String title) {
        getOrCreateTab(key, title);
        JScrollPane view = messageViews.get(key);
        if (tabs.indexOfComponent(view) < 0) tabs.addTab(abbreviation(title, 27), view);
        tabs.setSelectedComponent(view);
    }

    private record MenuAction(String label, ChatStyle.Glyph icon, boolean danger, Runnable run) {}

    private void showActions(Component anchor, int x, int y, JLabel heading, List<MenuAction> actions) {
        JPopupMenu menu = ChatStyle.actionMenu();
        if (heading != null) {
            heading.setBorder(new EmptyBorder(5, 9, 7, 9));
            menu.add(heading);
            menu.addSeparator();
        }
        boolean separated = false;
        for (MenuAction action : actions) {
            if (action.danger && !separated && menu.getComponentCount() > 0) {
                menu.addSeparator();
                separated = true;
            }
            JMenuItem item = ChatStyle.menuItem(action.label, action.icon, action.danger);
            item.addActionListener(e -> action.run.run());
            menu.add(item);
        }
        menu.show(anchor, x, y);
    }

    private void showSettingsMenu(Component anchor) {
        List<MenuAction> actions = new ArrayList<>();
        if (profileLoaded) actions.add(new MenuAction("Thông tin tài khoản", ChatStyle.Glyph.PERSON, false, () -> {
            accountEditor = new AccountEditor();
            accountEditor.show();
            accountEditor = null;
        }));
        actions.add(new MenuAction("Đăng xuất", ChatStyle.Glyph.LEAVE, true, () -> logout("")));
        showActions(anchor, anchor.getWidth() - 180, anchor.getHeight() + 4, null, actions);
    }

    private String groupName(String id) {
        GroupCard group = groupCards.get(id);
        return group == null ? id : group.name;
    }

    private void updateConversation() {
        if (tabs == null || conversationTitle == null) return;
        String key = tabKeys.getOrDefault(tabs.getSelectedComponent(), "PUBLIC");
        String who = "mọi người", heading = "Trò chuyện chung";
        if (key.startsWith("GROUP:")) {
            who = groupName(key.substring(6));
            heading = "Nhóm: " + who;
        } else if (key.startsWith("PRIVATE:")) {
            String user = key.substring(8);
            who = displayByUser.getOrDefault(user, user);
            heading = "Riêng: " + who;
        }
        conversationTitle.setText(abbreviation(heading, 38));
        conversationTitle.setToolTipText(heading);
        if (input != null) input.hint("Nhập tin nhắn tới " + who);
    }

    private void updateGroups(String payload) {
        groupListV2 = true;
        Map<String, GroupCard> received = new java.util.LinkedHashMap<>();
        if (!payload.isEmpty()) for (String entry : payload.split(",")) {
            String[] parts = entry.split(":", -1);
            if (parts.length == 4) received.put(parts[0],
                    new GroupCard(parts[0], decodePayload(parts[1]), decodePayload(parts[2]), "1".equals(parts[3])));
        }
        String selected = groupList.getSelectedValue();
        for (GroupCard previous : groupCards.values()) {
            GroupCard current = received.get(previous.id);
            String key = "GROUP:" + previous.id;
            if (current == null || !current.name.equals(previous.name)) cachedAvatars.remove("32:" + key);
            if (current == null) avatarByUsername.remove(key);
            if (current == null || !current.member) {
                JScrollPane view = messageViews.remove(key);
                if (view != null) {
                    tabKeys.remove(view);
                    tabs.remove(view);
                }
                messagePanels.remove(key);
                pendingHistory.remove(key);
            } else {
                JScrollPane view = messageViews.get(key);
                int index = view == null ? -1 : tabs.indexOfComponent(view);
                if (index >= 0) tabs.setTitleAt(index, abbreviation("Nhóm: " + current.name, 27));
            }
        }
        groupCards.clear();
        groupCards.putAll(received);
        groupListModel.clear();
        groupListModel.addAll(received.keySet());
        if (selected != null) groupList.setSelectedValue(selected, true);
        updateConversation();
    }

    private void groupPopup(MouseEvent event) {
        if (!event.isPopupTrigger()) return;
        int index = groupList.locationToIndex(event.getPoint());
        if (index < 0 || !groupList.getCellBounds(index, index).contains(event.getPoint())) return;
        String id = groupListModel.get(index);
        GroupCard group = groupCards.get(id);
        if (group == null) return;
        groupList.setSelectedIndex(index);
        List<MenuAction> actions = new ArrayList<>();
        if (!group.member) {
            actions.add(new MenuAction("Tham gia nhóm", ChatStyle.Glyph.PLUS, false, () -> send("JOIN|" + id)));
        } else {
            actions.add(new MenuAction("Xem thành viên", ChatStyle.Glyph.GROUP, false, () -> requestPeople(id, "VIEW")));
            if (myUsername.equals(group.owner)) {
                actions.add(new MenuAction("Thêm thành viên", ChatStyle.Glyph.PLUS, false, () -> requestPeople(id, "ADD")));
                actions.add(new MenuAction("Đổi tên nhóm", ChatStyle.Glyph.EDIT, false, () -> {
                    String name = ChatDialogs.prompt(chatFrame, "Đổi tên nhóm", "Tên nhóm", group.name, Validation::group);
                    if (name != null) groupChange(id, "RENAME", () -> encodePayload(name), null);
                }));
                actions.add(new MenuAction("Đổi ảnh nhóm", ChatStyle.Glyph.CAMERA, false, () -> GroupDialogs.picture(chatFrame, group.name,
                        ChatImages.avatar(avatarByUsername.get("GROUP:" + id), group.name, 110),
                        (bytes, done) -> groupChange(id, "AVATAR", () -> encodePayloadBytes(bytes), done))));
                actions.add(new MenuAction("Giải tán nhóm", ChatStyle.Glyph.TRASH, true, () -> {
                    if (ChatDialogs.confirm(chatFrame, "Giải tán nhóm", "Giải tán nhóm “" + group.name + "”?",
                            "Giải tán")) groupChange(id, "DELETE", () -> "", null);
                }));
            } else {
                actions.add(new MenuAction("Rời nhóm", ChatStyle.Glyph.LEAVE, true, () -> {
                    if (ChatDialogs.confirm(chatFrame, "Rời nhóm", "Rời nhóm “" + group.name + "”?", "Rời nhóm"))
                        groupChange(id, "LEAVE", () -> "", null);
                }));
            }
        }
        JLabel heading = plainLabel(abbreviation(group.name, 24), ChatForm.FONT.deriveFont(Font.BOLD), ChatForm.INK);
        heading.setIcon(avatarIcon("GROUP:" + id, group.name, 24));
        heading.setIconTextGap(8);
        showActions(groupList, event.getX(), event.getY(), heading, actions);
    }

    private void requestPeople(String id, String action) {
        groupRequest = new GroupRequest(id, action);
        if (!send(("ADD".equals(action) ? "GDIRECTORY|" : "GMEMBERS|") + id)) groupRequest = null;
    }

    private void receiveGroupPeople(String[] p) {
        GroupRequest request = groupRequest;
        if (p.length < 4 || request == null || !request.id.equals(p[1])
                || ("ADD".equals(request.action) != "GDIRECTORY".equals(p[0]))) return;
        groupRequest = null;
        if (!groupCards.containsKey(request.id)) return;
        List<GroupDialogs.Person> people = new ArrayList<>();
        if (!p[3].isEmpty()) for (String entry : p[3].split(",")) {
            String[] parts = entry.split(":", 2);
            if (parts.length == 2) people.add(new GroupDialogs.Person(decodePayload(parts[0]), decodePayload(parts[1])));
        }
        if ("ADD".equals(request.action)) {
            GroupDialogs.addPeople(chatFrame, people, value -> groupChange(request.id, "ADD", () -> encodePayload(value), null));
        } else {
            String leader = decodePayload(p[2]);
            GroupDialogs.members(chatFrame, people, leader, person -> avatarIcon(person.user(), person.name(), 31),
                    myUsername.equals(leader) ? (user, done) -> groupChange(request.id, "REMOVE", () -> encodePayload(user), done) : null);
        }
    }

    private void groupChange(String id, String operation, Supplier<String> value, Consumer<String> reply) {
        String key = id + "|" + operation;
        if (groupReplies.containsKey(key)) {
            if (reply != null) reply.accept("Đang xử lý một yêu cầu khác.");
            return;
        }
        groupReplies.put(key, reply == null ? error -> {
            if (!error.isEmpty()) ChatForm.feedback(chatStatus, error);
        } : reply);
        if (!send(() -> "GCHANGE|" + id + "|" + operation + "|" + value.get()))
            finishGroupChange(id, operation, "Đã mất kết nối với server.");
    }

    private void finishGroupChange(String id, String operation, String error) {
        Consumer<String> reply = groupReplies.remove(id + "|" + operation);
        if (reply != null && error.isEmpty() && groupNotice != null) {
            groupNotice.setVisible(true);
            groupNoticeTimer.restart();
        }
        if (reply != null) reply.accept(error);
        else if (!error.isEmpty()) ChatForm.feedback(chatStatus, error);
    }

    private final class AccountEditor {
        final JDialog dialog = ChatDialogs.dialog(chatFrame, "Thông tin tài khoản");
        final ChatForm form = new ChatForm();
        final JTextField alias = new JTextField(myAlias, 24);
        final JComboBox<String> gender = new JComboBox<>(new String[]{"", "Nam", "Nữ", "Khác", "Không muốn trả lời"});
        final JTextField birth = new JTextField(myBirthDate, 24);
        final JTextField phone = new JTextField(myPhone, 24);
        final JButton change = ChatStyle.iconButton(ChatStyle.Glyph.CAMERA, "Đổi ảnh đại diện");
        final JButton changeCover = ChatStyle.iconButton(ChatStyle.Glyph.CAMERA, "Đổi ảnh bìa");
        final JButton save = ChatForm.button("Lưu", true);
        final JButton cancel = ChatForm.button("Hủy", false);
        final JLabel avatarPreview = new JLabel();
        final ChatStyle.ProfileBanner banner = new ChatStyle.ProfileBanner(avatarPreview, change, changeCover);
        final JTextArea avatarError = ChatForm.feedback();
        final JTextArea coverError = ChatForm.feedback();
        final JTextArea status = ChatForm.feedback();
        ChatImages.Avatar stagedAvatar;
        byte[] stagedCover;
        boolean loading, saving;

        AccountEditor() {
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            form.addField("alias", "Tên hiển thị", alias);
            if (((DefaultComboBoxModel<String>) gender.getModel()).getIndexOf(myGender) < 0) gender.addItem(myGender);
            gender.setSelectedItem(myGender);
            gender.setRenderer(new DefaultListCellRenderer() {
                @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                         boolean selected, boolean focused) {
                    putClientProperty("html.disable", Boolean.TRUE);
                    return super.getListCellRendererComponent(list, value == null || value.equals("") ? "Chưa chọn" : value,
                            index, selected, false);
                }
            });
            form.addField("gender", "Giới tính", gender);
            form.addField("birth", "Ngày sinh", birth);
            form.addField("phone", "Điện thoại", phone);
            birth.setToolTipText("dd/MM/yyyy hoặc yyyy-MM-dd");
            avatarPreview.setHorizontalAlignment(SwingConstants.CENTER);
            avatarPreview.setIcon(ChatImages.avatar(avatarByUsername.get(myUsername), myAlias, 104));
            avatarPreview.getAccessibleContext().setAccessibleName("Ảnh đại diện xem trước");
            banner.cover(coverImage);
            JPanel body = new JPanel(new BorderLayout(0, 8));
            body.setBackground(Color.WHITE);
            body.add(banner, BorderLayout.NORTH);
            JPanel details = new JPanel(new BorderLayout(0, 8));
            details.setOpaque(false);
            details.setBorder(new EmptyBorder(0, 22, 14, 22));
            JPanel imageFeedback = new JPanel();
            imageFeedback.setOpaque(false);
            imageFeedback.setLayout(new BoxLayout(imageFeedback, BoxLayout.Y_AXIS));
            imageFeedback.add(avatarError);
            imageFeedback.add(coverError);
            details.add(imageFeedback, BorderLayout.NORTH);
            details.add(form, BorderLayout.CENTER);
            body.add(details, BorderLayout.CENTER);

            JPanel footer = new JPanel(new BorderLayout());
            footer.setBackground(PALE_BLUE);
            footer.setBorder(new EmptyBorder(5, 14, 5, 14));
            footer.add(status, BorderLayout.NORTH);
            footer.add(ChatForm.buttons(cancel, save), BorderLayout.SOUTH);
            JPanel content = new JPanel(new BorderLayout());
            content.add(ChatForm.scroll(body), BorderLayout.CENTER);
            content.add(footer, BorderLayout.SOUTH);
            ChatDialogs.content(dialog, content);
            for (JTextArea area : List.of(avatarError, coverError, status)) area.setVisible(false);

            change.addActionListener(e -> choose(true));
            changeCover.addActionListener(e -> choose(false));
            cancel.addActionListener(e -> dialog.dispose());
            save.addActionListener(e -> save());
            dialog.getRootPane().setDefaultButton(save);
            dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                    .put(KeyStroke.getKeyStroke("ESCAPE"), "cancel");
            dialog.getRootPane().getActionMap().put("cancel", new AbstractAction() {
                public void actionPerformed(ActionEvent e) { if (!saving) dialog.dispose(); }
            });
        }

        void show() {
            dialog.pack();
            Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
            dialog.setMinimumSize(new Dimension(Math.min(440, screen.width), Math.min(330, screen.height)));
            dialog.setSize(Math.min(Math.max(510, dialog.getWidth()), screen.width),
                    Math.min(dialog.getHeight() + 12, screen.height));
            dialog.setLocationRelativeTo(chatFrame);
            dialog.setVisible(true);
        }

        private void choose(boolean avatar) {
            File selected = chooseImage(dialog, avatar ? "Chọn ảnh đại diện (JPG/PNG)" : "Chọn ảnh bìa");
            if (selected == null) return;
            JTextArea feedback = avatar ? avatarError : coverError;
            ChatForm.notice(feedback, "Đang đọc ảnh…");
            loading = true;
            refreshButtons();
            new SwingWorker<ChatImages.Avatar, Void>() {
                protected ChatImages.Avatar doInBackground() throws IOException {
                    if (avatar) return ChatImages.loadAvatar(selected.toPath());
                    byte[] bytes = Files.readAllBytes(selected.toPath());
                    BufferedImage preview = scaledImage(bytes, 1700, 740);
                    if (preview == null) throw new IOException("Ảnh bìa bị hỏng hoặc sai định dạng.");
                    return new ChatImages.Avatar(bytes, preview);
                }

                protected void done() {
                    if (!dialog.isDisplayable()) return;
                    loading = false;
                    refreshButtons();
                    try {
                        ChatImages.Avatar result = get();
                        if (avatar) {
                            stagedAvatar = result;
                            avatarPreview.setIcon(ChatImages.avatar(result.preview(), alias.getText(), 104));
                        } else {
                            stagedCover = result.bytes();
                            banner.cover(result.preview());
                        }
                        ChatForm.notice(feedback, "Ảnh xem trước sẽ được áp dụng khi bấm Lưu.");
                    } catch (InterruptedException | ExecutionException e) {
                        Throwable cause = e.getCause();
                        String error = cause == null ? null : cause.getMessage();
                        if (error == null || cause instanceof java.nio.file.FileSystemException)
                            error = "Không thể đọc ảnh. Hãy chọn lại.";
                        ChatForm.feedback(feedback, error);
                    }
                }
            }.execute();
        }

        private void save() {
            String display = normalized(alias), sex = Validation.clean((String) gender.getSelectedItem());
            String date = normalized(birth), number = normalized(phone);
            boolean invalid = form.error("alias", Validation.alias(display));
            invalid |= form.error("gender", Validation.gender(sex));
            invalid |= form.error("birth", Validation.birth(date));
            invalid |= form.error("phone", Validation.phone(number));
            ChatForm.feedback(status, "");
            if (invalid || loading || saving) return;
            saving = true;
            refreshButtons();
            ChatForm.notice(status, "Đang lưu thông tin…");
            byte[] avatar = stagedAvatar == null ? null : stagedAvatar.bytes();
            byte[] cover = stagedCover;
            send(() -> "UPDATEPROFILE|" + encodePayload(display) + "|" + encodePayload(sex)
                    + "|" + encodePayload(date) + "|" + encodePayload(number) + "|"
                    + (avatar == null ? "" : encodePayloadBytes(avatar)) + "|"
                    + (cover == null ? "" : encodePayloadBytes(cover)));
        }

        private String normalized(JTextField field) {
            String value = Validation.clean(field.getText());
            field.setText(value);
            return value;
        }

        void saved() {
            dialog.dispose();
        }

        void failure(String field, String error) {
            saving = false;
            refreshButtons();
            ChatForm.feedback(status, "");
            switch (field) {
                case "avatar" -> ChatForm.feedback(avatarError, error);
                case "cover" -> ChatForm.feedback(coverError, error);
                case "profile" -> ChatForm.feedback(status, error);
                default -> form.error(field, error);
            }
        }

        private void refreshButtons() {
            save.setEnabled(!loading && !saving);
            change.setEnabled(!loading && !saving);
            changeCover.setEnabled(!loading && !saving);
            for (JTextField field : List.of(alias, birth, phone)) field.setEditable(!saving);
            gender.setEnabled(!saving);
            cancel.setEnabled(!saving);
            dialog.setDefaultCloseOperation(saving ? WindowConstants.DO_NOTHING_ON_CLOSE : WindowConstants.DISPOSE_ON_CLOSE);
        }
    }

    private File chooseImage(Window owner, String title) {
        return ChatDialogs.file(owner, title, null);
    }

    private void logout(String notice) {
        Session previous = session;
        session = null;
        if (previous != null) previous.close();
        groupNoticeTimer.stop();
        if (accountEditor != null) accountEditor.dialog.dispose();
        chatFrame.dispose();
        messagePanels.clear();
        messageViews.clear();
        tabKeys.clear();
        pendingHistory.clear();
        groupCards.clear();
        groupReplies.clear();
        groupRequest = null;
        groupListV2 = false;
        input = null;
        displayByUser.clear();
        avatarByUsername.clear();
        cachedAvatars.clear();
        coverImage = null;
        profileLoaded = false;
        myUsername = myAlias = null;
        myGender = myBirthDate = myPhone = "";
        showLogin(notice);
    }

    private void sendMessage() {
        if (sendText(Validation.clean(input.getText()))) input.setText("");
    }

    private boolean sendText(String message) {
        String error = Validation.message(message);
        ChatForm.feedback(chatStatus, error);
        return error.isEmpty() && send(chatCommand("MSG") + encodePayload(message));
    }

    private String chatCommand(String command) {
        String key = tabKeys.getOrDefault(tabs.getSelectedComponent(), "PUBLIC");
        return key.equals("PUBLIC") ? command + "|PUBLIC|" : command + "|" + key.replaceFirst(":", "|") + "|";
    }

    private void chooseAndSendImage() {
        File selected = chooseImage(chatFrame, "Chọn hình ảnh");
        if (selected == null) return;
        String destination = chatCommand("IMG");
        Session connection = session;
        ChatForm.notice(chatStatus, "Đang đọc ảnh…");
        new SwingWorker<String, Void>() {
            protected String doInBackground() throws IOException {
                byte[] bytes = Files.readAllBytes(selected.toPath());
                if (ChatImages.readImage(bytes) == null) throw new IOException();
                return encodePayloadBytes(bytes);
            }

            protected void done() {
                if (session != connection) return;
                try {
                    String image = get();
                    if (send(() -> destination + image)) ChatForm.feedback(chatStatus, "");
                } catch (InterruptedException | ExecutionException e) {
                    ChatForm.feedback(chatStatus, "Không thể gửi ảnh. Kiểm tra định dạng rồi thử lại.");
                }
            }
        }.execute();
    }

    private void chooseAndUpload() {
        Session connection = session;
        if (connection == null || connection.files == null) return;
        String key = tabKeys.getOrDefault(tabs.getSelectedComponent(), "PUBLIC");
        File selected = chooseImage(chatFrame, "Chọn file đính kèm");
        if (selected == null || session != connection) return;
        String[] target = key.split(":", 2);
        Path source = selected.toPath();
        startTransfer(connection, "Đang gửi", selected.getName(), (progress, label) -> {
            if (!Files.isRegularFile(source)) throw new IOException("File đã chọn không còn đọc được.");
            long size = Files.size(source);
            label.accept(FileExchange.sizeLabel(size));
            connection.files.upload(source, target[0], target.length > 1 ? target[1] : "", size,
                    n -> progress.accept(percent(n, size)));
            return "Đã gửi file.";
        });
    }

    private void saveAttachment(Attachment file) {
        Session connection = session;
        if (connection == null || connection.files == null) return;
        File chosen = ChatDialogs.file(chatFrame, "Lưu file đính kèm", file.name);
        if (chosen == null || session != connection) return;
        Path target = chosen.toPath();
        boolean replace = Files.exists(target);
        if (replace && !ChatDialogs.confirm(chatFrame, "Lưu file", "Thay thế file đã có ở vị trí này?", "Thay thế")) return;
        startTransfer(connection, "Đang tải", file.name, (progress, label) -> {
            label.accept(FileExchange.sizeLabel(file.size));
            connection.files.download(file.id, file.size, target, replace,
                    n -> progress.accept(percent(n, file.size)));
            return "Đã lưu " + abbreviation(file.name, 45) + ".";
        });
    }

    private static int percent(long bytes, long total) {
        return total <= 0 ? 100 : (int) (bytes * 100 / total);
    }

    @FunctionalInterface
    private interface TransferTask {
        String run(java.util.function.IntConsumer progress, java.util.function.Consumer<String> size) throws IOException;
    }

    private void startTransfer(Session connection, String action, String name, TransferTask task) {
        if (transferArea.getComponentCount() >= 3) {
            ChatForm.feedback(chatStatus, "Đợi một lượt truyền file hoàn tất rồi thử lại.");
            return;
        }
        JPanel area = transferArea;
        String title = action + " " + abbreviation(name, 36);
        JLabel label = new JLabel(title);
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setToolTipText(name);
        label.setFont(ChatForm.FONT.deriveFont(12f));
        JLabel size = new JLabel(" ");
        size.setFont(label.getFont());
        JProgressBar bar = new JProgressBar(0, 100);
        bar.setPreferredSize(new Dimension(80, 16));
        bar.setStringPainted(true);
        bar.setIndeterminate(true);
        bar.getAccessibleContext().setAccessibleName(title);
        JPanel line = new JPanel(new BorderLayout(8, 0));
        JPanel metrics = new JPanel(new BorderLayout(7, 0));
        metrics.setOpaque(false);
        metrics.add(size, BorderLayout.WEST);
        metrics.add(bar, BorderLayout.EAST);
        line.setOpaque(false);
        line.setBorder(new EmptyBorder(2, 4, 4, 4));
        line.add(label);
        line.add(metrics, BorderLayout.EAST);
        area.add(line);
        area.revalidate();
        ChatForm.feedback(chatStatus, "");
        SwingWorker<String, Void> worker = new SwingWorker<>() {
            @Override protected String doInBackground() throws IOException {
                return task.run(this::setProgress, value -> SwingUtilities.invokeLater(() -> size.setText(value)));
            }

            @Override protected void done() {
                area.remove(line);
                area.revalidate();
                area.repaint();
                if (session != connection) return;
                try {
                    ChatForm.notice(chatStatus, get());
                } catch (InterruptedException | ExecutionException e) {
                    Throwable reason = e.getCause();
                    String error = reason == null || reason instanceof java.nio.file.FileSystemException
                            || reason instanceof java.net.SocketException || reason instanceof java.net.SocketTimeoutException
                            ? "Không thể hoàn tất lượt truyền. Kiểm tra kết nối hoặc vị trí lưu."
                            : reason.getMessage();
                    ChatForm.feedback(chatStatus, error == null ? "Truyền file thất bại. Hãy thử lại." : error);
                }
            }
        };
        worker.addPropertyChangeListener(event -> {
            if (!"progress".equals(event.getPropertyName())) return;
            bar.setIndeterminate(false);
            bar.setValue((int) event.getNewValue());
        });
        worker.execute();
    }

    private static String abbreviation(String value, int length) {
        if (value.codePointCount(0, value.length()) <= length) return value;
        return value.substring(0, value.offsetByCodePoints(0, length - 1)) + "…";
    }

    private JPanel getOrCreateTab(String key, String title) {
        JPanel existing = messagePanels.get(key);
        if (existing != null) return existing;
        JPanel panel = new MessageList();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(CHAT_BG);
        panel.setBorder(new EmptyBorder(8, 8, 8, 8));
        JScrollPane scroll = new JScrollPane(panel);
        ChatStyle.scroll(scroll);
        scroll.getViewport().setBackground(CHAT_BG);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        messagePanels.put(key, panel);
        messageViews.put(key, scroll);
        tabKeys.put(scroll, key);
        tabs.addTab(abbreviation(title, 27), scroll);
        List<ChatEntry> history = pendingHistory.remove(key);
        if (history != null) for (ChatEntry entry : history) appendMessage(key, entry);
        return panel;
    }

    private static final class MessageList extends JPanel implements Scrollable {
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 22; }
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(22, visible.height - 44);
        }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private void appendMessage(String key, ChatEntry entry) {
        if (entry.file == null && entry.image == null && entry.text.isBlank()) return;
        JPanel panel = getOrCreateTab(key, entry.title);
        if (entry.time > 0 && !entry.user.isEmpty()) addDateDivider(panel, entry.time);
        JPanel row = new JPanel(new BorderLayout());
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setBorder(new EmptyBorder(4, 6, 4, 6));
        boolean mine = myUsername.equals(entry.user);
        if (entry.user.isEmpty()) {
            JLabel line = plainLabel(abbreviation(entry.text, 62), ChatForm.FONT.deriveFont(12f), ChatStyle.MUTED);
            line.setToolTipText(entry.text);
            line.setHorizontalAlignment(SwingConstants.CENTER);
            row.add(line, BorderLayout.CENTER);
        } else {
            var bubble = ChatStyle.card(null, mine ? ChatStyle.MY_MESSAGE : Color.WHITE, ChatStyle.LINE);
            bubble.setLayout(new BoxLayout(bubble, BoxLayout.Y_AXIS));
            bubble.setBorder(new EmptyBorder(7, 12, 7, 12));
            bubble.setAlignmentY(Component.TOP_ALIGNMENT);
            if (!mine || key.startsWith("GROUP:")) {
                JLabel sender = plainLabel(abbreviation(entry.display, 26),
                        ChatForm.FONT.deriveFont(Font.BOLD, 12f), BLUE);
                sender.setToolTipText(entry.display);
                sender.setAlignmentX(Component.LEFT_ALIGNMENT);
                bubble.add(sender);
                bubble.add(Box.createVerticalStrut(3));
            }

            JComponent content;
            if (entry.file != null) {
                content = attachmentCard(entry.file);
            } else if (entry.image != null) {
                content = new JLabel(new ImageIcon(entry.image));
            } else if ("👍".equals(entry.text)) {
                Icon art = EmojiArt.icon(entry.text, 33);
                content = new JLabel(art == null ? ChatStyle.icon(ChatStyle.Glyph.LIKE, 31, BLUE) : art);
                content.getAccessibleContext().setAccessibleName("Thích");
            } else {
                content = messageText(entry.text);
            }
            content.setAlignmentX(Component.LEFT_ALIGNMENT);
            bubble.add(content);
            if (entry.time > 0) {
                var date = Instant.ofEpochMilli(entry.time);
                JLabel time = plainLabel(MESSAGE_TIME.format(date), ChatForm.FONT.deriveFont(11f), ChatStyle.MUTED);
                time.setToolTipText(DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm:ss")
                        .withZone(ZoneId.systemDefault()).format(date));
                time.setAlignmentX(Component.LEFT_ALIGNMENT);
                bubble.add(Box.createVerticalStrut(3));
                bubble.add(time);
            }
            JLabel avatar = new JLabel(liveAvatar(entry.user, entry.display));
            avatar.setAlignmentY(Component.TOP_ALIGNMENT);
            JPanel line = new JPanel();
            line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
            line.setOpaque(false);
            line.add(mine ? bubble : avatar);
            line.add(Box.createHorizontalStrut(8));
            line.add(mine ? avatar : bubble);
            row.add(line, mine ? BorderLayout.EAST : BorderLayout.WEST);
        }
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
        panel.add(row);
        panel.revalidate();
        panel.repaint();
        scrollToBottom(panel);
    }

    private JLabel plainLabel(String text, Font font, Color color) {
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setText(text);
        label.setFont(font);
        label.setForeground(color);
        return label;
    }

    private JComponent attachmentCard(Attachment file) {
        JPanel card = new JPanel(new BorderLayout(9, 0));
        card.setOpaque(false);
        JPanel metadata = new JPanel(new GridLayout(2, 1));
        metadata.setOpaque(false);
        JLabel title = plainLabel(abbreviation(file.name, 20), ChatForm.FONT.deriveFont(Font.BOLD), ChatForm.INK);
        title.setToolTipText(file.name);
        metadata.add(title);
        metadata.add(plainLabel(FileExchange.sizeLabel(file.size), ChatForm.FONT.deriveFont(12f), ChatStyle.MUTED));
        card.add(new JLabel(ChatStyle.icon(ChatStyle.Glyph.FILE, 22, BLUE)), BorderLayout.WEST);
        card.add(metadata, BorderLayout.CENTER);
        JButton save = ChatStyle.iconButton(ChatStyle.Glyph.DOWNLOAD, "Lưu " + file.name);
        save.addActionListener(e -> saveAttachment(file));
        card.add(save, BorderLayout.EAST);
        return card;
    }

    private void addDateDivider(JPanel panel, long timestamp) {
        LocalDate date = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate();
        if (date.equals(panel.getClientProperty("lastMessageDate"))) return;
        panel.putClientProperty("lastMessageDate", date);
        JPanel line = new JPanel(new GridBagLayout());
        line.setOpaque(false);
        line.setBorder(new EmptyBorder(7, 12, 4, 12));
        line.setAlignmentX(Component.LEFT_ALIGNMENT);
        GridBagConstraints c = new GridBagConstraints();
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        line.add(new JSeparator(), c);
        c.weightx = 0;
        c.insets = new Insets(0, 9, 0, 9);
        line.add(plainLabel(date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                ChatForm.FONT.deriveFont(Font.BOLD, 11f), ChatStyle.MUTED), c);
        c.weightx = 1;
        c.insets = new Insets(0, 0, 0, 0);
        line.add(new JSeparator(), c);
        line.setMaximumSize(new Dimension(Integer.MAX_VALUE, line.getPreferredSize().height));
        panel.add(line);
    }

    private JComponent messageText(String text) {
        EmojiArt.Text area = new EmojiArt.Text(20, false);
        area.setForeground(ChatForm.INK);
        area.setBorder(null);
        area.setText(text);
        area.styleEmoji();
        int natural = area.getPreferredSize().width;
        int width = Math.min(294, Math.max(natural + 3, 42));
        area.setSize(width, Short.MAX_VALUE);
        Dimension size = new Dimension(width, area.getPreferredSize().height + 1);
        area.setPreferredSize(size);
        area.setMinimumSize(size);
        area.setMaximumSize(size);
        return area;
    }

    private Icon avatarIcon(String user, String display, int size) {
        return cachedAvatars.computeIfAbsent(size + ":" + user,
                key -> ChatImages.avatar(avatarByUsername.get(user), display, size));
    }

    private Icon liveAvatar(String user, String display) {
        return new Icon() {
            public int getIconWidth() { return AVATAR_SIZE; }
            public int getIconHeight() { return AVATAR_SIZE; }

            public void paintIcon(Component component, Graphics g, int x, int y) {
                avatarIcon(user, displayByUser.getOrDefault(user, display), AVATAR_SIZE).paintIcon(component, g, x, y);
            }
        };
    }

    private byte[] decodeImage(String value) {
        try { return java.util.Base64.getDecoder().decode(value); }
        catch (IllegalArgumentException e) { return new byte[0]; }
    }

    private BufferedImage scaledImage(byte[] bytes, int maxWidth, int maxHeight) {
        BufferedImage source = ChatImages.readImage(bytes);
        if (source == null) return null;
        double scale = Math.min(1.0, Math.min((double) maxWidth / source.getWidth(),
                (double) maxHeight / source.getHeight()));
        if (scale == 1) return source;
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(source, 0, 0, width, height, null);
        g.dispose();
        return result;
    }

    private String encodePayloadBytes(byte[] bytes) { return java.util.Base64.getEncoder().encodeToString(bytes); }
    private void scrollToBottom(JPanel panel) {
        if (Boolean.TRUE.equals(panel.getClientProperty("scrollPending"))) return;
        panel.putClientProperty("scrollPending", Boolean.TRUE);
        SwingUtilities.invokeLater(() -> {
            panel.putClientProperty("scrollPending", null);
            JScrollPane scroll = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, panel);
            if (scroll == null) return;
            scroll.validate();
            scroll.getVerticalScrollBar().setValue(scroll.getVerticalScrollBar().getMaximum());
        });
    }
    private MouseAdapter doubleClick(Runnable action) { return new MouseAdapter() { public void mouseClicked(MouseEvent e) { if (e.getClickCount() == 2) action.run(); } }; }
    private String encodePayload(String value) { return java.util.Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)); }
    private String decodePayload(String value) { try { return new String(java.util.Base64.getDecoder().decode(value), StandardCharsets.UTF_8); } catch (IllegalArgumentException e) { return value; } }
}
