package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.booking.mapper.CancellationMapper;
import com.hiking.gymsaas.booking.mapper.LocalEntryMapper;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.device.mapper.DeviceEventMapper;
import com.hiking.gymsaas.device.mapper.DeviceOperationMapper;
import com.hiking.gymsaas.device.mapper.StudioMapper;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import com.hiking.gymsaas.device.service.DeviceGateway;
import com.hiking.gymsaas.facility.service.FacilityRules;
import com.hiking.gymsaas.visit.mapper.VisitMapper;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class MockDeviceGateway implements DeviceGateway {
    private final ObjectProvider<StudioGateway> transport;
    private final DevAccess dev;
    private final LocalEntryMapper localEntry;
    private final CancellationMapper targets;
    private final DeviceOperationMapper operations;
    private final VisitMapper visits;
    private final StudioMapper studio;
    private final DeviceEventMapper events;

    @Override
    public boolean open(Device device, DeviceOperation operation, LocalDateTime now) {
        if (!"MOCK".equals(device.getProvider())) return false;
        // Customer scans carry a grant. Admin operations are audited separately and cannot check in a member.
        var protocol = transport.getIfAvailable();
        if (protocol != null && operation.getCredentialId() != null) {
            protocol.open(device.getId(), operation.getId());
            return false;
        }
        return acknowledge(device, operation, now);
    }

    @Override
    public void grant(BookingOrder order) {
        if (!dev.enabled() && dev.studioAppId() == null) return;
        var gate = order.getRuleSnapshot().path("studioGate");
        boolean provisioned = false;
        for (long device : localEntry.entrances(order, dev.studioAppId(), dev.enabled())) {
            if (!gate.isMissingNode() && gate.asLong() != device) continue;
            // 支付可能早于离店后的定时同步。先消费同一模拟凭证的离店目标，避免新窗口被永久跳过。
            var previous = localEntry.pendingVisitSync(order,device);
            if (previous != null) targets.confirmMock(previous);
            localEntry.ensureCredential(order, device);
            if (localEntry.addWindow(order, device) == 1) {
                provisioned = true;
                localEntry.activate(order, device);
                transport.ifAvailable(adapter -> adapter.grant(device, order.getId()));
            }
        }
        if (!gate.isMissingNode() && !provisioned) throw new BusinessException(ErrorCode.STATE_CONFLICT);
    }

    @Override
    public void revoke(BookingOrder order,String source) {
        for (long credential : targets.affected(order)) {
            targets.advance(credential);
            targets.rebuild(credential);
            targets.supersedeUnsent(credential);
            if (targets.neverGranted(credential) == 0 && targets.enqueue(credential, order.getId(),source) != 1) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
        }
        transport.ifAvailable(adapter -> adapter.revokeOrder(order.getId()));
    }

    @Override
    public void syncRevocation(long order) {
        targets.confirmMock(order);
        targets.recordMockFailure(order);
    }

    @Override
    public void revokePass(long store, long device, long pass) {
        transport.getObject().revoke(store, device, pass);
    }

    @Override
    public java.util.Map<String,String> reissuePass(long store, long device, long pass) {
        return transport.getObject().reissue(store, device, pass);
    }

    @Override
    public boolean hasPassword(long order, long user) {
        var protocol = transport.getIfAvailable();
        return protocol != null && protocol.hasPassword(order, user);
    }

    @Override
    public void visitLight(long store, long id, String action) {
        boolean studio = visits.isStudioVisit(id);
        // 测试只管理本次到店的模拟灯。推进全店版本会让普通任务在执行时被判定过期。
        if (!studio) {
            visits.advanceLightGeneration(store);
            visits.supersedeLightTargets(store);
        } else if ("LIGHT_OFF".equals(action)) {
            visits.supersedeStudioLightOn(store, id);
        }
        visits.lightTargets(store, id, action, studio);
    }

    @Override
    public void switchLight(Device device, DeviceOperation operation, LocalDateTime now) {
        acknowledge(device, operation, now);
    }

    @Override
    public boolean studioLight(long merchant, long store, boolean on) {
        return studio.switchLight(merchant, store, on) > 0;
    }

    @Override
    public void deliverLight(long operation) {
        if (events.applyMockLight(operation) == 1) events.reviewLight(operation);
    }

    @Override
    public void retry(Device device, DeviceOperation operation, LocalDateTime now) {
        if (operation.getAction().startsWith("LIGHT_")) switchLight(device, operation, now);
        else acknowledge(device, operation, now);
    }

    @Override
    public void activity(long merchant, long store, long camera) {
        var protocol = transport.getIfAvailable();
        if (protocol == null) studio.activity(merchant, store, camera);
        else protocol.activity(camera);
    }

    @Override
    public boolean supportsProtocol() {
        return transport.getIfAvailable() != null;
    }

    private boolean acknowledge(Device device, DeviceOperation operation, LocalDateTime now) {
        if (!"MOCK".equals(device.getProvider())) return false;
        String status = FacilityRules.mockStatus(device.getMockScenario() == null ? "SUCCESS" : device.getMockScenario());
        if ("SUCCEEDED".equals(status)) {
            if (operations.markSucceeded(operation.getId(), now, now, "{\"mock\":\"SUCCESS\"}") != 1)
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            return true;
        }
        if ("FAILED".equals(status)) {
            operations.markFailed(operation.getId(), now, "MOCK_FAILURE", "模拟设备执行失败", "{\"mock\":\"FAILURE\"}");
        }
        return false;
    }
}
