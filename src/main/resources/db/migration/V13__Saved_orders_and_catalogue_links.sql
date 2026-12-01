-- V13: persistent saved orders, price/cost captured in the cart, and products
-- linked to real brand / category rows.
--
-- 1. Cart lines now keep the cost (retail_price) next to the selling price
--    (list_price) at the moment the item is added, so profit reports use the
--    prices of the day, not today's prices.
ALTER TABLE Tienda.sales_order_items
    ADD COLUMN IF NOT EXISTS cost_price DECIMAL(12, 2) NULL DEFAULT 0;

-- 2. A saved (completed) order. receipt_id is a random, unique order number
--    such as ORD-7K3F9Q that the cashier can search for later.
CREATE TABLE IF NOT EXISTS Tienda.sales_receipts (
    receipt_id  VARCHAR(20)    NOT NULL PRIMARY KEY,
    created_at  TIMESTAMP      NOT NULL,
    item_lines  INT            NOT NULL DEFAULT 0,
    item_qty    DECIMAL(14, 3) NOT NULL DEFAULT 0,
    subtotal    DECIMAL(14, 2) NOT NULL DEFAULT 0,
    discount    DECIMAL(14, 2) NOT NULL DEFAULT 0,
    total       DECIMAL(14, 2) NOT NULL DEFAULT 0,
    cost_total  DECIMAL(14, 2) NOT NULL DEFAULT 0,
    staff       VARCHAR(255)   NULL,
    note        VARCHAR(500)   NULL,
    status      VARCHAR(20)    NOT NULL DEFAULT 'COMPLETED',
    legacy_no   VARCHAR(40)    NULL
);

-- 3. Its line items, with a snapshot of names and prices at the time of sale.
CREATE TABLE IF NOT EXISTS Tienda.sales_receipt_items (
    id            BIGINT AUTO_INCREMENT NOT NULL PRIMARY KEY,
    receipt_id    VARCHAR(20)    NOT NULL,
    product_code  VARCHAR(255)   NULL,
    product_name  VARCHAR(255)   NULL,
    brand_name    VARCHAR(255)   NULL,
    category_name VARCHAR(255)   NULL,
    quantity      DECIMAL(14, 3) NOT NULL DEFAULT 0,
    unit_price    DECIMAL(12, 2) NOT NULL DEFAULT 0,
    unit_cost     DECIMAL(12, 2) NOT NULL DEFAULT 0,
    discount      DECIMAL(12, 2) NOT NULL DEFAULT 0,
    line_total    DECIMAL(14, 2) NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_receipt_items_receipt ON Tienda.sales_receipt_items(receipt_id);
CREATE INDEX IF NOT EXISTS idx_receipts_created ON Tienda.sales_receipts(created_at);

-- 4. Products registered after V8 stored the brand/category NAME instead of
--    its id, which hid them from the product list. Create any missing brand /
--    category rows for those names, then point products at the ids.
INSERT INTO Tienda.production_brands (brand_name)
SELECT DISTINCT TRIM(p.brand_id) FROM Tienda.production_products p
WHERE p.brand_id IS NOT NULL AND TRIM(p.brand_id) <> ''
  AND NOT REGEXP_LIKE(TRIM(p.brand_id), '^[0-9]+$')
  AND NOT EXISTS (SELECT 1 FROM Tienda.production_brands b
                  WHERE UPPER(b.brand_name) = UPPER(TRIM(p.brand_id)));

INSERT INTO Tienda.production_categories (category_name)
SELECT DISTINCT TRIM(p.category_id) FROM Tienda.production_products p
WHERE p.category_id IS NOT NULL AND TRIM(p.category_id) <> ''
  AND NOT REGEXP_LIKE(TRIM(p.category_id), '^[0-9]+$')
  AND NOT EXISTS (SELECT 1 FROM Tienda.production_categories c
                  WHERE UPPER(c.category_name) = UPPER(TRIM(p.category_id)));

UPDATE Tienda.production_products p
SET brand_id = (SELECT CAST(MIN(b.brand_id) AS VARCHAR) FROM Tienda.production_brands b
                WHERE UPPER(b.brand_name) = UPPER(TRIM(p.brand_id)))
WHERE p.brand_id IS NOT NULL AND NOT REGEXP_LIKE(TRIM(p.brand_id), '^[0-9]+$')
  AND TRIM(p.brand_id) <> '';

UPDATE Tienda.production_products p
SET category_id = (SELECT CAST(MIN(c.category_id) AS VARCHAR) FROM Tienda.production_categories c
                   WHERE UPPER(c.category_name) = UPPER(TRIM(p.category_id)))
WHERE p.category_id IS NOT NULL AND NOT REGEXP_LIKE(TRIM(p.category_id), '^[0-9]+$')
  AND TRIM(p.category_id) <> '';

-- Products with no brand / category at all get 'General'.
INSERT INTO Tienda.production_brands (brand_name)
SELECT 'General' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM Tienda.production_brands WHERE brand_name = 'General');
INSERT INTO Tienda.production_categories (category_name)
SELECT 'General' FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM Tienda.production_categories WHERE category_name = 'General');

