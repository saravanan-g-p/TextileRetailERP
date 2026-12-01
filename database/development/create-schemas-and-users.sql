-- =====================================================================
-- Local development: create one schema and two MySQL users per service.
--   <service>_migrator : DDL rights on its own schema only (used by Flyway)
--   <service>_app      : DML rights on its own schema only (used at runtime)
-- Run as MySQL root:  mysql -u root -p < create-schemas-and-users.sql
--
-- BEFORE RUNNING: replace every CHANGE_ME_* with your own passwords.
-- Do not commit the edited copy. Put the passwords in C:\tre\config\*.yml.
-- No service user can read or write another service's schema (DEC-T12).
-- =====================================================================

CREATE DATABASE IF NOT EXISTS tre_identity     CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS tre_organization CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS tre_catalog      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS tre_purchase     CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS tre_inventory    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS tre_sales        CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS tre_gateway      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- identity
CREATE USER IF NOT EXISTS 'tre_identity_migrator'@'localhost' IDENTIFIED BY 'CHANGE_ME_IDENTITY_MIGRATOR';
CREATE USER IF NOT EXISTS 'tre_identity_app'@'localhost'      IDENTIFIED BY 'CHANGE_ME_IDENTITY_APP';
GRANT ALL PRIVILEGES ON tre_identity.* TO 'tre_identity_migrator'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON tre_identity.* TO 'tre_identity_app'@'localhost';

-- organization
CREATE USER IF NOT EXISTS 'tre_organization_migrator'@'localhost' IDENTIFIED BY 'CHANGE_ME_ORGANIZATION_MIGRATOR';
CREATE USER IF NOT EXISTS 'tre_organization_app'@'localhost'      IDENTIFIED BY 'CHANGE_ME_ORGANIZATION_APP';
GRANT ALL PRIVILEGES ON tre_organization.* TO 'tre_organization_migrator'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON tre_organization.* TO 'tre_organization_app'@'localhost';

-- catalog
CREATE USER IF NOT EXISTS 'tre_catalog_migrator'@'localhost' IDENTIFIED BY 'CHANGE_ME_CATALOG_MIGRATOR';
CREATE USER IF NOT EXISTS 'tre_catalog_app'@'localhost'      IDENTIFIED BY 'CHANGE_ME_CATALOG_APP';
GRANT ALL PRIVILEGES ON tre_catalog.* TO 'tre_catalog_migrator'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON tre_catalog.* TO 'tre_catalog_app'@'localhost';

-- purchase
CREATE USER IF NOT EXISTS 'tre_purchase_migrator'@'localhost' IDENTIFIED BY 'CHANGE_ME_PURCHASE_MIGRATOR';
CREATE USER IF NOT EXISTS 'tre_purchase_app'@'localhost'      IDENTIFIED BY 'CHANGE_ME_PURCHASE_APP';
GRANT ALL PRIVILEGES ON tre_purchase.* TO 'tre_purchase_migrator'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON tre_purchase.* TO 'tre_purchase_app'@'localhost';

-- inventory
CREATE USER IF NOT EXISTS 'tre_inventory_migrator'@'localhost' IDENTIFIED BY 'CHANGE_ME_INVENTORY_MIGRATOR';
CREATE USER IF NOT EXISTS 'tre_inventory_app'@'localhost'      IDENTIFIED BY 'CHANGE_ME_INVENTORY_APP';
GRANT ALL PRIVILEGES ON tre_inventory.* TO 'tre_inventory_migrator'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON tre_inventory.* TO 'tre_inventory_app'@'localhost';

-- sales
CREATE USER IF NOT EXISTS 'tre_sales_migrator'@'localhost' IDENTIFIED BY 'CHANGE_ME_SALES_MIGRATOR';
CREATE USER IF NOT EXISTS 'tre_sales_app'@'localhost'      IDENTIFIED BY 'CHANGE_ME_SALES_APP';
GRANT ALL PRIVILEGES ON tre_sales.* TO 'tre_sales_migrator'@'localhost';
GRANT SELECT, INSERT, UPDATE, DELETE ON tre_sales.* TO 'tre_sales_app'@'localhost';

-- gateway (Spring Session JDBC tables only)
CREATE USER IF NOT EXISTS 'tre_gateway_app'@'localhost' IDENTIFIED BY 'CHANGE_ME_GATEWAY_APP';
GRANT ALL PRIVILEGES ON tre_gateway.* TO 'tre_gateway_app'@'localhost';

-- Triggers on stock_ledger / audit_log block UPDATE and DELETE even for
-- the *_app users, so posted stock and audit rows stay immutable.
-- With binary logging on (MySQL default), a non-SUPER user can only create
-- those triggers if this is enabled. Verified on 28 Nov 2026: without it
-- Flyway fails with ERROR 1419. Only the *_migrator accounts can create
-- triggers, so the risk this setting guards against is limited to them.
SET PERSIST log_bin_trust_function_creators = 1;

FLUSH PRIVILEGES;
