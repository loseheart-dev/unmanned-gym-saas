-- §20.8 按快照复核结算 / §20.11 后台人工取消所需 DDL（本轮）
-- 同一次到店可按版本作废订单关联，并由结算修订追溯
ALTER TABLE `visit_order`
    ADD COLUMN `voided_at` DATETIME(3) NULL COMMENT '作废时间；有效关联为空' AFTER `used_to`,
    ADD COLUMN `voided_by_revision_id` BIGINT NULL COMMENT '作废来源结算修订' AFTER `voided_at`;

ALTER TABLE `visit_order` DROP INDEX `uk_visit_order_once`;
ALTER TABLE `visit_order`
    ADD COLUMN `active_order_id` BIGINT GENERATED ALWAYS AS (IF(`voided_at` IS NULL, `order_id`, NULL)) STORED
        COMMENT '有效关联订单；作废后为空' AFTER `voided_by_revision_id`,
    ADD UNIQUE KEY `uk_visit_order_active` (`active_order_id`),
    ADD CONSTRAINT `fk_visit_order_void` FOREIGN KEY (`voided_by_revision_id`) REFERENCES `settlement_revision` (`id`)
        ON DELETE RESTRICT ON UPDATE RESTRICT;

-- §20.8 复核责任归属：空值归人工队列
ALTER TABLE `review_task`
    ADD COLUMN `assignee_admin_id` BIGINT NULL COMMENT '当前处理员工；空值人工队列' AFTER `resolved_at`,
    ADD CONSTRAINT `fk_review_task_assignee` FOREIGN KEY (`merchant_id`, `assignee_admin_id`)
        REFERENCES `admin_user` (`merchant_id`, `id`) ON DELETE RESTRICT ON UPDATE RESTRICT;
