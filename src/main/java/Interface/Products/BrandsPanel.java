package Interface.Products;

import Classes.Functions.Catalogue;
import Classes.Functions.Catalogue.Kind;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JToolBar;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;

/**
 * Brands / Categories management page: a list with product counts and
 * Add / Edit / Delete. {@code new BrandsPanel(Kind.BRAND)} is the Brands page,
 * {@code new BrandsPanel(Kind.CATEGORY)} the Categories page; the no-argument
 * constructor shows both side by side.
 *
 * @author Nkanabo
 */
public class BrandsPanel extends JPanel {

    private final List<Section> sections = new ArrayList<>();

    /** Brands and categories side by side. */
    public BrandsPanel() {
        this(Kind.BRAND, Kind.CATEGORY);
    }

    /** One management page per kind. */
    public BrandsPanel(Kind... kinds) {
        super(new BorderLayout(10, 10));
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel grid = new JPanel(new GridLayout(1, kinds.length, 12, 0));
        for (Kind k : kinds) {
            Section s = new Section(k);
            sections.add(s);
            grid.add(s.panel);
        }
        if (kinds.length == 1) {
            JLabel title = new JLabel(kinds[0].plural);
            title.setFont(title.getFont().deriveFont(Font.BOLD, 20f));
            add(title, BorderLayout.NORTH);
            setName(kinds[0] == Kind.BRAND ? "brandsPage" : "categoriesPage");
        }
        add(grid, BorderLayout.CENTER);
        reload();
    }

    /** Public so the menu can refresh it on re-open. */
    public final void reload() {
        for (Section s : sections) {
            s.load();
        }
    }

    private final class Section {

        final Kind kind;
        final DefaultTableModel model = new DefaultTableModel(new String[]{"ID", "Name", "Products"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        final JTable table = new JTable(model);
        final JPanel panel = new JPanel(new BorderLayout(6, 6));
        List<Catalogue.Entry> rows = new ArrayList<>();

        Section(Kind kind) {
            this.kind = kind;
            table.setName(kind.word + "Table");
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            table.setRowHeight(26);
            table.getColumnModel().getColumn(0).setMaxWidth(80);
            table.getColumnModel().getColumn(2).setMaxWidth(120);

            JToolBar bar = new JToolBar();
            bar.setFloatable(false);
            JButton add = new JButton("Add " + kind.word);
            JButton edit = new JButton("Edit");
            JButton del = new JButton("Delete");
            JButton refresh = new JButton("Refresh");
            add.setName("add_" + kind.word);
            add.addActionListener(e -> add());
            edit.addActionListener(e -> edit());
            del.addActionListener(e -> delete());
            refresh.addActionListener(e -> load());
            bar.add(add);
            bar.add(edit);
            bar.add(del);
            bar.add(refresh);

            panel.setBorder(BorderFactory.createTitledBorder(kind.plural));
            panel.add(bar, BorderLayout.NORTH);
            panel.add(new JScrollPane(table), BorderLayout.CENTER);
            table.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        edit();
                    }
                }
            });
        }

        void load() {
            model.setRowCount(0);
            try {
                rows = Catalogue.list(kind);
            } catch (Exception ex) {
                error(ex);
                rows = new ArrayList<>();
            }
            for (Catalogue.Entry e : rows) {
                model.addRow(new Object[]{e.id, e.name, e.products});
            }
        }

        Catalogue.Entry selected() {
            int r = table.getSelectedRow();
            if (r < 0) {
                JOptionPane.showMessageDialog(BrandsPanel.this, "Select a " + kind.word + " first.");
                return null;
            }
            return rows.get(table.convertRowIndexToModel(r));
        }

        void add() {
            String name = JOptionPane.showInputDialog(BrandsPanel.this, "New " + kind.word + " name:",
                    "Add " + kind.word, JOptionPane.PLAIN_MESSAGE);
            if (name == null || name.trim().isEmpty()) {
                return;
            }
            try {
                if (Catalogue.findId(kind, name) != null) {
                    JOptionPane.showMessageDialog(BrandsPanel.this, "That " + kind.word + " already exists.");
                    return;
                }
                Catalogue.add(kind, name);
            } catch (Exception ex) {
                error(ex);
            }
            load();
        }

        void edit() {
            Catalogue.Entry e = selected();
            if (e == null) {
                return;
            }
            String name = (String) JOptionPane.showInputDialog(BrandsPanel.this, "Name:",
                    "Edit " + kind.word, JOptionPane.PLAIN_MESSAGE, null, null, e.name);
            if (name == null || name.trim().isEmpty()) {
                return;
            }
            try {
                Catalogue.rename(kind, e.id, name);
            } catch (Exception ex) {
                error(ex);
            }
            load();
        }

        void delete() {
            Catalogue.Entry e = selected();
            if (e == null) {
                return;
            }
            if (JOptionPane.showConfirmDialog(BrandsPanel.this, "Delete \"" + e.name + "\"?", "Confirm",
                    JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                return;
            }
            try {
                Catalogue.delete(kind, e);
            } catch (Exception ex) {
                error(ex);
            }
            load();
        }
    }

    private void error(Exception ex) {
        Classes.Utilities.Log.error(ex);
        JOptionPane.showMessageDialog(this, ex.getMessage(), "Brands & categories", JOptionPane.ERROR_MESSAGE);
    }
}
