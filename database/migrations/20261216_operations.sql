-- 仅供旧版 MySQL 库升级使用。PostgreSQL 初始结构已在 schema.sql 中包含这些表和列。
CREATE TABLE staff_role (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  merchant_id BIGINT NOT NULL,
  name VARCHAR(40) NOT NULL,
  permissions JSON NOT NULL,
  version BIGINT NOT NULL DEFAULT 1,
  UNIQUE KEY (merchant_id,id),
  UNIQUE KEY (merchant_id,name),
  FOREIGN KEY (merchant_id) REFERENCES merchant(id)
);
ALTER TABLE admin_user ADD COLUMN removed_at DATETIME(3),
  ADD COLUMN custom_role_id BIGINT, ADD COLUMN store_scope JSON,
  ADD FOREIGN KEY (merchant_id,custom_role_id) REFERENCES staff_role(merchant_id,id);
ALTER TABLE store ADD COLUMN service_phone VARCHAR(24);
ALTER TABLE review_task ADD UNIQUE KEY uk_task_m (merchant_id,id),
  ADD FOREIGN KEY (merchant_id,assignee_admin_id) REFERENCES admin_user(merchant_id,id);
CREATE TABLE service_case (
  task_id BIGINT PRIMARY KEY,
  merchant_id BIGINT NOT NULL,
  description VARCHAR(500) NOT NULL,
  payment_id BIGINT,
  photo MEDIUMBLOB,
  FOREIGN KEY (merchant_id,task_id) REFERENCES review_task(merchant_id,id),
  FOREIGN KEY (payment_id) REFERENCES payment_record(id)
);
CREATE TABLE task_history (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  merchant_id BIGINT NOT NULL,
  task_id BIGINT NOT NULL,
  actor_id BIGINT,
  action_name VARCHAR(60) NOT NULL,
  content VARCHAR(500) NOT NULL,
  visible BOOLEAN NOT NULL DEFAULT FALSE,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  FOREIGN KEY (merchant_id,task_id) REFERENCES review_task(merchant_id,id),
  FOREIGN KEY (merchant_id,actor_id) REFERENCES admin_user(merchant_id,id)
);
CREATE TABLE member_message (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  merchant_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  author_id BIGINT NOT NULL,
  title VARCHAR(60) NOT NULL,
  content VARCHAR(500) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  FOREIGN KEY (merchant_id,user_id) REFERENCES merchant_customer(merchant_id,user_id),
  FOREIGN KEY (merchant_id,store_id) REFERENCES store(merchant_id,id),
  FOREIGN KEY (merchant_id,author_id) REFERENCES admin_user(merchant_id,id)
);
CREATE TABLE message_read (
  user_id BIGINT NOT NULL,
  message_key VARCHAR(80) NOT NULL,
  PRIMARY KEY (user_id,message_key),
  FOREIGN KEY (user_id) REFERENCES customer_user(id)
);
ALTER TABLE booking_order ADD UNIQUE KEY uk_booking_m (merchant_id,id), ADD COLUMN manual_cancel BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE merchant_credit_event (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  merchant_id BIGINT NOT NULL,
  order_id BIGINT NOT NULL,
  business_key VARCHAR(96) NOT NULL,
  type VARCHAR(32) NOT NULL,
  score_delta INT NOT NULL,
  reversal_of_id BIGINT,
  reason VARCHAR(255) NOT NULL,
  occurred_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY (merchant_id,id),
  UNIQUE KEY (merchant_id,business_key),
  UNIQUE KEY (merchant_id,reversal_of_id),
  FOREIGN KEY (merchant_id,order_id) REFERENCES booking_order(merchant_id,id),
  FOREIGN KEY (merchant_id,reversal_of_id) REFERENCES merchant_credit_event(merchant_id,id),
  CHECK ((type='MERCHANT_CANCELLATION' AND score_delta=-2 AND reversal_of_id IS NULL)
      OR (type='REVERSAL' AND score_delta=2 AND reversal_of_id IS NOT NULL))
);
