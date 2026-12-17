package com.hiking.gymsaas.account.model.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 全局顾客；对应 customer_user，不直接充当接口DTO。 */
@Getter
@Setter
@TableName(value = "customer_user", autoResultMap = true)
public class CustomerUser {

    @JsonSerialize(using = ToStringSerializer.class)
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField(value = "wx_app_id")
    private String wxAppId;

    @JsonIgnore
    @TableField(value = "openid")
    private String openid;

    @TableField(value = "nickname")
    private String nickname;

    @JsonIgnore
    @TableField(value = "avatar_data")
    private String avatarData;

    @TableField(value = "profile_skipped")
    private Boolean profileSkipped;

    @JsonIgnore
    @TableField(value = "phone_ciphertext")
    private String phoneCiphertext;

    @TableField(value = "phone_verified_at")
    private LocalDateTime phoneVerifiedAt;

    @TableField(value = "token_version")
    private Long tokenVersion;

    @TableField(value = "status")
    private String status;

    // 由数据库UTC会话生成，避免应用时间覆盖事实创建/更新时间。
    @TableField(value = "created_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    // 由数据库UTC会话生成，避免应用时间覆盖事实创建/更新时间。
    @TableField(value = "updated_at", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
