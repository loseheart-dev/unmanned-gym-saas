package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.security.Identity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.mapper.QuickTestMapper;
import com.hiking.gymsaas.device.service.impl.QuickTestAccess;
import com.hiking.gymsaas.store.controller.PublicStoreController;
import com.hiking.gymsaas.store.model.vo.StoreViews.PublicSlot;
import com.hiking.gymsaas.store.model.vo.StoreViews.PublicSlotList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** 模拟时段在数据库中保持关闭。仅在场本人能在公开时段列表中看到相邻续时。 */
@RestControllerAdvice(assignableTypes = PublicStoreController.class)
@Profile("!bootstrap")
@RequiredArgsConstructor
public class QuickTestSlotsAdvice implements ResponseBodyAdvice<Object> {
    private final QuickTestMapper tests;
    private final DevAccess dev;
    private final QuickTestAccess access;

    @Override
    public boolean supports(MethodParameter method, Class<? extends HttpMessageConverter<?>> converter) {
        return dev.studio() && method.getMethod() != null && "slots".equals(method.getMethod().getName());
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter type, MediaType media,
                                  Class<? extends HttpMessageConverter<?>> converter,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (!(body instanceof ApiResponse<?> result) || !(result.data() instanceof PublicSlotList list)) return body;
        var auth = SecurityContextHolder.getContext().getAuthentication();
        long user = auth != null && auth.getPrincipal() instanceof Identity i && i.type() == Identity.Type.CUSTOMER
                ? i.id() : 0;
        var hidden = new HashSet<String>();
        var renewals = new HashMap<String, String>();
        for (var test : tests.privateSlots(Ids.parse(list.storeId()))) {
            hidden.add(Long.toString(test.slot()));
            if (test.renewal() == null) continue;
            hidden.add(test.renewal().toString());
            if (user == test.user() && test.active() && access.enabled())
                renewals.put(test.renewal().toString(), Long.toString(test.root()));
        }
        if (hidden.isEmpty()) return body;
        var items = new ArrayList<PublicSlot>();
        for (var slot : list.items()) {
            if (!hidden.contains(slot.id())) items.add(slot);
            else if (renewals.containsKey(slot.id()) && slot.remaining() > 0
                    && ("SLOT_CLOSED".equals(slot.unavailableReason()) || slot.bookable())) {
                items.add(new PublicSlot(slot.id(), slot.storeId(), slot.startAt(), slot.endAt(),
                        slot.capacity(), slot.remaining(), slot.priceCent(), "OPEN", true, null, renewals.get(slot.id())));
            }
        }
        response.getHeaders().setCacheControl("private, no-store");
        return ApiResponse.ok(new PublicSlotList(list.storeId(), list.date(), list.lastBookableDate(), items));
    }
}
