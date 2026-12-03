package com.hiking.gymsaas.card.controller;

import com.hiking.gymsaas.card.model.vo.CardViews;
import com.hiking.gymsaas.card.service.CardService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** §7.1/§7.2 公开卡产品：无需登录，只返回在售产品。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/merchants/{merchantId}/card-products")
public class PublicCardProductController {
    private final CardService cards;

    public PublicCardProductController(CardService cards) { this.cards = cards; }

    @GetMapping
    public ApiResponse<PageResult<CardViews.Product>> list(@PathVariable String merchantId,
            @Valid PageQuery page) {
        return ApiResponse.ok(cards.products(merchantId, page));
    }

    @GetMapping("/{productId}")
    public ResponseEntity<ApiResponse<CardViews.Product>> detail(@PathVariable String merchantId,
            @PathVariable String productId) {
        var product = cards.product(merchantId, productId);
        return ResponseEntity.ok().eTag(product.etag()).body(ApiResponse.ok(product));
    }
}
