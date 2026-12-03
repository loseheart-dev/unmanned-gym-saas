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

    @Select("SELECT UTC_TIMESTAMP(3)")
    LocalDateTime lockedNow();

    @Select("SELECT provider FROM device WHERE id = #{deviceId}")
    String provider(long deviceId);
}
