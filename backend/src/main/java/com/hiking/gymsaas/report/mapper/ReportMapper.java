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
            + "AND (CAST(#{storeId} AS text) IS NULL OR o.store_id = #{storeId})) "
            + "UNION SELECT v.last_order_id FROM payment_record p JOIN visit_session v ON v.id = p.visit_id "
            + "WHERE p.merchant_id = #{merchantId} AND p.status = 'SUCCEEDED' AND p.kind = 'RECEIPT' "
            + "AND p.completed_at >= #{from} AND p.completed_at < #{to} AND v.last_order_id IS NOT NULL "
            + "AND (CAST(#{storeId} AS text) IS NULL OR v.store_id = #{storeId})) t")
    long payingOrderUnion(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM store WHERE merchant_id = #{merchantId} AND status <> 'DISABLED' "
            + "AND (CAST(#{storeId} AS text) IS NULL OR id = #{storeId})")
    long storeCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM visit_session WHERE merchant_id = #{merchantId} AND status = 'IN_STORE' "
            + "AND (CAST(#{storeId} AS text) IS NULL OR store_id = #{storeId})")
    long inStoreCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM store s WHERE s.merchant_id = #{merchantId} "
            + "AND (CAST(#{storeId} AS text) IS NULL OR s.id = #{storeId}) AND NOT EXISTS (SELECT 1 FROM device d "
            + "WHERE d.store_id = s.id AND d.device_type IN ('ACCESS','LOCK') AND d.direction = 'ENTRY' "
            + "AND d.status = 'ACTIVE' AND d.online_status = 'ONLINE')")
    long unknownOccupancyStoreCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM review_task WHERE merchant_id = #{merchantId} "
            + "AND status IN ('OPEN','PROCESSING') AND (CAST(#{storeId} AS text) IS NULL OR store_id = #{storeId})")
    long openReviewCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("""
        SELECT p.channel,COALESCE(SUM(p.amount_cent) FILTER(WHERE p.kind='RECEIPT'),0)::bigint receipt_cent,
          COALESCE(SUM(p.amount_cent) FILTER(WHERE p.kind='REFUND'),0)::bigint refund_cent,
          SUM(CASE WHEN p.kind='RECEIPT' THEN p.amount_cent ELSE -p.amount_cent END)::bigint net_receipt_cent
        FROM payment_record p WHERE p.merchant_id=#{merchantId} AND p.status='SUCCEEDED'
          AND p.kind IN ('RECEIPT','REFUND') AND p.completed_at>=#{from} AND p.completed_at<#{to}
          AND (CAST(#{storeId} AS bigint) IS NULL OR EXISTS(SELECT 1 FROM booking_order o
              WHERE o.id=p.order_id AND o.store_id=#{storeId}) OR EXISTS(SELECT 1 FROM visit_session v
              WHERE v.id=p.visit_id AND v.store_id=#{storeId}))
        GROUP BY p.channel ORDER BY p.channel
        """)
    List<com.hiking.gymsaas.report.model.vo.ReportViews.Channel> channels(long merchantId, Long storeId,
            LocalDateTime from,LocalDateTime to);

    @Select("""
        SELECT COUNT(*) FILTER (WHERE event_type='OFFLINE') offline,
            COUNT(*) FILTER (WHERE event_type IN ('HUMAN_ALARM','LOW_BATTERY','DOOR_LEFT_OPEN')) alarms
        FROM device_event WHERE merchant_id=#{merchantId} AND occurred_at>=#{from} AND occurred_at<#{to}
            AND (CAST(#{storeId} AS bigint) IS NULL OR store_id=#{storeId})
        """)
    Map<String,Object> eventTotals(long merchantId,Long storeId,LocalDateTime from,LocalDateTime to);

    /** 全商家口径（含购卡款；购卡无门店）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN kind='RECEIPT' THEN amount_cent ELSE 0 END),0) receipt, "
            + "COALESCE(SUM(CASE WHEN kind='REFUND' THEN amount_cent ELSE 0 END),0) refund, "
            + "COALESCE(SUM(CASE WHEN kind='RECEIPT' AND order_id IS NOT NULL THEN amount_cent ELSE 0 END),0) booking_receipt, "
            + "COALESCE(SUM(CASE WHEN kind='RECEIPT' AND member_card_id IS NOT NULL THEN amount_cent ELSE 0 END),0) card_receipt, "
            + "COALESCE(SUM(CASE WHEN kind='RECEIPT' AND visit_id IS NOT NULL THEN amount_cent ELSE 0 END),0) overtime_receipt, "
            + "STRING_AGG(DISTINCT channel, ',' ORDER BY channel) channels "
            + "FROM payment_record WHERE merchant_id = #{merchantId} AND status = 'SUCCEEDED' "
            + "AND completed_at >= #{from} AND completed_at < #{to}")
    Map<String, Object> paymentSummaryAll(@Param("merchantId") long merchantId, @Param("from") LocalDateTime from,
                                          @Param("to") LocalDateTime to);

    /** 门店口径（购卡款无门店归属，排除）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN p.kind='RECEIPT' THEN p.amount_cent ELSE 0 END),0) receipt, "
            + "COALESCE(SUM(CASE WHEN p.kind='REFUND' THEN p.amount_cent ELSE 0 END),0) refund, "
            + "COALESCE(SUM(CASE WHEN p.kind='RECEIPT' AND p.order_id IS NOT NULL THEN p.amount_cent ELSE 0 END),0) booking_receipt, "
            + "0 card_receipt, "
            + "COALESCE(SUM(CASE WHEN p.kind='RECEIPT' AND p.visit_id IS NOT NULL THEN p.amount_cent ELSE 0 END),0) overtime_receipt, "
            + "STRING_AGG(DISTINCT p.channel, ',' ORDER BY p.channel) channels "
            + "FROM payment_record p WHERE p.merchant_id = #{merchantId} AND p.status = 'SUCCEEDED' "
            + "AND p.completed_at >= #{from} AND p.completed_at < #{to} "
            + "AND (p.order_id IN (SELECT o.id FROM booking_order o WHERE o.store_id = #{storeId}) "
            + "OR p.visit_id IN (SELECT v.id FROM visit_session v WHERE v.store_id = #{storeId}))")
    Map<String, Object> paymentSummaryStore(@Param("merchantId") long merchantId, @Param("storeId") long storeId,
                                            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM booking_order WHERE merchant_id = #{merchantId} "
            + "AND created_at >= #{from} AND created_at < #{to} AND (CAST(#{storeId} AS text) IS NULL OR store_id = #{storeId})")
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
            + "COALESCE(SUM(CASE WHEN (exit_at IS NULL OR exit_at >= #{to}) THEN 1 ELSE 0 END),0) open_visits, "
            + "COALESCE(SUM(TRUNC(EXTRACT(EPOCH FROM (LEAST(COALESCE(exit_at, LOCALTIMESTAMP(3)), #{to}) - GREATEST(entry_at, #{from})))/60)),0) used_minutes "
            + "FROM visit_session WHERE merchant_id = #{merchantId} AND entry_at < #{to} "
            + "AND (exit_at IS NULL OR exit_at > #{from}) AND (CAST(#{storeId} AS text) IS NULL OR store_id = #{storeId})")
    Map<String, Object> visitStats(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                                   @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM (SELECT user_id, MIN(entry_at) first_entry FROM visit_session "
            + "WHERE merchant_id = #{merchantId} AND (CAST(#{storeId} AS text) IS NULL OR store_id = #{storeId}) "
            + "GROUP BY user_id) t WHERE t.first_entry >= #{from} AND t.first_entry < #{to}")
    long newCustomerCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM booking_order WHERE merchant_id = #{merchantId} AND status = 'NO_SHOW' "
            + "AND start_at >= #{from} AND start_at < #{to} AND (CAST(#{storeId} AS text) IS NULL OR store_id = #{storeId})")
    long noShowCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                     @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(DISTINCT v.id) FROM visit_session v LEFT JOIN booking_order o ON o.id=v.last_order_id WHERE v.merchant_id = #{merchantId} "
            + "AND v.entry_at < #{to} AND (v.exit_at IS NULL OR v.exit_at > #{from}) "
            + "AND (v.exit_at IS NULL OR v.exit_at >= #{to}) AND mono_exit_deadline(v.authorized_end_at,o.rule_snapshot) < LEAST(#{to}, LOCALTIMESTAMP(3)) "
            + "AND (CAST(#{storeId} AS text) IS NULL OR v.store_id = #{storeId})")
    long overdueVisitCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                           @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM review_task WHERE merchant_id = #{merchantId} "
            + "AND (CAST(#{storeId} AS bigint) IS NULL OR store_id = #{storeId}) AND (category = #{category} OR (#{category}='INFERRED_DEPARTURE' "
            + "AND category='SUSPECTED_EXIT' AND evidence->>'source'='CAMERA' "
            + "AND (evidence->>'autoExit'='true' OR evidence->'lastReviewAction'->>'action'='DEPARTURE'))) "
            + "AND (CASE WHEN evidence->>'autoExit'='true' THEN created_at ELSE resolved_at END) >= #{from} "
            + "AND (CASE WHEN evidence->>'autoExit'='true' THEN created_at ELSE resolved_at END) < #{to}")
    long resolvedCategoryCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId, @Param("category") String category,
                               @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM review_task WHERE merchant_id = #{merchantId} "
            + "AND (CAST(#{storeId} AS bigint) IS NULL OR store_id = #{storeId}) AND category = #{category} AND created_at >= #{from} AND created_at < #{to}")
    long createdCategoryCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId, @Param("category") String category,
                              @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM device_event e JOIN device d ON d.id = e.device_id "
            + "WHERE e.merchant_id = #{merchantId} AND e.event_type = 'LOW_BATTERY' "
            + "AND e.occurred_at >= #{from} AND e.occurred_at < #{to} "
            + "AND (CAST(#{storeId} AS text) IS NULL OR d.store_id = #{storeId})")
    long lowBatteryCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                         @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT entry_at, exit_at FROM visit_session WHERE merchant_id = #{merchantId} AND store_id = #{storeId} "
            + "AND entry_at < #{to} AND (exit_at IS NULL OR exit_at > #{from}) ORDER BY entry_at")
    List<Map<String, Object>> trafficVisits(@Param("merchantId") long merchantId, @Param("storeId") long storeId,
                                            @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT id, provider FROM device WHERE merchant_id = #{merchantId} "
            + "AND (CAST(#{storeId} AS text) IS NULL OR store_id = #{storeId}) ORDER BY id")
    List<Map<String, Object>> devices(@Param("merchantId") long merchantId, @Param("storeId") Long storeId);

    @Select("SELECT COUNT(*) FROM device_event WHERE device_id = #{deviceId} AND event_type = #{eventType} "
            + "AND occurred_at >= #{from} AND occurred_at < #{to}")
    long deviceEventCount(@Param("deviceId") long deviceId, @Param("eventType") String eventType,
                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("SELECT COUNT(*) FROM device_operation WHERE device_id = #{deviceId} AND action='OPEN' AND status = #{status} "
            + "AND created_at >= #{from} AND created_at < #{to}")
    long deviceOperationCount(@Param("deviceId") long deviceId, @Param("status") String status,
                              @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Select("""
        SELECT COUNT(DISTINCT user_id) FROM booking_order WHERE merchant_id=#{merchantId} AND status='NO_SHOW'
          AND start_at>=#{from} AND start_at<#{to} AND (CAST(#{storeId} AS bigint) IS NULL OR store_id=#{storeId})
        """)
    long noShowCustomers(long merchantId,Long storeId,LocalDateTime from,LocalDateTime to);

    @Select("""
        SELECT COUNT(*) FROM device_operation WHERE merchant_id=#{merchantId} AND action='OPEN' AND status='FAILED'
          AND created_at>=#{from} AND created_at<#{to} AND (CAST(#{storeId} AS bigint) IS NULL OR store_id=#{storeId})
        """)
    long failedOpens(long merchantId,Long storeId,LocalDateTime from,LocalDateTime to);

    // Carry forward the last known status. Exclude unobserved time from the rate and report its coverage.
    @Select("""
        WITH states AS (
          (SELECT id,occurred_at,event_type FROM device_event WHERE device_id=#{deviceId}
             AND event_type IN ('ONLINE','OFFLINE') AND processing_status='PROCESSED' AND occurred_at<#{from}
             ORDER BY occurred_at DESC,id DESC LIMIT 1)
          UNION ALL
          SELECT id,occurred_at,event_type FROM device_event WHERE device_id=#{deviceId}
             AND event_type IN ('ONLINE','OFFLINE') AND processing_status='PROCESSED'
             AND occurred_at>=#{from} AND occurred_at<#{to}
        ), spans AS (
          SELECT event_type,EXTRACT(EPOCH FROM (LEAD(occurred_at,1,CAST(#{to} AS timestamp))
            OVER (ORDER BY occurred_at,id) - GREATEST(occurred_at,#{from}))) seconds FROM states
        )
        SELECT COALESCE(SUM(seconds),0) observed, COALESCE(SUM(seconds) FILTER (WHERE event_type='ONLINE'),0) online
        FROM spans
        """)
    Map<String,Object> healthSeconds(long deviceId,LocalDateTime from,LocalDateTime to);
}
