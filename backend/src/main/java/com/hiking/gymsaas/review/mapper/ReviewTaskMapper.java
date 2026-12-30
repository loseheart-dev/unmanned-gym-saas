package com.hiking.gymsaas.review.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.hiking.gymsaas.review.model.entity.ReviewTaskEntity;
import java.time.LocalDateTime;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 异常待办读写：商家隔离显式绑定 merchant_id，复核动作带 updated_at 乐观锁。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface ReviewTaskMapper extends BaseMapper<ReviewTaskEntity> {

    @Select("SELECT * FROM review_task WHERE id = #{id} AND merchant_id = #{merchantId}")
    @Results(id = "taskRow", value = @Result(column = "evidence", property = "evidence",
            typeHandler = JacksonTypeHandler.class))
    ReviewTaskEntity task(@Param("id") long id, @Param("merchantId") long merchantId);

    @Select("SELECT * FROM review_task WHERE id=#{id} AND merchant_id=#{merchantId} FOR UPDATE")
    @ResultMap("taskRow")
    ReviewTaskEntity lockForAction(long id,long merchantId);

    @Select("SELECT version FROM visit_settlement WHERE visit_id = #{visitId}")
    Long settlementVersion(long visitId);

    @Update("UPDATE review_task SET status = 'PROCESSING', assignee_admin_id=#{actor}, updated_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND status = 'OPEN' "
            + "AND updated_at = #{expected}")
    int startProcessing(@Param("actor") long actor, @Param("id") long id, @Param("merchantId") long merchantId,
                        @Param("expected") LocalDateTime expected, @Param("now") LocalDateTime now);

    @Update("UPDATE review_task SET status = 'RESOLVED', resolution = #{resolution}, "
            + "resolved_by = #{adminId}, resolved_at = #{now}, updated_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND status IN ('OPEN','PROCESSING') "
            + "AND updated_at = #{expected}")
    int resolve(@Param("id") long id, @Param("merchantId") long merchantId,
                @Param("expected") LocalDateTime expected, @Param("adminId") long adminId,
                @Param("resolution") String resolution, @Param("now") LocalDateTime now);

    @Update("UPDATE review_task SET evidence = CAST(#{evidence} AS JSONB), updated_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId}")
    int updateEvidence(@Param("id") long id, @Param("merchantId") long merchantId,
                       @Param("evidence") String evidence, @Param("now") LocalDateTime now);

    /** 14.7：未决/未知撤权与开门命令仍然存在时不得关闭待办。 */
    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM device_operation WHERE merchant_id = #{merchantId} "
            + "AND status IN ('PENDING','RUNNING','UNKNOWN') "
            + "AND (order_id = #{orderId} OR visit_id = #{visitId} OR "
            + "(CAST(#{orderId} AS text) IS NULL AND CAST(#{visitId} AS text) IS NULL AND user_id = #{userId})) FOR UPDATE) locked_rows")
    long pendingDependencies(@Param("merchantId") long merchantId, @Param("orderId") Long orderId,
                             @Param("visitId") Long visitId, @Param("userId") Long userId);

    /** 14.7：卡退款仍在处理中时不得关闭退款待办。 */
    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM member_card WHERE merchant_id = #{merchantId} "
            + "AND id = #{cardId} AND status = 'REFUND_PENDING' FOR UPDATE) locked_rows")
    long cardRefundPending(@Param("merchantId") long merchantId, @Param("cardId") long cardId);

    /** 14.7：人脸资料删除仍在处理中时不得关闭删除待办。 */
    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM face_profile WHERE merchant_id = #{merchantId} "
            + "AND user_id = #{userId} AND status = 'DELETE_PENDING' FOR UPDATE) locked_rows")
    long faceDeletePending(@Param("merchantId") long merchantId, @Param("userId") long userId);

    /** 14.7：在场核验类待办在顾客仍 IN_STORE 时不得关闭。 */
    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM visit_session WHERE merchant_id = #{merchantId} "
            + "AND id = #{visitId} AND (status = 'IN_STORE' OR (exit_source='CAMERA_INFERRED' AND review_required)) FOR UPDATE) locked_rows")
    long visitInStore(@Param("merchantId") long merchantId, @Param("visitId") long visitId);

    @Select("SELECT id, merchant_id, store_id, device_id, processing_status FROM device_event "
            + "WHERE id = #{eventId}")
    Map<String, Object> event(long eventId);

    @Update("UPDATE device_event SET matched_user_id = #{userId}, matched_order_id = #{orderId}, "
            + "processing_status = 'PROCESSED', error_message = #{note}, processed_at = #{now}, updated_at = #{now} "
            + "WHERE id = #{eventId} AND merchant_id = #{merchantId}")
    int associateEvent(@Param("eventId") long eventId, @Param("merchantId") long merchantId,
                       @Param("userId") long userId, @Param("orderId") long orderId,
                       @Param("note") String note, @Param("now") LocalDateTime now);
}
