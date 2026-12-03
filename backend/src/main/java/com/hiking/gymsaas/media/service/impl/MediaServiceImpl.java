package com.hiking.gymsaas.media.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hiking.gymsaas.account.model.entity.FaceProfile;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.media.mapper.FaceProfileEntityMapper;
import com.hiking.gymsaas.media.mapper.MediaMapper;
import com.hiking.gymsaas.media.model.dto.MediaRequests;
import com.hiking.gymsaas.media.model.vo.MediaViews;
import com.hiking.gymsaas.media.service.MediaRules;
import com.hiking.gymsaas.media.service.MediaService;
import com.hiking.gymsaas.visit.model.entity.VisitSession;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * 媒体/人脸实现（Q085–Q089 Q104）：
 * 视频只返回 Mock 测试资源并明确 coverageKnown=false，不伪造真实播放凭据；
 * 人脸能力未验收时政策 available=false、上传拒绝，扫码等替代通行保持可用；
 * 删除先记 DELETE_PENDING，不提前假报文件已删除。
 */
@Service
@Profile("!bootstrap")
public class MediaServiceImpl implements MediaService {
    private final MediaMapper media;
    private final FaceProfileEntityMapper faceProfiles;
    private final IdempotencyService idempotency;

    public MediaServiceImpl(MediaMapper media, FaceProfileEntityMapper faceProfiles,
                            IdempotencyService idempotency) {
        this.media = media;
        this.faceProfiles = faceProfiles;
        this.idempotency = idempotency;
    }

    // ---------- 11.1 录像覆盖 ----------

