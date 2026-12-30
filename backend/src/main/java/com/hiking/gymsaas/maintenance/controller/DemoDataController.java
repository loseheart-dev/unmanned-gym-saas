package com.hiking.gymsaas.maintenance.controller;

import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.maintenance.model.dto.Edit;
import com.hiking.gymsaas.maintenance.model.vo.Preview;
import com.hiking.gymsaas.maintenance.service.impl.DemoDataService;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/demo-data")
public class DemoDataController {
    private final DemoDataService service;
    public DemoDataController(DemoDataService service) { this.service=service; }

    @GetMapping("/tables")
    public ApiResponse<java.util.Map<String,String>> catalog() { return ApiResponse.ok(service.catalog()); }

    @GetMapping
    public ApiResponse<List<Edit>> export(@RequestParam String table,
            @RequestParam(defaultValue="0") long after, @RequestParam(required=false) Long id) {
        return ApiResponse.ok(service.exportRows(table,after,id));
    }

    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    @ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
    public com.hiking.gymsaas.common.web.ApiError invalidValue() {
        return com.hiking.gymsaas.common.web.ApiError.of(ErrorCode.VALIDATION_ERROR);
    }

    @PostMapping(value="/preview",consumes="application/json")
    public ApiResponse<Preview> preview(jakarta.servlet.http.HttpServletRequest request) throws java.io.IOException {
        byte[] bytes=request.getInputStream().readNBytes(524289);
        if (bytes.length>524288) throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        return ApiResponse.ok(service.preview(bytes));
    }

    @PostMapping("/{id}/apply")
    public ApiResponse<Preview> apply(@PathVariable UUID id) { return ApiResponse.ok(service.apply(id)); }
}
