package com.hiking.gymsaas.account.model.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AuthRequests {
    private AuthRequests() { }

    public record AdminLogin(@NotBlank @Size(max = 64) String username,
                             @NotBlank @Size(max = 128) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password) {
        @Override public String toString() { return "AdminLogin[credentials=REDACTED]"; }
    }

    public record WechatLogin(@NotBlank @Size(max = 256) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String code) {
        @Override public String toString() { return "WechatLogin[credentials=REDACTED]"; }
    }

    public record Nickname(@NotBlank @Size(max = 64) String nickname) {
        @Override public String toString() { return "Nickname[REDACTED]"; }
    }

    public record ProfileUpdate(@Size(max = 64) String nickname, @Size(max = 349551) String avatarData,
                                Boolean skipProfile) {
        @Override public String toString() { return "ProfileUpdate[REDACTED]"; }
    }
    public record BindingNumber(@NotBlank @Pattern(regexp = "^1[3-9][0-9]{9}$") String phone) {
        @Override public String toString() { return "BindingNumber[REDACTED]"; }
    }
    public record PhoneBinding(@NotBlank @Size(max = 512) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String phoneCode,
                               @Pattern(regexp = "^1[3-9][0-9]{9}$") String phone,
                               @Size(max = 36) String challengeId) {
        @Override public String toString() { return "PhoneBinding[credentials=REDACTED]"; }
    }

    /** §20.1 只受理发送登录验证码；不得记录号码明文或验证码。 */
    public record PhoneChallenge(@NotBlank @Pattern(regexp = "^\\+861[3-9][0-9]{9}$") String phone) { }

    /** §20.2 登录验证码只在服务端校验摘要，响应与日志均不出现明文。 */
    public record PhoneLogin(@NotBlank @Size(max = 64) String challengeId,
                             @NotBlank @Pattern(regexp = "^[0-9]{6}$")
                             @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String smsCode) {
        @Override public String toString() { return "PhoneLogin[credentials=REDACTED]"; }
    }
    public record ChangePassword(
            @NotBlank @Size(max = 128) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String oldPassword,
            @NotBlank @Size(min = 12, max = 128) @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String newPassword) {
        @Override public String toString() { return "ChangePassword[credentials=REDACTED]"; }
    }

    public enum Fixture { CUSTOMER_A, CUSTOMER_B }
    public record DevLogin(@NotNull Fixture fixtureKey) { }
    public record MerchantName(@NotBlank @Size(max = 100) String name, @NotBlank @Size(max = 500) String reason) { }
}
