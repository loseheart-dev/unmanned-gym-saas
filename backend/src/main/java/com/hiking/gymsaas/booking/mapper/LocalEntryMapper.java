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
    // Outside the opt-in camera studio, only the local login namespace gets a mock pass.
    @Select("""
        SELECT d.id FROM device d
        JOIN customer_user u ON u.id=#{order.userId} AND ((#{allowFixture} AND u.wx_app_id='dev:fixture') OR u.wx_app_id=#{studioAppId,jdbcType=VARCHAR}) AND u.status='ACTIVE'
        WHERE d.merchant_id=#{order.merchantId} AND d.store_id=#{order.storeId}
          AND d.provider='MOCK' AND d.mock_scenario='SUCCESS' AND d.status='ACTIVE'
          AND d.direction='ENTRY' AND d.device_type IN ('ACCESS','LOCK') AND d.scan_code IS NOT NULL
          AND d.capabilities->>'remoteOpen'='true'
        ORDER BY d.id FOR SHARE
        """)
    List<Long> entrances(BookingOrder order, String studioAppId, boolean allowFixture);

    @Insert("""
        INSERT INTO access_credential(merchant_id,store_id,user_id,device_id,credential_type,
                                      generation,observed_generation,observed_status)
        VALUES(#{order.merchantId},#{order.storeId},#{order.userId},#{device},'QR',1,1,'ACTIVE')
        ON CONFLICT DO NOTHING
        """)
    void ensureCredential(BookingOrder order, long device);

    @Select("""
        SELECT op.order_id FROM device_operation op JOIN access_credential c ON c.id=op.credential_id
        WHERE c.merchant_id=#{order.merchantId} AND c.store_id=#{order.storeId} AND c.user_id=#{order.userId}
          AND c.device_id=#{device} AND c.credential_type='QR' AND op.generation=c.generation
          AND op.action='SYNC_CREDENTIAL' AND op.status='PENDING' AND op.request_summary->>'source'='VISIT_FINISH'
          AND op.request_summary->>'provider'='MOCK' AND op.request_summary->>'mockScenario'='SUCCESS'
        ORDER BY op.id DESC LIMIT 1
        """)
    Long pendingVisitSync(BookingOrder order, long device);

    @Insert("""
        INSERT INTO credential_window(merchant_id,store_id,user_id,credential_id,generation,valid_from,valid_to,basis_order_ids)
        SELECT c.merchant_id,c.store_id,c.user_id,c.id,c.generation,mono_entry_start(o.start_at,o.rule_snapshot),mono_exit_deadline(o.end_at,o.rule_snapshot),jsonb_build_array(CAST(o.id AS TEXT))
        FROM access_credential c JOIN booking_order o ON o.id=#{order.id} AND o.merchant_id=c.merchant_id
          AND o.store_id=c.store_id AND o.user_id=c.user_id
        WHERE c.device_id=#{device} AND c.credential_type='QR' AND c.observed_generation=c.generation
          AND c.observed_status IN ('ACTIVE','REVOKED') AND o.status='RESERVED' AND o.capacity_held=TRUE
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
