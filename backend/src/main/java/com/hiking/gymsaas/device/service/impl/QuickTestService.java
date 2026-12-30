package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.booking.mapper.CancellationMapper;
import com.hiking.gymsaas.booking.service.impl.OrderServiceImpl;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.mapper.QuickTestMapper;
import com.hiking.gymsaas.device.mapper.QuickTestCleanupMapper;
import com.hiking.gymsaas.device.mapper.StudioMapper;
import com.hiking.gymsaas.device.model.dto.QuickTestRequest;
import com.hiking.gymsaas.device.model.dto.QuickTestRequest.Scenario;
import com.hiking.gymsaas.device.model.vo.QuickTestViews.*;
import com.hiking.gymsaas.visit.service.VisitService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class QuickTestService {
    private final QuickTestAccess access;
    private final DevAccess dev;
    private final QuickTestMapper tests;
    private final QuickTestCleanupMapper cleanup;
    private final AccessMapper entry;
    private final StudioMapper studio;
    private final OrderServiceImpl orders;
    private final VisitService visits;
    private final CancellationMapper targets;

    private long store(String id) {
        long store = Ids.parse(id);
        access.checkStore(store);
        if (!tests.storeExists(CurrentIdentity.merchantId(), store)) throw new BusinessException(ErrorCode.NOT_FOUND);
        return store;
    }

    private List<Member> members(long store, Long lockUser) {
        return tests.members(CurrentIdentity.merchantId(), store, CurrentIdentity.admin().storeIds() != null,
                dev.studioAppId(), dev.enabled(), lockUser);
    }

    public Overview list(String storeId) {
        long store = store(storeId);
        return new Overview(members(store, null), tests.tests(CurrentIdentity.merchantId(), store));
    }

    @Transactional
    public Test create(String storeId, QuickTestRequest input) {
        long store = store(storeId), merchant = CurrentIdentity.merchantId();
        long user = Ids.parse(input.userId()), gate = Ids.parse(input.gateId());
        var member = members(store, user).stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (studio.lock(merchant, store) == null || !tests.eligibleGate(merchant, store, gate))
            throw new BusinessException(ErrorCode.NOT_FOUND);
        var now = entry.lockedNow();
        var timing = tests.timing(merchant, store);
        var start = switch (input.scenario()) {
            case ENTRY -> now.plusMinutes(Math.min(2, timing.entryGrace()));
            case ENDING -> now.minusMinutes(timing.slotMinutes() - 5);
            case OVERTIME -> now.minusMinutes(timing.slotMinutes() + timing.exitGrace() + 2);
        };
        var through = switch (input.scenario()) {
            case ENTRY -> start.plusMinutes(timing.slotMinutes());
            case ENDING -> start.plusMinutes(2L * timing.slotMinutes());
            case OVERTIME -> now;
        };
        if (tests.busy(user, start.minusMinutes(timing.entryGrace()), through)) throw new BusinessException(ErrorCode.BOOKING_OVERLAP);
        var capacity = entry.lockOpenStore(store);
        if (capacity == null || entry.entryRestriction(user, store, 0, capacity) != null)
            throw new BusinessException(ErrorCode.STATE_CONFLICT);

        var order = orders.bookStudioTest(store, user, gate, input.scenario(), start, timing.slotMinutes());
        if (input.scenario() != Scenario.ENTRY) visits.manualEntry(user, Ids.parse(order.id()), start, null);
        return new Test(order.id(), member.userId(), member.name(), input.scenario().name(), order.startAt(), order.endAt(),
                input.scenario() == Scenario.ENTRY ? null : "IN_STORE", order.endAt(), timing.exitGrace());
    }

    @Transactional
    public void clear(String storeId, String orderId) {
        long store = store(storeId), merchant = CurrentIdentity.merchantId(), root = Ids.parse(orderId);
        long user = cleanup.owner(merchant, store, root);
        entry.lockCustomer(user);
        studio.lock(merchant, store);
        var scope = cleanup.lock(merchant, store, user, root);
        // 离场可能刚刚提交。先确认该测试的模拟撤权，防止共享凭证留在上一代。
        scope.orders().forEach(targets::confirmMock);
        cleanup.clear(scope, CurrentIdentity.admin().id());
    }
}
