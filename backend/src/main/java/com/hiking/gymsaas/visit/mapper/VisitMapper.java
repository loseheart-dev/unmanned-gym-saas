package com.hiking.gymsaas.visit.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import com.hiking.gymsaas.visit.model.entity.VisitSession;
import com.hiking.gymsaas.visit.model.entity.VisitSettlement;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 到店/结算读写：顾客无"当前商家"上下文，显式忽略租户改写；
 * 每条 SQL 绑定已验证的 user_id / store_id / merchant_id 归属。
 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface VisitMapper extends BaseMapper<VisitSession> {

    /** 锁内当前时间（DB UTC），统一账单预估/确认时间基准。 */
    @Select("SELECT UTC_TIMESTAMP(3)")
    LocalDateTime lockedNow();

    @Select("SELECT * FROM visit_session WHERE id = #{id} FOR UPDATE")
    VisitSession lockVisit(long id);

    @Select("SELECT * FROM visit_session WHERE user_id = #{userId} AND store_id = #{storeId} "
            + "AND status = 'IN_STORE' FOR UPDATE")
    VisitSession lockActiveVisit(@Param("userId") long userId, @Param("storeId") long storeId);

    @Select("SELECT * FROM visit_session WHERE id = #{id}")
    VisitSession visit(long id);

    @Select("SELECT * FROM visit_settlement WHERE visit_id = #{visitId} FOR UPDATE")
    @Results(id = "settlementRow", value = @Result(column = "calculation_snapshot", property = "calculationSnapshot",
            typeHandler = JacksonTypeHandler.class))
    VisitSettlement lockSettlement(long visitId);

    @Select("SELECT * FROM visit_settlement WHERE visit_id = #{visitId}")
    @ResultMap("settlementRow")
    VisitSettlement settlement(long visitId);

    /** 本次到店超时净已付（RECEIPT - REFUND，仅 SUCCEEDED）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN kind = 'RECEIPT' THEN amount_cent ELSE -amount_cent END),0) "
            + "FROM payment_record WHERE visit_id = #{visitId} AND status = 'SUCCEEDED'")
    long netPaidForVisit(long visitId);

    /** 关联订单成功净预约费（仅展示，不参与超时计算）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN kind = 'RECEIPT' THEN amount_cent ELSE -amount_cent END),0) "
            + "FROM payment_record WHERE order_id = #{orderId} AND status = 'SUCCEEDED'")
    long basePaidForOrder(long orderId);
    /** 9.10 调整前必须核实本商家、本次到店的复核待办。 */
    @Select("SELECT id, merchant_id, store_id, user_id, visit_id, category, status, resolution, resolved_by "
            + "FROM review_task WHERE id = #{taskId} AND merchant_id = #{merchantId}")
    java.util.Map<String, Object> reviewTask(@Param("taskId") long taskId, @Param("merchantId") long merchantId);

    @Update("UPDATE visit_session SET review_required = 0 WHERE id = #{visitId}")
    int clearReview(long visitId);

    @Update("UPDATE review_task SET status = 'RESOLVED', resolution = #{resolution}, resolved_by = #{adminId}, "
            + "resolved_at = #{now} WHERE id = #{taskId} AND merchant_id = #{merchantId}")
    int resolveReviewTask(@Param("taskId") long taskId, @Param("merchantId") long merchantId,
                          @Param("adminId") long adminId, @Param("resolution") String resolution,
                          @Param("now") LocalDateTime now);
    /** 8.4 确认入场后订单进入使用中（提前入场也按实际使用记录）。 */
    @Update("UPDATE booking_order SET status = 'IN_USE' WHERE id = #{id} AND status = 'RESERVED'")
    int markOrderInUse(long id);

    /** 本次到店实际已使用的订单（不提前包含未来段）。 */
    @Select("SELECT id FROM booking_order WHERE user_id = #{userId} AND store_id = #{storeId} "
            + "AND start_at < #{cutoff} AND status IN ('IN_USE','FINISHED') ORDER BY start_at, id")
    List<Long> usedOrderIds(@Param("userId") long userId, @Param("storeId") long storeId,
                            @Param("cutoff") LocalDateTime cutoff);

    /** 结束时需要置为 FINISHED 的已开始订单（含本次到店期间应消费的连续段）。 */
    @Select("SELECT id FROM booking_order WHERE user_id = #{userId} AND store_id = #{storeId} "
            + "AND (status = 'IN_USE' OR (status = 'RESERVED' AND start_at < #{exitAt})) ORDER BY start_at, id")
    List<Long> ordersToFinish(@Param("userId") long userId, @Param("storeId") long storeId,
                              @Param("exitAt") LocalDateTime exitAt);

    @Update("UPDATE booking_order SET status = 'FINISHED', capacity_held = 0 "
            + "WHERE id = #{id} AND status IN ('RESERVED','IN_USE')")
    int finishOrder(long id);

    @Update("UPDATE visit_session SET status = 'LEFT', exit_at = #{exitAt}, exit_source = #{source}, "
            + "review_required = #{reviewRequired} WHERE id = #{id} AND status = 'IN_STORE'")
    int leave(@Param("id") long id, @Param("exitAt") LocalDateTime exitAt, @Param("source") String source,
              @Param("reviewRequired") boolean reviewRequired);

    @Update("UPDATE visit_session SET last_order_id = #{orderId}, authorized_end_at = #{authorizedEndAt} "
            + "WHERE id = #{id}")
    int extendWindow(@Param("id") long id, @Param("orderId") long orderId,
                     @Param("authorizedEndAt") LocalDateTime authorizedEndAt);
}
