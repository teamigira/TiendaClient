package Interface.Reports;

import Classes.Functions.ProfitReports;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import org.jfree.chart.ChartFactory;
import org.jfree.chart.ChartPanel;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.plot.CategoryPlot;
import org.jfree.chart.plot.PlotOrientation;
import org.jfree.chart.renderer.category.BarRenderer;
import org.jfree.chart.renderer.category.LineAndShapeRenderer;
import org.jfree.chart.renderer.category.StandardBarPainter;
import org.jfree.data.category.DefaultCategoryDataset;

/**
 * Reports: totals (sales at selling price, cost at retail price, profit,
 * margin, orders, items sold), charts (sales/cost/profit over time, profit by
 * category, profit by brand, most-sold items) and the same figures as tables.
 * Everything is computed from the saved orders, using the prices stored when
 * each order was completed.
 *
 * @author Nkanabo
 */
public class ReportsPanel extends JPanel {

    private static final DecimalFormat MONEY = new DecimalFormat("#,##0");
    private static final DecimalFormat QTY = new DecimalFormat("#,##0.###");
    private static final DecimalFormat PCT = new DecimalFormat("0.0'%'");
    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("dd MMM");

    // Categorical slots 1-3 of the validated reference palette, in fixed order.
    private static final Color SALES = new Color(0x2a78d6);
    private static final Color COST = new Color(0xeb6834);
    private static final Color PROFIT = new Color(0x1baf7a);
    private static final Color GRID = new Color(0xD5D8DC);

    private static final String[] PERIODS = {"Today", "Last 7 days", "Last 30 days", "This month",
        "This year", "All time"};

    private final String currency;
    private final JComboBox<String> period = new JComboBox<>(PERIODS);
    private final JLabel range = new JLabel(" ");
    private final JPanel kpiRow = new JPanel(new GridLayout(1, 0, 10, 0));
    private final JPanel charts = new JPanel(new GridLayout(2, 2, 12, 12));
    private final DefaultTableModel catModel = model("Category");
    private final DefaultTableModel brandModel = model("Brand");
    private final DefaultTableModel itemModel = model("Product");
    private final DefaultTableModel timeModel = model("Period");

