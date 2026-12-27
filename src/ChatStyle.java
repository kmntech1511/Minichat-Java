import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.swing.border.AbstractBorder;
import javax.swing.plaf.basic.BasicTabbedPaneUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicComboBoxUI;
import javax.swing.plaf.basic.BasicComboPopup;
import javax.swing.plaf.basic.ComboPopup;
import javax.swing.plaf.basic.BasicMenuItemUI;

final class ChatStyle {
    static final Color BACKGROUND = new Color(241, 246, 253);
    static final Color MUTED = new Color(76, 96, 126);
    static final Color MY_MESSAGE = new Color(219, 235, 255);
    static final Color HOVER = new Color(229, 240, 255);
    static final Color LINE = new Color(207, 219, 236);
    static final Color SURFACE = new Color(247, 250, 255);
    static final Color DANGER = new Color(182, 42, 56);
    private static final Color DANGER_HOVER = new Color(255, 231, 234);
    static final int RADIUS = 18;

    private ChatStyle() {}

    static Graphics2D graphics(Graphics copy) {
        Graphics2D g = (Graphics2D) copy.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        return g;
    }

    static JPanel card(LayoutManager layout, Color fill, Color border) {
        JPanel panel = new JPanel(layout) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = ChatStyle.graphics(graphics);
                g.setColor(fill);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), RADIUS, RADIUS);
                if (border != null) {
                    g.setColor(border);
                    g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, RADIUS, RADIUS);
                }
                g.dispose();
                super.paintComponent(graphics);
            }
        };
        panel.setOpaque(false);
        return panel;
    }

    static void field(JComponent component) {
        if (component instanceof JComboBox<?> combo) roundCombo(combo);
        component.setOpaque(false);
        component.setBorder(new AbstractBorder() {
            @Override public Insets getBorderInsets(Component c, Insets insets) {
                insets.set(8, 11, 8, 11);
                return insets;
            }

            @Override public void paintBorder(Component c, Graphics g, int x, int y, int w, int h) {
                Graphics2D brush = graphics(g);
                brush.setColor(c.hasFocus() ? ChatForm.BLUE : LINE);
                brush.drawRoundRect(x, y, w - 1, h - 1, 14, 14);
                brush.dispose();
            }
        });
        component.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override public void focusGained(java.awt.event.FocusEvent e) { component.repaint(); }
            @Override public void focusLost(java.awt.event.FocusEvent e) { component.repaint(); }
        });
    }

    private static void roundCombo(JComboBox<?> field) {
        field.setUI(new BasicComboBoxUI() {
            @Override protected JButton createArrowButton() {
                JButton button = ChatStyle.button("", icon(Glyph.CHEVRON, 14, ChatForm.BLUE), false, true);
                button.setBorder(BorderFactory.createEmptyBorder(2, 5, 2, 5));
                button.setFocusable(false);
                return button;
            }

            @Override protected ComboPopup createPopup() {
                return new BasicComboPopup(comboBox) {
                    {
                        setOpaque(false);
                        setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
                        ChatStyle.scroll(scroller);
                    }

                    @Override protected void paintComponent(Graphics graphics) {
                        Graphics2D g = ChatStyle.graphics(graphics);
                        g.setColor(Color.WHITE);
                        g.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);
                        g.setColor(LINE);
                        g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 14, 14);
                        g.dispose();
                    }
                };
            }

            @Override public void paintCurrentValueBackground(Graphics g, Rectangle bounds, boolean hasFocus) {}
        });
    }

    static JButton button(String title, Icon icon, boolean primary, boolean compact) {
        JButton button = new JButton(title, icon) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = ChatStyle.graphics(graphics);
                ButtonModel model = getModel();
                Color fill = !isEnabled() ? BACKGROUND : primary
                        ? (model.isPressed() ? new Color(20, 64, 159) : model.isRollover() ? new Color(43, 112, 242) : ChatForm.BLUE)
                        : (model.isPressed() || model.isRollover() ? HOVER : Color.WHITE);
                g.setColor(fill);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), RADIUS, RADIUS);
                g.setColor(hasFocus() ? (primary ? ChatForm.INK : ChatForm.BLUE) : LINE);
                if (!primary || hasFocus()) g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, RADIUS, RADIUS);
                g.dispose();
                super.paintComponent(graphics);
            }
        };
        int padding = compact ? 9 : 15;
        button.setBorder(BorderFactory.createEmptyBorder(8, padding, 8, padding));
        button.setFont(ChatForm.FONT.deriveFont(Font.BOLD));
        button.setForeground(primary ? Color.WHITE : ChatForm.INK);
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return button;
    }

    static JButton iconButton(Glyph glyph, String label) {
        return iconButton(glyph, label, false);
    }

    static JButton iconButton(Glyph glyph, String label, boolean danger) {
        Color ink = danger ? DANGER : ChatForm.BLUE;
        JButton button = new JButton(icon(glyph, 19, ink)) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = ChatStyle.graphics(graphics);
                boolean active = getModel().isRollover() || getModel().isPressed();
                g.setColor(active && danger ? DANGER_HOVER : active ? HOVER : danger ? new Color(255, 244, 245) : SURFACE);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                if (hasFocus()) {
                    g.setColor(ink);
                    g.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 12, 12);
                }
                g.dispose();
                super.paintComponent(graphics);
            }
        };
        button.setBorder(BorderFactory.createEmptyBorder(7, 7, 7, 7));
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setRolloverEnabled(true);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setToolTipText(label);
        button.getAccessibleContext().setAccessibleName(label);
        return button;
    }

    static JPopupMenu popup() {
        JPopupMenu popup = new JPopupMenu();
        popup.setOpaque(false);
        popup.setBorder(BorderFactory.createEmptyBorder());
        return popup;
    }

    static JPopupMenu actionMenu() {
        JPopupMenu popup = new JPopupMenu() {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = ChatStyle.graphics(graphics);
                g.setColor(Color.WHITE);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), RADIUS, RADIUS);
                g.setColor(LINE);
                g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, RADIUS, RADIUS);
                g.dispose();
            }
        };
        popup.setOpaque(false);
        popup.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        return popup;
    }

    static JMenuItem menuItem(String title, Glyph glyph, boolean danger) {
        Color ink = danger ? DANGER : ChatForm.INK;
        JMenuItem item = new JMenuItem(title, icon(glyph, 18, danger ? DANGER : ChatForm.BLUE));
        item.setUI(new BasicMenuItemUI() {
            @Override protected void installDefaults() {
                super.installDefaults();
                selectionForeground = ink;
            }

            @Override protected void paintBackground(Graphics graphics, JMenuItem entry, Color ignored) {
                if (!entry.getModel().isArmed()) return;
                Graphics2D g = ChatStyle.graphics(graphics);
                g.setColor(danger ? DANGER_HOVER : HOVER);
                g.fillRoundRect(0, 0, entry.getWidth(), entry.getHeight(), 12, 12);
                g.dispose();
            }
        });
        item.setFont(ChatForm.FONT);
        item.setForeground(ink);
        item.setOpaque(false);
        item.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 17));
        item.setIconTextGap(10);
        item.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return item;
    }

    static void scroll(JScrollPane pane) {
        pane.setBorder(null);
        for (JScrollBar bar : new JScrollBar[]{pane.getVerticalScrollBar(), pane.getHorizontalScrollBar()}) {
            if (bar == null) continue;
            bar.setUnitIncrement(18);
            bar.setPreferredSize(new Dimension(8, 8));
            bar.setUI(new BasicScrollBarUI() {
                @Override protected JButton createDecreaseButton(int orientation) { return spacer(); }
                @Override protected JButton createIncreaseButton(int orientation) { return spacer(); }
                private JButton spacer() {
                    JButton button = new JButton();
                    button.setPreferredSize(new Dimension());
                    return button;
                }
                @Override protected void paintTrack(Graphics graphics, JComponent c, Rectangle bounds) {}
                @Override protected void paintThumb(Graphics graphics, JComponent c, Rectangle bounds) {
                    if (bounds.isEmpty() || !c.isEnabled()) return;
                    Graphics2D g = ChatStyle.graphics(graphics);
                    g.setColor(isThumbRollover() ? MUTED : new Color(164, 182, 207));
                    g.fillRoundRect(bounds.x + 1, bounds.y + 1, bounds.width - 2, bounds.height - 2, 7, 7);
                    g.dispose();
                }
            });
        }
    }

    static void tabs(JTabbedPane tabs) {
        tabs.setOpaque(false);
        tabs.setForeground(ChatForm.INK);
        tabs.setUI(new BasicTabbedPaneUI() {
            @Override protected void installDefaults() {
                super.installDefaults();
                tabInsets = new Insets(8, 14, 8, 14);
                tabAreaInsets = new Insets(4, 2, 6, 2);
                contentBorderInsets = new Insets(0, 0, 0, 0);
            }
            @Override protected void paintTabBackground(Graphics graphics, int placement, int index,
                                                        int x, int y, int width, int height, boolean selected) {
                Graphics2D g = ChatStyle.graphics(graphics);
                g.setColor(selected ? MY_MESSAGE : index == getRolloverTab() ? HOVER : Color.WHITE);
                g.fillRoundRect(x + 2, y + 2, width - 4, height - 4, 14, 14);
                g.dispose();
            }
            @Override protected void setRolloverTab(int index) {
                int previous = getRolloverTab();
                super.setRolloverTab(index);
                if (previous != index) tabPane.repaint();
            }
            @Override protected void paintTabBorder(Graphics g, int placement, int index, int x, int y,
                                                    int w, int h, boolean selected) {}
            @Override protected void paintContentBorder(Graphics g, int placement, int selected) {}
            @Override protected void paintFocusIndicator(Graphics g, int placement, Rectangle[] rects,
                    int index, Rectangle icon, Rectangle text, boolean selected) {
                if (selected && tabPane.hasFocus()) {
                    Rectangle r = rects[index];
                    g.setColor(ChatForm.BLUE);
                    g.drawRoundRect(r.x + 3, r.y + 3, r.width - 7, r.height - 7, 14, 14);
                }
            }
        });
    }

    static final class ProfileBanner extends JLayeredPane {
        static final int COVER_HEIGHT = 170;
        private final JLabel avatar;
        private final JButton avatarButton, coverButton;
        private BufferedImage cover;

        ProfileBanner(JLabel avatar, JButton avatarButton, JButton coverButton) {
            this.avatar = avatar;
            this.avatarButton = avatarButton;
            this.coverButton = coverButton;
            setPreferredSize(new Dimension(440, 226));
            add(avatar, DEFAULT_LAYER);
            add(avatarButton, PALETTE_LAYER);
            add(coverButton, PALETTE_LAYER);
        }

        void cover(BufferedImage image) {
            cover = image;
            repaint();
        }

        @Override public void doLayout() {
            Dimension image = avatar.getPreferredSize();
            int left = (getWidth() - image.width) / 2;
            int top = COVER_HEIGHT - image.height / 2;
            avatar.setBounds(left, top, image.width, image.height);
            Dimension edit = avatarButton.getPreferredSize();
            avatarButton.setBounds(left + image.width - edit.width + 3, top + image.height - edit.height,
                    edit.width, edit.height);
            Dimension action = coverButton.getPreferredSize();
            coverButton.setBounds(getWidth() - action.width - 14, 14, action.width, action.height);
        }

        @Override protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = ChatStyle.graphics(graphics);
            g.setPaint(new GradientPaint(0, 0, new Color(30, 79, 187),
                    Math.max(1, getWidth()), COVER_HEIGHT, new Color(112, 190, 255)));
            g.fillRect(0, 0, getWidth(), COVER_HEIGHT);
            if (cover != null) {
                double scale = Math.max((double) getWidth() / cover.getWidth(), (double) COVER_HEIGHT / cover.getHeight());
                int width = (int) Math.ceil(cover.getWidth() * scale);
                int height = (int) Math.ceil(cover.getHeight() * scale);
                g.clipRect(0, 0, getWidth(), COVER_HEIGHT);
                g.drawImage(cover, (getWidth() - width) / 2, (COVER_HEIGHT - height) / 2, width, height, null);
            }
            g.dispose();
        }
    }

    enum Glyph { PHOTO, FILE, SMILE, LIKE, CAMERA, GROUP, PERSON, SEND, DOWNLOAD, FOLDER, CHEVRON,
        CLOSE, MINUS, PLUS, EDIT, TRASH, LEAVE, COMPUTER, DRIVE, CHECK, CHAT, LOCK, EYE, EYE_OFF, SERVER }

    static Icon icon(Glyph glyph, int size, Color color) {
        return new Icon() {
            @Override public int getIconWidth() { return size; }
            @Override public int getIconHeight() { return size; }
            @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
                Graphics2D g = ChatStyle.graphics(graphics);
                g.translate(x, y);
                g.scale(size / 24.0, size / 24.0);
                g.setColor(component.isEnabled() ? color : MUTED);
                g.setStroke(new BasicStroke(1.75f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                draw(glyph, g);
                g.dispose();
            }
        };
    }

    private static void draw(Glyph glyph, Graphics2D g) {
        switch (glyph) {
            case PHOTO -> {
                g.drawRoundRect(3, 4, 18, 16, 4, 4);
                g.drawOval(7, 7, 4, 4);
                path(g, 4, 17, 10, 12, 14, 15, 17, 11, 21, 16);
            }
            case FILE -> {
                path(g, 7, 3, 14, 3, 19, 8, 19, 21, 5, 21, 5, 3, 7, 3);
                path(g, 14, 3, 14, 8, 19, 8);
                g.drawLine(8, 13, 16, 13);
                g.drawLine(8, 17, 14, 17);
            }
            case FOLDER -> path(g, 3, 7, 10, 7, 12, 9, 21, 9, 21, 20, 3, 20, 3, 7);
            case CHEVRON -> path(g, 6, 9, 12, 15, 18, 9);
            case MINUS -> g.drawLine(6, 12, 18, 12);
            case PLUS -> {
                g.drawLine(6, 12, 18, 12);
                g.drawLine(12, 6, 12, 18);
            }
            case CLOSE -> {
                g.drawLine(7, 7, 17, 17);
                g.drawLine(7, 17, 17, 7);
            }
            case EDIT -> {
                path(g, 5, 16, 15, 6, 19, 10, 9, 20, 4, 21, 5, 16);
                path(g, 12, 9, 16, 13);
            }
            case TRASH -> {
                g.drawLine(4, 6, 20, 6);
                path(g, 9, 6, 9, 3, 15, 3, 15, 6);
                path(g, 6, 6, 7, 21, 17, 21, 18, 6);
                g.drawLine(11, 10, 11, 17);
                g.drawLine(14, 10, 14, 17);
            }
            case LEAVE -> {
                path(g, 13, 4, 5, 4, 5, 20, 13, 20);
                path(g, 10, 12, 21, 12, 17, 8);
                path(g, 21, 12, 17, 16);
            }
            case COMPUTER -> {
                g.drawRoundRect(3, 4, 18, 13, 3, 3);
                g.drawLine(12, 17, 12, 21);
                g.drawLine(8, 21, 16, 21);
            }
            case DRIVE -> {
                path(g, 3, 13, 6, 6, 18, 6, 21, 13);
                g.drawRoundRect(3, 13, 18, 6, 3, 3);
                g.fillOval(16, 15, 2, 2);
            }
            case CHECK -> path(g, 5, 12, 10, 17, 19, 7);
            case CHAT -> {
                g.drawRoundRect(3, 3, 18, 14, 5, 5);
                path(g, 6, 17, 6, 21, 11, 17);
                g.drawLine(8, 8, 16, 8);
                g.drawLine(8, 12, 13, 12);
            }
            case LOCK -> {
                g.drawRoundRect(5, 10, 14, 11, 3, 3);
                g.drawArc(8, 3, 8, 10, 0, 180);
                g.drawLine(8, 8, 8, 10);
                g.drawLine(16, 8, 16, 10);
                g.drawLine(12, 14, 12, 17);
            }
            case EYE, EYE_OFF -> {
                var eye = new Path2D.Double();
                eye.moveTo(3, 12);
                eye.quadTo(12, 2, 21, 12);
                eye.quadTo(12, 22, 3, 12);
                g.draw(eye);
                g.drawOval(9, 9, 6, 6);
                if (glyph == Glyph.EYE_OFF) g.drawLine(4, 3, 20, 21);
            }
            case SERVER -> {
                g.drawRoundRect(4, 4, 16, 7, 3, 3);
                g.drawRoundRect(4, 13, 16, 7, 3, 3);
                g.fillOval(7, 7, 2, 2);
                g.fillOval(7, 16, 2, 2);
            }
            case SMILE -> {
                g.drawOval(3, 3, 18, 18);
                g.fillOval(8, 8, 2, 2);
                g.fillOval(14, 8, 2, 2);
                g.drawArc(7, 9, 10, 8, 195, 150);
            }
            case LIKE -> {
                g.drawRoundRect(3, 10, 4, 10, 2, 2);
                path(g, 7, 11, 11, 7, 12, 3, 14, 3, 15, 6, 14, 10, 19, 10,
                        21, 12, 19, 19, 17, 20, 10, 20, 7, 18);
            }
            case CAMERA -> {
                path(g, 3, 7, 7, 7, 9, 4, 15, 4, 17, 7, 21, 7, 21, 20, 3, 20, 3, 7);
                g.drawOval(8, 9, 8, 8);
            }
            case GROUP, PERSON -> {
                g.drawOval(7, 4, 8, 8);
                g.drawArc(3, 13, 16, 12, 0, 180);
                if (glyph == Glyph.GROUP) {
                    g.drawArc(13, 5, 8, 7, 270, 180);
                    g.drawArc(13, 13, 10, 11, 0, 90);
                }
            }
            case SEND -> {
                path(g, 3, 4, 22, 12, 3, 20, 7, 12, 3, 4);
                g.drawLine(7, 12, 18, 12);
            }
            case DOWNLOAD -> {
                path(g, 12, 3, 12, 15);
                path(g, 7, 10, 12, 15, 17, 10);
                path(g, 4, 16, 4, 21, 20, 21, 20, 16);
            }
        }
    }

    private static void path(Graphics2D g, int... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        g.draw(path);
    }
}
