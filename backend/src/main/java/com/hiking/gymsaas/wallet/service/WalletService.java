package com.hiking.gymsaas.wallet.service;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.wallet.model.vo.WalletViews;

/** §20.3/§20.4 本人钱包余额与流水；钱包只读展示 + 订单扣款。 */
public interface WalletService {
    WalletViews.Balance wallet();

    PageResult<WalletViews.LedgerItem> ledger(PageQuery query, String fromAt, String toAt);

    /**
     * §6.4 钱包支付扣款：必须在付款事务内调用，锁定钱包余额行并追加 BOOKING_DEBIT 流水。
     * 余额不足抛 WALLET_INSUFFICIENT_BALANCE，调用方事务回滚。
     */
    void debitForBooking(long userId, long orderId, long amountCent, long paymentRecordId, String businessKey);

    /** 原渠道退款回钱包：追加 BOOKING_REFUND，且不得使余额为负（退款只会增加）。 */
    void creditForRefund(long userId, long orderId, long amountCent, long paymentRecordId, String businessKey);
}
