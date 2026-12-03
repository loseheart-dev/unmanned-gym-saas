package com.hiking.gymsaas.card.controller;

import com.hiking.gymsaas.card.model.dto.CardRequests;
import com.hiking.gymsaas.card.model.vo.CardViews;
import com.hiking.gymsaas.card.service.AdminCardService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §7.17–§7.23 后台持有卡：CARD_READ 读；ADMIN 冻结/解冻/退卡复核/补偿。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/member-cards")
public class AdminMemberCardController {
    private final AdminCardService cards;

    public AdminMemberCardController(AdminCardService cards) { this.cards = cards; }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CARD_READ')")
    public ApiResponse<PageResult<CardViews.MemberCard>> list(@Valid PageQuery page,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(cards.cards(page, userId, status));
    }

    @GetMapping("/{cardId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CARD_READ')")
    public ApiResponse<CardViews.MemberCard> detail(@PathVariable String cardId) {
        return ApiResponse.ok(cards.card(cardId));
    }

    @GetMapping("/{cardId}/ledger")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CARD_READ')")
    public ApiResponse<PageResult<CardViews.Ledger>> ledger(@PathVariable String cardId,
            @Valid PageQuery page) {
        return ApiResponse.ok(cards.ledger(cardId, page));
    }

    @PostMapping("/{cardId}/freeze")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CardViews.MemberCard> freeze(@PathVariable String cardId,
            @Valid @RequestBody CardRequests.Freeze input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(cards.freeze(cardId, input, key).data());
    }

    @PostMapping("/{cardId}/unfreeze")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CardViews.MemberCard> unfreeze(@PathVariable String cardId,
            @Valid @RequestBody CardRequests.Freeze input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(cards.unfreeze(cardId, input, key).data());
    }

    @PostMapping("/{cardId}/refund-decision")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<CardViews.RefundResult>> refundDecision(@PathVariable String cardId,
            @Valid @RequestBody CardRequests.RefundDecision input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = cards.refundDecision(cardId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @PostMapping("/{cardId}/count-compensation")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CardViews.Ledger> compensation(@PathVariable String cardId,
            @Valid @RequestBody CardRequests.CountCompensation input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(cards.countCompensation(cardId, input, key).data());
    }
}
