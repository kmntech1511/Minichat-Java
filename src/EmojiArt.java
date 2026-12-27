import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.*;

final class EmojiArt {
    private record Emoji(String id, String text) {}
    private record Category(String name, List<Emoji> icons) {}
    private static final List<Category> CATALOG = catalog();
    private static final Map<String, Emoji> LOOKUP = new HashMap<>();
    private static final Pattern MATCH;
    private static final Map<String, BufferedImage> ART = new ConcurrentHashMap<>();
    private static final Map<String, Icon> ICONS = new ConcurrentHashMap<>();
    private final Deque<Emoji> recent = new ArrayDeque<>();

    static {
        for (Category category : CATALOG) for (Emoji emoji : category.icons) LOOKUP.put(emoji.text, emoji);
        String variants = LOOKUP.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed())
                .map(s -> Pattern.quote(s) + "\uFE0F?").reduce((a, b) -> a + "|" + b).orElse("(?!)");
        MATCH = Pattern.compile(variants);
    }

    private static List<Category> catalog() {
        try (var stream = EmojiArt.class.getResourceAsStream("/emoji/catalog.txt")) {
            if (stream == null) return List.of();
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                List<Category> categories = new ArrayList<>();
                for (String line; (line = reader.readLine()) != null;) {
                    String[] fields = line.split("\\|", 2);
                    if (fields.length != 2) continue;
                    List<Emoji> entries = new ArrayList<>();
                    for (String id : fields[1].split(" ")) {
                        StringBuilder unicode = new StringBuilder();
                        for (String hex : id.split("-")) unicode.appendCodePoint(Integer.parseInt(hex, 16));
                        entries.add(new Emoji(id, unicode.toString()));
                    }
                    categories.add(new Category(fields[0], List.copyOf(entries)));
                }
                return List.copyOf(categories);
            }
        } catch (IOException e) {
            return List.of();
        }
    }

    static void preload() {
        Thread.startVirtualThread(() -> CATALOG.forEach(category -> category.icons.forEach(EmojiArt::image)));
    }

    private static BufferedImage image(Emoji emoji) {
        return ART.computeIfAbsent(emoji.id, id -> {
            try (var stream = EmojiArt.class.getResourceAsStream("/emoji/" + id + ".png")) {
                return stream == null ? null : ImageIO.read(stream);
            } catch (IOException e) {
                return null;
            }
        });
    }

    static Icon icon(String text, int size) {
        Emoji emoji = LOOKUP.get(text.replace("\uFE0F", ""));
        return emoji == null ? null : icon(emoji, size);
    }

    private static Icon icon(Emoji emoji, int size) {
        return ICONS.computeIfAbsent(emoji.id + ":" + size, ignored -> {
            BufferedImage art = image(emoji);
            if (art == null) return null;
            return new Icon() {
                public int getIconWidth() { return size; }
                public int getIconHeight() { return size; }
                public void paintIcon(Component c, Graphics graphics, int x, int y) {
                    Graphics2D g = ChatStyle.graphics(graphics);
                    g.drawImage(art, x, y, size, size, null);
                    g.dispose();
                }
            };
        });
    }

    void show(Component anchor, Consumer<String> choose) {
        JPopupMenu popup = ChatStyle.popup();
        JPanel body = ChatStyle.card(new BorderLayout(0, 7), Color.WHITE, ChatStyle.LINE);
        body.setBorder(BorderFactory.createEmptyBorder(9, 9, 9, 9));
        JComboBox<String> category = new JComboBox<>();
        category.addItem("Dùng gần đây");
        CATALOG.forEach(value -> category.addItem(value.name));
        category.setSelectedIndex(recent.isEmpty() && !CATALOG.isEmpty() ? 1 : 0);
        ChatStyle.field(category);
        body.add(category, BorderLayout.NORTH);
        JPanel items = new JPanel(new BorderLayout());
        items.setBackground(Color.WHITE);
        JScrollPane scroll = new JScrollPane(items, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setPreferredSize(new Dimension(302, 224));
        ChatStyle.scroll(scroll);
        body.add(scroll, BorderLayout.CENTER);

        Runnable render = () -> {
            items.removeAll();
            int selected = category.getSelectedIndex();
            List<Emoji> icons = selected <= 0 ? List.copyOf(recent) : CATALOG.get(selected - 1).icons;
            if (icons.isEmpty()) {
                JLabel empty = new JLabel("Emoji bạn chọn sẽ hiện ở đây.", SwingConstants.CENTER);
                empty.setForeground(ChatStyle.MUTED);
                items.add(empty);
            } else {
                JPanel grid = new JPanel(new GridLayout(0, 7, 3, 3));
                grid.setBackground(Color.WHITE);
                for (Emoji emoji : icons) {
                    Icon icon = icon(emoji, 24);
                    if (icon == null) continue;
                    JButton button = ChatStyle.button("", icon, false, true);
                    button.setBorder(BorderFactory.createEmptyBorder(5, 4, 5, 4));
                    button.getAccessibleContext().setAccessibleName(emoji.text);
                    button.addActionListener(e -> {
                        recent.remove(emoji);
                        recent.addFirst(emoji);
                        while (recent.size() > 21) recent.removeLast();
                        popup.setVisible(false);
                        choose.accept(emoji.text);
                    });
                    grid.add(button);
                }
                items.add(grid, BorderLayout.NORTH);
            }
            items.revalidate();
            items.repaint();
            scroll.getVerticalScrollBar().setValue(0);
        };
        category.addActionListener(e -> render.run());
        render.run();
        popup.add(body);
        Dimension size = popup.getPreferredSize();
        popup.show(anchor, anchor.getWidth() - size.width, -size.height - 5);
    }

    /** Emoji are rendered as images while the document retains the original Unicode. */
    static final class Text extends JTextPane {
        private String hint = "";
        private boolean scheduled;
        private final int size;

        Text(int size, boolean editable) {
            this.size = size;
            setFont(ChatForm.FONT);
            setEditable(editable);
            setOpaque(false);
            getDocument().addDocumentListener(new DocumentListener() {
                public void insertUpdate(DocumentEvent e) { schedule(); }
                public void removeUpdate(DocumentEvent e) { schedule(); }
                public void changedUpdate(DocumentEvent e) {}
            });
        }

        void hint(String value) {
            hint = value;
            getAccessibleContext().setAccessibleDescription(value);
            repaint();
        }

        private void schedule() {
            if (scheduled) return;
            scheduled = true;
            SwingUtilities.invokeLater(() -> {
                scheduled = false;
                styleEmoji();
            });
        }

        void styleEmoji() {
            String text = getText();
            StyledDocument document = getStyledDocument();
            document.setCharacterAttributes(0, document.getLength(), SimpleAttributeSet.EMPTY, true);
            var matcher = MATCH.matcher(text);
            while (matcher.find()) {
                Icon icon = icon(matcher.group(), size);
                if (icon == null) continue;
                var attributes = new SimpleAttributeSet();
                StyleConstants.setIcon(attributes, icon);
                document.setCharacterAttributes(matcher.start(), matcher.end() - matcher.start(), attributes, true);
            }
            if (isEditable()) getInputAttributes().removeAttributes(getInputAttributes());
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            if (getDocument().getLength() != 0 || hint.isEmpty()) return;
            Graphics2D g = ChatStyle.graphics(graphics);
            g.setFont(getFont());
            g.setColor(ChatStyle.MUTED);
            FontMetrics metrics = g.getFontMetrics();
            Insets insets = getInsets();
            int available = getWidth() - insets.left - insets.right;
            String label = hint;
            if (metrics.stringWidth(label) > available) {
                label = "";
                int index = 0;
                while (index < hint.length()) {
                    int next = hint.offsetByCodePoints(index, 1);
                    if (metrics.stringWidth(hint.substring(0, next) + "…") > available) break;
                    index = next;
                }
                if (index > 0) label = hint.substring(0, index) + "…";
            }
            g.drawString(label, insets.left, insets.top + metrics.getAscent());
            g.dispose();
        }
    }
}
