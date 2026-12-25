-- 经营参谋闭环：分析 → 一键转营销 Agent 执行 → 复盘 + 定时自主巡检

-- 1) 执行记录补充触发方式与异常标记（定时巡检的结果与人工提问区分开，命中异常时置 alerted=1）
ALTER TABLE insight_agent_run ADD COLUMN trigger_type VARCHAR(16) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE insight_agent_run ADD COLUMN alerted TINYINT NOT NULL DEFAULT 0;

-- 2) 建议执行记录：同一条 run + actionCode 只允许执行一次（并发/重复点击通过唯一约束幂等）
CREATE TABLE insight_action_execution (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  run_id BIGINT NOT NULL,
  action_code VARCHAR(64) NOT NULL,
  action_title VARCHAR(160) NOT NULL DEFAULT '',
  marketing_goal VARCHAR(600) NOT NULL DEFAULT '',
  exec_data_scope VARCHAR(16) NOT NULL DEFAULT 'ALL',
  exec_brand_id BIGINT NULL,
  exec_store_ids VARCHAR(500) NOT NULL DEFAULT '',
  status VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
  success TINYINT NOT NULL DEFAULT 0,
  reply VARCHAR(2000) NOT NULL DEFAULT '',
  error_msg VARCHAR(500) NOT NULL DEFAULT '',
  marketing_run_id BIGINT NULL,
  marketing_runtime_run_id VARCHAR(64) NOT NULL DEFAULT '',
  marketing_source VARCHAR(32) NOT NULL DEFAULT '',
  marketing_source_label VARCHAR(160) NOT NULL DEFAULT '',
  marketing_tokens_used INT NOT NULL DEFAULT 0,
  marketing_step_count INT NOT NULL DEFAULT 0,
  fallback_reason VARCHAR(64) NOT NULL DEFAULT '',
  activity_ids_json VARCHAR(500) NOT NULL DEFAULT '',
  segment_id BIGINT NULL,
  segment_count INT NULL,
  campaign_total INT NULL,
  campaign_sent INT NULL,
  campaign_skipped INT NULL,
  campaign_failed INT NULL,
  elapsed_ms BIGINT NOT NULL DEFAULT 0,
  review_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  review_json TEXT,
  reviewed_at TIMESTAMP NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_insight_exec_run_action UNIQUE (tenant_id, run_id, action_code)
);
CREATE INDEX idx_insight_exec_tenant ON insight_action_execution (tenant_id, id);

-- 3) 定时巡检订阅：记录用户开启的自动巡检范围（数据范围快照 + 统计周期 + 上次巡检结果）
CREATE TABLE insight_patrol_subscription (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  username VARCHAR(64) NOT NULL DEFAULT '',
  data_scope VARCHAR(16) NOT NULL DEFAULT 'ALL',
  brand_id BIGINT NULL,
  store_ids VARCHAR(500) NOT NULL DEFAULT '',
  period_key VARCHAR(32) NOT NULL DEFAULT 'last_7_days',
  enabled TINYINT NOT NULL DEFAULT 1,
  last_patrol_date VARCHAR(10) NULL,
  last_run_id BIGINT NULL,
  last_anomaly_count INT NOT NULL DEFAULT 0,
  last_patrol_at TIMESTAMP NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_insight_patrol_user UNIQUE (tenant_id, user_id)
);
