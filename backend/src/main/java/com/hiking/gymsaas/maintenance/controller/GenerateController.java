package com.hiking.gymsaas.maintenance.controller;

import com.fasterxml.jackson.databind.*;
import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.maintenance.model.dto.Generate;
import com.hiking.gymsaas.maintenance.model.vo.Generation;
import com.hiking.gymsaas.maintenance.service.impl.GenerationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.io.IOException;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/demo-data/generate")
public class GenerateController {
    private final GenerationService service;
    private final Validator validator;
    private final ObjectMapper json;
    public GenerateController(GenerationService service, Validator validator, ObjectMapper mapper) {
        this.service = service;
        this.validator = validator;
        this.json = mapper.copy().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }

    private <T> T input(HttpServletRequest request, Class<T> type) throws IOException {
        var bytes = request.getInputStream().readNBytes(524289);
        if (bytes.length > 524288) throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        try {
            T value = json.readValue(bytes,type);
            if (value != null && validator.validate(value).isEmpty()) return value;
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }

    @PostMapping(value="/preview", consumes="application/json")
    public ApiResponse<Generation> preview(HttpServletRequest request) throws IOException {
        return ApiResponse.ok(service.preview(input(request, Generate.class)));
    }

    @PostMapping(value="/apply", consumes="application/json")
    public ApiResponse<Generation> apply(HttpServletRequest request) throws IOException {
        return ApiResponse.ok(service.apply(input(request, Generate.Apply.class).batchId()));
    }

    @GetMapping("/{id}")
    public ApiResponse<Generation> status(@PathVariable UUID id) {
        return ApiResponse.ok(service.status(id));
    }
}
