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

    @Select("SELECT version FROM visit_settlement WHERE visit_id = #{visitId}")
    Long settlementVersion(long visitId);

    @Update("UPDATE review_task SET status = 'PROCESSING', updated_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND status = 'OPEN' "
            + "AND updated_at = #{expected}")
    int startProcessing(@Param("id") long id, @Param("merchantId") long merchantId,
                        @Param("expected") LocalDateTime expected, @Param("now") LocalDateTime now);

    @Update("UPDATE review_task SET status = 'RESOLVED', resolution = #{resolution}, "
            + "resolved_by = #{adminId}, resolved_at = #{now}, updated_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND status IN ('OPEN','PROCESSING') "
            + "AND updated_at = #{expected}")
    int resolve(@Param("id") long id, @Param("merchantId") long merchantId,
                @Param("expected") LocalDateTime expected, @Param("adminId") long adminId,
                @Param("resolution") String resolution, @Param("now") LocalDateTime now);

    @Update("UPDATE review_task SET evidence = CAST(#{evidence} AS JSON), updated_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId}")
    int updateEvidence(@Param("id") long id, @Param("merchantId") long merchantId,
                       @Param("evidence") String evidence, @Param("now") LocalDateTime now);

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
