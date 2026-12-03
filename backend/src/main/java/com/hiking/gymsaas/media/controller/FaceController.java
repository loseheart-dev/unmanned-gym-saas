package com.hiking.gymsaas.media.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.media.model.vo.MediaViews;
import com.hiking.gymsaas.media.service.MediaService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** §12 人脸授权政策与本人资料。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app")
public class FaceController {
    private final MediaService media;

    public FaceController(MediaService media) { this.media = media; }

    @GetMapping("/merchants/{merchantId}/face-consent")
    public ApiResponse<MediaViews.FaceConsent> consent(@PathVariable String merchantId) {
        return ApiResponse.ok(media.faceConsent(merchantId));
    }

    @GetMapping("/face-profiles")
    public ApiResponse<PageResult<MediaViews.FaceProfile>> list(@Valid PageQuery page,
            @RequestParam(required = false) String merchantId) {
        return ApiResponse.ok(media.faceProfiles(page, merchantId));
    }

    @PostMapping(value = "/face-profiles", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<MediaViews.FaceProfile>> upload(
            @RequestParam String merchantId,
            @RequestParam String consentVersion,
            @RequestParam boolean consentAccepted,
            @RequestPart("file") MultipartFile file) {
        var profile = media.uploadFaceProfile(merchantId, consentVersion, consentAccepted, file);
        return ResponseEntity.status(201).body(ApiResponse.ok(profile));
    }

    @GetMapping("/face-profiles/{profileId}")
    public ApiResponse<MediaViews.FaceProfile> detail(@PathVariable String profileId) {
        return ApiResponse.ok(media.faceProfile(profileId));
    }

    @DeleteMapping("/face-profiles/{profileId}")
    public ResponseEntity<ApiResponse<MediaViews.FaceProfile>> delete(@PathVariable String profileId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = media.requestDeleteFaceProfile(profileId, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }
}
