package Classes.Functions;

import Database.DBConnect;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Saved (completed) orders. Every order that leaves the Sale screen gets a
 * row in {@code sales_receipts} with a random order number (e.g.
 * {@code ORD-7K3F9Q}) and its lines in {@code sales_receipt_items}, holding a
 * snapshot of product names, brand, category, selling price and cost at the
 * time of sale. Orders are never deleted, so they can be found, viewed,
 * reprinted or loaded back into the cart later.
 *
 * @author Nkanabo
 */
public final class SavedOrders {

    private SavedOrders() {
    }

    /** Characters for order numbers: no 0/O or 1/I so they are easy to read out. */
    private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    /** One line of an order (also used for the active cart). */
    public static final class Line {
        public String cartItemId;   // sales_order_items.order_id (cart only)
        public String productCode;
        public String productName;
        public String brand;
        public String category;
        public double quantity;
        public double unitPrice;
        public double unitCost;
        public double discount;

        public double lineTotal() {
            return quantity * unitPrice - discount;
        }

        public double lineCost() {
            return quantity * unitCost;
        }
    }

    /** A saved order header. */
    public static final class Order {
        public String id;
        public LocalDateTime createdAt;
        public int lines;
        public double quantity;
        public double subtotal;
        public double discount;
        public double total;
        public double cost;
        public String staff;
        public String note;
        public String status;

        public double profit() {
            return total - cost;
        }
    }

