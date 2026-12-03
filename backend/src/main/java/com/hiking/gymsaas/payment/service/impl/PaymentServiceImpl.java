package com.hiking.gymsaas.payment.service.impl;

import com.hiking.gymsaas.booking.service.OrderRules;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.payment.mapper.PaymentMapper;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import com.hiking.gymsaas.payment.service.PaymentRules;
import com.hiking.gymsaas.payment.service.PaymentService;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 模拟支付流水（Q036/Q074）：渠道固定 MOCK，金额由订单/退款规则决定。
 *
 * <p>收费 businessKey = ORDER_FEE:{orderId}，退款 businessKey = ORDER_REFUND:{orderId}:{paymentNo}；
 * (merchant_id, business_key) 唯一键保证同一动作不重复记账；退款先锁原成功收款再计算剩余可退。
 */
@Service
@Profile("!bootstrap")
public class PaymentServiceImpl implements PaymentService {
    private final PaymentMapper mapper;

    public PaymentServiceImpl(PaymentMapper mapper) { this.mapper = mapper; }

    @Override
    public PaymentRecord recordOrderFee(long merchantId, long userId, long orderId, long amountCent) {
        if (amountCent <= 0) return null;
        String businessKey = "ORDER_FEE:" + orderId;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        try {
            mapper.insertReceipt(merchantId, userId, OrderRules.paymentNo(now), orderId, businessKey, amountCent, now);
        } catch (DuplicateKeyException ex) {
            // 并发/重放：同一收费项已成功，读取原流水
            return mapper.byBusinessKey(merchantId, businessKey);
        }
        return mapper.byBusinessKey(merchantId, businessKey);
    }

    @Override
    public PaymentRecord orderReceipt(long orderId) { return mapper.orderReceipt(orderId); }

    @Override
    public RefundResult refundOrderFee(long merchantId, long userId, long orderId, long amountCent) {
        // 锁原成功收款，串行计算已退 + 在途退款，避免并发超退
        PaymentRecord receipt = mapper.lockReceipt(orderId, merchantId, userId);
        if (receipt == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        long refunded = mapper.refundedCent(orderId, merchantId, userId);
        long remaining = PaymentRules.remainingRefundable(receipt.getAmountCent(), refunded);
        if (!PaymentRules.validRefund(amountCent, remaining)) {
            throw new BusinessException(ErrorCode.REFUND_EXCEEDS_PAID);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String paymentNo = OrderRules.paymentNo(now);
        String businessKey = "ORDER_REFUND:" + orderId + ":" + paymentNo;
        mapper.insertRefund(merchantId, userId, paymentNo, orderId, receipt.getId(), businessKey, amountCent, now);
        return new RefundResult(mapper.byBusinessKey(merchantId, businessKey), remaining - amountCent);
    }

    @Override
    public RefundResult refundOrderFeeOnce(long merchantId, long userId, long orderId, long amountCent) {
        PaymentRecord receipt = mapper.lockReceipt(orderId, merchantId, userId);
        if (receipt == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        long refunded = mapper.refundedCent(orderId, merchantId, userId);
        long remaining = PaymentRules.remainingRefundable(receipt.getAmountCent(), refunded);
        String businessKey = "ORDER_REFUND_ONCE:" + orderId;
        PaymentRecord existing = mapper.byBusinessKey(merchantId, businessKey);
        if (existing != null) return new RefundResult(existing, remaining);
        long amount = Math.min(amountCent, remaining);
        if (amount <= 0) return new RefundResult(null, remaining);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        try {
            mapper.insertRefund(merchantId, userId, OrderRules.paymentNo(now), orderId, receipt.getId(),
                    businessKey, amount, now);
        } catch (DuplicateKeyException ex) {
            // 并发收尾：另一事务已写入全额退款，读取原流水
            return new RefundResult(mapper.byBusinessKey(merchantId, businessKey),
                    PaymentRules.remainingRefundable(receipt.getAmountCent(),
                            mapper.refundedCent(orderId, merchantId, userId)));
        }
        return new RefundResult(mapper.byBusinessKey(merchantId, businessKey), remaining - amount);
    }
}
