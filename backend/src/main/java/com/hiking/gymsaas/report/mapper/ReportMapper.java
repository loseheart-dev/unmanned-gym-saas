package com.hiking.gymsaas.report.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 报表聚合读取：按 UTC 时间区间查询，商家/门店隔离由参数显式绑定。
 * 现金均为 Mock；报表不在读取时修改业务数据。
 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface ReportMapper {

    @Select("SELECT COUNT(*) FROM store WHERE id = #{storeId} AND merchant_id = #{merchantId}")
    long storeExists(@Param("merchantId") long merchantId, @Param("storeId") long storeId);

    /** 去重付款业务单：预约单（含超时款归到末段预约单）∪ 购卡单；门店范围与其他指标一致。 */
    @Select("SELECT COUNT(*) FROM (SELECT p.order_id AS ref_id FROM payment_record p "
            + "WHERE p.merchant_id = #{merchantId} AND p.status = 'SUCCEEDED' AND p.kind = 'RECEIPT' "
            + "AND p.order_id IS NOT NULL AND p.completed_at >= #{from} AND p.completed_at < #{to} "
            + "AND p.order_id IN (SELECT o.id FROM booking_order o WHERE o.merchant_id = #{merchantId} "
            + "AND (#{storeId} IS NULL OR o.store_id = #{storeId})) "
            + "UNION SELECT v.last_order_id FROM payment_record p JOIN visit_session v ON v.id = p.visit_id "
            + "WHERE p.merchant_id = #{merchantId} AND p.status = 'SUCCEEDED' AND p.kind = 'RECEIPT' "
            + "AND p.completed_at >= #{from} AND p.completed_at < #{to} AND v.last_order_id IS NOT NULL "
            + "AND (#{storeId} IS NULL OR v.store_id = #{storeId})) t")
    long payingOrderUnion(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM store WHERE merchant_id = #{merchantId} AND status <> 'DISABLED' "
            + "AND (#{storeId} IS NULL OR id = #{storeId})")
    long storeCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM visit_session WHERE merchant_id = #{merchantId} AND status = 'IN_STORE' "
            + "AND (#{storeId} IS NULL OR store_id = #{storeId})")
    long inStoreCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM store s WHERE s.merchant_id = #{merchantId} "
            + "AND (#{storeId} IS NULL OR s.id = #{storeId}) AND NOT EXISTS (SELECT 1 FROM device d "
            + "WHERE d.store_id = s.id AND d.device_type = 'ACCESS' AND d.direction = 'ENTRY' "
            + "AND d.status = 'ACTIVE' AND d.online_status = 'ONLINE')")
    long unknownOccupancyStoreCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM review_task WHERE merchant_id = #{merchantId} "
            + "AND status IN ('OPEN','PROCESSING') AND (#{storeId} IS NULL OR store_id = #{storeId})")
    long openReviewCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    /** 全商家口径（含购卡款；购卡无门店）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN kind='RECEIPT' THEN amount_cent ELSE 0 END),0) receipt, "
            + "COALESCE(SUM(CASE WHEN kind='REFUND' THEN amount_cent ELSE 0 END),0) refund, "
            + "COALESCE(SUM(CASE WHEN kind='RECEIPT' AND order_id IS NOT NULL THEN amount_cent ELSE 0 END),0) booking_receipt, "
            + "COALESCE(SUM(CASE WHEN kind='RECEIPT' AND member_card_id IS NOT NULL THEN amount_cent ELSE 0 END),0) card_receipt, "
            + "COALESCE(SUM(CASE WHEN kind='RECEIPT' AND visit_id IS NOT NULL THEN amount_cent ELSE 0 END),0) overtime_receipt "
            + "FROM payment_record WHERE merchant_id = #{merchantId} AND status = 'SUCCEEDED' "
            + "AND completed_at >= #{from} AND completed_at < #{to}")
    Map<String, Object> paymentSummaryAll(@Param("merchantId") long merchantId, @Param("from") LocalDateTime from,
                                          @Param("to") LocalDateTime to);

    /** 门店口径（购卡款无门店归属，排除）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN p.kind='RECEIPT' THEN p.amount_cent ELSE 0 END),0) receipt, "
            + "COALESCE(SUM(CASE WHEN p.kind='REFUND' THEN p.amount_cent ELSE 0 END),0) refund, "
            + "COALESCE(SUM(CASE WHEN p.kind='RECEIPT' AND p.order_id IS NOT NULL THEN p.amount_cent ELSE 0 END),0) booking_receipt, "
            + "0 card_receipt, "
            + "COALESCE(SUM(CASE WHEN p.kind='RECEIPT' AND p.visit_id IS NOT NULL THEN p.amount_cent ELSE 0 END),0) overtime_receipt "
            + "FROM payment_record p WHERE p.merchant_id = #{merchantId} AND p.status = 'SUCCEEDED' "
            + "AND p.completed_at >= #{from} AND p.completed_at < #{to} "
            + "AND (p.order_id IN (SELECT o.id FROM booking_order o WHERE o.store_id = #{storeId}) "
            + "OR p.visit_id IN (SELECT v.id FROM visit_session v WHERE v.store_id = #{storeId}))")
    Map<String, Object> paymentSummaryStore(@Param("merchantId") long merchantId, @Param("storeId") long storeId,
                                            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM booking_order WHERE merchant_id = #{merchantId} "
            + "AND created_at >= #{from} AND created_at < #{to} AND (#{storeId} IS NULL OR store_id = #{storeId})")
    long createdOrderCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                           @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(DISTINCT order_id) FROM payment_record WHERE merchant_id = #{merchantId} "
            + "AND status = 'SUCCEEDED' AND kind = 'RECEIPT' AND order_id IS NOT NULL "
            + "AND completed_at >= #{from} AND completed_at < #{to}")
    long payingOrders(@Param("merchantId") long merchantId, @Param("from") LocalDateTime from,
                      @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(DISTINCT member_card_id) FROM payment_record WHERE merchant_id = #{merchantId} "
            + "AND status = 'SUCCEEDED' AND kind = 'RECEIPT' AND member_card_id IS NOT NULL "
            + "AND completed_at >= #{from} AND completed_at < #{to}")
    long payingCards(@Param("merchantId") long merchantId, @Param("from") LocalDateTime from,
                     @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(DISTINCT v.last_order_id) FROM payment_record p JOIN visit_session v ON v.id = p.visit_id "
            + "WHERE p.merchant_id = #{merchantId} AND p.status = 'SUCCEEDED' AND p.kind = 'RECEIPT' "
            + "AND p.completed_at >= #{from} AND p.completed_at < #{to} AND v.last_order_id IS NOT NULL")
    long payingOvertimeOrders(@Param("merchantId") long merchantId, @Param("from") LocalDateTime from,
                              @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(DISTINCT user_id) entered, COUNT(*) visits, "
            + "COALESCE(SUM(CASE WHEN exit_at IS NULL THEN 1 ELSE 0 END),0) open_visits, "
            + "COALESCE(SUM(TIMESTAMPDIFF(MINUTE, GREATEST(entry_at, #{from}), "
            + "LEAST(COALESCE(exit_at, #{to}), #{to}))),0) used_minutes "
            + "FROM visit_session WHERE merchant_id = #{merchantId} AND entry_at < #{to} "
            + "AND (exit_at IS NULL OR exit_at > #{from}) AND (#{storeId} IS NULL OR store_id = #{storeId})")
    Map<String, Object> visitStats(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                                   @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM (SELECT user_id, MIN(entry_at) first_entry FROM visit_session "
            + "WHERE merchant_id = #{merchantId} AND (#{storeId} IS NULL OR store_id = #{storeId}) "
            + "GROUP BY user_id) t WHERE t.first_entry >= #{from} AND t.first_entry < #{to}")
    long newCustomerCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM booking_order WHERE merchant_id = #{merchantId} AND status = 'NO_SHOW' "
            + "AND start_at >= #{from} AND start_at < #{to} AND (#{storeId} IS NULL OR store_id = #{storeId})")
    long noShowCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                     @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(DISTINCT v.id) FROM visit_session v WHERE v.merchant_id = #{merchantId} "
            + "AND v.entry_at < #{to} AND (v.exit_at IS NULL OR v.exit_at > #{from}) "
            + "AND v.authorized_end_at < COALESCE(v.exit_at, UTC_TIMESTAMP(3)) "
            + "AND (#{storeId} IS NULL OR v.store_id = #{storeId})")
    long overdueVisitCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                           @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM review_task WHERE merchant_id = #{merchantId} "
            + "AND category = #{category} AND resolved_at >= #{from} AND resolved_at < #{to}")
    long resolvedCategoryCount(@Param("merchantId") long merchantId, @Param("category") String category,
                               @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM review_task WHERE merchant_id = #{merchantId} "
            + "AND category = #{category} AND created_at >= #{from} AND created_at < #{to}")
    long createdCategoryCount(@Param("merchantId") long merchantId, @Param("category") String category,
                              @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM device_event e JOIN device d ON d.id = e.device_id "
            + "WHERE e.merchant_id = #{merchantId} AND e.event_type = 'LOW_BATTERY' "
            + "AND e.occurred_at >= #{from} AND e.occurred_at < #{to} "
            + "AND (#{storeId} IS NULL OR d.store_id = #{storeId})")
    long lowBatteryCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                         @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT entry_at, exit_at FROM visit_session WHERE merchant_id = #{merchantId} AND store_id = #{storeId} "
            + "AND entry_at < #{to} AND (exit_at IS NULL OR exit_at > #{from}) ORDER BY entry_at")
    List<Map<String, Object>> trafficVisits(@Param("merchantId") long merchantId, @Param("storeId") long storeId,
                                            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT id, provider FROM device WHERE merchant_id = #{merchantId} "
            + "AND (#{storeId} IS NULL OR store_id = #{storeId}) ORDER BY id")
    List<Map<String, Object>> devices(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM device_event WHERE device_id = #{deviceId} AND event_type = #{eventType} "
            + "AND occurred_at >= #{from} AND occurred_at < #{to}")
    long deviceEventCount(@Param("deviceId") long deviceId, @Param("eventType") String eventType,
                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM device_operation WHERE device_id = #{deviceId} AND status = #{status} "
            + "AND created_at >= #{from} AND created_at < #{to}")
    long deviceOperationCount(@Param("deviceId") long deviceId, @Param("status") String status,
                              @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
