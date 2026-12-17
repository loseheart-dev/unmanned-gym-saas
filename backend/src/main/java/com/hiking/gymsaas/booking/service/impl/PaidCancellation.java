package com.hiking.gymsaas.booking.service.impl;

import com.hiking.gymsaas.booking.mapper.BookingMapper;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.booking.mapper.CancellationMapper;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.card.service.CardBenefitReturn;
import com.hiking.gymsaas.payment.service.PaymentService;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
@Transactional(propagation=Propagation.MANDATORY)
public class PaidCancellation {
    private final BookingMapper booking;
    private final BookingOrderMapper orders;
    private final CancellationMapper targets;
    private final PaymentService payments;
    private final CardBenefitReturn benefits;

    public PaidCancellation(BookingMapper booking, BookingOrderMapper orders, CancellationMapper targets, PaymentService payments,
                            CardBenefitReturn benefits) {
        this.benefits=benefits;
        this.booking=booking;
        this.orders=orders;
        this.targets=targets;
        this.payments=payments;
    }

    public void start(BookingOrder order, String reason) {
        if (booking.inStoreVisitsForOrder(order.getId(),order.getMerchantId(),order.getUserId())>0) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        if (orders.markCancelPendingScoped(order.getId(),order.getMerchantId(),order.getUserId(),booking.lockedNow(),reason)!=1) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        order.setCancelReason(reason);
        refreshTargets(order,"ORDER_CANCELLATION");
        finish(order);
    }

    public void observe(BookingOrder order) {
        refreshTargets(order,"ORDER_CANCELLATION");
        targets.confirmMock(order.getId());
        targets.recordMockFailure(order.getId());
        if (waiting(order)) {
            targets.escalate(order.getId());
        } else {
            targets.readyToRefund(order.getId());
        }
    }

    public void refreshTargets(BookingOrder order,String source) {
        for (long credential : targets.affected(order)) {
            targets.advance(credential);
            targets.rebuild(credential);
            targets.supersedeUnsent(credential);
            if (targets.neverGranted(credential) == 0 && targets.enqueue(credential, order.getId(),source) != 1) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
        }
    }

    public void finish(BookingOrder order) {
        long id=order.getId(), user=order.getUserId(), merchant=order.getMerchantId();
        if (waiting(order)) return;
        var now=booking.lockedNow();
        if (orders.settleCancelPendingScoped(id,merchant,user,now)!=1) return;
        long amount=order.getBaseAmountCent();
        if ("TIME_FEE".equals(order.getBenefitType())) {
            if (amount>0) payments.refundOrderFeeOnce(merchant,user,id,amount);
        } else {
            if (order.getMemberCardId()==null || amount!=0) throw new BusinessException(ErrorCode.STATE_CONFLICT);
            benefits.restore(merchant, user, order.getMemberCardId(), id);
        }
        if (booking.releaseCapacity(order.getSlotId(),merchant,order.getStoreId())!=1) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        orders.postCredit(merchant,id);
        targets.resolveTasks(id,merchant,order.getCancelReason(),now);
    }

    private boolean waiting(BookingOrder order) {
        return booking.pendingOrderOperations(order.getId(), order.getUserId()) > 0
                || targets.unconfirmed(order.getId()) > 0
                || booking.inStoreVisitsForOrder(order.getId(), order.getMerchantId(), order.getUserId()) > 0;
    }
}
