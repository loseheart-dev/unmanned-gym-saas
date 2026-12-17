package com.hiking.gymsaas.booking.service.impl;

import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.visit.mapper.VisitMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
public class VisitWindowService {
    private final VisitMapper visits;
    private final BookingOrderMapper orders;

    // 支付和取消都在顾客锁内重算。以实际入场订单为起点，空档之后的预约不提前记作使用。
    public void refresh(BookingOrder changed) {
        var visit = visits.lockActiveVisit(changed.getUserId(), changed.getStoreId());
        if (visit == null || changed.getStartAt().isAfter(visit.getAuthorizedEndAt())) return;
        Long entry = visits.lockEntryOrderId(visit.getId());
        if (entry == null) return;
        var last = orders.lockOrderScoped(entry, changed.getMerchantId(), changed.getUserId());
        if (last == null || !last.getStoreId().equals(changed.getStoreId())) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        Long next;
        while ((next = visits.nextReserved(changed.getUserId(), changed.getStoreId(), last.getEndAt())) != null) {
            last = orders.lockOrderScoped(next, changed.getMerchantId(), changed.getUserId());
        }
        if (!last.getId().equals(visit.getLastOrderId())) {
            visits.extendWindow(visit.getId(), last.getId(), last.getEndAt());
        }
    }
}
