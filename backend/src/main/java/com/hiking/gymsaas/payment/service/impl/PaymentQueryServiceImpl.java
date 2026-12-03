package com.hiking.gymsaas.payment.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.payment.mapper.PaymentMapper;
import com.hiking.gymsaas.payment.mapper.PaymentQueryMapper;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import com.hiking.gymsaas.payment.model.vo.PaymentViews;
import com.hiking.gymsaas.payment.service.PaymentQueryService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** 收退款流水查询：本人按 user_id；后台按 merchant_id，并可按门店/顾客/类型/完成时间过滤。 */
@Service
@Profile("!bootstrap")
public class PaymentQueryServiceImpl implements PaymentQueryService {
    private final PaymentMapper payments;
    private final PaymentQueryMapper admin;

    public PaymentQueryServiceImpl(PaymentMapper payments, PaymentQueryMapper admin) {
        this.payments = payments;
        this.admin = admin;
    }

    @Override
    public PageResult<PaymentViews.Payment> listMine(PageQuery query, String kind) {
        long userId = CurrentIdentity.customer().id();
        var filter = new LambdaQueryWrapper<PaymentRecord>()
                .eq(PaymentRecord::getUserId, userId)
                .eq(kind != null && !kind.isBlank(), PaymentRecord::getKind, kind)
                .orderByDesc(PaymentRecord::getCompletedAt, PaymentRecord::getId);
        var page = payments.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::view).toList());
    }

    @Override
    public PaymentViews.Payment mine(String paymentId) {
        long userId = CurrentIdentity.customer().id();
        var record = payments.selectById(Ids.parse(paymentId));
        if (record == null || !record.getUserId().equals(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        return view(record);
    }

    @Override
    public PageResult<PaymentViews.Payment> adminList(PageQuery query, String storeId, String userId, String kind,
                                                      String from, String to) {
        long merchantId = CurrentIdentity.merchantId();
        var page = admin.adminPage(new Page<>(query.getPage(), query.getPageSize()), merchantId,
                storeId == null || storeId.isBlank() ? null : Ids.parse(storeId),
                userId == null || userId.isBlank() ? null : Ids.parse(userId),
                kind == null || kind.isBlank() ? null : kind, utc(from), utc(to));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::view).toList());
    }

    @Override
    public PaymentViews.Payment adminDetail(String paymentId) {
        long merchantId = CurrentIdentity.merchantId();
        var record = payments.selectById(Ids.parse(paymentId));
        if (record == null || !record.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return view(record);
    }

    private LocalDateTime utc(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private PaymentViews.Payment view(PaymentRecord record) {
        return new PaymentViews.Payment(record.getId().toString(), record.getPaymentNo(), record.getKind(),
                record.getChannel(), record.getAmountCent(), record.getStatus(),
                record.getCompletedAt() == null ? null : record.getCompletedAt().atOffset(ZoneOffset.UTC),
                record.getOrderId() == null ? null : record.getOrderId().toString(),
                record.getVisitId() == null ? null : record.getVisitId().toString(),
                record.getMemberCardId() == null ? null : record.getMemberCardId().toString(),
                record.getRefundOfId() == null ? null : record.getRefundOfId().toString());
    }
}
