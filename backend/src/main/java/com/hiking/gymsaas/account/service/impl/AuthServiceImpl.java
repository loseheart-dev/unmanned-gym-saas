package com.hiking.gymsaas.account.service.impl;

import com.hiking.gymsaas.account.mapper.IdentityMapper;
import com.hiking.gymsaas.account.model.dto.AuthRequests;
import com.hiking.gymsaas.account.model.entity.CustomerUser;
import com.hiking.gymsaas.account.model.vo.AuthViews;
import com.hiking.gymsaas.account.service.AuthService;
import com.hiking.gymsaas.account.service.IdentityService;
import com.hiking.gymsaas.account.service.PasswordRules;
import com.hiking.gymsaas.account.service.PhoneChallengeService;
import com.hiking.gymsaas.account.service.PhoneCipher;
import com.hiking.gymsaas.account.service.PhoneLookupHasher;
import com.hiking.gymsaas.account.service.WechatLoginClient;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.idempotency.IdempotencyService.Outcome;
import com.hiking.gymsaas.common.security.*;
import com.hiking.gymsaas.common.util.Hashes;
import com.hiking.gymsaas.operation.service.AuditService;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile("!bootstrap")
public class AuthServiceImpl implements AuthService {
    private final IdentityMapper mapper;
    private final IdentityService identities;
    private final PasswordEncoder passwords;
    private final JwtTokens tokens;
    private final AuthRateLimiter limiter;
    private final WechatLoginClient wechat;
    private final DevAccess dev;
    private final AuditService audit;
    private final IdempotencyService idempotency;
    private final PhoneCipher phones;
    private final PhoneLookupHasher phoneLookup;
    private final PhoneChallengeService challenges;
    private final ExpiringValues bindingCodes;
    private final java.security.SecureRandom random = new java.security.SecureRandom();
    private static final int CODE_SECONDS = 300;
    private final TransactionTemplate transactions;
    private final String dummyHash;

    public AuthServiceImpl(IdentityMapper mapper, IdentityService identities, PasswordEncoder passwords,
                           JwtTokens tokens, AuthRateLimiter limiter, WechatLoginClient wechat, DevAccess dev,
                           AuditService audit, IdempotencyService idempotency, PhoneCipher phones,
                           PhoneLookupHasher phoneLookup, PhoneChallengeService challenges, ExpiringValues bindingCodes,
                           PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.identities = identities;
        this.passwords = passwords;
        this.tokens = tokens;
        this.limiter = limiter;
        this.wechat = wechat;
        this.dev = dev;
        this.audit = audit;
        this.idempotency = idempotency;
        this.phones = phones;
        this.phoneLookup = phoneLookup;
        this.challenges = challenges;
        this.bindingCodes = bindingCodes;
        transactions = new TransactionTemplate(manager);
        dummyHash = passwords.encode(java.util.UUID.randomUUID().toString());
    }

    @Override
    public AuthViews.AdminToken adminLogin(AuthRequests.AdminLogin request, String clientAddress) {
        limiter.check("admin-ip", clientAddress, 30, 60);
        limiter.rejectAtLimit("admin-failures", request.username(), 5);
        var user = mapper.adminByUsername(request.username());
        String hash = user == null ? dummyHash : user.getPasswordHash();
        // BCrypt cannot authenticate passwords longer than 72 UTF-8 bytes; never silently truncate them.
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(request.password(), hash) || user == null) {
            limiter.check("admin-failures", request.username(), 5, 600);
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
        if (!"ACTIVE".equals(user.getStatus())) throw new BusinessException(ErrorCode.FORBIDDEN);
        var identity = transactions.execute(status -> {
            var current = mapper.lockAdmin(user.getId());
            if (current == null || !Objects.equals(current.getPasswordHash(), hash)) {
                throw new BusinessException(ErrorCode.UNAUTHENTICATED);
            }
            var merchant = mapper.lockMerchant(current.getMerchantId());
            if (!"ACTIVE".equals(current.getStatus()) || merchant == null || !"ACTIVE".equals(merchant.getStatus())) {
                throw new BusinessException(ErrorCode.FORBIDDEN);
            }
            var verified = IdentityServiceImpl.adminIdentity(current);
            audit.login(verified);
            return verified;
        });
        return new AuthViews.AdminToken(tokens.issue(identity), "Bearer", JwtTokens.EXPIRES_IN, adminView(identity));
    }

