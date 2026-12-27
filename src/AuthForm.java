import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;

/** Shared layout and input styling for login and registration. */
final class AuthForm extends JPanel {
    private final Map<String, Field> fields = new LinkedHashMap<>();
    private final JPanel rows = new JPanel(new GridBagLayout());
    private final JTextArea feedback = ChatForm.feedback();

    AuthForm(String title) {
        super(new BorderLayout(0, 10));
        setOpaque(false);
        setBackground(Color.WHITE);
        setBorder(new EmptyBorder(title == null ? 12 : 23, 27, 22, 27));
        if (title != null) {
            JLabel heading = new JLabel(title);
            heading.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 26f));
            heading.setForeground(ChatForm.INK);
            heading.setIcon(ChatStyle.icon(ChatStyle.Glyph.CHAT, 24, ChatForm.BLUE));
            heading.setIconTextGap(9);
            heading.setBorder(new EmptyBorder(0, 0, 4, 0));
            add(heading, BorderLayout.NORTH);
        }
        rows.setOpaque(false);
        add(rows, BorderLayout.CENTER);
        feedback.setVisible(false);
    }

    JTextField text(String key, String label, String placeholder, String value, ChatStyle.Glyph glyph) {
        JTextField input = new JTextField(value, 23) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                paintHint(this, g, placeholder);
            }
        };
        addField(key, label, input, glyph, null);
        return input;
    }

    JPasswordField password(String key, String label, String placeholder) {
        JPasswordField input = new JPasswordField(23) {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                paintHint(this, g, placeholder);
            }
        };
        char echo = input.getEchoChar();
        JToggleButton reveal = new JToggleButton() {
            @Override protected void paintComponent(Graphics graphics) {
                if (getModel().isRollover() || hasFocus() || isSelected()) {
                    Graphics2D g = ChatStyle.graphics(graphics);
                    g.setColor(ChatStyle.HOVER);
                    g.fillRoundRect(0, 0, getWidth(), getHeight(), 9, 9);
                    if (hasFocus()) {
                        g.setColor(ChatForm.BLUE);
                        g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 9, 9);
                    }
                    g.dispose();
                }
                super.paintComponent(graphics);
            }
        };
        reveal.setBorder(new EmptyBorder(4, 5, 4, 5));
        reveal.setContentAreaFilled(false);
        reveal.setFocusPainted(false);
        reveal.setRolloverEnabled(true);
        reveal.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        reveal.setIcon(ChatStyle.icon(ChatStyle.Glyph.EYE, 19, ChatStyle.MUTED));
        reveal.setSelectedIcon(ChatStyle.icon(ChatStyle.Glyph.EYE_OFF, 19, ChatForm.BLUE));
        reveal.getAccessibleContext().setAccessibleName("Hiện mật khẩu");
        Runnable updateVisibility = () -> {
            input.setEchoChar(reveal.isSelected() ? (char) 0 : echo);
            String action = reveal.isSelected() ? "Ẩn mật khẩu" : "Hiện mật khẩu";
            reveal.setToolTipText(action);
            reveal.getAccessibleContext().setAccessibleName(action);
        };
        updateVisibility.run();
        reveal.addItemListener(e -> updateVisibility.run());
        addField(key, label, input, ChatStyle.Glyph.LOCK, reveal);
        return input;
    }

    private void addField(String key, String title, JTextComponent input, ChatStyle.Glyph glyph, JToggleButton reveal) {
        Field field = new Field(input, glyph, reveal);
        JLabel label = new JLabel(title);
        label.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 13f));
        label.setForeground(ChatForm.INK);
        label.setLabelFor(input);
        input.getAccessibleContext().setAccessibleName(title);
        JPanel row = new JPanel(new BorderLayout(0, 5));
        row.setOpaque(false);
        row.add(label, BorderLayout.NORTH);
        row.add(field);
        row.add(field.error, BorderLayout.SOUTH);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = fields.size();
        c.weightx = 1;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, 9, 0);
        rows.add(row, c);
        fields.put(key, field);
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { clearFieldError(); }
            @Override public void removeUpdate(DocumentEvent e) { clearFieldError(); }
            @Override public void changedUpdate(DocumentEvent e) {}
            private void clearFieldError() {
                if (field.error.isVisible()) error(key, "");
            }
        });
    }

    boolean error(String key, String message) {
        Field field = fields.get(key);
        if (field == null) return false;
        ChatForm.feedback(field.error, message);
        field.input.getAccessibleContext().setAccessibleDescription(message);
        field.repaint();
        return !message.isEmpty();
    }

    void clearErrors() {
        fields.keySet().forEach(key -> error(key, ""));
    }

    void message(String text, boolean progress) {
        if (progress) ChatForm.notice(feedback, text);
        else ChatForm.feedback(feedback, text);
    }

    void busy(boolean busy) {
        for (Field field : fields.values()) {
            field.input.setEditable(!busy);
            if (field.reveal != null) {
                if (busy) field.reveal.setSelected(false);
                field.reveal.setEnabled(!busy);
            }
        }
    }

    void actions(JButton primary, JButton secondary) {
        JPanel buttons = new JPanel(new GridLayout(0, 1, 0, 8));
        buttons.setOpaque(false);
        buttons.add(primary);
        buttons.add(secondary);
        JPanel footer = new JPanel(new BorderLayout(0, 8));
        footer.setOpaque(false);
        footer.add(feedback, BorderLayout.NORTH);
        footer.add(buttons);
        add(footer, BorderLayout.SOUTH);
    }

    static JComponent loginPage(AuthForm form) {
        JPanel card = ChatStyle.card(new BorderLayout(), Color.WHITE, ChatStyle.LINE);
        card.add(form);
        JPanel banner = new BrandPanel();
        JPanel pair = new JPanel(new BorderLayout(14, 0));
        pair.setOpaque(false);
        pair.add(banner, BorderLayout.WEST);
        pair.add(card);
        Page page = new Page(pair);
        JScrollPane scroll = new JScrollPane(page, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getViewport().addChangeListener(e -> {
            int width = scroll.getViewport().getExtentSize().width;
            int fullWidth = card.getPreferredSize().width + banner.getPreferredSize().width + 14 + 34;
            boolean show = width <= 0 || width >= fullWidth;
            if (banner.isVisible() != show) {
                banner.setVisible(show);
                page.revalidate();
            }
        });
        ChatStyle.scroll(scroll);
        return scroll;
    }

    private static void paintHint(JTextComponent input, Graphics graphics, String placeholder) {
        if (input.getDocument().getLength() != 0) return;
        Graphics2D g = ChatStyle.graphics(graphics);
        g.setFont(input.getFont());
        g.setColor(ChatStyle.MUTED);
        FontMetrics fm = g.getFontMetrics();
        Insets insets = input.getInsets();
        int y = insets.top + (input.getHeight() - insets.top - insets.bottom - fm.getHeight()) / 2 + fm.getAscent();
        if (input.getWidth() - insets.left - insets.right >= fm.stringWidth(placeholder))
            g.drawString(placeholder, insets.left, y);
        g.dispose();
    }

    private static final class Field extends JPanel {
        private final JTextComponent input;
        private final JToggleButton reveal;
        private final JTextArea error = ChatForm.feedback();

        Field(JTextComponent input, ChatStyle.Glyph glyph, JToggleButton reveal) {
            super(new BorderLayout(8, 0));
            this.input = input;
            this.reveal = reveal;
            ChatForm.feedback(error, "");
            setOpaque(false);
            setBorder(new EmptyBorder(4, 11, 4, 6));
            add(new JLabel(ChatStyle.icon(glyph, 18, ChatStyle.MUTED)), BorderLayout.WEST);
            input.setFont(ChatForm.FONT);
            input.setForeground(ChatForm.INK);
            input.setCaretColor(ChatForm.BLUE);
            input.setOpaque(false);
            input.setBorder(new EmptyBorder(8, 0, 8, 0));
            add(input);
            if (reveal != null) add(reveal, BorderLayout.EAST);
            FocusAdapter focus = new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) { repaint(); }
                @Override public void focusLost(FocusEvent e) { repaint(); }
            };
            input.addFocusListener(focus);
            if (reveal != null) reveal.addFocusListener(focus);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = ChatStyle.graphics(graphics);
            boolean focused = input.hasFocus() || (reveal != null && reveal.hasFocus());
            g.setColor(focused ? Color.WHITE : ChatStyle.SURFACE);
            g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
            g.setColor(error.isVisible() ? ChatForm.ERROR : focused ? ChatForm.BLUE : ChatStyle.LINE);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    private static final class Page extends JPanel implements Scrollable {
        Page(JComponent content) {
            super(new GridBagLayout());
            setBorder(new EmptyBorder(18, 17, 18, 17));
            add(content);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = ChatStyle.graphics(graphics);
            g.setPaint(new GradientPaint(0, 0, Color.WHITE, getWidth(), getHeight(), new Color(224, 237, 255)));
            g.fillRect(0, 0, getWidth(), getHeight());
            g.dispose();
        }

        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle r, int orientation, int direction) { return 16; }
        public int getScrollableBlockIncrement(Rectangle r, int orientation, int direction) { return Math.max(16, r.height - 24); }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() {
            return getParent() instanceof JViewport viewport && viewport.getHeight() > getPreferredSize().height;
        }
    }

    private static final class BrandPanel extends JPanel {
        BrandPanel() {
            super(new BorderLayout());
            setOpaque(false);
            setPreferredSize(new Dimension(228, 320));
            setBorder(new EmptyBorder(22, 20, 24, 20));
            JLabel brand = new JLabel("MiniChat", ChatStyle.icon(ChatStyle.Glyph.CHAT, 24, Color.WHITE), SwingConstants.LEFT);
            brand.setFont(ChatForm.FONT.deriveFont(Font.BOLD, 21f));
            brand.setForeground(Color.WHITE);
            brand.setIconTextGap(8);
            add(brand, BorderLayout.NORTH);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = ChatStyle.graphics(graphics);
            int width = getWidth(), height = getHeight();
            var clip = new java.awt.geom.RoundRectangle2D.Float(0, 0, width, height, 18, 18);
            g.clip(clip);
            g.setPaint(new GradientPaint(0, 0, new Color(22, 64, 160), width, height, new Color(35, 114, 228)));
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(255, 255, 255, 26));
            g.fillOval(width - 123, height - 148, 210, 210);
            g.fillOval(-135, 67, 254, 254);
            int mid = height / 2;
            bubble(g, 27, mid - 38, 125, 49, Color.WHITE, new Color(76, 133, 222));
            bubble(g, 83, mid + 21, 116, 46, new Color(189, 222, 255), new Color(36, 99, 204));
            g.dispose();
            super.paintComponent(graphics);
        }

        private void bubble(Graphics2D g, int x, int y, int w, int h, Color fill, Color ink) {
            g.setColor(fill);
            g.fillRoundRect(x, y, w, h, 16, 16);
            g.setColor(ink);
            g.fillRoundRect(x + 13, y + 15, w - 28, 4, 4, 4);
            g.fillRoundRect(x + 13, y + 26, w - 49, 4, 4, 4);
        }
    }
}
