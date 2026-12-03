package com.hiking.gymsaas.deviceadmin.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.deviceadmin.model.dto.DeviceAdminRequests;
import com.hiking.gymsaas.deviceadmin.model.vo.DeviceAdminViews;

/** §10.1–§10.18 设备登记、命令、事件、人员映射与通行凭证管理。 */
public interface DeviceAdminService {
    PageResult<DeviceAdminViews.Device> devices(PageQuery query, String storeId, String deviceType,
                                                String onlineStatus);

    DeviceAdminViews.Device device(String deviceId);

    IdempotencyService.Outcome<DeviceAdminViews.Device> create(DeviceAdminRequests.Create input, String key);

    IdempotencyService.Outcome<DeviceAdminViews.Device> update(String deviceId, DeviceAdminRequests.Update input,
                                                               String ifMatch, String key);

    IdempotencyService.Outcome<DeviceAdminViews.Device> status(String deviceId, DeviceAdminRequests.Status input,
                                                              String ifMatch, String key);

    IdempotencyService.Outcome<DeviceAdminViews.Device> refresh(String deviceId, DeviceAdminRequests.Reason input,
                                                               String key);

    IdempotencyService.Outcome<DeviceAdminViews.ScanCodeRotation> rotate(String deviceId,
            DeviceAdminRequests.Reason input, String key);

    IdempotencyService.Outcome<DeviceAdminViews.Operation> open(String deviceId,
            DeviceAdminRequests.Open input, String key);

    PageResult<DeviceAdminViews.Operation> operations(PageQuery query, String storeId, String deviceId,
                                                      String status);

    DeviceAdminViews.Operation operation(String operationId);

    IdempotencyService.Outcome<DeviceAdminViews.Operation> reconcile(String operationId,
            DeviceAdminRequests.Reason input, String key);

    IdempotencyService.Outcome<DeviceAdminViews.Operation> retry(String operationId,
            DeviceAdminRequests.Reason input, String key);

    PageResult<DeviceAdminViews.Event> events(PageQuery query, String storeId, String deviceId,
                                              String processingStatus, String from, String to);

    DeviceAdminViews.Event event(String eventId);

    PageResult<DeviceAdminViews.Person> persons(String deviceId, PageQuery query);

    PageResult<DeviceAdminViews.Credential> credentials(PageQuery query, String deviceId, String userId,
                                                         String observedStatus);

    DeviceAdminViews.Credential credential(String credentialId);

    IdempotencyService.Outcome<DeviceAdminViews.Credential> reconcileCredential(String credentialId,
            DeviceAdminRequests.Reason input, String key);
}
