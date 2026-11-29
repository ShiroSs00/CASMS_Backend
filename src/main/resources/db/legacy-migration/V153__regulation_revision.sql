-- Optimistic revision metadata preserves existing content and history.
ALTER TABLE "OperationalRegulation" ADD COLUMN revision bigint NOT NULL DEFAULT 0;
