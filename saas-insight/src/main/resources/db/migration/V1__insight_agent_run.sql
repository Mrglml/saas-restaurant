-- 经营参谋 Agent 执行记录：目标、统计周期、来源、结论、步数、耗时、结构化报告与执行轨迹 JSON、运行时信息
CREATE TABLE insight_agent_run (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL DEFAULT 0,
  goal VARCHAR(600) NOT NULL DEFAULT '',
  period_key VARCHAR(32) NOT NULL DEFAULT '',
  period_label VARCHAR(32) NOT NULL DEFAULT '',
  source VARCHAR(32) NOT NULL DEFAULT '',
  source_label VARCHAR(160) NOT NULL DEFAULT '',
  success TINYINT NOT NULL DEFAULT 0,
  reply VARCHAR(2000) NOT NULL DEFAULT '',
  step_count INT NOT NULL DEFAULT 0,
  total_elapsed_ms BIGINT NOT NULL DEFAULT 0,
  steps_json TEXT,
  report_json TEXT,
  runtime_run_id VARCHAR(64) NOT NULL DEFAULT '',
  tokens_used INT NOT NULL DEFAULT 0,
  fallback_reason VARCHAR(64) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT ck_insight_run_success CHECK (success IN (0,1))
);
CREATE INDEX idx_insight_run_tenant ON insight_agent_run (tenant_id, id);
