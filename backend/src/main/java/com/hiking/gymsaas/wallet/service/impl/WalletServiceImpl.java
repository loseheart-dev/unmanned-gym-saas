package com.hiking.gymsaas.wallet.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.wallet.mapper.WalletMapper;
import com.hiking.gymsaas.wallet.model.vo.WalletViews;
import com.hiking.gymsaas.wallet.service.WalletRules;
import com.hiking.gymsaas.wallet.service.WalletService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
public class WalletServiceImpl implements WalletService {
    private final WalletMapper wallets;

    public WalletServiceImpl(WalletMapper wallets) { this.wallets = wallets; }

    @Override
    @Transactional(readOnly = true)
    public WalletViews.Balance wallet() {
        long userId = CurrentIdentity.customer().id();
        LocalDateTime asOf = wallets.now();
        var account = wallets.account(userId);
        long balance = account == null ? 0 : account.balance();
        LocalDateTime last = wallets.lastMovementAt(userId, asOf);
        long count = wallets.movementCount(userId, asOf.minus(WalletRules.DEFAULT_LEDGER_RANGE), asOf);
        return new WalletViews.Balance("CNY", "MOCK", Math.max(0, balance), at(last), count, at(asOf));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<WalletViews.LedgerItem> ledger(PageQuery query, String fromAt, String toAt) {
        long userId = CurrentIdentity.customer().id();
        LocalDateTime asOf = wallets.now();
        boolean hasFrom = fromAt != null && !fromAt.isBlank();
        boolean hasTo = toAt != null && !toAt.isBlank();
        if (hasFrom != hasTo) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        LocalDateTime from;
        LocalDateTime to;
        if (hasFrom) {
            from = utc(fromAt);
            to = utc(toAt);
            if (!WalletRules.validRange(from, to)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        } else {
            to = asOf;
            from = asOf.minus(WalletRules.DEFAULT_LEDGER_RANGE);
        }
        var page = query.toPage();
        long total = wallets.ledgerCount(userId, from, to);
        long offset = (Math.max(1, page.getCurrent()) - 1) * page.getSize();
        var rows = wallets.ledgerPage(userId, from, to, page.getSize(), offset);
        var items = rows.stream().map(row -> new WalletViews.LedgerItem(string(row.getId()), row.getKind(),
                row.getDeltaCent() == null ? 0 : row.getDeltaCent(),
                row.getBalanceAfterCent() == null ? 0 : row.getBalanceAfterCent(),
                string(row.getPaymentRecordId()), string(row.getOrderId()), at(row.getCreatedAt()))).toList();
        return new PageResult<>(page.getCurrent(), page.getSize(), total, items);
    }

    @Override
    public void debitForBooking(long userId, long orderId, long amountCent, long paymentRecordId,
                                String businessKey) {
        var account = wallets.lockAccount(userId);
        long balance = account == null ? 0 : account.balance();
        if (!WalletRules.canDebit(balance, amountCent)) {
            throw new BusinessException(ErrorCode.WALLET_INSUFFICIENT_BALANCE);
        }
        long after = balance - amountCent;
        if (wallets.updateBalance(userId, after) != 1) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        wallets.insertLedger(userId, "BOOKING_DEBIT", -amountCent, after, paymentRecordId, orderId,
                businessKey, wallets.now());
    }

    private String string(Long value) { return value == null ? null : value.toString(); }

    @Override
    public void creditForRefund(long userId, long orderId, long amountCent, long paymentRecordId,
                                String businessKey) {
        var account = wallets.lockAccount(userId);
        if (account == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        long after = account.balance() + amountCent;
        if (wallets.updateBalance(userId, after) != 1) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        wallets.insertLedger(userId, "BOOKING_REFUND", amountCent, after, paymentRecordId, orderId,
                businessKey, wallets.now());
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }

    private LocalDateTime utc(String value) {
        try {
            return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
