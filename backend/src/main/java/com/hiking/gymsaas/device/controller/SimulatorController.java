package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.service.impl.StudioGateway;
import com.hiking.gymsaas.device.service.impl.StudioProtocol;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@Profile("(mock-demo | local) & !prod & !production & !real & !bootstrap")
@ConditionalOnProperty(name="app.studio.protocol",havingValue="true")
public class SimulatorController {
    private final StudioProtocol protocol;
    private final StudioGateway gateway;
    private final com.hiking.gymsaas.device.service.DeviceGateway commands;
    private static final String BASE=StudioProtocol.PREFIX+StudioProtocol.SAAS;

    @PostMapping(value=StudioProtocol.PREFIX+StudioProtocol.TOKEN, consumes="application/x-www-form-urlencoded")
    public Map<String,?> token(@RequestParam Map<String,String> form) {
        return success(protocol.token(form));
    }

    @PostMapping(value=BASE+"**",consumes="application/x-www-form-urlencoded")
    public Map<String,?> handle(@RequestParam Map<String,String> form,
            @RequestHeader("X-Mono-Delivery") long ref, jakarta.servlet.http.HttpServletRequest request) {
        if (!protocol.valid(form.get("accessToken"))) return Map.of("code","10002","msg","Invalid token");
        String path=request.getServletPath().substring(BASE.length());
        return switch (path) {
            case "subscription/add" -> {
                protocol.subscribe(Integer.parseInt(form.get("msgType")),form.get("postUrl"));
                yield success(Map.of());
            }
            case "subscription/info" -> success(protocol.info(Integer.parseInt(form.get("msgType"))));
            case "subscription/list" -> success(protocol.list());
            case "smartlock/list/page", "subscription/error/record/list/page" -> gateway.page(path,form);
            case "smartlock/remote/door", "smartlock/tmppwd/add", "smartlock/tmppwd/delete" ->
                success(gateway.execute(path,form,ref));
            default -> Map.of("code","saas-7777","msg","Unsupported simulator request");
        };
    }

    @PostMapping(value=StudioProtocol.PREFIX+StudioProtocol.CALLBACK+"/{type}",consumes="application/json")
    public Map<String,?> receive(@PathVariable int type,@RequestBody String encoded) {
        gateway.receive(type,protocol.decrypt(type,encoded));
        return success(Map.of());
    }

    private Map<String,?> success(Object data) {
        return Map.of("code","200","msg","success","data",data);
    }

    @GetMapping("/admin/studio/{store}/devices/{device}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> status(@PathVariable long store,@PathVariable long device) {
        return ApiResponse.ok(gateway.status(store,device));
    }

    @PostMapping("/admin/studio/{store}/devices/{device}/passes/{pass}/revoke")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> revoke(@PathVariable long store,@PathVariable long device,@PathVariable long pass) {
        commands.revokePass(store,device,pass);
        return ApiResponse.ok(true);
    }

    @PostMapping("/admin/studio/{store}/devices/{device}/passes/{pass}/reissue")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> reissue(@PathVariable long store,@PathVariable long device,@PathVariable long pass) {
        return ApiResponse.ok(commands.reissuePass(store,device,pass));
    }

    public record Input(String event, String code) {}

    @PostMapping("/admin/studio/{store}/devices/{device}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<?> control(@PathVariable long store,@PathVariable long device,@RequestBody Input input) {
        gateway.control(store,device,input.event(),input.code());
        return ApiResponse.ok(true);
    }

    @PostMapping("/app/orders/{order}/studio-password")
    public ResponseEntity<?> password(@PathVariable long order) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(gateway.password(order)));
    }
}