    @Override
    public AuthViews.CustomerToken wechatLogin(AuthRequests.WechatLogin request, String clientAddress) {
        limiter.check("wechat-ip", clientAddress, 30, 60);
        var identity = wechat.exchange(request.code());
        return customerToken(getOrCreate(identity.appId(), identity.openid()));
    }

    @Override
    public AuthViews.CustomerToken devLogin(AuthRequests.DevLogin request, String key, String clientAddress) {
        if (!dev.enabled()) throw new BusinessException(ErrorCode.NOT_FOUND);
        limiter.check("dev-ip", clientAddress, 30, 60);
        dev.verify(key);
        return customerToken(getOrCreate("dev:fixture", request.fixtureKey().name()));
    }

    private CustomerUser getOrCreate(String appId, String openid) {
        try {
            return transactions.execute(status -> {
                var existing = mapper.customerByWechat(appId, openid);
                if (existing != null) return existing;
                mapper.createCustomer(appId, openid);
                return mapper.customerByWechat(appId, openid);
            });
        } catch (DuplicateKeyException ex) {
            // Another login won the unique identity insert; its transaction must be read after ours rolled back.
            return mapper.customerByWechat(appId, openid);
        }
    }

    private AuthViews.CustomerToken customerToken(CustomerUser user) {
        if (user == null || !"ACTIVE".equals(user.getStatus())) throw new BusinessException(ErrorCode.FORBIDDEN);
        var identity = identities.load(Identity.Type.CUSTOMER, user.getId());
        return new AuthViews.CustomerToken(tokens.issue(identity), "Bearer", JwtTokens.EXPIRES_IN,
                new AuthViews.Customer(user.getId().toString(), user.getNickname(), user.getPhoneVerifiedAt() != null));
    }

    @Override
    public AuthViews.Admin adminMe() { return adminView(CurrentIdentity.admin()); }

    private AuthViews.Admin adminView(Identity identity) {
        var user = mapper.admin(identity.id());
        return new AuthViews.Admin(Long.toString(identity.id()), identity.merchantId().toString(),
                user.getUsername(), identity.role(), identity.permissions());
    }

    @Override
    public AuthViews.MyProfile customerMe() {
        var user = mapper.customerProfile(CurrentIdentity.customer().id());
        var current = profile(user);
        boolean needsProfile = user.getWxAppId() != null && !"dev:fixture".equals(user.getWxAppId())
                && !Boolean.TRUE.equals(user.getProfileSkipped()) && user.getAvatarData() == null
                && (user.getNickname() == null || user.getNickname().isBlank());
        return new AuthViews.MyProfile(current.id(), current.nickname(), current.phoneMasked(),
                current.phoneVerified(), user.getAvatarData(), needsProfile);
    }

    @Override
    public AuthViews.MyProfile updateProfile(String key, AuthRequests.ProfileUpdate request) {
        long id = CurrentIdentity.customer().id();
        boolean skip = Boolean.TRUE.equals(request.skipProfile());
        String name = request.nickname() == null ? null : request.nickname().strip();
        if (skip == (name != null || request.avatarData() != null)
                || name != null && (name.isBlank() || name.codePoints().anyMatch(Character::isISOControl))) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        String avatar = request.avatarData() == null ? null : AvatarImage.normalize(request.avatarData());
        // Only replay the write acknowledgement. Photos must never enter api_request snapshots.
        idempotency.execute("updateAppProfile", "POST", "/api/v1/app/me", key, request,
                AuthViews.Accepted.class, () -> {
                    mapper.updateProfile(id, name, avatar, skip);
                    return new Outcome<>(200, new AuthViews.Accepted(true));
                });
        return customerMe();
    }

    @Override
    public AuthViews.CustomerProfile renameCustomer(String key, AuthRequests.Nickname request) {
        long id = CurrentIdentity.customer().id();
        return idempotency.execute("renameCustomer", "PATCH", "/api/v1/app/me", key, request,
                AuthViews.CustomerProfile.class, () -> {
                    mapper.renameCustomer(id, request.nickname());
                    return new Outcome<>(200, profile(mapper.customerProfile(id)));
                }).data();
    }

