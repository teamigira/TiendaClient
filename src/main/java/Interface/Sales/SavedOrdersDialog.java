package Interface.Sales;

import Classes.Functions.Cart;
import Classes.Functions.SavedOrders;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.text.DecimalFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;

/**
 * "Saved orders": every completed sale with its order number, date/time,
 * number of items, prices at the time of sale and totals. The cashier can
 * search, view the lines, reprint the receipt or copy the items into a new
 * sale. A second tab lists held (parked) orders that can be resumed.
 *
 * @author Nkanabo
 */
public class SavedOrdersDialog extends JDialog {

    private static final DecimalFormat MONEY = new DecimalFormat("#,##0.00");
    private static final DecimalFormat QTY = new DecimalFormat("#,##0.###");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final Runnable onCartChanged;
    private final JTextField search = new JTextField(28);
    private final DefaultTableModel orders = model("Order no.", "Date & time", "Items", "Qty",
            "Total", "Profit", "Cashier", "Status");
    private final DefaultTableModel lines = model("Product", "Brand", "Category", "Qty",
            "Unit price", "Discount", "Line total");
    private final DefaultTableModel held = model("Hold ref", "Name / note", "Items", "Total");
    private final JTable ordersTable = new JTable(orders);
    private final JTable linesTable = new JTable(lines);
    private final JTable heldTable = new JTable(held);
    private final JLabel detail = new JLabel(" ");
    private final JLabel count = new JLabel(" ");
    private List<SavedOrders.Order> current = new ArrayList<>();
    private final List<String[]> heldRows = new ArrayList<>();

    /**
     * @param onCartChanged called after items were put back in the cart (may be null)
     */
    public SavedOrdersDialog(Frame owner, Runnable onCartChanged) {
        super(owner, "Saved orders", true);
        this.onCartChanged = onCartChanged;
        setName("savedOrdersDialog");

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Completed orders", completedTab());
        tabs.addTab("Held orders", heldTab());
        setContentPane(tabs);

        setSize(1050, 640);
        setLocationRelativeTo(owner);
        reload();
        reloadHeld();
    }