    public ReportsPanel() {
        super(new BorderLayout(10, 10));
        setName("reportsPanel");
        setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        this.currency = readCurrency();

        JLabel title = new JLabel("Reports");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 20f));
        period.setName("reportPeriod");
        period.setSelectedItem("Last 30 days");
        period.addActionListener(e -> reload());
        JButton refresh = new JButton("Refresh");
        refresh.addActionListener(e -> reload());
        range.setForeground(new Color(0x607D8B));

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        controls.add(range);
        controls.add(new JLabel("Period:"));
        controls.add(period);
        controls.add(refresh);
        JPanel header = new JPanel(new BorderLayout());
        header.add(title, BorderLayout.WEST);
        header.add(controls, BorderLayout.EAST);

        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        header.setAlignmentX(LEFT_ALIGNMENT);
        kpiRow.setAlignmentX(LEFT_ALIGNMENT);
        north.add(header);
        north.add(javax.swing.Box.createVerticalStrut(10));
        north.add(kpiRow);
        add(north, BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        tabs.setName("reportTabs");
        tabs.addTab("Charts", charts);
        tabs.addTab("Profit by category", table(catModel));
        tabs.addTab("Profit by brand", table(brandModel));
        tabs.addTab("Most sold items", table(itemModel));
        tabs.addTab("Sales over time", table(timeModel));
        add(tabs, BorderLayout.CENTER);

        reload();
    }

    private LocalDate[] selectedRange() {
        LocalDate today = LocalDate.now();
        switch (String.valueOf(period.getSelectedItem())) {
            case "Today":
                return new LocalDate[]{today, today};
            case "Last 7 days":
                return new LocalDate[]{today.minusDays(6), today};
            case "This month":
                return new LocalDate[]{today.withDayOfMonth(1), today};
            case "This year":
                return new LocalDate[]{today.withDayOfYear(1), today};
            case "All time":
                return new LocalDate[]{null, today};
            default:
                return new LocalDate[]{today.minusDays(29), today};
        }
    }

    /** Rebuilds totals, charts and tables (database read off the UI thread). */
    public final void reload() {
        LocalDate[] r = selectedRange();
        kpiRow.removeAll();
        kpiRow.add(loadingCard());
        revalidate();
        repaint();
        new javax.swing.SwingWorker<ProfitReports.Snapshot, Void>() {
            @Override
            protected ProfitReports.Snapshot doInBackground() throws Exception {
                return ProfitReports.snapshot(r[0], r[1], 10);
            }

            @Override
            protected void done() {
                try {
                    ProfitReports.Snapshot s = get();
                    range.setText(s.from + "  to  " + s.to);
                    buildKpis(s);
                    buildCharts(s);
                    fill(catModel, s.byCategory, true);
                    fill(brandModel, s.byBrand, true);
                    fill(itemModel, s.topItems, false);
                    fill(timeModel, s.overTime, true);
                } catch (Exception ex) {
                    Classes.Utilities.Log.error(ex);
                    JOptionPane.showMessageDialog(ReportsPanel.this,
                            "Could not build reports:\n" + ex.getMessage(),
                            "Error", JOptionPane.ERROR_MESSAGE);
                } finally {
                    revalidate();
                    repaint();
                }
            }
        }.execute();
    }

    private void buildKpis(ProfitReports.Snapshot s) {
        kpiRow.removeAll();
        kpiRow.add(kpiCard("Sales (selling price)", money(s.sales)));
        kpiRow.add(kpiCard("Cost (retail price)", money(s.cost)));
        kpiRow.add(kpiCard("Profit", money(s.profit())));
        kpiRow.add(kpiCard("Margin", PCT.format(s.margin())));
        kpiRow.add(kpiCard("Orders", String.valueOf(s.orders)));
        kpiRow.add(kpiCard("Items sold", QTY.format(s.quantity)));
        kpiRow.add(kpiCard("Average order", money(s.averageOrder())));
    }

    private void buildCharts(ProfitReports.Snapshot s) {
        charts.removeAll();

        // 1. Sales, cost and profit over time (one axis, three series).
        DefaultCategoryDataset time = new DefaultCategoryDataset();
        for (ProfitReports.Row r : s.overTime) {
            String label = s.monthly ? r.name : LocalDate.parse(r.name).format(DAY_LABEL);
            time.addValue(r.sales, "Sales", label);
            time.addValue(r.cost, "Cost", label);
            time.addValue(r.profit(), "Profit", label);
        }
        JFreeChart timeChart = ChartFactory.createLineChart(
                (s.monthly ? "Monthly" : "Daily") + " sales, cost and profit", null, currency, time,
                PlotOrientation.VERTICAL, true, true, false);
        style(timeChart, true);
        LineAndShapeRenderer lr = (LineAndShapeRenderer) timeChart.getCategoryPlot().getRenderer();
        Color[] colors = {SALES, COST, PROFIT};
        for (int i = 0; i < 3; i++) {
            lr.setSeriesPaint(i, colors[i]);
            lr.setSeriesStroke(i, new BasicStroke(2f));
            lr.setSeriesShapesVisible(i, s.overTime.size() <= 31);
        }
        charts.add(new ChartPanel(timeChart));

        charts.add(barChart("Profit by category", s.byCategory, true));
        charts.add(barChart("Profit by brand", s.byBrand, true));
        charts.add(barChart("Most sold items (quantity)", s.topItems, false));
    }

    private ChartPanel barChart(String title, List<ProfitReports.Row> rows, boolean profit) {
        DefaultCategoryDataset d = new DefaultCategoryDataset();
        for (ProfitReports.Row r : rows) {
            d.addValue(profit ? r.profit() : r.quantity, profit ? "Profit" : "Quantity", r.name);
        }
        JFreeChart chart = ChartFactory.createBarChart(title, null, profit ? currency : "Qty", d,
                PlotOrientation.HORIZONTAL, false, true, false);
        style(chart, false);
        BarRenderer br = (BarRenderer) chart.getCategoryPlot().getRenderer();
        br.setBarPainter(new StandardBarPainter());
        br.setShadowVisible(false);
        br.setSeriesPaint(0, SALES);
        br.setMaximumBarWidth(0.12);
        if (rows.isEmpty()) {
            chart.getCategoryPlot().setNoDataMessage("No sales in this period");
        }
        return new ChartPanel(chart);
    }

    private static void style(JFreeChart chart, boolean rotateLabels) {
        chart.setBackgroundPaint(null);
        chart.getTitle().setFont(chart.getTitle().getFont().deriveFont(Font.BOLD, 14f));
        CategoryPlot plot = chart.getCategoryPlot();
        plot.setBackgroundPaint(new Color(0, 0, 0, 0));
        plot.setOutlineVisible(false);
        plot.setRangeGridlinePaint(GRID);
        plot.setNoDataMessage("No sales in this period");
        if (rotateLabels) {
            plot.getDomainAxis().setCategoryLabelPositions(
                    org.jfree.chart.axis.CategoryLabelPositions.UP_45);
        }
    }

    private void fill(DefaultTableModel m, List<ProfitReports.Row> rows, boolean withTotal) {
        m.setRowCount(0);
        double q = 0, sa = 0, co = 0;
        for (ProfitReports.Row r : rows) {
            m.addRow(new Object[]{r.name, QTY.format(r.quantity), MONEY.format(r.sales),
                MONEY.format(r.cost), MONEY.format(r.profit()), PCT.format(r.margin())});
            q += r.quantity;
            sa += r.sales;
            co += r.cost;
        }
        if (withTotal && !rows.isEmpty()) {
            double p = sa - co;
            m.addRow(new Object[]{"TOTAL", QTY.format(q), MONEY.format(sa), MONEY.format(co),
                MONEY.format(p), PCT.format(sa == 0 ? 0 : p * 100 / sa)});
        }
    }

    private static DefaultTableModel model(String first) {
        return new DefaultTableModel(new String[]{first, "Qty sold", "Sales", "Cost (retail)",
            "Profit", "Margin"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
    }

    private static JScrollPane table(DefaultTableModel m) {
        JTable t = new JTable(m);
        t.setRowHeight(26);
        DefaultTableCellRenderer right = new DefaultTableCellRenderer();
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        for (int i = 1; i < m.getColumnCount(); i++) {
            t.getColumnModel().getColumn(i).setCellRenderer(right);
        }
        return new JScrollPane(t);
    }

    private JPanel loadingCard() {
        JPanel p = new JPanel(new BorderLayout());
        JLabel l = new JLabel("Loading…", SwingConstants.CENTER);
        l.setForeground(new Color(0x9E9E9E));
        p.add(l, BorderLayout.CENTER);
        return p;
    }

    private JPanel kpiCard(String label, String value) {
        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0x90A4AE)),
                BorderFactory.createEmptyBorder(10, 14, 10, 14)));
        JLabel v = new JLabel(value);
        v.setFont(v.getFont().deriveFont(Font.BOLD, 18f));
        v.setAlignmentX(CENTER_ALIGNMENT);
        JLabel l = new JLabel(label);
        l.setForeground(new Color(0x607D8B));
        l.setAlignmentX(CENTER_ALIGNMENT);
        card.add(v);
        card.add(l);
        return card;
    }

    private String money(double v) {
        return currency + " " + MONEY.format(v);
    }

    private static String readCurrency() {
        try {
            return java.util.prefs.Preferences.userRoot().node("UserSettings")
                    .get("Currency", "Tsh");
        } catch (Exception e) {
            return "Tsh";
        }
    }
}
