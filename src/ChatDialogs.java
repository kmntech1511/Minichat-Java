import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.nio.file.*;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileSystemView;

final class ChatDialogs {
    private ChatDialogs() {}

    static JDialog dialog(Window owner, String title) {
        JDialog dialog = new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
        dialog.setUndecorated(true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        GraphicsDevice device = dialog.getGraphicsConfiguration().getDevice();
        if (device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT))
            dialog.setBackground(new Color(0, 0, 0, 0));
        JRootPane root = dialog.getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ESCAPE"), "chat-close");
        root.getActionMap().put("chat-close", new AbstractAction() {
            public void actionPerformed(ActionEvent e) {
                dialog.dispatchEvent(new WindowEvent(dialog, WindowEvent.WINDOW_CLOSING));
            }
        });
        return dialog;
    }

    static void content(JDialog dialog, JComponent body) {
        JPanel shell = ChatStyle.card(new BorderLayout(0, 5), Color.WHITE, ChatStyle.LINE);
        shell.setBorder(new EmptyBorder(3, 3, 6, 3));
        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setOpaque(false);
        header.setBorder(new EmptyBorder(10, 15, 4, 13));
        JLabel title = new JLabel(dialog.getTitle());
        title.putClientProperty("html.disable", Boolean.TRUE);
        title.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 17f));
        title.setForeground(ChatForm.INK);
        header.add(title);
        JButton close = ChatStyle.iconButton(ChatStyle.Glyph.CLOSE, "Đóng");
        close.addActionListener(e -> dialog.dispatchEvent(new WindowEvent(dialog, WindowEvent.WINDOW_CLOSING)));
        header.add(close, BorderLayout.EAST);
        shell.add(header, BorderLayout.NORTH);
        shell.add(body, BorderLayout.CENTER);
        dialog.setContentPane(shell);

        MouseAdapter move = new MouseAdapter() {
            Point screen, origin;
            public void mousePressed(MouseEvent e) { screen = e.getLocationOnScreen(); origin = dialog.getLocation(); }
            public void mouseDragged(MouseEvent e) {
                if (screen != null) dialog.setLocation(origin.x + e.getXOnScreen() - screen.x, origin.y + e.getYOnScreen() - screen.y);
            }
        };
        header.addMouseListener(move);
        header.addMouseMotionListener(move);
        title.addMouseListener(move);
        title.addMouseMotionListener(move);
        JPanel grip = new JPanel();
        grip.setOpaque(false);
        grip.setPreferredSize(new Dimension(1, 7));
        grip.setCursor(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR));
        MouseAdapter resize = new MouseAdapter() {
            Point screen;
            Dimension start;
            public void mousePressed(MouseEvent e) { screen = e.getLocationOnScreen(); start = dialog.getSize(); }
            public void mouseDragged(MouseEvent e) {
                if (start == null) return;
                Dimension min = dialog.getMinimumSize();
                Rectangle area = dialog.getGraphicsConfiguration().getBounds();
                int w = start.width + e.getXOnScreen() - screen.x;
                int h = start.height + e.getYOnScreen() - screen.y;
                dialog.setSize(Math.max(min.width, Math.min(w, area.width)), Math.max(min.height, Math.min(h, area.height)));
            }
        };
        grip.addMouseListener(resize);
        grip.addMouseMotionListener(resize);
        shell.add(grip, BorderLayout.SOUTH);
    }

    static JPanel padded(LayoutManager layout) {
        JPanel body = new JPanel(layout);
        body.setBackground(Color.WHITE);
        body.setBorder(new EmptyBorder(8, 17, 5, 17));
        return body;
    }

    static void show(JDialog dialog, JButton primary, int width, int height) {
        dialog.getRootPane().setDefaultButton(primary);
        dialog.pack();
        Rectangle area = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        dialog.setMinimumSize(new Dimension(Math.min(width, area.width), Math.min(height, area.height)));
        dialog.setSize(Math.min(Math.max(width, dialog.getWidth()), area.width),
                Math.min(Math.max(height, dialog.getHeight()), area.height));
        dialog.setLocationRelativeTo(dialog.getOwner());
        dialog.setVisible(true);
    }

    static void notice(Window owner, String title, String text) {
        confirmation(owner, title, text, "Đồng ý", false);
    }

    static boolean confirm(Window owner, String title, String text, String action) {
        return confirmation(owner, title, text, action, true);
    }

    private static boolean confirmation(Window owner, String title, String text, String action, boolean cancelable) {
        JDialog dialog = dialog(owner, title);
        JPanel panel = padded(new BorderLayout(0, 12));
        JTextArea message = ChatForm.feedback();
        message.setForeground(ChatForm.INK);
        message.setText(text);
        message.setColumns(29);
        message.setRows(text.length() > 65 ? 4 : 2);
        panel.add(message);
        boolean[] accepted = {false};
        JButton ok = ChatForm.button(action, true);
        JButton cancel = ChatForm.button("Hủy", false);
        ok.addActionListener(e -> { accepted[0] = true; dialog.dispose(); });
        cancel.addActionListener(e -> dialog.dispose());
        panel.add(cancelable ? ChatForm.buttons(cancel, ok) : ChatForm.buttons(ok), BorderLayout.SOUTH);
        content(dialog, panel);
        show(dialog, ok, 360, 175);
        return accepted[0];
    }

    static String prompt(Window owner, String title, String field, String initial,
                         java.util.function.Function<String, String> validate) {
        JDialog dialog = dialog(owner, title);
        JPanel panel = padded(new BorderLayout(0, 8));
        ChatForm form = new ChatForm();
        JTextField input = new JTextField(initial, 21);
        form.addField("value", field, input);
        panel.add(form, BorderLayout.CENTER);
        String[] reply = {null};
        JButton ok = ChatForm.button("Đồng ý", true), cancel = ChatForm.button("Hủy", false);
        ok.addActionListener(e -> {
            String value = Validation.clean(input.getText());
            if (form.error("value", validate.apply(value))) {
                dialog.setSize(dialog.getWidth(), Math.max(dialog.getHeight(), dialog.getPreferredSize().height));
                return;
            }
            reply[0] = value;
            dialog.dispose();
        });
        cancel.addActionListener(e -> dialog.dispose());
        panel.add(ChatForm.buttons(cancel, ok), BorderLayout.SOUTH);
        content(dialog, panel);
        input.selectAll();
        show(dialog, ok, 420, 170);
        return reply[0];
    }

    static File file(Window owner, String title, String suggestedName) {
        return new FilePicker(owner, title, suggestedName).choose();
    }

    private static final class FilePicker {
        private static final String THIS_PC = "This PC";
        final JDialog dialog;
        final boolean saving;
        final JTextField location = new JTextField(), name = new JTextField();
        final JTextArea status = ChatForm.feedback();
        final DefaultListModel<Path> model = new DefaultListModel<>();
        final JList<Path> files = new JList<>(model);
        final JButton up = ChatForm.button("Lên một cấp", false), accept;
        final Map<Path, String> driveNames = new HashMap<>();
        Path folder, result;
        int generation;

        FilePicker(Window owner, String title, String suggestedName) {
            dialog = ChatDialogs.dialog(owner, title);
            saving = suggestedName != null;
            accept = ChatForm.button(saving ? "Lưu" : "Chọn", true);
            ChatStyle.field(location);
            ChatStyle.field(name);
            if (saving) name.setText(suggestedName);
            location.getAccessibleContext().setAccessibleName("Đường dẫn thư mục");
            name.getAccessibleContext().setAccessibleName("Tên file");
            JLabel label = new JLabel("Tên file");
            label.setLabelFor(name);
            files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            files.setFixedCellHeight(38);
            files.setCellRenderer(new DefaultListCellRenderer() {
                @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                         boolean selected, boolean focused) {
                    putClientProperty("html.disable", Boolean.TRUE);
                    Path path = (Path) value;
                    boolean drive = path.getParent() == null;
                    String filename = drive ? driveNames.getOrDefault(path, path.toString()) : path.getFileName().toString();
                    super.getListCellRendererComponent(list, filename, index, selected, false);
                    boolean directory = directories.contains(path);
                    setIcon(ChatStyle.icon(drive ? ChatStyle.Glyph.DRIVE : directory
                            ? ChatStyle.Glyph.FOLDER : ChatStyle.Glyph.FILE, 19, ChatForm.BLUE));
                    setIconTextGap(10);
                    setForeground(ChatForm.INK);
                    setOpaque(false);
                    setBorder(new EmptyBorder(3, 8, 3, 8));
                    JPanel cell = ChatStyle.card(new BorderLayout(), selected ? ChatStyle.HOVER : Color.WHITE, null);
                    cell.add(this);
                    return cell;
                }
            });
            files.addListSelectionListener(e -> {
                Path item = files.getSelectedValue();
                if (item != null && !directories.contains(item)) name.setText(item.getFileName().toString());
            });
            files.addMouseListener(new MouseAdapter() {
                @Override public void mouseClicked(MouseEvent e) {
                    Path selected = files.getSelectedValue();
                    int row = files.locationToIndex(e.getPoint());
                    if (selected != null && row >= 0 && e.getClickCount() == 2
                            && files.getCellBounds(row, row).contains(e.getPoint())) {
                        if (directories.contains(selected)) load(selected);
                        else accept();
                    }
                }
            });
            location.addActionListener(e -> {
                try {
                    String address = location.getText().strip();
                    if (THIS_PC.equalsIgnoreCase(address)) {
                        load(null);
                        return;
                    }
                    if (address.isEmpty()) {
                        ChatForm.feedback(status, "Nhập đường dẫn hoặc chọn This PC.");
                        return;
                    }
                    Path requested = Path.of(address).toAbsolutePath().normalize();
                    if (Files.isDirectory(requested)) load(requested);
                    else if (Files.exists(requested) && requested.getParent() != null) {
                        load(requested.getParent());
                        name.setText(requested.getFileName().toString());
                    } else ChatForm.feedback(status, "Không tìm thấy đường dẫn.");
                } catch (InvalidPathException invalid) {
                    ChatForm.feedback(status, "Đường dẫn không hợp lệ.");
                }
            });
            up.addActionListener(e -> {
                if (folder != null && folder.getParent() != null) load(folder.getParent());
                else load(null);
            });
            accept.addActionListener(e -> accept());
            JButton cancel = ChatForm.button("Hủy", false);
            cancel.addActionListener(e -> dialog.dispose());
            JPanel header = new JPanel(new BorderLayout(7, 0));
            header.setOpaque(false);
            JButton computer = ChatStyle.button(THIS_PC, ChatStyle.icon(ChatStyle.Glyph.COMPUTER, 18, ChatForm.BLUE),
                    false, true);
            computer.addActionListener(e -> load(null));
            header.add(computer, BorderLayout.WEST);
            header.add(location);
            header.add(up, BorderLayout.EAST);
            JScrollPane scroll = new JScrollPane(files);
            ChatStyle.scroll(scroll);
            scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            scroll.getViewport().setBackground(Color.WHITE);
            scroll.setPreferredSize(new Dimension(520, 250));
            JPanel browser = ChatStyle.card(new BorderLayout(0, 5), ChatStyle.SURFACE, ChatStyle.LINE);
            browser.setBorder(new EmptyBorder(9, 9, 9, 9));
            JLabel section = new JLabel(" ");
            section.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 12f));
            section.setForeground(ChatStyle.MUTED);
            browser.add(section, BorderLayout.NORTH);
            browser.add(scroll);
            JPanel shortcuts = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
            shortcuts.setOpaque(false);
            Path home = Path.of(System.getProperty("user.home"));
            shortcut(shortcuts, "Màn hình", home.resolve("Desktop"));
            shortcut(shortcuts, "Tải xuống", home.resolve("Downloads"));
            shortcut(shortcuts, "Ảnh", home.resolve("Pictures"));
            if (shortcuts.getComponentCount() > 0) {
                shortcuts.setBorder(new EmptyBorder(6, 0, 0, 0));
                browser.add(shortcuts, BorderLayout.SOUTH);
            }
            heading = section;
            JPanel fields = new JPanel(new BorderLayout(7, 0));
            fields.setOpaque(false);
            fields.add(label, BorderLayout.WEST);
            fields.add(name);
            JPanel footer = new JPanel(new BorderLayout(0, 7));
            footer.setOpaque(false);
            footer.add(fields, BorderLayout.NORTH);
            footer.add(status, BorderLayout.CENTER);
            footer.add(ChatForm.buttons(cancel, accept), BorderLayout.SOUTH);
            JPanel body = padded(new BorderLayout(0, 9));
            body.add(header, BorderLayout.NORTH);
            body.add(browser, BorderLayout.CENTER);
            body.add(footer, BorderLayout.SOUTH);
            content(dialog, body);
        }

        private java.util.Set<Path> directories = java.util.Set.of();
        private final JLabel heading;

        private void shortcut(JPanel bar, String title, Path path) {
            if (!Files.isDirectory(path)) return;
            JButton button = ChatStyle.button(title, ChatStyle.icon(ChatStyle.Glyph.FOLDER, 15, ChatForm.BLUE),
                    false, true);
            button.addActionListener(e -> load(path));
            bar.add(button);
        }

        File choose() {
            load(saving ? Path.of(System.getProperty("user.home")) : null);
            show(dialog, accept, 490, 350);
            return result == null ? null : result.toFile();
        }

        private void load(Path path) {
            int request = ++generation;
            folder = path;
            location.setText(path == null ? THIS_PC : path.toString());
            heading.setText(path == null ? "Thiết bị và ổ đĩa" : "Thư mục và file");
            up.setEnabled(path != null);
            if (!saving) name.setText("");
            model.clear();
            ChatForm.notice(status, "Đang đọc thư mục…");
            new SwingWorker<List<Path>, Void>() {
                private java.util.Set<Path> folders;
                private final Map<Path, String> labels = new HashMap<>();
                protected List<Path> doInBackground() throws Exception {
                    if (path == null) {
                        List<Path> roots = java.util.Arrays.stream(File.listRoots()).map(File::toPath).toList();
                        folders = java.util.Set.copyOf(roots);
                        FileSystemView system = FileSystemView.getFileSystemView();
                        for (Path root : roots) {
                            String display = system.getSystemDisplayName(root.toFile());
                            if (display != null && !display.isBlank()) labels.put(root, display);
                        }
                        return roots;
                    }
                    try (var entries = Files.list(path)) {
                        List<Path> values = entries.toList();
                        folders = values.stream().filter(Files::isDirectory).collect(java.util.stream.Collectors.toSet());
                        return values.stream().sorted(Comparator.comparing((Path p) -> !folders.contains(p))
                                .thenComparing(p -> p.getFileName().toString(), String.CASE_INSENSITIVE_ORDER)).toList();
                    }
                }
                protected void done() {
                    if (request != generation || !dialog.isDisplayable()) return;
                    try {
                        List<Path> values = get();
                        directories = folders;
                        if (path == null) {
                            driveNames.clear();
                            driveNames.putAll(labels);
                        }
                        model.addAll(values);
                        ChatForm.feedback(status, "");
                    } catch (InterruptedException | ExecutionException e) {
                        ChatForm.feedback(status, "Không thể đọc thư mục này.");
                    }
                }
            }.execute();
        }

        private void accept() {
            Path selected = files.getSelectedValue();
            if (selected != null && directories.contains(selected) && (!saving || name.getText().isBlank())) {
                load(selected);
                return;
            }
            if (folder == null || name.getText().isBlank()) {
                ChatForm.feedback(status, "Chọn hoặc nhập tên file.");
                return;
            }
            try {
                Path candidate = folder.resolve(name.getText().strip()).normalize();
                if (Files.isDirectory(candidate)) { load(candidate); return; }
                if (!saving && !Files.isRegularFile(candidate)) {
                    ChatForm.feedback(status, "Không tìm thấy file đã chọn.");
                    return;
                }
                result = candidate;
                dialog.dispose();
            } catch (InvalidPathException e) {
                ChatForm.feedback(status, "Tên file không hợp lệ.");
            }
        }
    }
}
