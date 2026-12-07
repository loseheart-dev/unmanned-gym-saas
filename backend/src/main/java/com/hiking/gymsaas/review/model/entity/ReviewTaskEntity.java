package com.hiking.gymsaas.review.model.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 异常待办与人工复核；对应 review_task，不直接充当接口 DTO。 */
@Getter
@Setter
@TableName(value = "review_task", autoResultMap = true)
public class ReviewTaskEntity {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField(value = "merchant_id")
    private Long merchantId;

    @TableField(value = "store_id")
    private Long storeId;

    @TableField(value = "user_id")
    private Long userId;

    @TableField(value = "order_id")
    private Long orderId;

    @TableField(value = "visit_id")
    private Long visitId;

    @TableField(value = "member_card_id")
    private Long memberCardId;

    @TableField(value = "category")
    private String category;

    @TableField(value = "business_key")
    private String businessKey;

    @TableField(value = "status")
    private String status;

    @TableField(value = "evidence", typeHandler = JacksonTypeHandler.class)
    private JsonNode evidence;

    @TableField(value = "resolution")
    private String resolution;

    @TableField(value = "resolved_by")
    private Long resolvedBy;

    @TableField(value = "assignee_admin_id")
    private Long assigneeAdminId;

    @TableField(value = "resolved_at")
    private LocalDateTime resolvedAt;

    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    @TableField(value = "updated_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