    private JPanel completedTab() {
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        top.add(new JLabel("Search:"));
        search.setName("ordersSearch");
        search.setToolTipText("Order number, product name, cashier or date (yyyy-MM-dd)");
        search.addActionListener(e -> reload());
        top.add(search);
        JButton find = new JButton("Search");
        find.addActionListener(e -> reload());
        top.add(find);
        JButton all = new JButton("Show all");
        all.addActionListener(e -> {
            search.setText("");
            reload();
        });
        top.add(all);
        top.add(count);

        ordersTable.setName("ordersTable");
        ordersTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        ordersTable.setRowHeight(24);
        ordersTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showLines();
            }
        });
        linesTable.setName("orderLinesTable");
        linesTable.setRowHeight(24);

        JPanel bottom = new JPanel(new BorderLayout(4, 4));
        detail.setFont(detail.getFont().deriveFont(Font.BOLD));
        detail.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        bottom.add(detail, BorderLayout.NORTH);
        bottom.add(new JScrollPane(linesTable), BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(ordersTable), bottom);
        split.setResizeWeight(0.55);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton print = new JButton("Print receipt");
        print.addActionListener(e -> printSelected());
        JButton copy = new JButton("Copy items to a new sale");
        copy.setToolTipText("Puts the same items in the cart at today's prices (stock is deducted again)");
        copy.addActionListener(e -> copySelectedToCart());
        JButton close = new JButton("Close");
        close.addActionListener(e -> dispose());
        buttons.add(print);
        buttons.add(copy);
        buttons.add(close);

        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        p.add(top, BorderLayout.NORTH);
        p.add(split, BorderLayout.CENTER);
        p.add(buttons, BorderLayout.SOUTH);
        return p;
    }

    private JPanel heldTab() {
        heldTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        heldTable.setRowHeight(24);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton resume = new JButton("Resume in cart");
        resume.addActionListener(e -> resumeHeld());
        JButton refresh = new JButton("Refresh");
        refresh.addActionListener(e -> reloadHeld());
        buttons.add(refresh);
        buttons.add(resume);
        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        p.add(new JLabel("Orders parked with \"Hold\" on the Sale screen. They stay here until resumed."),
                BorderLayout.NORTH);
        p.add(new JScrollPane(heldTable), BorderLayout.CENTER);
        p.add(buttons, BorderLayout.SOUTH);
        return p;
    }

    /** Pre-fills the search box (e.g. with a just-saved order number) and selects the first hit. */
    public void showOrder(String text) {
        search.setText(text);
        reload();
    }

    private void reload() {
        orders.setRowCount(0);
        try {
            current = SavedOrders.search(search.getText(), 500);
        } catch (Exception ex) {
            error(ex);
            current = new ArrayList<>();
        }
        for (SavedOrders.Order o : current) {
            orders.addRow(new Object[]{o.id,
                o.createdAt == null ? "" : o.createdAt.format(WHEN),
                o.lines, QTY.format(o.quantity), MONEY.format(o.total), MONEY.format(o.profit()),
                o.staff == null ? "" : o.staff, o.status});
        }
        count.setText(current.size() + " order(s)");
        if (!current.isEmpty()) {
            ordersTable.setRowSelectionInterval(0, 0);
        } else {
            lines.setRowCount(0);
            detail.setText("No saved orders match.");
        }
    }

    private SavedOrders.Order selected() {
        int r = ordersTable.getSelectedRow();
        return r < 0 || r >= current.size() ? null : current.get(ordersTable.convertRowIndexToModel(r));
    }

    private void showLines() {
        lines.setRowCount(0);
        SavedOrders.Order o = selected();
        if (o == null) {
            detail.setText(" ");
            return;
        }
        try {
            for (SavedOrders.Line l : SavedOrders.lines(o.id)) {
                lines.addRow(new Object[]{l.productName, nz(l.brand), nz(l.category),
                    QTY.format(l.quantity), MONEY.format(l.unitPrice), MONEY.format(l.discount),
                    MONEY.format(l.lineTotal())});
            }
        } catch (Exception ex) {
            error(ex);
        }
        detail.setText("Order " + o.id + "  •  " + (o.createdAt == null ? "" : o.createdAt.format(WHEN))
                + "  •  " + o.lines + " item(s), qty " + QTY.format(o.quantity)
                + "  •  Total " + MONEY.format(o.total) + "  •  Cost " + MONEY.format(o.cost)
                + "  •  Profit " + MONEY.format(o.profit())
                + (o.note == null || o.note.isEmpty() ? "" : "  •  Note: " + o.note));
    }

    private void printSelected() {
        SavedOrders.Order o = selected();
        if (o == null) {
            JOptionPane.showMessageDialog(this, "Select an order first.");
            return;
        }
        try {
            Classes.Functions.Printers.ReceiptPrinter receipt = receiptFor(o, SavedOrders.lines(o.id));
            receipt.showPreview(this);
        } catch (Exception ex) {
            error(ex);
        }
    }

    /** Builds a printable receipt for a saved order (shop details from the receipt settings). */
    public static Classes.Functions.Printers.ReceiptPrinter receiptFor(SavedOrders.Order o,
            List<SavedOrders.Line> items) {
        String company = "RECEIPT", address = "", footer = "Thank you for your business!";
        try {
            Classes.AbstractClasses.ReceiptDetails d =
                    Classes.Functions.Printers.Receipts.getLastReceiptDetails();
            if (d != null) {
                if (d.getCompanyName() != null && !d.getCompanyName().trim().isEmpty()) {
                    company = d.getCompanyName();
                }
                if (d.getAddress() != null) {
                    address = d.getAddress();
                }
                if (d.getFooterMessage() != null && !d.getFooterMessage().trim().isEmpty()) {
                    footer = d.getFooterMessage();
                }
            }
        } catch (Exception ignore) {
            // No saved receipt settings yet: defaults.
        }
        if (o.note != null && !o.note.isEmpty()) {
            footer = footer + "\nNote: " + o.note;
        }
        Classes.Functions.Printers.ReceiptPrinter r = new Classes.Functions.Printers.ReceiptPrinter(
                company, address, footer, o.staff == null ? "" : o.staff, o.id, "Tsh");
        for (SavedOrders.Line l : items) {
            r.addItem(l.productName, l.quantity, l.unitPrice);
        }
        r.total = o.total;
        if (o.createdAt != null) {
            r.when = o.createdAt;
        }
        r.withSettings();
        return r;
    }

    private void copySelectedToCart() {
        SavedOrders.Order o = selected();
        if (o == null) {
            JOptionPane.showMessageDialog(this, "Select an order first.");
            return;
        }
        if (JOptionPane.showConfirmDialog(this, "Put the items of order " + o.id
                + " in the cart as a new sale?\nToday's prices are used and stock is deducted.",
                "Copy to new sale", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        StringBuilder problems = new StringBuilder();
        int added = 0;
        try {
            for (SavedOrders.Line l : SavedOrders.lines(o.id)) {
                Cart.Product p = Cart.findByCodeOrBarcode(l.productCode);
                if (p == null) {
                    problems.append("\n• ").append(l.productName).append(": product no longer exists");
                    continue;
                }
                Cart.Result res = Cart.add(p, l.quantity);
                if (res.ok) {
                    added++;
                } else {
                    problems.append("\n• ").append(res.message);
                }
            }
        } catch (Exception ex) {
            error(ex);
        }
        if (onCartChanged != null) {
            onCartChanged.run();
        }
        JOptionPane.showMessageDialog(this, added + " item(s) added to the cart."
                + (problems.length() > 0 ? "\nNot added:" + problems : ""));
        if (added > 0) {
            dispose();
        }
    }

    private void reloadHeld() {
        held.setRowCount(0);
        heldRows.clear();
        for (String[] h : Classes.Functions.Orders.listHeldOrders()) {
            heldRows.add(h);
            double total = 0;
            try {
                total = Double.parseDouble(h[3]);
            } catch (Exception ignore) {
            }
            held.addRow(new Object[]{h[0], h[1], h[2], MONEY.format(total)});
        }
    }

    private void resumeHeld() {
        int r = heldTable.getSelectedRow();
        if (r < 0) {
            JOptionPane.showMessageDialog(this, "Select a held order first.");
            return;
        }
        if (Classes.Functions.Orders.reopenHeld(heldRows.get(r)[0])) {
            if (onCartChanged != null) {
                onCartChanged.run();
            }
            JOptionPane.showMessageDialog(this, "Held order is back in the cart.");
            dispose();
        } else {
            JOptionPane.showMessageDialog(this, "Could not resume that order.");
        }
    }

    private void error(Exception ex) {
        Classes.Utilities.Log.error(ex);
        JOptionPane.showMessageDialog(this, "Could not load saved orders: " + ex.getMessage(),
                "Saved orders", JOptionPane.ERROR_MESSAGE);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static DefaultTableModel model(String... cols) {
        return new DefaultTableModel(cols, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
    }
}
