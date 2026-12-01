package Classes.Utilities;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Image;
import java.awt.Window;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.border.Border;
import javax.swing.border.TitledBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableModel;

/**
 * App-wide finishing applied to every window when it opens and to every panel
 * added later (see {@link Theme}):
 * <ul>
 * <li>the Tienda icon on every window (title bar and taskbar);</li>
 * <li>grey text on labels and buttons turned near-black, except on dark
 * backgrounds and for coloured (status) text;</li>
 * <li>table headers aligned like their values: numbers and money right,
 * text left.</li>
 * </ul>
 *
 * @author Nkanabo
 */
public final class UiPolish {

    /** Near-black used for text. */
    public static final Color INK = new Color(0x111111);

    private static final String ICON = "/resources/images/tienda-app.png";
    private static List<Image> icons;

    private UiPolish() {
    }

    /** The Tienda icon in the sizes Windows and Linux pick from. */
    public static synchronized List<Image> appIcons() {
        if (icons == null) {
            icons = new ArrayList<>();
            try (var in = UiPolish.class.getResourceAsStream(ICON)) {
                if (in != null) {
                    java.awt.image.BufferedImage src = ImageIO.read(in);
                    for (int s : new int[]{16, 20, 24, 32, 40, 48, 64, 128, 256}) {
                        icons.add(src.getScaledInstance(s, s, Image.SCALE_SMOOTH));
                    }
                }
            } catch (Exception ignore) {
                // No icon: the platform default is used.
            }
        }
        return icons;
    }

    public static void window(Window w) {
        List<Image> list = appIcons();
        if (!list.isEmpty()) {
            w.setIconImages(list);
        }
        tree(w);
    }

    /** Applies text colour and table alignment to a component and everything inside it. */
    public static void tree(Component c) {
        if (c == null) {
            return;
        }
        if (c instanceof JTable) {
            alignTable((JTable) c);
        }
        if ((c instanceof JLabel || c instanceof AbstractButton) && greyish(c.getForeground())
                && !onDarkBackground(c)) {
            c.setForeground(INK);
        }
        if (c instanceof JComponent) {
            Border b = ((JComponent) c).getBorder();
            if (b instanceof TitledBorder) {
                ((TitledBorder) b).setTitleColor(INK);
            }
        }
        if (c instanceof JMenu) {
            for (Component k : ((JMenu) c).getMenuComponents()) {
                tree(k);
            }
        }
        if (c instanceof Container) {
            for (Component k : ((Container) c).getComponents()) {
                tree(k);
            }
        }
    }

    /** A low-saturation mid tone (grey or blue-grey), not black, not white. */
    static boolean greyish(Color col) {
        if (col == null) {
            return false;
        }
        int r = col.getRed(), g = col.getGreen(), b = col.getBlue();
        int spread = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
        int lum = (r * 299 + g * 587 + b * 114) / 1000;
        return spread <= 50 && lum >= 45 && lum <= 205;
    }

