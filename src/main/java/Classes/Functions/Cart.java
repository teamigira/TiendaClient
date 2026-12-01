package Classes.Functions;

import Database.DBConnect;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * The active cart on the Sale screen ({@code sales_order_items} rows with
 * status CART that are not in a saved order yet).
 *
 * <p>Adding an item that is already in the cart increases that line's
 * quantity instead of adding a second line, which is what a barcode scanner
 * user expects when scanning the same product twice. The selling price and
 * cost are captured when the item is added.
 *
 * @author Nkanabo
 */
public final class Cart {

    private Cart() {
    }

    /** Outcome of {@link #add}. */
    public static final class Result {
        public boolean ok;
        public String message;
        public String productName;
        public double lineQuantity;

        static Result fail(String msg) {
            Result r = new Result();
            r.message = msg;
            return r;
        }
    }

    /** Product looked up by stock code or barcode (EAN/GTIN). */
    public static final class Product {
        public String code;
        public String name;
        public double price;
        public double cost;
    }

    public static Product findByCodeOrBarcode(String codeOrBarcode) throws SQLException {
        if (codeOrBarcode == null || codeOrBarcode.trim().isEmpty()) {
            return null;
        }
        String v = codeOrBarcode.trim();
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT code, product_name, list_price, retail_price FROM Tienda.production_products "
                     + "WHERE code = ? OR ean_gtin = ? ORDER BY CASE WHEN code = ? THEN 0 ELSE 1 END")) {
            ps.setString(1, v);
            ps.setString(2, v);
            ps.setString(3, v);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        }
    }

    /** Exact product-name match (what the search suggestions return). */
    public static Product findByName(String name) throws SQLException {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT code, product_name, list_price, retail_price FROM Tienda.production_products "
                     + "WHERE product_name = ? OR UPPER(product_name) = UPPER(?) "
                     + "ORDER BY CASE WHEN product_name = ? THEN 0 ELSE 1 END")) {
            ps.setString(1, name.trim());
            ps.setString(2, name.trim());
            ps.setString(3, name.trim());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        }
    }

    private static Product read(ResultSet rs) throws SQLException {
        Product p = new Product();
        p.code = rs.getString("code");
        p.name = rs.getString("product_name");
        p.price = rs.getDouble("list_price");
        p.cost = rs.getDouble("retail_price");
        return p;
    }

    /**
     * Adds {@code quantity} of the product to the cart, deducting stock. If the
     * product is already in the cart its line quantity goes up.
     */
    public static Result add(Product p, double quantity) throws SQLException {
        if (p == null) {
            return Result.fail("Product not found.");
        }
        if (quantity <= 0) {
            return Result.fail("Quantity must be more than zero.");
        }
        try (Connection c = DBConnect.getConnection()) {
            c.setAutoCommit(false);
            try {
                // Stock check (products without a stock row are not stock-controlled).
                Double stock = null;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT CAST(quantity AS DOUBLE) FROM Tienda.production_stocks "
                        + "WHERE CAST(product_id AS VARCHAR) = ?")) {
                    ps.setString(1, p.code);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            stock = rs.getDouble(1);
                        }
                    }
                }
                if (stock != null) {
                    if (stock < quantity) {
                        c.rollback();
                        return Result.fail(p.name + " is out of stock (" + fmt(stock) + " left).");
                    }
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE Tienda.production_stocks SET quantity = ? "
                            + "WHERE CAST(product_id AS VARCHAR) = ?")) {
                        ps.setString(1, String.valueOf(stock - quantity));
                        ps.setString(2, p.code);
                        ps.executeUpdate();
                    }
                }

                String existingId = null;
                double existingQty = 0;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT i.order_id, CAST(i.quantity AS DOUBLE) FROM Tienda.sales_order_items i "
                        + "WHERE i.item_id = ? AND (i.status IS NULL OR i.status = 'CART') "
                        + "AND NOT EXISTS (SELECT 1 FROM Tienda.sales_orders o WHERE o.order_id = i.order_id) "
                        + "ORDER BY i.order_id LIMIT 1")) {
                    ps.setString(1, p.code);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            existingId = rs.getString(1);
                            existingQty = rs.getDouble(2);
                        }
                    }
                }

                Result r = new Result();
                r.ok = true;
                r.productName = p.name;
                if (existingId != null) {
                    r.lineQuantity = existingQty + quantity;
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE Tienda.sales_order_items SET quantity = ? WHERE order_id = ?")) {
                        ps.setString(1, String.valueOf(r.lineQuantity));
                        ps.setString(2, existingId);
                        ps.executeUpdate();
                    }
                } else {
                    r.lineQuantity = quantity;
                    long day = com.nkanabo.Tienda.Utilities.milliConverter(
                            LocalDate.now(ZoneId.systemDefault()).toString());
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO Tienda.sales_order_items (product_id, item_id, quantity, list_price, "
                            + "cost_price, discount, date, status) VALUES (?,?,?,?,?,0,?,'CART')")) {
                        ps.setString(1, p.code);
                        ps.setString(2, p.code);
                        ps.setString(3, String.valueOf(quantity));
                        ps.setDouble(4, p.price);
                        ps.setDouble(5, p.cost);
                        ps.setString(6, String.valueOf(day));
                        ps.executeUpdate();
                    }
                }
                c.commit();
                r.message = "Added " + p.name + " (qty " + fmt(r.lineQuantity) + ")";
                return r;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (java.text.ParseException e) {
            throw new SQLException(e);
        }
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }
}
