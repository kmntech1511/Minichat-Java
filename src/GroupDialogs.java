import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.util.List;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

final class GroupDialogs {
    record Person(String user, String name) {}

    private GroupDialogs() {}

    static void addPeople(Window owner, List<Person> people, Consumer<String> chosen) {
        JDialog dialog = ChatDialogs.dialog(owner, "Thêm thành viên");
        JPanel body = ChatDialogs.padded(new BorderLayout(0, 9));
        JTextField search = new JTextField();
        body.add(searchBar(search), BorderLayout.NORTH);

        Set<String> checked = new LinkedHashSet<>();
        DefaultListModel<Person> model = new DefaultListModel<>();
        JList<Person> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(39);
        list.setCellRenderer((component, person, index, selected, focused) -> {
            JCheckBox check = new JCheckBox(person.name + " · " + person.user, checked.contains(person.user));
            check.setOpaque(false);
            check.putClientProperty("html.disable", Boolean.TRUE);
            check.setFont(ChatForm.FONT);
            check.setForeground(ChatForm.INK);
            JPanel row = ChatStyle.card(new BorderLayout(), selected ? ChatStyle.HOVER : Color.WHITE, null);
            row.setBorder(new EmptyBorder(3, 6, 3, 6));
            row.add(check);
            return row;
        });
        JScrollPane scroll = new JScrollPane(list);
        ChatStyle.scroll(scroll);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setPreferredSize(new Dimension(425, 230));
        JPanel listing = new JPanel(new BorderLayout(0, 6));
        listing.setOpaque(false);
        JLabel hint = mutedLabel("");
        listing.add(scroll);
        listing.add(hint, BorderLayout.SOUTH);
        body.add(listing);
        JButton add = ChatForm.button("Thêm đã chọn", true), cancel = ChatForm.button("Hủy", false);
        add.setEnabled(false);
        Runnable filter = () -> {
            model.clear();
            model.addAll(filtered(people, search.getText()));
            hint.setText(model.isEmpty() ? "Không tìm thấy người dùng." : "Đã chọn " + checked.size());
        };
        onSearch(search, filter);
        Runnable toggle = () -> {
            Person row = list.getSelectedValue();
            if (row == null) return;
            if (!checked.add(row.user)) checked.remove(row.user);
            list.repaint();
            hint.setText("Đã chọn " + checked.size());
            add.setEnabled(!checked.isEmpty());
        };
        list.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (index >= 0 && list.getCellBounds(index, index).contains(e.getPoint())) toggle.run();
            }
        });
        list.getInputMap().put(KeyStroke.getKeyStroke("SPACE"), "tick");
        list.getActionMap().put("tick", new AbstractAction() {
            public void actionPerformed(ActionEvent e) { toggle.run(); }
        });
        add.addActionListener(e -> {
            dialog.dispose();
            chosen.accept(String.join(",", checked));
        });
        cancel.addActionListener(e -> dialog.dispose());
        body.add(ChatForm.buttons(cancel, add), BorderLayout.SOUTH);
        filter.run();
        ChatDialogs.content(dialog, body);
        ChatDialogs.show(dialog, add, 438, 310);
    }

    static void members(Window owner, List<Person> people, String leader, Function<Person, Icon> avatar,
                        BiConsumer<String, Consumer<String>> remove) {
        JDialog dialog = ChatDialogs.dialog(owner, "Thành viên nhóm");
        JPanel body = ChatDialogs.padded(new BorderLayout(0, 12));
        MemberPanel roster = new MemberPanel(people, leader, avatar, remove == null ? null : (person, complete) -> {
            if (ChatDialogs.confirm(dialog, "Xóa thành viên", "Xóa " + person.name + " khỏi nhóm?", "Xóa")) {
                remove.accept(person.user, result -> {
                    if (dialog.isDisplayable()) complete.accept(result);
                });
            } else {
                complete.accept(null);
            }
        });
        body.add(roster);
        JButton close = ChatForm.button("Xong", true);
        close.addActionListener(e -> dialog.dispose());
        body.add(ChatForm.buttons(close), BorderLayout.SOUTH);
        ChatDialogs.content(dialog, body);
        ChatDialogs.show(dialog, close, 438, 330);
    }

    static final class MemberPanel extends JPanel {
        private final List<Person> people;
        private final String leader;
        private final Function<Person, Icon> avatar;
        private final BiConsumer<Person, Consumer<String>> remove;
        private final JTextField search = new JTextField();
        private final JPanel rows = new JPanel(new GridLayout(0, 1, 0, 5));
        private final JLabel count = mutedLabel("");
        private final JTextArea status = ChatForm.feedback();
        private boolean removing;

        MemberPanel(List<Person> people, String leader, Function<Person, Icon> avatar,
                    BiConsumer<Person, Consumer<String>> remove) {
            super(new BorderLayout(0, 9));
            this.people = new ArrayList<>(people);
            this.leader = leader;
            this.avatar = avatar;
            this.remove = remove;
            setOpaque(false);
            add(searchBar(search), BorderLayout.NORTH);

            JPanel surface = ChatStyle.card(new BorderLayout(), ChatStyle.SURFACE, ChatStyle.LINE);
            surface.setBorder(new EmptyBorder(7, 7, 7, 7));
            JPanel flow = new JPanel(new BorderLayout());
            flow.setOpaque(false);
            rows.setOpaque(false);
            flow.add(rows, BorderLayout.NORTH);
            JScrollPane scroll = new JScrollPane(flow, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                    ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
            ChatStyle.scroll(scroll);
            scroll.setOpaque(false);
            scroll.getViewport().setOpaque(false);
            scroll.setPreferredSize(new Dimension(410, 240));
            surface.add(scroll);
            add(surface);
            JPanel footer = new JPanel(new BorderLayout(0, 4));
            footer.setOpaque(false);
            footer.add(count, BorderLayout.NORTH);
            ChatForm.feedback(status, "");
            footer.add(status);
            add(footer, BorderLayout.SOUTH);

            onSearch(search, this::render);
            render();
        }

        private void render() {
            List<Person> shown = filtered(people, search.getText());
            rows.removeAll();
            for (Person person : shown) rows.add(row(person));
            count.setText(shown.isEmpty() ? "Không tìm thấy thành viên."
                    : shown.size() == people.size() ? people.size() + " thành viên"
                        : shown.size() + " / " + people.size() + " thành viên");
            rows.revalidate();
            rows.repaint();
        }

        private JPanel row(Person person) {
            JPanel card = ChatStyle.card(new BorderLayout(9, 0), Color.WHITE, null);
            card.setBorder(new EmptyBorder(5, 8, 5, 8));
            card.add(new JLabel(avatar.apply(person)), BorderLayout.WEST);
            JLabel name = new JLabel();
            name.putClientProperty("html.disable", Boolean.TRUE);
            name.setText(person.name);
            name.setFont(ChatForm.FONT.deriveFont(Font.BOLD));
            name.setForeground(ChatForm.INK);
            JLabel username = mutedLabel(person.user + (person.user.equals(leader) ? "  ·  Chủ nhóm" : ""));
            JPanel identity = new JPanel(new GridLayout(2, 1));
            identity.setOpaque(false);
            identity.add(name);
            identity.add(username);
            card.add(identity);
            if (remove != null && !person.user.equals(leader)) {
                JButton minus = ChatStyle.iconButton(ChatStyle.Glyph.MINUS, "Xóa " + person.name + " khỏi nhóm", true);
                minus.setEnabled(!removing);
                minus.addActionListener(e -> {
                    if (removing || !people.contains(person)) return;
                    removing = true;
                    ChatForm.feedback(status, "");
                    render();
                    remove.accept(person, error -> {
                        removing = false;
                        if (error != null && error.isEmpty()) people.remove(person);
                        ChatForm.feedback(status, error == null ? "" : error);
                        render();
                    });
                });
                JPanel action = new JPanel(new GridBagLayout());
                action.setOpaque(false);
                action.add(minus);
                card.add(action, BorderLayout.EAST);
            }
            return card;
        }
    }

    private static JLabel mutedLabel(String text) {
        JLabel label = new JLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setText(text);
        label.setFont(ChatForm.FONT.deriveFont(12f));
        label.setForeground(ChatStyle.MUTED);
        return label;
    }

    private static JPanel searchBar(JTextField search) {
        ChatStyle.field(search);
        JLabel caption = mutedLabel("Tìm theo tên hiển thị hoặc tên đăng nhập");
        caption.setLabelFor(search);
        JPanel bar = new JPanel(new BorderLayout(0, 5));
        bar.setOpaque(false);
        bar.add(caption, BorderLayout.NORTH);
        bar.add(search);
        return bar;
    }

    private static List<Person> filtered(List<Person> people, String text) {
        String query = text.strip().toLowerCase(Locale.ROOT);
        return people.stream().filter(p -> p.user.toLowerCase(Locale.ROOT).contains(query)
                || p.name.toLowerCase(Locale.ROOT).contains(query)).toList();
    }

    private static void onSearch(JTextField search, Runnable filter) {
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter.run(); }
            public void removeUpdate(DocumentEvent e) { filter.run(); }
            public void changedUpdate(DocumentEvent e) { filter.run(); }
        });
    }

    static void picture(Window owner, String group, Icon existing, BiConsumer<byte[], Consumer<String>> persist) {
        JDialog dialog = ChatDialogs.dialog(owner, "Đổi ảnh nhóm");
        JPanel body = ChatDialogs.padded(new BorderLayout(0, 10));
        JLabel preview = new JLabel(existing, SwingConstants.CENTER);
        preview.setToolTipText(group);
        body.add(preview, BorderLayout.NORTH);
        JButton select = ChatForm.button("Chọn ảnh JPG/PNG", false);
        JButton save = ChatForm.button("Lưu", true), cancel = ChatForm.button("Hủy", false);
        save.setEnabled(false);
        JTextArea status = ChatForm.feedback();
        status.setVisible(false);
        JPanel middle = new JPanel(new BorderLayout(0, 8));
        middle.setOpaque(false);
        JPanel centered = new JPanel(new FlowLayout(FlowLayout.CENTER));
        centered.setOpaque(false);
        centered.add(select);
        middle.add(centered, BorderLayout.NORTH);
        middle.add(status);
        body.add(middle, BorderLayout.CENTER);
        body.add(ChatForm.buttons(cancel, save), BorderLayout.SOUTH);
        ChatImages.Avatar[] staged = {null};
        select.addActionListener(e -> {
            File file = ChatDialogs.file(dialog, "Chọn ảnh nhóm", null);
            if (file == null) return;
            select.setEnabled(false);
            save.setEnabled(false);
            ChatForm.notice(status, "Đang đọc ảnh…");
            new SwingWorker<ChatImages.Avatar, Void>() {
                protected ChatImages.Avatar doInBackground() throws IOException { return ChatImages.loadAvatar(file.toPath()); }
                protected void done() {
                    if (!dialog.isDisplayable()) return;
                    select.setEnabled(true);
                    try {
                        staged[0] = get();
                        preview.setIcon(ChatImages.avatar(staged[0].preview(), group, 110));
                        ChatForm.feedback(status, "");
                    } catch (InterruptedException | ExecutionException e) {
                        String message = e.getCause() instanceof IOException error
                                && !(error instanceof java.nio.file.FileSystemException) ? error.getMessage() : "";
                        ChatForm.feedback(status, message == null || message.isBlank() ? "Không thể đọc ảnh." : message);
                    }
                    save.setEnabled(staged[0] != null);
                }
            }.execute();
        });
        cancel.addActionListener(e -> dialog.dispose());
        save.addActionListener(e -> {
            if (staged[0] == null) return;
            for (JButton button : List.of(select, save, cancel)) button.setEnabled(false);
            dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            ChatForm.notice(status, "Đang lưu ảnh nhóm…");
            persist.accept(staged[0].bytes(), error -> {
                if (!dialog.isDisplayable()) return;
                if (error.isEmpty()) dialog.dispose();
                else {
                    ChatForm.feedback(status, error);
                    for (JButton button : List.of(select, save, cancel)) button.setEnabled(true);
                    dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
                }
            });
        });
        ChatDialogs.content(dialog, body);
        ChatDialogs.show(dialog, save, 400, 260);
    }
}
