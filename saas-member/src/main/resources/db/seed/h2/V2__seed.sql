-- saas_member 演示种子（docs/08 §3）

INSERT INTO mem_member_level (tenant_id, level_no, name, growth_threshold, benefit_discount, rights_json) VALUES
 (1,1,'普通会员',0,0.00,'{"birthdayCoupon":false}'),
 (1,2,'银卡会员',500,0.95,'{"birthdayCoupon":true}'),
 (1,3,'金卡会员',2000,0.92,'{"birthdayCoupon":true,"freeUpgrade":true}'),
 (1,4,'黑金会员',5000,0.88,'{"birthdayCoupon":true,"freeUpgrade":true,"priority":true}');

INSERT INTO mem_member_rule (tenant_id, scope_type, scope_id, rule_key, rule_value) VALUES
 (1,'TENANT',1,'MEMBER.DISCOUNT','0.95'),
 (1,'TENANT',1,'POINT.EARN_PER_YUAN','1'),
 (1,'TENANT',1,'POINT.MAX_DEDUCT_RATE','0.50'),
 (1,'TENANT',1,'POINT.DEDUCT_PER_POINT','0.01'),
 (1,'TENANT',1,'POINT.EXPIRE_DAYS','365'),
 (1,'TENANT',1,'GROWTH.PER_YUAN','1'),
 (1,'TENANT',1,'SIGN_IN.POINTS','5'),
 (1,'STORE',101,'MEMBER.DISCOUNT','0.90');

INSERT INTO mem_member (id, tenant_id, brand_id, phone, phone_mask, name, tier_no, growth, points, register_store_id, invite_code) VALUES
 (1001,1,1,'13800000001','138****0001','张伟',2,800,300,101,'WD1001'),
 (1002,1,1,'13800000002','138****0002','李娜',1,0,0,102,'WD1002');

INSERT INTO mem_member_stats (tenant_id, member_id, order_count, total_amount, avg_amount, last_order_time, last_order_store_id) VALUES
 (1,1001,3,156.00,52.00,'2026-11-20 12:00:00',101),
 (1,1002,0,0.00,0.00,NULL,0);

INSERT INTO mem_tag (id, tenant_id, name, rule_type) VALUES
 (1,1,'高客单','AUTO'),
 (2,1,'沉睡30天','AUTO'),
 (3,1,'新客','MANUAL');

INSERT INTO mem_segment (id, tenant_id, name, rule_json) VALUES
 (1,1,'沉睡唤醒人群','{"and":[{"field":"last_order_days","op":">=","value":30}]}'),
 (2,1,'高价值会员','{"and":[{"field":"total_amount","op":">=","value":500},{"field":"level","op":">=","value":2}]}');

-- 种子显式写入了主键，重置自增起点避免后续插入冲突
ALTER TABLE mem_member ALTER COLUMN id RESTART WITH 2000;
ALTER TABLE mem_tag ALTER COLUMN id RESTART WITH 100;
ALTER TABLE mem_segment ALTER COLUMN id RESTART WITH 100;
