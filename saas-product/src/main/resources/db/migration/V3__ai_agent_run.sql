-- AI Agent 执行记录（营销 Agent / 客服 Agent 通用表结构；每个服务库各自一份，agent_type 区分）
-- 保存目标、来源（LLM/规则/降级）、是否成功、回复、步数、耗时、关联活动/分群与完整执行轨迹 JSON，便于回溯与审计。

CREATE TABLE ai_agent_run (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  agent_type VARCHAR(32) NOT NULL DEFAULT 'ORDER_SERVICE',
  user_id BIGINT NOT NULL DEFAULT 0,
  goal VARCHAR(600) NOT NULL,
  source VARCHAR(32) NOT NULL DEFAULT '',
  source_label VARCHAR(160) NOT NULL DEFAULT '',
  success TINYINT NOT NULL DEFAULT 0,
  reply VARCHAR(2000) NOT NULL DEFAULT '',
  step_count INT NOT NULL DEFAULT 0,
  total_elapsed_ms BIGINT NOT NULL DEFAULT 0,
  activity_ids VARCHAR(512) NOT NULL DEFAULT '',
  segment_id BIGINT DEFAULT NULL,
  steps_json TEXT,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT ck_agent_run_success CHECK (success IN (0,1))
);
CREATE INDEX idx_agent_run_tenant ON ai_agent_run (tenant_id, agent_type, id);
