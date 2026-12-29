ALTER TABLE trade_order ADD COLUMN release_steps INT NOT NULL DEFAULT 0;
CREATE INDEX idx_release_pending ON trade_order (status, release_done, updated_at);
