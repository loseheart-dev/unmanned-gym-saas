package com.hiking.gymsaas.device.service;

import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import java.time.LocalDateTime;

/** Persist device intents in the business transaction. Asynchronous transports deliver them after commit. */
public interface DeviceGateway {
    /** True only for a synchronous success. A queued request must wait for its receipt. */
    boolean open(Device device, DeviceOperation operation, LocalDateTime now);
    void grant(BookingOrder order);
    void revoke(BookingOrder order, String source);
    void syncRevocation(long order);
    void revokePass(long store, long device, long pass);
    java.util.Map<String,String> reissuePass(long store, long device, long pass);
    boolean hasPassword(long order, long user);
    void switchLight(Device device, DeviceOperation operation, LocalDateTime now);
    void visitLight(long store, long visit, String action);
    boolean studioLight(long merchant, long store, boolean on);
    void deliverLight(long operation);
    void retry(Device device, DeviceOperation operation, LocalDateTime now);
    void activity(long merchant, long store, long camera);
    boolean supportsProtocol();
}