UPDATE Tienda.production_products
SET brand_id = (SELECT CAST(MIN(brand_id) AS VARCHAR) FROM Tienda.production_brands WHERE brand_name = 'General')
WHERE brand_id IS NULL OR TRIM(brand_id) = '';
UPDATE Tienda.production_products
SET category_id = (SELECT CAST(MIN(category_id) AS VARCHAR) FROM Tienda.production_categories WHERE category_name = 'General')
WHERE category_id IS NULL OR TRIM(category_id) = '';

-- 5. Back-fill sales completed before this version (one receipt per old
--    receipt number). Old cart lines did not keep their price, so the current
--    product price is used when the line price is missing.
INSERT INTO Tienda.sales_receipts
    (receipt_id, created_at, item_lines, item_qty, subtotal, discount, total, cost_total, staff, note, status, legacy_no)
SELECT 'OLD-' || CAST(o.customer_id AS VARCHAR),
       CAST(MIN(o.order_date) AS TIMESTAMP), 0, 0, 0, 0, 0, 0, NULL,
       'Recorded before saved orders were introduced', 'COMPLETED', CAST(o.customer_id AS VARCHAR)
FROM Tienda.sales_orders o
WHERE o.customer_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM Tienda.sales_receipts r WHERE r.legacy_no = CAST(o.customer_id AS VARCHAR))
GROUP BY o.customer_id;

INSERT INTO Tienda.sales_receipt_items
    (receipt_id, product_code, product_name, brand_name, category_name, quantity, unit_price, unit_cost, discount, line_total)
SELECT 'OLD-' || CAST(o.customer_id AS VARCHAR),
       p.code, p.product_name, b.brand_name, c.category_name,
       CAST(i.quantity AS DECIMAL(14, 3)),
       COALESCE(NULLIF(i.list_price, 0), p.list_price),
       COALESCE(p.retail_price, 0),
       COALESCE(i.discount, 0),
       CAST(i.quantity AS DECIMAL(14, 3)) * COALESCE(NULLIF(i.list_price, 0), p.list_price) - COALESCE(i.discount, 0)
FROM Tienda.sales_orders o
JOIN Tienda.sales_order_items i ON i.order_id = o.order_id
JOIN Tienda.production_products p ON p.code = COALESCE(i.item_id, i.product_id)
LEFT JOIN Tienda.production_brands b ON CAST(b.brand_id AS VARCHAR) = p.brand_id
LEFT JOIN Tienda.production_categories c ON CAST(c.category_id AS VARCHAR) = p.category_id
WHERE o.customer_id IS NOT NULL;

UPDATE Tienda.sales_receipts r SET
    item_lines = (SELECT COUNT(*) FROM Tienda.sales_receipt_items x WHERE x.receipt_id = r.receipt_id),
    item_qty   = (SELECT COALESCE(SUM(quantity), 0) FROM Tienda.sales_receipt_items x WHERE x.receipt_id = r.receipt_id),
    subtotal   = (SELECT COALESCE(SUM(quantity * unit_price), 0) FROM Tienda.sales_receipt_items x WHERE x.receipt_id = r.receipt_id),
    discount   = (SELECT COALESCE(SUM(discount), 0) FROM Tienda.sales_receipt_items x WHERE x.receipt_id = r.receipt_id),
    total      = (SELECT COALESCE(SUM(line_total), 0) FROM Tienda.sales_receipt_items x WHERE x.receipt_id = r.receipt_id),
    cost_total = (SELECT COALESCE(SUM(quantity * unit_cost), 0) FROM Tienda.sales_receipt_items x WHERE x.receipt_id = r.receipt_id)
WHERE r.receipt_id LIKE 'OLD-%';
