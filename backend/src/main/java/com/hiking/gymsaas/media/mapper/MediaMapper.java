package com.hiking.gymsaas.media.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.account.model.entity.FaceProfile;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.visit.model.entity.VisitSession;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 视频/人脸读取：显式忽略租户改写，SQL 绑定已验证的 merchant_id。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface MediaMapper {

    @org.apache.ibatis.annotations.Results(@org.apache.ibatis.annotations.Result(column = "capabilities",
            property = "capabilities", typeHandler = com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class))
    @Select("SELECT id, merchant_id, store_id, name, device_type, provider, status, channel_no, capabilities "
            + "FROM device WHERE id = #{deviceId} AND merchant_id = #{merchantId}")
    Device deviceForMerchant(@Param("deviceId") long deviceId, @Param("merchantId") long merchantId);

    @Select("SELECT id, merchant_id, store_id, user_id, entry_at, exit_at, status FROM visit_session "
            + "WHERE id = #{visitId} AND merchant_id = #{merchantId}")
    VisitSession visitForMerchant(@Param("visitId") long visitId, @Param("merchantId") long merchantId);

    @Select("SELECT status FROM merchant WHERE id = #{merchantId}")
    String merchantStatus(long merchantId);

    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime lockedNow();
}
