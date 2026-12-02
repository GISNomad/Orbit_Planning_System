-- 任务规划：任务头 + 条带明细
-- 与旧系统 ac_mission_task（任务级、无条带明细）并存，source 字段用于区分来源。
-- 已有库升级（PlanningService.ensureSchema 也会自动执行）：
--   ALTER TABLE vgs_plan_task ADD COLUMN IF NOT EXISTS pt_sat_json text;

CREATE TABLE IF NOT EXISTS vgs_plan_task (
  pt_id             varchar(40) PRIMARY KEY,
  pt_name           varchar(128) NOT NULL,
  pt_mode           varchar(16) NOT NULL,          -- fast（缓存）| realtime（实时）| 仿真算法名
  pt_mission_wkt    text NOT NULL,
  pt_start          timestamp(6),
  pt_end            timestamp(6),
  pt_mission_area   double precision DEFAULT 0,    -- m²
  pt_cover_area     double precision DEFAULT 0,    -- m²
  pt_cover_percent  double precision DEFAULT 0,
  pt_stripe_num     int DEFAULT 0,
  pt_scene_num      int DEFAULT 0,
  pt_status         varchar(16) DEFAULT 'SAVED',   -- SAVED | ARCHIVED
  pt_source         varchar(32) DEFAULT 'vgs',     -- vgs（规划）| sim（仿真）| legacy
  pt_creator        varchar(64),
  pt_remark         text,
  pt_sat_json       text,                          -- 选中的卫星与传感器配置 JSON
  pt_created_at     timestamp(6) DEFAULT now(),
  pt_updated_at     timestamp(6) DEFAULT now()
);

CREATE TABLE IF NOT EXISTS vgs_plan_stripe (
  ps_id             varchar(40) PRIMARY KEY,
  pt_id             varchar(40) NOT NULL REFERENCES vgs_plan_task(pt_id) ON DELETE CASCADE,
  ps_seq            int,                            -- 成像顺序
  ps_sat            varchar(64),
  ps_sen            varchar(64),
  ps_start          timestamp(6),
  ps_end            timestamp(6),
  ps_tilt           double precision DEFAULT 0,
  ps_geometry       geometry(Geometry, 4326),       -- Polygon / MultiPolygon 都允许
  ps_cover_area     double precision DEFAULT 0,     -- 与本条新增覆盖 m²
  ps_cover_percent  double precision DEFAULT 0,     -- 占任务区面积
  ps_scene_num      int DEFAULT 0,
  ps_kind           varchar(16),                    -- pass（过轨）| chance（机会）
  ps_selected       boolean DEFAULT true,
  ps_created_at     timestamp(6) DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_plan_stripe_pt ON vgs_plan_stripe(pt_id);
CREATE INDEX IF NOT EXISTS idx_plan_stripe_geom ON vgs_plan_stripe USING gist(ps_geometry);
CREATE INDEX IF NOT EXISTS idx_plan_task_created ON vgs_plan_task(pt_created_at DESC);
