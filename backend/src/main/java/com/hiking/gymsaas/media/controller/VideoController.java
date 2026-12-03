package com.hiking.gymsaas.media.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.media.model.dto.MediaRequests;
import com.hiking.gymsaas.media.model.vo.MediaViews;
import com.hiking.gymsaas.media.service.MediaService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §11.1–§11.3 摄像机录像覆盖与短期授权。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/devices/{deviceId}")
public class VideoController {
    private final MediaService media;

    public VideoController(MediaService media) { this.media = media; }

    @GetMapping("/recording-segments")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('VIDEO_READ')")
    public ApiResponse<MediaViews.RecordingSegments> segments(@PathVariable String deviceId,
            @RequestParam String startAt,
            @RequestParam String endAt,
            @RequestParam(required = false) String visitId) {
        return ApiResponse.ok(media.recordingSegments(deviceId, startAt, endAt, visitId));
    }

    @PostMapping("/video/live-authorization")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('VIDEO_READ')")
    public ApiResponse<MediaViews.VideoAuthorization> live(@PathVariable String deviceId,
            @Valid @RequestBody MediaRequests.Reason input) {
        return ApiResponse.ok(media.liveAuthorization(deviceId, input.reason()));
    }

    @PostMapping("/video/playback-authorization")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('VIDEO_READ')")
    public ApiResponse<MediaViews.VideoAuthorization> playback(@PathVariable String deviceId,
            @Valid @RequestBody MediaRequests.Playback input) {
        return ApiResponse.ok(media.playbackAuthorization(deviceId, input));
    }
}
