CREATE TABLE prod_supply_policy (
 tenant_id BIGINT NOT NULL, store_id BIGINT NOT NULL, required TINYINT NOT NULL,
 revision BIGINT NOT NULL DEFAULT 0, PRIMARY KEY(tenant_id,store_id)
) ENGINE=InnoDB;
