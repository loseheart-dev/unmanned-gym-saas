package com.hiking.gymsaas.payment.service;

import com.hiking.gymsaas.payment.model.entity.PaymentRecord;

/** §6.4 模拟支付的现金流水写入；业务键保证同一订单不重复收费。 */
public interface PaymentService {
    /** 订单预约费收入；零元返回 null（不建现金流水）。 */
    PaymentRecord recordOrderFee(long merchantId, long userId, long orderId, long amountCent);

    /** 已成功的订单预约费流水，用于换键重复确认时返回原结果。 */
    PaymentRecord orderReceipt(long orderId);

    /** 退款结果：REFUND 流水 + 扣除成功及在途退款后的剩余可退。 */
    record RefundResult(PaymentRecord refund, long remainingRefundableCent) { }

    /** 6.5/6.10 模拟退款：锁原成功收款计算占额，正金额 REFUND 关联原款。 */
    RefundResult refundOrderFee(long merchantId, long userId, long orderId, long amountCent);

    /**
     * 取消收尾专用：同一订单最多一条全额退款流水（businessKey=ORDER_REFUND_ONCE:{orderId}），
     * 重复执行返回原退款流水，不重复退款；已被部分退款时只退剩余可退金额。
     */
    RefundResult refundOrderFeeOnce(long merchantId, long userId, long orderId, long amountCent);
}
