package Classes.Functions;

import Database.DBConnect;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sales, cost and profit figures computed from the saved orders
 * ({@code sales_receipts} / {@code sales_receipt_items}), using the selling
 * price and cost (retail price) stored on each line at the time of sale.
 *
 * @author Nkanabo
 */
public final class ProfitReports {

    private ProfitReports() {
    }

    /** Totals for one group (a category, a brand, a product or a time bucket). */
    public static final class Row {
        public String name;
        public double quantity;
        public double sales;
        public double cost;

        public double profit() {
            return sales - cost;
        }

        public double margin() {
            return sales == 0 ? 0 : profit() * 100.0 / sales;
        }
    }

    public static final class Snapshot {
        public LocalDate from, to;
        public int orders;
        public double quantity, sales, cost, discount;
        /** Time series, in date order; buckets are days or months. */
        public final List<Row> overTime = new ArrayList<>();
        public boolean monthly;
        public final List<Row> byCategory = new ArrayList<>();
        public final List<Row> byBrand = new ArrayList<>();
        public final List<Row> topItems = new ArrayList<>();

        public double profit() {
            return sales - cost;
        }

        public double margin() {
            return sales == 0 ? 0 : profit() * 100.0 / sales;
        }

        public double averageOrder() {
            return orders == 0 ? 0 : sales / orders;
        }
    }

    private static final String WHERE = " FROM Tienda.sales_receipt_items x "
            + "JOIN Tienda.sales_receipts r ON r.receipt_id = x.receipt_id "
            + "WHERE r.status = 'COMPLETED' AND r.created_at >= ? AND r.created_at < ? ";

    /**
     * @param from first day (inclusive); null = earliest sale
     * @param to   last day (inclusive)
     */
    public static Snapshot snapshot(LocalDate from, LocalDate to, int topN) throws SQLException {
        Snapshot s = new Snapshot();
        try (Connection c = DBConnect.getConnection()) {
            if (from == null) {
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT MIN(created_at) FROM Tienda.sales_receipts WHERE status = 'COMPLETED'");
                     ResultSet rs = ps.executeQuery()) {
                    Timestamp t = rs.next() ? rs.getTimestamp(1) : null;
                    from = t == null ? to : t.toLocalDateTime().toLocalDate();
                }
            }
            s.from = from;
            s.to = to;
            Timestamp a = Timestamp.valueOf(from.atStartOfDay());
            Timestamp b = Timestamp.valueOf(to.plusDays(1).atStartOfDay());

            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*), COALESCE(SUM(item_qty),0), COALESCE(SUM(total),0), "
                    + "COALESCE(SUM(cost_total),0), COALESCE(SUM(discount),0) FROM Tienda.sales_receipts r "
                    + "WHERE r.status = 'COMPLETED' AND r.created_at >= ? AND r.created_at < ?")) {
                ps.setTimestamp(1, a);
                ps.setTimestamp(2, b);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        s.orders = rs.getInt(1);
                        s.quantity = rs.getDouble(2);
                        s.sales = rs.getDouble(3);
                        s.cost = rs.getDouble(4);
                        s.discount = rs.getDouble(5);
                    }
                }
            }

            group(c, a, b, "COALESCE(NULLIF(TRIM(x.category_name),''),'Uncategorised')", "sales DESC", 0, s.byCategory);
            group(c, a, b, "COALESCE(NULLIF(TRIM(x.brand_name),''),'Unbranded')", "sales DESC", 0, s.byBrand);
            group(c, a, b, "x.product_name", "qty DESC, sales DESC", topN, s.topItems);

            // Sales over time: days for ranges up to ~3 months, months beyond.
            s.monthly = from.plusDays(92).isBefore(to);
            Map<String, Row> buckets = new LinkedHashMap<>();
            DateTimeFormatter dayKey = DateTimeFormatter.ISO_LOCAL_DATE;
            DateTimeFormatter monthKey = DateTimeFormatter.ofPattern("yyyy-MM");
            if (s.monthly) {
                for (YearMonth m = YearMonth.from(from); !m.isAfter(YearMonth.from(to)); m = m.plusMonths(1)) {
                    buckets.put(m.format(monthKey), named(m.format(monthKey)));
                }
            } else {
                for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                    buckets.put(d.format(dayKey), named(d.format(dayKey)));
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT CAST(r.created_at AS DATE) AS d, SUM(x.line_total) AS sales, "
                    + "SUM(x.quantity * x.unit_cost) AS cost, SUM(x.quantity) AS qty"
                    + WHERE + "GROUP BY CAST(r.created_at AS DATE)")) {
                ps.setTimestamp(1, a);
                ps.setTimestamp(2, b);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        LocalDate d = rs.getDate("d").toLocalDate();
                        Row r = buckets.get(s.monthly ? d.format(monthKey) : d.format(dayKey));
                        if (r != null) {
                            r.sales += rs.getDouble("sales");
                            r.cost += rs.getDouble("cost");
                            r.quantity += rs.getDouble("qty");
                        }
                    }
                }
            }
            s.overTime.addAll(buckets.values());
        }
        return s;
    }

    private static Row named(String n) {
        Row r = new Row();
        r.name = n;
        return r;
    }

    private static void group(Connection c, Timestamp a, Timestamp b, String key, String order,
            int limit, List<Row> out) throws SQLException {
        String sql = "SELECT " + key + " AS k, SUM(x.quantity) AS qty, SUM(x.line_total) AS sales, "
                + "SUM(x.quantity * x.unit_cost) AS cost" + WHERE + "GROUP BY " + key
                + " ORDER BY " + order + (limit > 0 ? " LIMIT " + limit : "");
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, a);
            ps.setTimestamp(2, b);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Row r = named(rs.getString("k"));
                    r.quantity = rs.getDouble("qty");
                    r.sales = rs.getDouble("sales");
                    r.cost = rs.getDouble("cost");
                    out.add(r);
                }
            }
        }
    }
}