    private void requireMockBinding() {
        if (!(dev.studio() || dev.enabled()) || !phones.configured() || !phoneLookup.configured()) {
            throw new BusinessException(ErrorCode.PHONE_BINDING_UNAVAILABLE);
        }
    }

    private String bindingDigest(long id, String phone, String challengeId, String code) {
        return phoneLookup.hex("binding:" + id + ":" + phone + ":" + challengeId + ":" + code);
    }

    @Override
    public AuthViews.BindingChallenge issueBindingCode(AuthRequests.BindingNumber input) {
        long id = CurrentIdentity.customer().id();
        requireMockBinding();
        var customer = mapper.customerProfile(id);
        if (customer == null || customer.getWxAppId() == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        if (customer.getPhoneVerifiedAt() != null) throw new BusinessException(ErrorCode.PHONE_ALREADY_BOUND);
        limiter.check("binding-send", Long.toString(id), 10, 60);
        String challenge = java.util.UUID.randomUUID().toString();
        String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
        // A new challenge supersedes this user's previous one, including after a number change.
        bindingCodes.set("binding:" + id, bindingDigest(id, input.phone(), challenge, code),
                java.time.Duration.ofSeconds(CODE_SECONDS));
        return new AuthViews.BindingChallenge(challenge, code, CODE_SECONDS);
    }

    @Override
    public AuthViews.CustomerProfile bindPhone(String key, AuthRequests.PhoneBinding request) {
        long id = CurrentIdentity.customer().id();
        if (request.phone() == null && request.challengeId() == null) return bindFixture(key, request);
        requireMockBinding();
        if (request.phone() == null || request.challengeId() == null || !request.phoneCode().matches("[0-9]{6}")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        String digest = bindingDigest(id, request.phone(), request.challengeId(), request.phoneCode());
        return idempotency.execute("confirmBinding", "POST", "/api/v1/app/me/phone-binding", key, digest,
                AuthViews.CustomerProfile.class, () -> {
                    var customer = mapper.customerProfile(id);
                    if (customer == null || customer.getWxAppId() == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    if (customer.getPhoneVerifiedAt() != null) throw new BusinessException(ErrorCode.PHONE_ALREADY_BOUND);
                    limiter.check("binding-code", id + ":" + request.challengeId(), 5, CODE_SECONDS);
                    // Consume in the binding transaction. Failed validation rolls the deletion back.
                    if (!digest.equals(bindingCodes.take("binding:" + id))) {
                        throw new BusinessException(ErrorCode.BINDING_CODE_INVALID);
                    }
                    try {
                        // A displayed mock code must never turn into a phone-login credential.
                        mapper.setCustomerPhoneLookup(id, phoneLookup.hash("mock-binding:+86" + request.phone()));
                    } catch (DuplicateKeyException ex) {
                        throw new BusinessException(ErrorCode.PHONE_ALREADY_BOUND);
                    }
                    mapper.setCustomerPhone(id, phones.encrypt(request.phone()));
                    return new Outcome<>(200, profile(mapper.customerProfile(id)));
                }).data();
    }

    private AuthViews.CustomerProfile bindFixture(String key, AuthRequests.PhoneBinding request) {
        long id = CurrentIdentity.customer().id();
        if (!phones.configured() || !dev.enabled()) {
            throw new BusinessException(ErrorCode.PHONE_BINDING_UNAVAILABLE);
        }
        var customer = mapper.customerProfile(id);
        if (customer == null || !"dev:fixture".equals(customer.getWxAppId())) {
            throw new BusinessException(ErrorCode.PHONE_BINDING_UNAVAILABLE);
        }
        if (!request.phoneCode().startsWith("mock-")) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        String digest = Hashes.sha256(request.phoneCode());
        return idempotency.execute("bindPhone", "POST", "/api/v1/app/me/phone-binding", key, digest,
                AuthViews.CustomerProfile.class, () -> {
                    try { mapper.consumeLocalPhoneCode(digest); }
                    catch (DuplicateKeyException ex) { throw new BusinessException(ErrorCode.STATE_CONFLICT); }
                    // shortcut: fixture-only exchange, replace with the provider's one-time exchange when enabled.
                    String phone = String.format(Locale.ROOT, "138%08d", Long.parseLong(digest.substring(0, 8), 16) % 100_000_000);
                    mapper.setCustomerPhone(id, phones.encrypt(phone));
                    if (phoneLookup.configured()) {
                        mapper.setCustomerPhoneLookup(id, phoneLookup.hash(phone));
                    }
                    return new Outcome<>(200, profile(mapper.customerProfile(id)));
                }).data();
    }

    @Override
    public AuthViews.CustomerProfile unbindPhone(String key) {
        long id = CurrentIdentity.customer().id();
        return idempotency.execute("unbindPhone", "DELETE", "/api/v1/app/me/phone-binding", key, null,
                AuthViews.CustomerProfile.class, () -> {
                    // 纯手机号主体没有替代登录身份，解绑后无法再登录：按 §2.8/§20.2 拒绝
                    var current = mapper.customerProfile(id);
                    if (current == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (current.getWxAppId() == null) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    bindingCodes.delete("binding:" + id);
                    mapper.setCustomerPhone(id, null);
                    mapper.setCustomerPhoneLookup(id, null);
                    return new Outcome<>(200, profile(mapper.customerProfile(id)));
                }).data();
    }

    @Override
    public AuthViews.PhoneChallenge phoneChallenge(AuthRequests.PhoneChallenge request, String key,
                                                   String clientAddress) {
        var issued = challenges.send(request.phone(), key, clientAddress);
        return new AuthViews.PhoneChallenge(issued.challengeId(), issued.expiresIn(), issued.resendAfterSeconds());
    }

    @Override
    public AuthViews.CustomerToken phoneLogin(AuthRequests.PhoneLogin request, String key) {
        byte[] phoneHmac = challenges.verify(request.challengeId(), request.smsCode());
        challenges.registerLoginKey(key, request.challengeId(), request.smsCode());
        try {
            var user = mapper.customerByPhoneHmac(phoneHmac);
            if (user == null) {
                try {
                    transactions.executeWithoutResult(status -> mapper.createPhoneCustomer(phoneHmac));
                } catch (DuplicateKeyException ex) {
                    // 并发登录：另一请求已创建同号主体，读取已提交结果
                }
                user = mapper.customerByPhoneHmac(phoneHmac);
            }
            if (user == null) throw new BusinessException(ErrorCode.UNAUTHENTICATED);
            return customerToken(user);
        } catch (RuntimeException ex) {
            challenges.forgetLoginKey(key);
            throw ex;
        }
    }

    private AuthViews.CustomerProfile profile(CustomerUser user) {
        if (user == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return new AuthViews.CustomerProfile(user.getId().toString(), user.getNickname(),
                phones.mask(user.getPhoneCiphertext()), user.getPhoneVerifiedAt() != null);
    }

    @Override
    public void changePassword(AuthRequests.ChangePassword request) {
        var identity = CurrentIdentity.admin();
        var admin = mapper.admin(identity.id());
        String hash = admin == null ? dummyHash : admin.getPasswordHash();
        if (request.oldPassword().getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(request.oldPassword(), hash) || admin == null) {
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
        // 与员工创建/重置共用同一密码口径（12–128 字符、UTF-8 ≤72 字节、不得等于登录名）
        PasswordRules.validate(request.newPassword(), admin.getUsername());
        if (request.newPassword().equals(request.oldPassword())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        String replacement = passwords.encode(request.newPassword());
        transactions.executeWithoutResult(status -> {
            identities.recheck(identity, true);
            mapper.changePassword(identity.id(), replacement);
            audit.append(identity.merchantId(), "ADMIN_PASSWORD_CHANGED", "ADMIN", identity.id(), "修改本人后台密码", Map.of());
        });
    }

    @Override
    public void logout() {
        var identity = CurrentIdentity.get();
        transactions.executeWithoutResult(status -> {
            identities.recheck(identity, true);
            int count = identity.type() == Identity.Type.ADMIN
                    ? mapper.logoutAdmin(identity.id(), identity.tokenVersion())
                    : mapper.logoutCustomer(identity.id(), identity.tokenVersion());
            if (count != 1) throw new BusinessException(ErrorCode.UNAUTHENTICATED);
            if (identity.type() == Identity.Type.ADMIN) {
                audit.append(identity.merchantId(), "ADMIN_LOGOUT", "ADMIN", identity.id(), "退出全部后台登录",
                        Map.of("summary", "全部已有后台令牌失效"));
            }
        });
    }
}
