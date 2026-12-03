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

/** §7.12–§7.16 后台卡产品：CARD_READ 读；ADMIN 维护；修改/上下架要求 If-Match。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/card-products")
public class AdminCardProductController {
    private final AdminCardService cards;

    public AdminCardProductController(AdminCardService cards) { this.cards = cards; }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CARD_READ')")
    public ApiResponse<PageResult<CardViews.Product>> list(@Valid PageQuery page) {
        return ApiResponse.ok(cards.products(page));
    }

    @GetMapping("/{productId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CARD_READ')")
    public ResponseEntity<ApiResponse<CardViews.Product>> detail(@PathVariable String productId) {
        var product = cards.product(productId);
        return ResponseEntity.ok().eTag(product.etag()).body(ApiResponse.ok(product));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<CardViews.Product>> create(
            @Valid @RequestBody CardRequests.ProductUpsert input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = cards.createProduct(input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @PutMapping("/{productId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CardViews.Product> update(@PathVariable String productId,
            @Valid @RequestBody CardRequests.ProductUpsert input,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(cards.updateProduct(productId, input, ifMatch, key).data());
    }

    @PutMapping("/{productId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CardViews.Product> status(@PathVariable String productId,
            @Valid @RequestBody CardRequests.ProductStatus input,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(cards.updateStatus(productId, input, ifMatch, key).data());
    }
}
