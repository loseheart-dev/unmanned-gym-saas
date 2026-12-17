package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.service.impl.StudioVideoService;
import java.io.IOException;
import java.io.InputStream;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/admin/studio/{store}/video")
@Profile("!bootstrap")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class StudioVideoController {
    private final StudioVideoService video;

    @PostMapping(value="/frame",consumes="image/jpeg")
    public ApiResponse<?> frame(@PathVariable long store, InputStream input) throws IOException {
        video.receive(store,input,true);
        return ApiResponse.ok(true);
    }

    @GetMapping("/frame")
    public ResponseEntity<byte[]> latest(@PathVariable long store) {
        var bytes = video.latest(store);
        return bytes == null ? ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG).body(bytes);
    }

    @PostMapping(value="/clips",consumes="video/webm")
    public ApiResponse<?> record(@PathVariable long store, InputStream input) throws IOException {
        video.receive(store,input,false);
        return ApiResponse.ok(true);
    }

    @GetMapping("/clips")
    public ApiResponse<?> clips(@PathVariable long store) throws IOException {
        return ApiResponse.ok(video.list(store));
    }

    @GetMapping("/clips/{name}")
    public ResponseEntity<byte[]> read(@PathVariable long store, @PathVariable String name) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("video/webm")).body(video.read(store,name));
    }
}
