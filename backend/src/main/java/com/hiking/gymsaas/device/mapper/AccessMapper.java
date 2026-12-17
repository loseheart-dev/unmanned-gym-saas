package com.hiking.gymsaas.device.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.hiking.gymsaas.account.model.entity.Merchant;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.device.model.entity.AccessCredential;
import com.hiking.gymsaas.device.model.entity.CredentialWindow;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import com.hiking.gymsaas.store.model.entity.Store;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 门禁读取：顾客身份没有"当前商家"上下文，显式忽略租户改写；
 * 每条 SQL 自行绑定已验证的 user_id / store / merchant 归属。
 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface AccessMapper {

    @Select("SELECT * FROM device WHERE scan_code = #{scanCode} AND status = 'ACTIVE'")
    @Results(id = "deviceRow", value = @Result(column = "capabilities", property = "capabilities",
            typeHandler = JacksonTypeHandler.class))
    Device deviceByScanCode(String scanCode);

    @Select("SELECT * FROM device WHERE id = #{id}")
    @ResultMap("deviceRow")
    Device device(long id);

    @Select("""
        SELECT c.id,c.generation FROM access_credential c
        JOIN device d ON d.id=c.device_id AND d.status='ACTIVE' AND d.direction='ENTRY' AND d.online_status='ONLINE'
        JOIN credential_window w ON w.credential_id=c.id AND w.generation=c.generation
        WHERE c.store_id=#{store} AND c.user_id=#{user} AND (#{device,jdbcType=BIGINT} IS NULL OR c.device_id=#{device,jdbcType=BIGINT})
          AND c.observed_status='ACTIVE' AND c.observed_generation=c.generation
          AND w.valid_from<=#{at} AND w.valid_to>#{at}
          AND w.basis_order_ids @> jsonb_build_array(CAST(#{orderId} AS TEXT))
          AND NOT EXISTS (SELECT 1 FROM simulator_pass sp JOIN simulator_delivery sd
            ON sd.device_id=sp.device_id AND sd.reference_id=sp.id AND sd.kind='REVOKE'
            WHERE sp.device_id=c.device_id AND sp.order_id=#{orderId} AND sd.dedup_key=concat('ADMIN_REVOKE:',sp.id))
        ORDER BY c.id LIMIT 1 FOR SHARE
        """)
    AccessCredential activeGrant(long store,long user,long orderId,Long device,java.time.LocalDateTime at);

    @Select("SELECT id FROM customer_user WHERE id=#{id} FOR UPDATE")
    Long lockCustomer(long id);

    @Select("SELECT capacity FROM store WHERE id=#{store} AND status='OPEN' AND admission_paused=FALSE FOR UPDATE")
    Integer lockOpenStore(long store);

    @Select("SELECT id FROM visit_session WHERE store_id=#{store} AND status='IN_STORE' ORDER BY id FOR UPDATE")
    List<Long> occupancy(long store);

    @Select("SELECT id FROM visit_session WHERE user_id=#{user} AND store_id<>#{store} AND status='IN_STORE' LIMIT 1 FOR UPDATE")
    Long otherActiveStore(long user,long store);

    @Select("""
        SELECT id FROM device_operation WHERE user_id=#{user} AND store_id<>#{store} AND action='OPEN'
          AND entry_visit_guard IS NULL AND (status='UNKNOWN' OR
           (status IN ('PENDING','RUNNING') AND request_summary->>'startVisitOnSuccess'='true'))
        ORDER BY id LIMIT 1 FOR UPDATE
        """)
    Long otherPendingEntry(long user,long store);

    @Select("""
        SELECT id FROM device_operation WHERE action='OPEN' AND store_id=#{store} AND order_id<>#{orderId}
        AND entry_visit_guard IS NULL AND (status IN ('PENDING','RUNNING','UNKNOWN') OR
           (status='SUCCEEDED' AND executed_at>LOCALTIMESTAMP(3)-INTERVAL '5 MINUTE')) ORDER BY id FOR UPDATE
        """)
    List<Long> pendingOpen(long store,long orderId);

    @Select("SELECT id, merchant_id, name, status, admission_paused, capacity FROM store WHERE id = #{id}")
    Store store(long id);

    @Select("SELECT id, name, status FROM merchant WHERE id = #{id}")
    Merchant merchant(long id);

    /** 顾客侧锁订单（只读必要列，避免 JSON 快照映射）。 */
    @Select("SELECT id, merchant_id, store_id, user_id, status, start_at, end_at, base_amount_cent "
            + "FROM booking_order WHERE id = #{orderId} AND user_id = #{userId} FOR UPDATE")
    BookingOrder lockOrder(@Param("orderId") long orderId, @Param("userId") long userId);

    /** 锁内当前时间（DB UTC），统一门禁判定时间基准。 */
    @Select("SELECT LOCALTIMESTAMP(3)")
    java.time.LocalDateTime lockedNow();

    /** 只读订单（详情/状态视图用，不加锁）。 */
    @Select("SELECT id, merchant_id, store_id, user_id, status, start_at, end_at, base_amount_cent "
            + "FROM booking_order WHERE id = #{orderId}")
    BookingOrder orderForRead(long orderId);
    /** 同门店已支付有效订单，用于连续通行窗口（Q040/Q041）。 */
    @Select("SELECT id, merchant_id, user_id, status, start_at, end_at FROM booking_order WHERE user_id = #{userId} AND store_id = #{storeId} "
            + "AND status IN ('RESERVED','IN_USE') AND capacity_held = TRUE ORDER BY start_at, id")
    List<BookingOrder> activePaidOrders(@Param("userId") long userId, @Param("storeId") long storeId);

    /** 同订单未决/已成功的 OPEN 任务：直接返回，不因换幂等键重复开门（Q059）。 */
    @Select("SELECT * FROM device_operation WHERE order_id = #{orderId} AND user_id = #{userId} "
            + "AND action = 'OPEN' AND (status IN ('PENDING','RUNNING','UNKNOWN') "
            + "OR (status = 'SUCCEEDED' AND entry_visit_guard IS NULL AND executed_at > #{cutoff})) "
            + "ORDER BY id DESC LIMIT 1 FOR UPDATE")
    @Results(id = "operationRow", value = {
            @Result(column = "request_summary", property = "requestSummary", typeHandler = JacksonTypeHandler.class),
            @Result(column = "result_summary", property = "resultSummary", typeHandler = JacksonTypeHandler.class)})
    DeviceOperation existingOpenOperation(@Param("orderId") long orderId, @Param("userId") long userId,
                                          @Param("cutoff") java.time.LocalDateTime cutoff);

    @Select("SELECT * FROM device_operation WHERE id = #{id}")
    @ResultMap("operationRow")
    DeviceOperation operation(long id);

    @Select("SELECT * FROM device_operation WHERE id=#{id} FOR UPDATE")
    @ResultMap("operationRow")
    DeviceOperation lockOperation(long id);

    @Select("SELECT entry_at FROM visit_session WHERE id=#{visitId}")
    java.time.LocalDateTime visitStartedAt(long visitId);

    /** 同订单最近一次失败 OPEN 任务：确认未执行后允许生成新的重试任务。 */
    @Select("SELECT * FROM device_operation WHERE order_id = #{orderId} AND user_id = #{userId} "
            + "AND action = 'OPEN' AND device_id = #{deviceId} AND status = 'FAILED' "
            + "ORDER BY id DESC LIMIT 1 FOR UPDATE")
    @ResultMap("operationRow")
    DeviceOperation latestFailedOpenOperation(@Param("orderId") long orderId, @Param("userId") long userId,
                                              @Param("deviceId") long deviceId);

    /** 失败任务被新一轮重试取代：只有仍为 FAILED 时才转换，保证并发重试单一赢家。 */
    @Update("UPDATE device_operation SET status = 'SUPERSEDED' WHERE id = #{id} AND status = 'FAILED'")
    int supersedeFailedOpen(long id);

    @Select("SELECT blocked FROM merchant_customer WHERE merchant_id = #{merchantId} AND user_id = #{userId}")
    Boolean blockedCustomer(@Param("merchantId") long merchantId, @Param("userId") long userId);

    /** 订单相关凭证（Q047/Q087）：basis_order_ids 含该订单的窗口对应的凭证。 */
    @Select("SELECT DISTINCT c.* FROM access_credential c JOIN credential_window w ON w.credential_id = c.id "
            + "WHERE c.merchant_id = #{merchantId} AND c.store_id = #{storeId} AND c.user_id = #{userId} "
            + "AND w.basis_order_ids @> jsonb_build_array(CAST(#{orderId} AS TEXT)) ORDER BY c.id")
    List<AccessCredential> credentialsForOrder(@Param("orderId") long orderId, @Param("merchantId") long merchantId,
                                               @Param("storeId") long storeId, @Param("userId") long userId);

    @Select("SELECT * FROM credential_window WHERE credential_id = #{credentialId} ORDER BY valid_from, id")
    @Results(id = "windowRow", value = @Result(column = "basis_order_ids", property = "basisOrderIds",
            typeHandler = JacksonTypeHandler.class))
    List<CredentialWindow> windows(long credentialId);

    @Update("UPDATE device SET mock_scenario = #{scenario} WHERE id = #{deviceId} AND merchant_id = #{merchantId} "
            + "AND provider = 'MOCK'")
    int updateMockScenario(@Param("deviceId") long deviceId, @Param("merchantId") long merchantId,
                           @Param("scenario") String scenario);
    /** 16.3 Mock 事件：在线状态只反映设备观察事实，不代表凭证已下发。 */
    @Update("UPDATE device SET online_status = #{status}, observed_at = #{now} WHERE id = #{deviceId} "
            + "AND (observed_at IS NULL OR observed_at<=#{now})")
    int updateOnlineStatus(@Param("deviceId") long deviceId, @Param("status") String status,
                           @Param("now") java.time.LocalDateTime now);
}
