package com.hiking.gymsaas.gap.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.hiking.gymsaas.account.model.entity.Merchant;
import com.hiking.gymsaas.store.model.entity.Store;
import com.hiking.gymsaas.store.model.entity.StoreSlot;
import com.hiking.gymsaas.gap.service.OccupancySamples;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** §20.9/20.10/20.16 巡检工具读写：显式绑定已验证的 merchant_id。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface GapMapper {

    @Select("SELECT * FROM store WHERE id = #{storeId} AND merchant_id = #{merchantId} FOR UPDATE")
    @Results(id = "gapStoreRow", value = {
            @Result(column = "images", property = "images", typeHandler = JacksonTypeHandler.class),
            @Result(column = "capacity_schedule", property = "capacitySchedule",
                    typeHandler = JacksonTypeHandler.class)})
    Store lockStore(@Param("storeId") long storeId, @Param("merchantId") long merchantId);

    @ResultMap("gapStoreRow")
    @Select("SELECT * FROM store WHERE id = #{storeId} AND merchant_id = #{merchantId}")
    Store store(@Param("storeId") long storeId, @Param("merchantId") long merchantId);

    @Select("SELECT id, merchant_id, store_id, start_at, end_at, capacity, reserved_count, price_cent, status, "
            + "closed_by_rule FROM store_slot WHERE store_id = #{storeId} AND start_at > #{now} "
            + "ORDER BY start_at FOR UPDATE")
    List<StoreSlot> futureSlots(@Param("storeId") long storeId, @Param("now") LocalDateTime now);

    @Select("SELECT COUNT(*) FROM booking_order WHERE slot_id = #{slotId}")
    long ordersForSlot(long slotId);

    @Update("UPDATE store_slot SET capacity = #{capacity}, status = #{status}, closed_by_rule = #{closedByRule} "
            + "WHERE id = #{slotId}")
    int updateSlot(@Param("slotId") long slotId, @Param("capacity") int capacity,
                   @Param("status") String status, @Param("closedByRule") int closedByRule);

    @Update("UPDATE store SET capacity_schedule = CAST(#{json} AS JSONB) "
            + "WHERE id = #{storeId} AND merchant_id = #{merchantId}")
    int updateSchedule(@Param("storeId") long storeId, @Param("merchantId") long merchantId,
                       @Param("json") String json);

    @Insert("INSERT INTO business_event(merchant_id, event_type, target_type, target_id, admin_id, actor_type, "
            + "reason, detail, occurred_at) VALUES(#{merchantId}, 'CAPACITY_TEMPLATE_APPLIED', 'STORE', #{storeId}, "
            + "#{adminId}, 'ADMIN', #{reason}, CAST(#{detail} AS JSONB), #{now})")
    int auditCapacity(@Param("merchantId") long merchantId, @Param("storeId") long storeId,
                      @Param("adminId") long adminId, @Param("reason") String reason,
                      @Param("detail") String detail, @Param("now") LocalDateTime now);

    @Select("SELECT id, name FROM store WHERE merchant_id = #{merchantId} ORDER BY id LIMIT #{size} OFFSET #{offset}")
    List<Map<String, Object>> stores(@Param("merchantId") long merchantId, @Param("offset") long offset,
                                     @Param("size") long size);

    @Select("SELECT COUNT(*) FROM store WHERE merchant_id = #{merchantId}")
    long storeCount(long merchantId);

    // Bring forward the last transition before the range, not today's device status.
    @Select("""
            SELECT occurred_at, health, provider FROM (
            (SELECT id, occurred_at, detail->>'messageHealth' AS health, detail->>'provider' AS provider
             FROM business_event WHERE merchant_id=#{merchantId} AND target_type='STORE'
             AND target_id=#{storeId} AND event_type='STORE_OBSERVATION_HEALTH_CHANGED'
             AND occurred_at < #{from} ORDER BY occurred_at DESC, id DESC LIMIT 1)
            UNION ALL
            (SELECT id, occurred_at, detail->>'messageHealth' AS health, detail->>'provider' AS provider
             FROM business_event WHERE merchant_id=#{merchantId} AND target_type='STORE'
             AND target_id=#{storeId} AND event_type='STORE_OBSERVATION_HEALTH_CHANGED'
             AND occurred_at >= #{from} AND occurred_at < #{to})
            ) history ORDER BY occurred_at, id
            """)
    List<OccupancySamples.Health> healthHistory(long merchantId, long storeId, LocalDateTime from, LocalDateTime to);

    @Select("""
            SELECT user_id, entry_at, exit_at, entry_source, review_required
            FROM visit_session WHERE merchant_id=#{merchantId} AND store_id=#{storeId}
            AND entry_at < #{to} AND (exit_at IS NULL OR exit_at > #{from})
            ORDER BY entry_at, id
            """)
    List<OccupancySamples.Visit> visitHistory(long merchantId, long storeId, LocalDateTime from, LocalDateTime to);

    @Select("SELECT * FROM merchant WHERE id = #{merchantId} FOR UPDATE")
    Merchant lockMerchant(long merchantId);

    @Update("UPDATE merchant SET status = 'DISABLED' WHERE id = #{merchantId} AND status = 'ACTIVE'")
    int disableMerchant(long merchantId);

    @Insert("INSERT INTO review_task(merchant_id, store_id, user_id, category, business_key, status, evidence) "
            + "VALUES(#{merchantId}, NULL, NULL, 'MERCHANT_DISABLE', #{businessKey}, 'OPEN', CAST(#{evidence} AS JSONB))")
    int insertCleanupTask(@Param("merchantId") long merchantId, @Param("businessKey") String businessKey,
                          @Param("evidence") String evidence);

    @Select("SELECT COUNT(*) FROM review_task WHERE merchant_id = #{merchantId} AND business_key = #{businessKey}")
    long cleanupTaskCount(@Param("merchantId") long merchantId, @Param("businessKey") String businessKey);

    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime now();
}
