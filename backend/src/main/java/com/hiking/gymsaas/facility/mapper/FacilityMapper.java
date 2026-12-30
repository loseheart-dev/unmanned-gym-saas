package com.hiking.gymsaas.facility.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.store.model.entity.Store;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 灯控/在场操作读取：显式忽略租户改写，SQL 绑定已校验的 merchant_id/store_id。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface FacilityMapper {

    @Select("SELECT id, merchant_id, name, status, admission_paused, pause_reason, light_mode, light_generation, "
            + "message_health, capacity FROM store WHERE id = #{storeId}")
    Store store(long storeId);

    @Select("SELECT id, merchant_id, name, status, admission_paused, pause_reason, light_mode, light_generation, "
            + "message_health, capacity FROM store WHERE id = #{storeId} FOR UPDATE")
    Store lockStore(long storeId);

    @Select("SELECT COUNT(*) FROM visit_session WHERE store_id = #{storeId} AND status = 'IN_STORE'")
    long inStoreCount(long storeId);

    @Select("SELECT COUNT(*) FROM visit_session v LEFT JOIN booking_order o ON o.id=v.last_order_id "
            + "WHERE v.store_id = #{storeId} AND v.status = 'IN_STORE' AND mono_exit_deadline(v.authorized_end_at,o.rule_snapshot) < LOCALTIMESTAMP(3)")
    long overdueInStoreCount(long storeId);

    @Select("SELECT COUNT(*) FROM device WHERE store_id = #{storeId} AND device_type = 'ACCESS' "
            + "AND direction = 'ENTRY' AND status = 'ACTIVE' AND online_status = 'ONLINE'")
    long onlineEntryDevices(long storeId);

    @Select("SELECT COUNT(*) FROM review_task WHERE store_id = #{storeId} AND status IN ('OPEN','PROCESSING')")
    long openReviewCount(long storeId);

    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM visit_session WHERE store_id = #{storeId} AND status = 'IN_STORE' FOR UPDATE) locked_rows")
    long lockInStoreCount(long storeId);

    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM review_task WHERE store_id = #{storeId} AND status IN ('OPEN','PROCESSING') FOR UPDATE) locked_rows")
    long lockOpenReviewCount(long storeId);

    @Update("UPDATE store SET light_mode = #{mode}, light_generation = #{generation} "
            + "WHERE id = #{storeId} AND merchant_id = #{merchantId}")
    int updateLightMode(@Param("storeId") long storeId, @Param("merchantId") long merchantId,
                        @Param("mode") String mode, @Param("generation") int generation);

    /** 最近一次可确认的灯控结果对应的人工动作；无可靠结果时为 null（UNKNOWN）。 */
    @Select("SELECT o.action FROM device_event e JOIN device_operation o ON o.id = "
            + "CAST(e.payload_summary->>'operationId' AS BIGINT) "
            + "WHERE e.store_id = #{storeId} AND e.event_type = 'LIGHT_RESULT' "
            + "ORDER BY e.occurred_at DESC, e.id DESC LIMIT 1")
    String latestLightAction(long storeId);

    @Select("SELECT occurred_at FROM device_event WHERE store_id = #{storeId} "
            + "AND event_type = 'HUMAN_ALARM' ORDER BY occurred_at DESC, id DESC LIMIT 1")
    LocalDateTime latestHumanAlarm(long storeId);

    @Select("SELECT id, merchant_id, store_id, provider, status, mock_scenario, device_type "
            + "FROM device WHERE id = #{deviceId} AND store_id = #{storeId} AND device_type = 'LIGHT'")
    Device lightDevice(@Param("deviceId") long deviceId, @Param("storeId") long storeId);

    @Select("SELECT COUNT(*) FROM device WHERE merchant_id = #{merchantId} AND provider = 'EZVIZ' "
            + "AND provider_account_ref = #{accountRef}")
    long ezvizAccountDevices(@Param("merchantId") long merchantId, @Param("accountRef") String accountRef);

    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime lockedNow();
}
