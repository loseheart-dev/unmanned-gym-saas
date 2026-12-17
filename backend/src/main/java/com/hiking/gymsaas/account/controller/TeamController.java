package com.hiking.gymsaas.account.controller;

import com.hiking.gymsaas.account.service.impl.TeamService;
import com.hiking.gymsaas.operation.model.dto.DeskRequests.*;
import com.hiking.gymsaas.common.web.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin")
@Profile("!bootstrap")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class TeamController {
    private final TeamService team;

    @GetMapping("/team")
    public ApiResponse<?> list() { return ApiResponse.ok(team.team()); }

    @PostMapping("/team/roles")
    public ApiResponse<?> save(@Valid @RequestBody Role input,@RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(team.save(input,key));
    }

    @PutMapping("/team/staff/{id}")
    public ApiResponse<?> assign(@PathVariable long id,@Valid @RequestBody Assignment input,@RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(team.assign(id,input,key));
    }

    @DeleteMapping("/staff/{id}")
    public ApiResponse<?> remove(@PathVariable long id,@RequestHeader(value="If-Match",required=false) String tag,
                                 @RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(team.remove(id,tag,key));
    }
}
