-- Agent 执行记录补记运行时信息：runId、本次消耗 Token 与降级/中断原因（成本观测与问题回溯）
ALTER TABLE ai_agent_run ADD COLUMN runtime_run_id VARCHAR(64) NOT NULL DEFAULT '';
ALTER TABLE ai_agent_run ADD COLUMN tokens_used INT NOT NULL DEFAULT 0;
ALTER TABLE ai_agent_run ADD COLUMN fallback_reason VARCHAR(64) NOT NULL DEFAULT '';
