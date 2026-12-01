package Classes.Functions;

import Database.DBConnect;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Brands and categories that products link to (production_brands /
 * production_categories). Products store the numeric id in their
 * brand_id / category_id columns.
 *
 * @author Nkanabo
 */
public final class Catalogue {

    private Catalogue() {
    }

    public enum Kind {
        BRAND("production_brands", "brand_id", "brand_name", "brand", "Brands"),
        CATEGORY("production_categories", "category_id", "category_name", "category", "Categories");

        public final String table, idCol, nameCol, word, plural;

        Kind(String table, String idCol, String nameCol, String word, String plural) {
            this.table = table;
            this.idCol = idCol;
            this.nameCol = nameCol;
            this.word = word;
            this.plural = plural;
        }
    }

    /** A brand or category with the number of products using it. */
    public static final class Entry {
        public final String id;
        public final String name;
        public final int products;

        public Entry(String id, String name, int products) {
            this.id = id;
            this.name = name;
            this.products = products;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    public static List<Entry> list(Kind k) throws SQLException {
        String sql = "SELECT t." + k.idCol + " AS id, t." + k.nameCol + " AS name, "
                + "(SELECT COUNT(*) FROM Tienda.production_products p WHERE p." + k.idCol
                + " = CAST(t." + k.idCol + " AS VARCHAR)) AS n "
                + "FROM Tienda." + k.table + " t ORDER BY UPPER(t." + k.nameCol + ")";
        List<Entry> out = new ArrayList<>();
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Entry(rs.getString("id"), rs.getString("name"), rs.getInt("n")));
            }
        }
        return out;
    }

    /** Id of the entry with this name (case-insensitive), or null. */
    public static String findId(Kind k, String name) throws SQLException {
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT MIN(" + k.idCol + ") FROM Tienda."
                     + k.table + " WHERE UPPER(TRIM(" + k.nameCol + ")) = UPPER(TRIM(?))")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /** Creates the entry (or returns the existing one with the same name) and returns its id. */
    public static String add(Kind k, String name) throws SQLException {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) {
            throw new SQLException("The " + k.word + " name is empty");
        }
        String existing = findId(k, n);
        if (existing != null) {
            return existing;
        }
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO Tienda." + k.table + " (" + k.nameCol + ") VALUES (?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, n);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        }
        return findId(k, n);
    }

    public static void rename(Kind k, String id, String name) throws SQLException {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) {
            throw new SQLException("The " + k.word + " name is empty");
        }
        String other = findId(k, n);
        if (other != null && !other.equals(id)) {
            throw new SQLException("Another " + k.word + " is already called \"" + n + "\"");
        }
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE Tienda." + k.table + " SET "
                     + k.nameCol + " = ? WHERE " + k.idCol + " = ?")) {
            ps.setString(1, n);
            ps.setString(2, id);
            ps.executeUpdate();
        }
    }

    /** Deletes an entry that no product uses. */
    public static void delete(Kind k, Entry e) throws SQLException {
        if (e.products > 0) {
            throw new SQLException(e.products + " product(s) use \"" + e.name
                    + "\". Move them to another " + k.word + " first.");
        }
        try (Connection c = DBConnect.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM Tienda." + k.table
                     + " WHERE " + k.idCol + " = ?")) {
            ps.setString(1, e.id);
            ps.executeUpdate();
        }
    }
}
