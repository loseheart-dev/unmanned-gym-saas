package com.hiking.gymsaas.booking.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface LocalEntryMapper {
    // Only the local login namespace and successful virtual entrance devices participate.
    @Select("""
        SELECT d.id FROM device d
        JOIN customer_user u ON u.id=#{userId} AND u.wx_app_id='dev:fixture' AND u.status='ACTIVE'
        WHERE d.merchant_id=#{merchantId} AND d.store_id=#{storeId}
          AND d.provider='MOCK' AND d.mock_scenario='SUCCESS' AND d.status='ACTIVE'
          AND d.direction='ENTRY' AND d.device_type IN ('ACCESS','LOCK') AND d.scan_code IS NOT NULL
          AND d.capabilities->>'$.remoteOpen'='true'
        ORDER BY d.id FOR SHARE
        """)
    List<Long> entrances(BookingOrder order);

    @Insert("""
        INSERT INTO access_credential(merchant_id,store_id,user_id,device_id,credential_type,
                                      generation,observed_generation,observed_status)
        VALUES(#{order.merchantId},#{order.storeId},#{order.userId},#{device},'QR',1,1,'ACTIVE')
        ON DUPLICATE KEY UPDATE id=id
        """)
    void ensureCredential(BookingOrder order, long device);

    @Insert("""
        INSERT INTO credential_window(merchant_id,store_id,user_id,credential_id,generation,valid_from,valid_to,basis_order_ids)
        SELECT c.merchant_id,c.store_id,c.user_id,c.id,c.generation,o.start_at,o.end_at,JSON_ARRAY(CAST(o.id AS CHAR))
        FROM access_credential c JOIN booking_order o ON o.id=#{order.id} AND o.merchant_id=c.merchant_id
          AND o.store_id=c.store_id AND o.user_id=c.user_id
        WHERE c.device_id=#{device} AND c.credential_type='QR' AND c.observed_generation=c.generation
          AND c.observed_status IN ('ACTIVE','REVOKED') AND o.status='RESERVED' AND o.capacity_held=1
          AND NOT EXISTS (SELECT 1 FROM device_operation op WHERE op.credential_id=c.id
                          AND op.status IN ('PENDING','RUNNING','UNKNOWN'))
        """)
    int addWindow(BookingOrder order, long device);

    @org.apache.ibatis.annotations.Update("""
        UPDATE access_credential SET observed_status='ACTIVE'
        WHERE device_id=#{device} AND merchant_id=#{order.merchantId} AND store_id=#{order.storeId}
          AND user_id=#{order.userId} AND credential_type='QR' AND observed_status='REVOKED'
        """)
    void activate(BookingOrder order, long device);
}