    /** A random order number that is not used yet. */
    public static String newOrderId(Connection c) throws SQLException {
        for (int attempt = 0; attempt < 50; attempt++) {
            StringBuilder sb = new StringBuilder("ORD-");
            for (int i = 0; i < 6; i++) {
                sb.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
            }
            String id = sb.toString();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT 1 FROM Tienda.sales_receipts WHERE receipt_id = ?")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return id;
                    }
                }
            }
        }
        throw new SQLException("Could not generate a unique order number");
    }

    /**
     * The lines currently in the cart, with the prices captured when each item
     * was added (falling back to the product's current price for old lines).
     */
    public static List<Line> cartLines() throws SQLException {
        String sql = "SELECT i.order_id, p.code, p.product_name, b.brand_name, c.category_name, "
                + "CAST(i.quantity AS DOUBLE) AS qty, "
                + "COALESCE(NULLIF(i.list_price, 0), p.list_price) AS price, "
                + "COALESCE(NULLIF(i.cost_price, 0), p.retail_price, 0) AS cost, "
                + "COALESCE(i.discount, 0) AS disc "
                + "FROM Tienda.sales_order_items i "
                + "JOIN Tienda.production_products p ON p.code = i.item_id "
                + "LEFT JOIN Tienda.production_brands b ON CAST(b.brand_id AS VARCHAR) = p.brand_id "
                + "LEFT JOIN Tienda.production_categories c ON CAST(c.category_id AS VARCHAR) = p.category_id "
                + "WHERE (i.status IS NULL OR i.status = 'CART') "
                + "AND NOT EXISTS (SELECT 1 FROM Tienda.sales_orders o WHERE o.order_id = i.order_id) "
                + "ORDER BY i.order_id";
        List<Line> out = new ArrayList<>();
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Line l = new Line();
                l.cartItemId = rs.getString("order_id");
                l.productCode = rs.getString("code");
                l.productName = rs.getString("product_name");
                l.brand = rs.getString("brand_name");
                l.category = rs.getString("category_name");
                l.quantity = rs.getDouble("qty");
                l.unitPrice = rs.getDouble("price");
                l.unitCost = rs.getDouble("cost");
                l.discount = rs.getDouble("disc");
                out.add(l);
            }
        }
        return out;
    }

    /**
     * Saves the whole cart as one order and takes the items out of the cart.
     * The legacy {@code sales_orders} rows are written too, so older screens
     * (sales list, cash summary, returns) keep working.
     *
     * @return the saved order, or {@code null} if the cart was empty
     */
    public static Order completeCart(String staff, String note) throws SQLException {
        List<Line> lines = cartLines();
        if (lines.isEmpty()) {
            return null;
        }
        try (Connection c = DBConnect.getConnection()) {
            c.setAutoCommit(false);
            try {
                String id = newOrderId(c);
                LocalDateTime now = LocalDateTime.now();
                int legacyNo = legacyReceiptNo(c);
                Order o = new Order();
                o.id = id;
                o.createdAt = now;
                o.staff = staff;
                o.note = note;
                o.status = "COMPLETED";
                try (PreparedStatement item = c.prepareStatement(
                        "INSERT INTO Tienda.sales_receipt_items (receipt_id, product_code, product_name, "
                        + "brand_name, category_name, quantity, unit_price, unit_cost, discount, line_total) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?)");
                     PreparedStatement legacy = c.prepareStatement(
                        "INSERT INTO Tienda.sales_orders (order_id, customer_id, order_status, product, "
                        + "order_date, shipped_date, store_id, staff_id) VALUES (?,?,?,?,?,?,?,?)");
                     PreparedStatement fixPrice = c.prepareStatement(
                        "UPDATE Tienda.sales_order_items SET list_price = ?, cost_price = ? WHERE order_id = ?")) {
                    String today = java.time.LocalDate.now().toString();
                    String dayKey = today.replace("-", "");
                    for (Line l : lines) {
                        item.setString(1, id);
                        item.setString(2, l.productCode);
                        item.setString(3, l.productName);
                        item.setString(4, l.brand);
                        item.setString(5, l.category);
                        item.setDouble(6, l.quantity);
                        item.setDouble(7, l.unitPrice);
                        item.setDouble(8, l.unitCost);
                        item.setDouble(9, l.discount);
                        item.setDouble(10, l.lineTotal());
                        item.addBatch();

                        legacy.setString(1, l.cartItemId);
                        legacy.setInt(2, legacyNo);
                        legacy.setInt(3, 1);
                        legacy.setString(4, l.productCode);
                        legacy.setString(5, today);
                        legacy.setString(6, today);
                        legacy.setString(7, dayKey);
                        legacy.setInt(8, 1);
                        legacy.addBatch();

                        fixPrice.setDouble(1, l.unitPrice);
                        fixPrice.setDouble(2, l.unitCost);
                        fixPrice.setString(3, l.cartItemId);
                        fixPrice.addBatch();

                        o.lines++;
                        o.quantity += l.quantity;
                        o.subtotal += l.quantity * l.unitPrice;
                        o.discount += l.discount;
                        o.total += l.lineTotal();
                        o.cost += l.lineCost();
                    }
                    item.executeBatch();
                    legacy.executeBatch();
                    fixPrice.executeBatch();
                }
                try (PreparedStatement h = c.prepareStatement(
                        "INSERT INTO Tienda.sales_receipts (receipt_id, created_at, item_lines, item_qty, "
                        + "subtotal, discount, total, cost_total, staff, note, status, legacy_no) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,'COMPLETED',?)")) {
                    h.setString(1, id);
                    h.setTimestamp(2, Timestamp.valueOf(now));
                    h.setInt(3, o.lines);
                    h.setDouble(4, o.quantity);
                    h.setDouble(5, o.subtotal);
                    h.setDouble(6, o.discount);
                    h.setDouble(7, o.total);
                    h.setDouble(8, o.cost);
                    h.setString(9, staff);
                    h.setString(10, note);
                    h.setString(11, String.valueOf(legacyNo));
                    h.executeUpdate();
                }
                c.commit();
                return o;
            } catch (SQLException e) {
                c.rollback();
                throw e;
            }
        }
    }

    /** Unused numeric receipt number for the legacy sales_orders.customer_id column. */
    private static int legacyReceiptNo(Connection c) throws SQLException {
        for (int attempt = 0; attempt < 50; attempt++) {
            int n = Classes.Utilities.RandomNumbers.generateNumber();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT 1 FROM Tienda.sales_orders WHERE customer_id = ?")) {
                ps.setInt(1, n);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return n;
                    }
                }
            }
        }
        throw new SQLException("Could not generate a receipt number");
    }

    /**
     * Searches saved orders, newest first.
     *
     * @param text order number, product name, cashier or date (yyyy-MM-dd); blank = all
     */
    public static List<Order> search(String text, int limit) throws SQLException {
        String q = text == null ? "" : text.trim();
        String sql = "SELECT r.* FROM Tienda.sales_receipts r "
                + (q.isEmpty() ? "" : "WHERE UPPER(r.receipt_id) LIKE ? OR UPPER(COALESCE(r.staff,'')) LIKE ? "
                + "OR CAST(CAST(r.created_at AS DATE) AS VARCHAR) LIKE ? "
                + "OR EXISTS (SELECT 1 FROM Tienda.sales_receipt_items x WHERE x.receipt_id = r.receipt_id "
                + "AND UPPER(x.product_name) LIKE ?) ")
                + "ORDER BY r.created_at DESC, r.receipt_id LIMIT ?";
        List<Order> out = new ArrayList<>();
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            int i = 1;
            if (!q.isEmpty()) {
                String like = "%" + q.toUpperCase() + "%";
                ps.setString(i++, like);
                ps.setString(i++, like);
                ps.setString(i++, "%" + q + "%");
                ps.setString(i++, like);
            }
            ps.setInt(i, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readOrder(rs));
                }
            }
        }
        return out;
    }

    public static Order find(String id) throws SQLException {
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT * FROM Tienda.sales_receipts WHERE receipt_id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readOrder(rs) : null;
            }
        }
    }

    public static List<Line> lines(String orderId) throws SQLException {
        List<Line> out = new ArrayList<>();
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT * FROM Tienda.sales_receipt_items WHERE receipt_id = ? ORDER BY id")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Line l = new Line();
                    l.productCode = rs.getString("product_code");
                    l.productName = rs.getString("product_name");
                    l.brand = rs.getString("brand_name");
                    l.category = rs.getString("category_name");
                    l.quantity = rs.getDouble("quantity");
                    l.unitPrice = rs.getDouble("unit_price");
                    l.unitCost = rs.getDouble("unit_cost");
                    l.discount = rs.getDouble("discount");
                    out.add(l);
                }
            }
        }
        return out;
    }

    private static Order readOrder(ResultSet rs) throws SQLException {
        Order o = new Order();
        o.id = rs.getString("receipt_id");
        Timestamp t = rs.getTimestamp("created_at");
        o.createdAt = t == null ? null : t.toLocalDateTime();
        o.lines = rs.getInt("item_lines");
        o.quantity = rs.getDouble("item_qty");
        o.subtotal = rs.getDouble("subtotal");
        o.discount = rs.getDouble("discount");
        o.total = rs.getDouble("total");
        o.cost = rs.getDouble("cost_total");
        o.staff = rs.getString("staff");
        o.note = rs.getString("note");
        o.status = rs.getString("status");
        return o;
    }
}
