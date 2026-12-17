package com.hiking.gymsaas.device.service;

/** Commands are persisted in the caller's transaction and sent only after it commits. */
public interface DeviceGateway {
    void open(long device, long operation);
    void grant(long device, long order);
    void activity(long camera);
}
