package com.hiking.gymsaas.deviceadmin.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.hiking.gymsaas.device.model.entity.AccessCredential;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.device.model.entity.DeviceEvent;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import com.hiking.gymsaas.device.model.entity.DevicePerson;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 设备管理读取/锁定；显式忽略租户改写，SQL 绑定已验证的 merchant_id。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface DeviceAdminMapper {

    @Select("SELECT COUNT(*) FROM store WHERE id = #{storeId} AND merchant_id = #{merchantId}")
    long storeExists(@Param("merchantId") long merchantId, @Param("storeId") long storeId);

    @Select("SELECT * FROM device WHERE id = #{id} AND merchant_id = #{merchantId}")
    @Results(id = "deviceRow", value = @Result(column = "capabilities", property = "capabilities",
            typeHandler = JacksonTypeHandler.class))
    Device deviceForMerchant(@Param("id") long id, @Param("merchantId") long merchantId);

    @Select("SELECT * FROM device WHERE id = #{id} AND merchant_id = #{merchantId} FOR UPDATE")
    @ResultMap("deviceRow")
    Device lockDevice(@Param("id") long id, @Param("merchantId") long merchantId);

    @Select("SELECT COUNT(*) FROM device WHERE scan_code = #{scanCode}")
    long scanCodeExists(String scanCode);

    @Select("SELECT COUNT(*) FROM device WHERE provider_account_ref = #{accountRef} "
            + "AND provider_device_id = #{providerDeviceId} AND merchant_id <> #{merchantId}")
    long providerDeviceTaken(@Param("accountRef") String accountRef,
                             @Param("providerDeviceId") String providerDeviceId,
                             @Param("merchantId") long merchantId);

    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime lockedNow();

    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM booking_order o JOIN store s ON s.id = o.store_id "
            + "JOIN merchant m ON m.id = o.merchant_id JOIN merchant_customer c "
            + "ON c.merchant_id = o.merchant_id AND c.user_id = o.user_id "
            + "WHERE o.id = #{op.orderId} AND o.user_id = #{op.userId} AND o.store_id = #{op.storeId} "
            + "AND o.merchant_id = #{op.merchantId} AND o.status = 'RESERVED' AND o.capacity_held = TRUE "
            + "AND m.status = 'ACTIVE' AND s.status = 'OPEN' AND s.admission_paused = FALSE AND c.blocked = FALSE "
            + "AND #{now} >= (o.start_at - INTERVAL '30 minutes') AND #{now} < o.end_at "
            + "AND NOT EXISTS (SELECT 1 FROM device_operation d WHERE d.order_id = o.id AND d.user_id = o.user_id "
            + "AND d.action = 'OPEN' AND (d.status IN ('PENDING','RUNNING','UNKNOWN') OR (d.status = 'SUCCEEDED' "
            + "AND d.entry_visit_guard IS NULL AND d.executed_at > (CAST(#{now} AS timestamp) - INTERVAL '5 minutes'))) FOR UPDATE) FOR UPDATE) locked_rows")
    int eligibleOpen(@Param("op") com.hiking.gymsaas.device.model.entity.DeviceOperation operation,
                     @Param("now") LocalDateTime now);

    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM access_credential WHERE id = #{op.credentialId} AND merchant_id = #{op.merchantId} "
            + "AND user_id = #{op.userId} AND device_id = #{op.deviceId} AND generation = #{op.generation} "
            + "AND (observed_generation IS NULL OR observed_generation < generation "
            + "OR observed_status IN ('FAILED','NOT_GRANTED')) FOR UPDATE) locked_rows")
    int currentCredential(@Param("op") com.hiking.gymsaas.device.model.entity.DeviceOperation operation);

    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM store WHERE id = #{op.storeId} AND merchant_id = #{op.merchantId} "
            + "AND light_generation = #{op.generation} AND light_mode = 'MANUAL' "
            + "AND (#{op.action} = 'LIGHT_ON' OR (message_health = 'HEALTHY' "
            + "AND NOT EXISTS (SELECT id FROM visit_session WHERE store_id = #{op.storeId} AND status = 'IN_STORE' FOR UPDATE) "
            + "AND NOT EXISTS (SELECT id FROM review_task WHERE store_id = #{op.storeId} AND status IN ('OPEN','PROCESSING') FOR UPDATE))) FOR UPDATE) locked_rows")
    int currentLight(@Param("op") com.hiking.gymsaas.device.model.entity.DeviceOperation operation);

    @Select("SELECT provider FROM device WHERE id = #{deviceId}")
    String provider(long deviceId);
}