    @Override
    public MediaViews.RecordingSegments recordingSegments(String deviceId, String startAt, String endAt,
                                                          String visitId) {
        var device = loadCamera(deviceId);
        LocalDateTime start = utc(startAt);
        LocalDateTime end = utc(endAt);
        if (!MediaRules.validRange(start, end)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        if (visitId != null && !visitId.isBlank()) {
            var visit = visit(visitId);
            // P1：带消费记录查询时，范围必须完整落在该到店有效时段内（未离场以当前时刻为上限）
            LocalDateTime validTo = visit.getExitAt() != null ? visit.getExitAt() : media.lockedNow();
            if (!visit.getStoreId().equals(device.getStoreId())
                    || start.isBefore(visit.getEntryAt()) || end.isAfter(validTo)) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
        }
        boolean mock = "MOCK".equals(device.getProvider());
        List<MediaViews.Segment> segments = mock ? MediaRules.mockSegments(start, end) : List.of();
        return new MediaViews.RecordingSegments(device.getId().toString(), segments, device.getProvider(), false);
    }

    // ---------- 11.2/11.3 视频授权 ----------

    @Override
    public MediaViews.VideoAuthorization liveAuthorization(String deviceId, String reason) {
        var device = loadCamera(deviceId);
        return authorization(device, "LIVE", null, null);
    }

    @Override
    public MediaViews.VideoAuthorization playbackAuthorization(String deviceId, MediaRequests.Playback input) {
        var device = loadCamera(deviceId);
        var visit = visit(input.visitId());
        if (!visit.getStoreId().equals(device.getStoreId())) throw new BusinessException(ErrorCode.NOT_FOUND);
        LocalDateTime start = utc(input.startAt());
        LocalDateTime end = utc(input.endAt());
        if (!MediaRules.validRange(start, end)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        // P1：回放范围必须完整落在入场至已确认离场（或当前时刻）的消费区间内
        LocalDateTime validTo = visit.getExitAt() != null ? visit.getExitAt() : media.lockedNow();
        if (start.isBefore(visit.getEntryAt()) || end.isAfter(validTo)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        return authorization(device, "PLAYBACK", start, end);
    }

    private MediaViews.VideoAuthorization authorization(Device device, String mode, LocalDateTime start,
                                                        LocalDateTime end) {
        LocalDateTime now = media.lockedNow();
        boolean mock = "MOCK".equals(device.getProvider());
        String url = mock ? "mock://" + mode.toLowerCase() + "/" + device.getId() : "unverified://ezviz/" + device.getId();
        return new MediaViews.VideoAuthorization(device.getId().toString(), mode, device.getProvider(),
                at(now.plus(MediaRules.AUTHORIZATION_TTL)), MediaRules.authorizationId(), url,
                null, at(start), at(end));
    }

    // ---------- 12.1 人脸政策 ----------

    @Override
    public MediaViews.FaceConsent faceConsent(String merchantId) {
        long merchant = Ids.parse(merchantId);
        String status = media.merchantStatus(merchant);
        if (status == null || !"ACTIVE".equals(status)) throw new BusinessException(ErrorCode.NOT_FOUND);
        return new MediaViews.FaceConsent(merchantId, false, MediaRules.CONSENT_VERSION, MediaRules.PURPOSE,
                null, MediaRules.DELETION_FLOW, MediaRules.ALTERNATIVE);
    }

    // ---------- 12.2–12.5 人脸资料 ----------

    @Override
    public PageResult<MediaViews.FaceProfile> faceProfiles(PageQuery query, String merchantId) {
        long userId = CurrentIdentity.customer().id();
        var page = faceProfiles.selectPage(query.toPage(), new LambdaQueryWrapper<FaceProfile>()
                .eq(FaceProfile::getUserId, userId)
                .eq(merchantId != null && !merchantId.isBlank(), FaceProfile::getMerchantId,
                        merchantId == null || merchantId.isBlank() ? null : Ids.parse(merchantId))
                .orderByDesc(FaceProfile::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::view).toList());
    }

    @Override
    public MediaViews.FaceProfile faceProfile(String profileId) {
        return view(loadOwnProfile(profileId));
    }

    @Override
    public MediaViews.FaceProfile uploadFaceProfile(String merchantId, String consentVersion,
                                                    boolean consentAccepted, MultipartFile file) {
        if (!MediaRules.CONSENT_VERSION.equals(consentVersion)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (!consentAccepted) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        String contentType = file == null ? null : file.getContentType();
        if (!"image/jpeg".equals(contentType) && !"image/png".equals(contentType)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (file.getSize() > 2L * 1024 * 1024) throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        // 硬件与授权未验收：不接收人脸原图（私有存储/下发链路未接入）
        throw new BusinessException(ErrorCode.STATE_CONFLICT);
    }

    @Override
    public IdempotencyService.Outcome<MediaViews.FaceProfile> requestDeleteFaceProfile(String profileId,
                                                                                       String key) {
        long id = Ids.parse(profileId);
        String path = "/api/v1/app/face-profiles/" + id;
        return idempotency.execute("requestDeleteFaceProfile", "DELETE", path, key, null,
                MediaViews.FaceProfile.class, () -> {
                    var profile = loadOwnProfile(profileId);
                    if ("DELETED".equals(profile.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    if (!"DELETE_PENDING".equals(profile.getStatus())) {
                        profile.setStatus("DELETE_PENDING");
                        faceProfiles.updateById(profile);
                    }
                    return new IdempotencyService.Outcome<>(202,
                            view(faceProfiles.selectById(profile.getId())));
                });
    }

    // ---------- 内部 ----------

    private Device loadCamera(String deviceId) {
        long merchantId = CurrentIdentity.merchantId();
        var device = media.deviceForMerchant(Ids.parse(deviceId), merchantId);
        if (device == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (!"CAMERA".equals(device.getDeviceType())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        return device;
    }

    private VisitSession visit(String visitId) {
        long merchantId = CurrentIdentity.merchantId();
        var visit = media.visitForMerchant(Ids.parse(visitId), merchantId);
        if (visit == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return visit;
    }

    private FaceProfile loadOwnProfile(String profileId) {
        long userId = CurrentIdentity.customer().id();
        var profile = faceProfiles.selectById(Ids.parse(profileId));
        if (profile == null || !profile.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return profile;
    }

    private MediaViews.FaceProfile view(FaceProfile profile) {
        return new MediaViews.FaceProfile(profile.getId().toString(), profile.getMerchantId().toString(),
                profile.getConsentVersion(), at(profile.getConsentAt()), at(profile.getExpiresAt()),
                profile.getStatus(), at(profile.getDeletedAt()));
    }

    private LocalDateTime utc(String value) {
        try {
            return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
