ALTER TABLE trade_order
 ADD COLUMN aborting TINYINT NOT NULL DEFAULT 0,
 ADD COLUMN recovery_steps INT NOT NULL DEFAULT 0,
 ADD COLUMN recovery_stock MEDIUMTEXT NULL,
 ADD COLUMN recovery_at DATETIME NULL,
 ADD COLUMN recovery_attempts INT NOT NULL DEFAULT 0,
 ADD INDEX ix_recovery(recovery_at,id);
