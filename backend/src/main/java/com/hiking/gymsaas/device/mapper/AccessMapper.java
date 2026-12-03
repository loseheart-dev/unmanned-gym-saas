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

    @Select("SELECT id, merchant_id, name, status, admission_paused, capacity FROM store WHERE id = #{id}")
    Store store(long id);

    @Select("SELECT id, name, status FROM merchant WHERE id = #{id}")
    Merchant merchant(long id);

    /** 顾客侧锁订单（只读必要列，避免 JSON 快照映射）。 */
    @Select("SELECT id, merchant_id, store_id, user_id, status, start_at, end_at, base_amount_cent "
            + "FROM booking_order WHERE id = #{orderId} AND user_id = #{userId} FOR UPDATE")
    BookingOrder lockOrder(@Param("orderId") long orderId, @Param("userId") long userId);

    /** 锁内当前时间（DB UTC），统一门禁判定时间基准。 */
    @Select("SELECT UTC_TIMESTAMP(3)")
    java.time.LocalDateTime lockedNow();

    /** 只读订单（详情/状态视图用，不加锁）。 */
    @Select("SELECT id, merchant_id, store_id, user_id, status, start_at, end_at, base_amount_cent "
            + "FROM booking_order WHERE id = #{orderId}")
    BookingOrder orderForRead(long orderId);
    /** 同门店已支付有效订单，用于连续通行窗口（Q040/Q041）。 */
    @Select("SELECT id, start_at, end_at FROM booking_order WHERE user_id = #{userId} AND store_id = #{storeId} "
            + "AND status IN ('RESERVED','IN_USE') AND capacity_held = 1 ORDER BY start_at, id")
    List<BookingOrder> activePaidOrders(@Param("userId") long userId, @Param("storeId") long storeId);

    /** 同订单未决/已成功的 OPEN 任务：直接返回，不因换幂等键重复开门（Q059）。 */
    @Select("SELECT * FROM device_operation WHERE order_id = #{orderId} AND user_id = #{userId} "
            + "AND action = 'OPEN' AND status IN ('PENDING','RUNNING','SUCCEEDED','UNKNOWN') "
            + "ORDER BY id DESC LIMIT 1 FOR UPDATE")
    @Results(id = "operationRow", value = {
            @Result(column = "request_summary", property = "requestSummary", typeHandler = JacksonTypeHandler.class),
            @Result(column = "result_summary", property = "resultSummary", typeHandler = JacksonTypeHandler.class)})
    DeviceOperation existingOpenOperation(@Param("orderId") long orderId, @Param("userId") long userId);

    @Select("SELECT * FROM device_operation WHERE id = #{id}")
    @ResultMap("operationRow")
    DeviceOperation operation(long id);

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
            + "AND JSON_CONTAINS(w.basis_order_ids, JSON_QUOTE(CAST(#{orderId} AS CHAR))) ORDER BY c.id")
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
}
