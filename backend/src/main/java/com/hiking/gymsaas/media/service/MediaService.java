package com.hiking.gymsaas.media.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.media.model.dto.MediaRequests;
import com.hiking.gymsaas.media.model.vo.MediaViews;
import org.springframework.web.multipart.MultipartFile;

/** §11 视频录像/预览/回放授权与 §12 人脸资料授权。 */
public interface MediaService {
    MediaViews.RecordingSegments recordingSegments(String deviceId, String startAt, String endAt, String visitId);

    MediaViews.VideoAuthorization liveAuthorization(String deviceId, String reason);

    MediaViews.VideoAuthorization playbackAuthorization(String deviceId, MediaRequests.Playback input);

    MediaViews.FaceConsent faceConsent(String merchantId);

    PageResult<MediaViews.FaceProfile> faceProfiles(PageQuery query, String merchantId);

    MediaViews.FaceProfile faceProfile(String profileId);

    MediaViews.FaceProfile uploadFaceProfile(String merchantId, String consentVersion, boolean consentAccepted,
                                             MultipartFile file);

    IdempotencyService.Outcome<MediaViews.FaceProfile> requestDeleteFaceProfile(String profileId, String key);
}
