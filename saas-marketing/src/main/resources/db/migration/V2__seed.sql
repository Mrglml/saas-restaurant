-- saas_marketing 演示种子（docs/08 §3）：所有营销配置只进 mkt_activity，activity_type 区分

INSERT INTO mkt_activity (id, tenant_id, name, activity_type, scope_type, scope_id, rule_json, start_time, end_time, quota_total, quota_used, status) VALUES
 (1,1,'满50减10券','COUPON','TENANT',1,'{"couponType":"FIXED","thresholdAmount":50.00,"discountAmount":10.00,"discountRate":1.00,"validType":"DAYS_AFTER_GRANT","validDays":30,"perMemberLimit":2}','2026-01-01 00:00:00','2027-12-31 23:59:59',10000,1,'ENABLED'),
 (2,1,'新客无门槛5元券','COUPON','TENANT',1,'{"couponType":"NO_THRESHOLD","thresholdAmount":0.00,"discountAmount":5.00,"discountRate":1.00,"validType":"DAYS_AFTER_GRANT","validDays":7,"perMemberLimit":1}','2026-01-01 00:00:00','2027-12-31 23:59:59',5000,0,'ENABLED'),
 (3,1,'酸梅汤8折券','COUPON','STORE',101,'{"couponType":"PERCENT","thresholdAmount":0.00,"discountAmount":0.00,"discountRate":0.80,"validType":"FIXED","fixedFrom":"2026-01-01 00:00:00","fixedTo":"2027-12-31 23:59:59","perMemberLimit":1}','2026-01-01 00:00:00','2027-12-31 23:59:59',1000,0,'ENABLED'),
 (4,1,'全连锁满60减10','ORDER_FULL_REDUCE','TENANT',1,'{"thresholdAmount":60,"reduceAmount":10}','2026-12-01 00:00:00','2027-01-31 23:59:59',0,0,'ENABLED'),
 (5,1,'牛肉面活动价25','ITEM_SPECIAL_PRICE','TENANT',1,'{}','2026-12-01 00:00:00','2027-01-31 23:59:59',0,0,'ENABLED'),
 (6,1,'注册新人有礼','NEW_MEMBER_GIFT','TENANT',1,'{"triggerEvent":"REGISTER","oncePerMember":true,"rewards":[{"type":"COUPON","activityId":2,"qty":1},{"type":"POINT","points":50}]}','2026-01-01 00:00:00','2027-12-31 23:59:59',0,0,'ENABLED'),
 (7,1,'支付有礼送积分','ORDER_REWARD','TENANT',1,'{"triggerEvent":"PAY_SUCCESS","pointsPerYuan":1,"growthPerYuan":1}','2026-12-01 00:00:00','2027-12-31 23:59:59',0,0,'ENABLED'),
 (8,1,'精准营销·沉睡唤醒发券','COUPON_DIRECTED','TENANT',1,'{"segmentId":1,"couponActivityId":1,"qty":1,"channel":"SITE","skipGranted":true,"scheduleTime":"2026-12-20 10:00:00"}','2026-12-15 00:00:00','2026-12-31 23:59:59',0,0,'DRAFT'),
 (9,1,'充100送20（固定档）','TOPUP_FIXED_GIFT','TENANT',1,'{"tiers":[{"payAmount":100.00,"giftAmount":20.00,"giftPoints":0,"giftCoupons":[]},{"payAmount":500.00,"giftAmount":120.00,"giftPoints":0,"giftCoupons":[{"activityId":2,"qty":1}]}]}','2026-01-01 00:00:00','2027-12-31 23:59:59',0,0,'ENABLED'),
 (10,1,'积分商城','POINTS_MALL','TENANT',1,'{}','2026-01-01 00:00:00','2027-12-31 23:59:59',0,0,'ENABLED'),
 (11,1,'开卡有礼','OPEN_CARD_GIFT','TENANT',1,'{"triggerEvent":"OPEN_CARD","oncePerMember":true,"rewards":[{"type":"COUPON","activityId":1,"qty":1},{"type":"POINT","points":30}]}','2026-01-01 00:00:00','2027-12-31 23:59:59',0,0,'ENABLED'),
 (12,1,'入会礼','JOIN_MEMBER_GIFT','TENANT',1,'{"triggerEvent":"JOIN_MEMBER","oncePerMember":true,"rewards":[{"type":"POINT","points":20},{"type":"GROWTH","growth":10}]}','2026-01-01 00:00:00','2027-12-31 23:59:59',0,0,'ENABLED');

INSERT INTO mkt_activity_item (tenant_id, activity_id, item_type, item_id, activity_price) VALUES (1,5,'PRODUCT',501,25.00);
INSERT INTO mkt_activity_item (tenant_id, activity_id, item_type, item_id, ref_type, points_price, stock_total, stock_left, per_limit) VALUES (1,10,'POINTS_ITEM',1,'COUPON',500,100,100,1);

INSERT INTO mkt_coupon_instance (id, tenant_id, activity_id, code, member_id, name, coupon_type, threshold_amount, discount_amount, discount_rate, scope_type, scope_id, valid_from, valid_to, status, grant_type) VALUES
 (3001,1,1,'CPN202612150001',1001,'满50减10券','FIXED',50.00,10.00,1.00,'TENANT',1,'2026-12-01 00:00:00','2027-12-31 23:59:59','UNUSED','MANUAL');
INSERT INTO mkt_coupon_grant_log (tenant_id, activity_id, member_id, instance_id, grant_type, biz_no, operator_id) VALUES (1,1,1001,3001,'MANUAL','SEED-3001',1);

-- 种子显式写主键后重置自增起点
ALTER TABLE mkt_activity ALTER COLUMN id RESTART WITH 100;
ALTER TABLE mkt_activity_item ALTER COLUMN id RESTART WITH 100;
ALTER TABLE mkt_activity_sku ALTER COLUMN id RESTART WITH 100;
ALTER TABLE mkt_activity_join ALTER COLUMN id RESTART WITH 100;
ALTER TABLE mkt_coupon_instance ALTER COLUMN id RESTART WITH 4000;
ALTER TABLE mkt_coupon_grant_log ALTER COLUMN id RESTART WITH 100;
ALTER TABLE mkt_reward_record ALTER COLUMN id RESTART WITH 100;
ALTER TABLE mkt_points_exchange ALTER COLUMN id RESTART WITH 100;