    private static boolean onDarkBackground(Component c) {
        for (Component p = c; p != null; p = p.getParent()) {
            if (p.isOpaque() || p instanceof Window) {
                Color bg = p.getBackground();
                if (bg == null) {
                    return false;
                }
                int lum = (bg.getRed() * 299 + bg.getGreen() * 587 + bg.getBlue() * 114) / 1000;
                return lum < 110;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Table alignment
    // ------------------------------------------------------------------

    /** Numbers, money (optionally "Tsh"), percentages. Dates and codes with letters are text. */
    private static final Pattern NUMBER = Pattern.compile("^(T[sS]h\\s*)?-?\\d[\\d,]*(\\.\\d+)?\\s*%?$");
    private static final String DONE = "tienda.aligned";
    private static final String CACHE = "tienda.alignCache";

    public static void alignTable(JTable t) {
        if (t.getClientProperty(DONE) != null) {
            return;
        }
        t.putClientProperty(DONE, Boolean.TRUE);
        AlignedCellRenderer cells = new AlignedCellRenderer();
        t.setDefaultRenderer(Object.class, cells);
        t.setDefaultRenderer(String.class, cells);
        t.setDefaultRenderer(Number.class, cells);
        if (t.getTableHeader() != null) {
            t.getTableHeader().setDefaultRenderer(
                    new AlignedHeaderRenderer(t.getTableHeader().getDefaultRenderer()));
        }
    }

    /** Alignment of a column's cells, which the header copies. */
    static int alignment(JTable t, int viewCol) {
        TableColumn col = t.getColumnModel().getColumn(viewCol);
        TableCellRenderer own = col.getCellRenderer();
        if (own != null && !(own instanceof AlignedCellRenderer)) {
            if (t.getRowCount() > 0) {
                Component rc = t.prepareRenderer(own, 0, viewCol);
                if (rc instanceof JLabel) {
                    int a = ((JLabel) rc).getHorizontalAlignment();
                    return a == SwingConstants.RIGHT || a == SwingConstants.TRAILING ? SwingConstants.RIGHT
                            : a == SwingConstants.CENTER ? SwingConstants.CENTER : SwingConstants.LEFT;
                }
            }
            return SwingConstants.LEFT;
        }
        Class<?> cls = t.getColumnClass(viewCol);
        if (Boolean.class.equals(cls)) {
            return SwingConstants.CENTER;
        }
        return numericColumn(t, t.convertColumnIndexToModel(viewCol))
                ? SwingConstants.RIGHT : SwingConstants.LEFT;
    }

    /** True when every non-empty value in the column looks like a number (cached until the data changes). */
    @SuppressWarnings("unchecked")
    static boolean numericColumn(JTable t, int modelCol) {
        TableModel m = t.getModel();
        Object[] cache = (Object[]) t.getClientProperty(CACHE);
        if (cache == null || cache[0] != m) {
            Map<Integer, Boolean> map = new HashMap<>();
            cache = new Object[]{m, map};
            t.putClientProperty(CACHE, cache);
            final Map<Integer, Boolean> ref = map;
            m.addTableModelListener(e -> ref.clear());
        }
        Map<Integer, Boolean> map = (Map<Integer, Boolean>) cache[1];
        return map.computeIfAbsent(modelCol, k -> {
            if (Number.class.isAssignableFrom(m.getColumnClass(k))) {
                return true;
            }
            int seen = 0;
            for (int r = 0; r < Math.min(m.getRowCount(), 300); r++) {
                Object v = m.getValueAt(r, k);
                if (v == null || v.toString().isBlank()) {
                    continue;
                }
                if (!(v instanceof Number) && !NUMBER.matcher(v.toString().trim()).matches()) {
                    return false;
                }
                seen++;
            }
            return seen > 0;
        });
    }

    /** Space inside each cell so a right-aligned column never touches the next one. */
    private static final Border PAD = javax.swing.BorderFactory.createEmptyBorder(0, 8, 0, 8);

    private static Border headerBorder() {
        Border base = javax.swing.UIManager.getBorder("TableHeader.cellBorder");
        return base == null ? PAD : javax.swing.BorderFactory.createCompoundBorder(base, PAD);
    }

    /**
     * Header renderer that keeps the look-and-feel header but aligns each
     * title like its column. It is a DefaultTableCellRenderer so older code
     * that casts the header renderer to one keeps working.
     */
    static final class AlignedHeaderRenderer extends DefaultTableCellRenderer {

        private final TableCellRenderer original;

        AlignedHeaderRenderer(TableCellRenderer original) {
            this.original = original;
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean sel,
                boolean focus, int row, int col) {
            Component h = original.getTableCellRendererComponent(table, value, sel, focus, row, col);
            if (h instanceof JLabel && table != null && col >= 0) {
                ((JLabel) h).setHorizontalAlignment(alignment(table, col));
                ((JLabel) h).setBorder(headerBorder());
            }
            return h;
        }
    }

    /** Default cell renderer: right for numeric columns, left for text. */
    static final class AlignedCellRenderer extends DefaultTableCellRenderer {

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setHorizontalAlignment(table == null ? LEFT : alignment(table, column));
            setBorder(javax.swing.BorderFactory.createCompoundBorder(getBorder(), PAD));
            return c;
        }
    }
}
