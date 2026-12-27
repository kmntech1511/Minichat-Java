import java.awt.*;
import java.util.HashMap;
import java.util.Map;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

final class ChatForm extends JPanel {
    static final Color BLUE = new Color(31, 93, 214);
    static final Color PALE_BLUE = new Color(239, 246, 255);
    static final Color INK = new Color(31, 47, 73);
    static final Color ERROR = new Color(170, 29, 50);
    static final Color BORDER = new Color(185, 200, 220);
    static final Font FONT = new Font("Segoe UI", Font.PLAIN, 14);

    private record Field(JComponent input, JTextArea error) {}
    private final Map<String, Field> fields = new HashMap<>();
    private int row;

    ChatForm() {
        super(new GridBagLayout());
        setOpaque(false);
    }

    void addField(String key, String title, JComponent input) {
        input.setFont(FONT);
        ChatStyle.field(input);
        JLabel label = new JLabel(title);
        label.setLabelFor(input);
        label.setForeground(INK);
        label.setBorder(new EmptyBorder(7, 0, 0, 0));
        input.getAccessibleContext().setAccessibleName(title);
        add(label, constraints(0, 0, new Insets(6, 0, 6, 16)));

        JTextArea error = feedback();
        error.setVisible(false);
        JPanel cell = new JPanel(new BorderLayout(0, 3));
        cell.setOpaque(false);
        cell.add(input, BorderLayout.NORTH);
        cell.add(error, BorderLayout.CENTER);
        add(cell, constraints(1, 1, new Insets(6, 0, 6, 0)));
        fields.put(key, new Field(input, error));
        row++;
    }

    private GridBagConstraints constraints(int column, int weight, Insets insets) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = column;
        c.gridy = row;
        c.weightx = weight;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = insets;
        return c;
    }

    boolean error(String key, String message) {
        Field field = fields.get(key);
        if (field == null) return false;
        feedback(field.error, message);
        field.input.getAccessibleContext().setAccessibleDescription(message);
        return !message.isEmpty();
    }

    void clearErrors() {
        fields.keySet().forEach(key -> error(key, ""));
    }

    static JTextArea feedback() {
        JTextArea area = new JTextArea(1, 1);
        area.setFont(FONT.deriveFont(13f));
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setEditable(false);
        area.setFocusable(false);
        area.setOpaque(false);
        area.setForeground(ERROR);
        return area;
    }

    static void feedback(JTextArea area, String message) {
        feedback(area, message, ERROR);
    }

    static void notice(JTextArea area, String message) {
        feedback(area, message, BLUE);
    }

    private static void feedback(JTextArea area, String message, Color color) {
        area.setForeground(color);
        area.setText(message);
        area.setRows(message.length() > 65 ? 3 : message.length() > 35 ? 2 : 1);
        area.setVisible(!message.isEmpty());
    }

    static JButton button(String title, boolean primary) {
        return ChatStyle.button(title, null, primary, false);
    }

    static JPanel buttons(JButton... buttons) {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        panel.setOpaque(false);
        for (JButton button : buttons) panel.add(button);
        return panel;
    }

    static JScrollPane scroll(JComponent content) {
        JPanel top = new FormViewport();
        top.setBackground(content.getBackground());
        top.add(content, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(top);
        ChatStyle.scroll(scroll);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    private static final class FormViewport extends JPanel implements Scrollable {
        FormViewport() { super(new BorderLayout()); }
        public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 16; }
        public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, visible.height - 32);
        }
        public boolean getScrollableTracksViewportWidth() { return true; }
        public boolean getScrollableTracksViewportHeight() { return false; }
    }

    static void prepareLookAndFeel() {
        UIManager.put("ComboBox.background", Color.WHITE);
        UIManager.put("List.selectionBackground", ChatStyle.HOVER);
        UIManager.put("List.selectionForeground", INK);
        UIManager.put("Panel.background", Color.WHITE);
        for (Object key : UIManager.getDefaults().keySet().toArray()) {
            if (UIManager.get(key) instanceof javax.swing.plaf.FontUIResource) {
                UIManager.put(key, new javax.swing.plaf.FontUIResource(FONT));
            }
        }
    }
}
