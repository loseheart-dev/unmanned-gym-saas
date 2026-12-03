package com.hiking.gymsaas.card.controller;

import com.hiking.gymsaas.card.model.dto.CardRequests;
import com.hiking.gymsaas.card.model.vo.CardViews;
import com.hiking.gymsaas.card.service.CardService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** §7.3–§7.11 本人购卡、持有卡、支付、取消、退卡与权益流水。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/member-cards")
public class CardController {
    private final CardService cards;

    public CardController(CardService cards) { this.cards = cards; }

    @PostMapping
    public ResponseEntity<ApiResponse<CardViews.MemberCard>> purchase(
            @Valid @RequestBody CardRequests.Purchase input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = cards.purchase(input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @GetMapping
    public ApiResponse<PageResult<CardViews.MemberCard>> list(@Valid PageQuery page,
            @RequestParam(required = false) String merchantId,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(cards.listMine(page, merchantId, status));
    }

    @GetMapping("/{cardId}")
    public ApiResponse<CardViews.MemberCard> detail(@PathVariable String cardId) {
        return ApiResponse.ok(cards.detail(cardId));
    }

    @PostMapping("/{cardId}/mock-payment")
    public ApiResponse<CardViews.PaymentResult> pay(@PathVariable String cardId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(cards.mockPayment(cardId, key).data());
    }

    @PostMapping("/{cardId}/cancellation")
    public ApiResponse<CardViews.MemberCard> cancel(@PathVariable String cardId,
            @Valid @RequestBody CardRequests.Cancellation input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(cards.cancelUnpaid(cardId, input, key).data());
    }

    @GetMapping("/{cardId}/refund-eligibility")
    public ApiResponse<CardViews.RefundEligibility> refundEligibility(@PathVariable String cardId) {
        return ApiResponse.ok(cards.refundEligibility(cardId));
    }

    @PostMapping("/{cardId}/refund-request")
    public ResponseEntity<ApiResponse<CardViews.RefundResult>> refund(@PathVariable String cardId,
            @Valid @RequestBody CardRequests.Refund input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = cards.refundRequest(cardId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @GetMapping("/{cardId}/refund-request")
    public ApiResponse<CardViews.RefundResult> refundProgress(@PathVariable String cardId) {
        return ApiResponse.ok(cards.refundProgress(cardId));
    }

    @GetMapping("/{cardId}/ledger")
    public ApiResponse<PageResult<CardViews.Ledger>> ledger(@PathVariable String cardId,
            @Valid PageQuery page) {
        return ApiResponse.ok(cards.ledger(cardId, page));
    }
}
